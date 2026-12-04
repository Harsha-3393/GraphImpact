package com.graphimpact.impact;

import com.graphimpact.common.MethodIds;
import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.exception.BadRequestException;
import com.graphimpact.exception.GraphImpactException;
import com.graphimpact.git.CommitInfo;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.IncrementalGraphUpdateService;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.graph.UpdateMode;
import com.graphimpact.history.HistoricalAnalysisService;
import com.graphimpact.model.BrokenReference;
import com.graphimpact.model.GraphUpdateReport;
import com.graphimpact.model.HistoricalCandidate;
import com.graphimpact.model.ImpactAnalysisResponse;
import com.graphimpact.model.ImpactStep;
import com.graphimpact.model.ImpactedMethod;
import com.graphimpact.model.MethodChange;
import com.graphimpact.model.MethodDiffResult;
import com.graphimpact.model.RiskAssessment;
import com.graphimpact.model.VisualGraph;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.risk.RiskAssessmentService;
import com.graphimpact.risk.RiskFeatures;
import com.graphimpact.testrec.TestRecommendationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Explainable multi-level change impact analysis.
 * <ol>
 *   <li>Brings the dependency graph to the target commit (incrementally when possible).</li>
 *   <li>Computes method-level changes between base and target.</li>
 *   <li>Runs a level-wise reverse BFS from the changed methods over CALLS edges (callers) and OVERRIDES edges
 *   (supertype declarations whose callers may dynamically dispatch to the changed implementation). BFS yields, for
 *   every impacted method, its minimal depth and a shortest explanation path.</li>
 *   <li>Adds history-suggested candidates (co-change without dependency), risk and test recommendations.</li>
 * </ol>
 */
@Service
public class ImpactAnalysisService {
    private static final Logger log = LoggerFactory.getLogger(ImpactAnalysisService.class);
    private static final Set<String> SEED_TYPES = Set.of("ADDED", "MODIFIED", "FIELD_DEPENDENCY");

    private final GitAnalysisService git;
    private final IncrementalGraphUpdateService updater;
    private final MethodDiffService methodDiff;
    private final Neo4jGraphService graph;
    private final HistoricalAnalysisService history;
    private final RiskAssessmentService riskService;
    private final TestRecommendationService testService;
    private final GraphImpactProperties properties;
    private final Map<String, ImpactAnalysisResponse> cache = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ImpactAnalysisResponse> eldest) {
            return size() > 20;
        }
    });

    public ImpactAnalysisService(GitAnalysisService git, IncrementalGraphUpdateService updater, MethodDiffService methodDiff,
                                 Neo4jGraphService graph, HistoricalAnalysisService history, RiskAssessmentService riskService,
                                 TestRecommendationService testService, GraphImpactProperties properties) {
        this.git = git;
        this.updater = updater;
        this.methodDiff = methodDiff;
        this.graph = graph;
        this.history = history;
        this.riskService = riskService;
        this.testService = testService;
        this.properties = properties;
    }

    public ImpactAnalysisResponse cached(String analysisId) {
        ImpactAnalysisResponse r = cache.get(analysisId);
        if (r == null) {
            throw new GraphImpactException(404, "Analysis not found (results are kept for the 20 most recent analyses): " + analysisId);
        }
        return r;
    }

    /** One node discovered by the reverse BFS. */
    static final class Visit {
        final String uid;
        final int level;
        final String parent; // next uid towards the change
        final String relation; // CALLS or OVERRIDDEN_BY
        final List<String> kinds;
        final List<Long> lines;
        final Set<String> seeds = new LinkedHashSet<>();
        int pathCount = 1;

        Visit(String uid, int level, String parent, String relation, List<String> kinds, List<Long> lines) {
            this.uid = uid;
            this.level = level;
            this.parent = parent;
            this.relation = relation;
            this.kinds = kinds;
            this.lines = lines;
        }
    }

    public record TraversalResult(Map<String, Visit> visits, int maxReachedLevel, boolean truncated) {
    }

    public ImpactAnalysisResponse analyze(RepositoryInfo repo, String baseRev, String targetRev, Integer maxDepthArg) {
        long t0 = System.nanoTime();
        int maxDepth = maxDepthArg == null ? properties.getImpact().getDefaultMaxDepth() : maxDepthArg;
        if (maxDepth < 1 || maxDepth > 20) {
            throw new BadRequestException("maxDepth must be between 1 and 20");
        }
        String ns = repo.namespace();
        CommitInfo base = git.commitInfo(repo.path(), baseRev);
        CommitInfo target = git.commitInfo(repo.path(), targetRev);
        if (base.sha().equals(target.sha())) {
            throw new BadRequestException("Base and target resolve to the same commit " + base.shortSha());
        }
        Map<String, Long> timings = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();

        long t = System.nanoTime();
        GraphUpdateReport update = updater.update(repo, target.sha(), UpdateMode.AUTO);
        timings.put("graphUpdate", ms(t));

        t = System.nanoTime();
        MethodDiffResult diff = methodDiff.diff(repo.path(), base.sha(), target.sha());
        timings.put("methodDiff", ms(t));

        // seeds: changed production methods present in the target graph
        List<MethodChange> changed = diff.methods();
        Set<String> candidateSeedUids = new LinkedHashSet<>();
        for (MethodChange c : changed) {
            if (SEED_TYPES.contains(c.changeType()) && !c.testMethod()) {
                candidateSeedUids.add(MethodIds.uid(ns, c.id()));
            }
        }
        Map<String, Map<String, Object>> seedDetails = methodDetails(candidateSeedUids);
        List<String> seeds = candidateSeedUids.stream().filter(seedDetails::containsKey)
                .filter(u -> !Boolean.TRUE.equals(seedDetails.get(u).get("inTestCode"))).toList();
        if (seeds.size() < candidateSeedUids.size()) {
            notes.add((candidateSeedUids.size() - seeds.size()) + " changed method(s) were not found in the graph (test code or parse problems) and were not used as traversal seeds");
        }
        Map<String, MethodChange> changeById = new HashMap<>();
        changed.forEach(c -> changeById.put(MethodIds.uid(ns, c.id()), c));

        t = System.nanoTime();
        TraversalResult trav = traverse(seeds, maxDepth, properties.getImpact().getMaxImpactedMethods());
        timings.put("traversal", ms(t));

        Map<String, Visit> visits = trav.visits();
        Set<String> reachedUids = new LinkedHashSet<>(visits.keySet());
        reachedUids.removeAll(seeds);
        Map<String, Map<String, Object>> details = methodDetails(reachedUids);
        details.putAll(seedDetails);
        Map<String, Map<String, Object>> hist = historyFor(union(seeds, reachedUids));

        // split production / tests
        List<String> impactedProd = new ArrayList<>();
        List<TestRecommendationService.ReachedTest> reachedTests = new ArrayList<>();
        for (String uid : reachedUids) {
            Map<String, Object> d = details.get(uid);
            if (d == null) {
                continue;
            }
            Visit v = visits.get(uid);
            if (Boolean.TRUE.equals(d.get("isTest")) || Boolean.TRUE.equals(d.get("inTestCode"))) {
                if (Boolean.TRUE.equals(d.get("isTest"))) {
                    reachedTests.add(new TestRecommendationService.ReachedTest(uid, v.level, v.seeds,
                            path(uid, visits).stream().map(ImpactStep::label).toList()));
                }
            } else {
                impactedProd.add(uid);
            }
        }

        // tests
        t = System.nanoTime();
        boolean historyAvailable = history.historyAvailable(ns);
        Map<String, Integer> impactedLevels = new HashMap<>();
        impactedProd.forEach(u -> impactedLevels.put(u, visits.get(u).level));
        List<MethodChange> changedTests = changed.stream().filter(MethodChange::testMethod).toList();
        TestRecommendationService.Result tests = testService.recommend(new TestRecommendationService.Input(ns, seeds,
                impactedLevels, reachedTests, changedTests, historyAvailable));
        timings.put("testRecommendation", ms(t));

        // impacted methods with explanations
        Set<String> coveredUids = new HashSet<>();
        if (!impactedProd.isEmpty()) {
            graph.read(CypherQueries.COVERAGE_FOR_METHODS, Map.of("uids", impactedProd)).forEach(r -> coveredUids.add((String) r.get("method")));
        }
        List<ImpactedMethod> impacted = new ArrayList<>();
        for (String uid : impactedProd) {
            impacted.add(explain(uid, visits, details, hist, changeById, coveredUids));
        }
        impacted.sort(Comparator.comparingInt(ImpactedMethod::level).thenComparing(Comparator.comparingDouble(ImpactedMethod::priorityScore).reversed()));
        Map<Integer, List<String>> byLevel = new TreeMap<>();
        impacted.forEach(m -> byLevel.computeIfAbsent(m.level(), k -> new ArrayList<>()).add(m.id()));

        // deleted methods: callers left with unresolved references
        List<BrokenReference> broken = brokenReferences(ns, changed);

        // history-suggested candidates
        List<HistoricalCandidate> candidates = historyAvailable ? historicalCandidates(seeds, visits.keySet()) : List.of();
        if (!historyAvailable) {
            notes.add("History has not been mined for this repository: history-based risk factors and candidates are unavailable");
        }

        // risk
        t = System.nanoTime();
        RiskAssessment risk = riskService.assess(features(seeds, changed, impacted, trav, details, hist, tests, historyAvailable, ns));
        timings.put("risk", ms(t));

        VisualGraph visual = visualGraph(seeds, impacted, reachedTests, details, changeById);
        timings.put("total", ms(t0));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("filesChanged", diff.files().size());
        summary.put("javaFilesAdded", diff.files().stream().filter(f -> f.changeType().equals("ADDED")).count());
        summary.put("javaFilesModified", diff.files().stream().filter(f -> f.changeType().equals("MODIFIED")).count());
        summary.put("javaFilesDeleted", diff.files().stream().filter(f -> f.changeType().equals("DELETED")).count());
        summary.put("javaFilesRenamed", diff.files().stream().filter(f -> f.changeType().equals("RENAMED")).count());
        summary.put("methodsAdded", diff.count("ADDED"));
        summary.put("methodsModified", diff.count("MODIFIED"));
        summary.put("methodsDeleted", diff.count("DELETED"));
        summary.put("methodsAffectedByFieldChanges", diff.count("FIELD_DEPENDENCY"));
        summary.put("traversalSeeds", seeds.size());
        summary.put("impactedMethods", impacted.size());
        summary.put("impactedEntryPoints", impacted.stream().filter(ImpactedMethod::entryPoint).count());
        summary.put("maxImpactDepth", trav.maxReachedLevel());
        summary.put("testsReachedByCallGraph", reachedTests.size());
        summary.put("recommendedTests", tests.recommendations().size());
        summary.put("historicalCandidates", candidates.size());

        ImpactAnalysisResponse response = new ImpactAnalysisResponse(UUID.randomUUID().toString(), repo.id(), base, target,
                maxDepth, summary, diff.files(), changed, impacted, byLevel, broken, candidates, risk, tests.recommendations(),
                update, visual, timings, trav.truncated(), notes);
        cache.put(response.analysisId(), response);
        log.info("Impact analysis {}..{}: {} seeds, {} impacted, risk {} ({}) in {} ms", base.shortSha(), target.shortSha(),
                seeds.size(), impacted.size(), risk.score(), risk.category(), timings.get("total"));
        return response;
    }

    /** Level-wise reverse BFS. Public for evaluation. */
    public TraversalResult traverse(Collection<String> seeds, int maxDepth, int maxNodes) {
        Map<String, Visit> visits = new LinkedHashMap<>();
        for (String s : seeds) {
            Visit v = new Visit(s, 0, null, null, List.of(), List.of());
            v.seeds.add(s);
            visits.put(s, v);
        }
        List<String> frontier = new ArrayList<>(seeds);
        int reached = 0;
        boolean truncated = false;
        for (int level = 1; level <= maxDepth && !frontier.isEmpty(); level++) {
            List<String> next = new ArrayList<>();
            for (Map<String, Object> r : graph.read(CypherQueries.PREDECESSORS, Map.of("uids", frontier))) {
                String source = (String) r.get("source");
                String targetUid = (String) r.get("target");
                Visit from = visits.get(targetUid);
                Visit existing = visits.get(source);
                if (existing != null) {
                    if (existing.level == level) {
                        existing.pathCount++;
                        existing.seeds.addAll(from.seeds);
                    }
                    continue;
                }
                Visit v = new Visit(source, level, targetUid, (String) r.get("rel"), Neo4jGraphService.strings(r.get("kinds")), longs(r.get("lines")));
                v.seeds.addAll(from.seeds);
                visits.put(source, v);
                next.add(source);
                reached = level;
                if (visits.size() - seeds.size() >= maxNodes) {
                    truncated = true;
                    break;
                }
            }
            if (truncated) {
                break;
            }
            frontier = next;
        }
        return new TraversalResult(visits, reached, truncated);
    }

    private ImpactedMethod explain(String uid, Map<String, Visit> visits, Map<String, Map<String, Object>> details,
                                   Map<String, Map<String, Object>> hist, Map<String, MethodChange> changeById, Set<String> covered) {
        Visit v = visits.get(uid);
        Map<String, Object> d = details.get(uid);
        List<ImpactStep> path = path(uid, visits);
        String changedUid = rootOf(uid, visits);
        MethodChange change = changeById.get(changedUid);
        String changeType = change == null ? "MODIFIED" : change.changeType();
        String id = MethodIds.localId(uid);
        String label = MethodIds.shortLabel(id);
        String direct = MethodIds.localId(v.parent);
        String directLabel = MethodIds.shortLabel(direct);
        String changedLabel = MethodIds.shortLabel(MethodIds.localId(changedUid));
        boolean dispatch = "OVERRIDDEN_BY".equals(v.relation);
        String relationType = dispatch ? "DYNAMIC_DISPATCH" : "CALLS:" + String.join("|", v.kinds);
        String lines = v.lines.isEmpty() ? "" : " at line(s) " + v.lines.stream().map(String::valueOf).reduce((a, b) -> a + ", " + b).orElse("");

        StringBuilder reason = new StringBuilder();
        if (v.level == 1) {
            if (dispatch) {
                reason.append(label).append(" is the supertype declaration that ").append(changedLabel)
                        .append(" overrides/implements; calls made through it may dispatch to the changed implementation at runtime.");
            } else {
                reason.append(label).append(" directly invokes ").append(changedLabel).append(" (")
                        .append(String.join(", ", v.kinds).toLowerCase(Locale.ROOT).replace('_', ' ')).append(lines).append("). ");
                reason.append(changedLabel).append(" was ").append(describeChange(changeType, change)).append(", so the behaviour of ")
                        .append(label).append(" may change.");
            }
        } else {
            reason.append(label).append(" is transitively impacted at depth ").append(v.level).append(": it ")
                    .append(dispatch ? "is the supertype declaration overridden by " : "invokes ").append(directLabel)
                    .append(dispatch ? "" : lines).append(", which is impacted via ").append(String.join(" -> ",
                            path.subList(0, path.size() - 1).stream().map(ImpactStep::label).toList())).append('.');
        }
        if (v.seeds.size() > 1 || v.pathCount > 1) {
            reason.append(" Reached from ").append(v.seeds.size()).append(" changed method(s) through ").append(v.pathCount)
                    .append(" dependency link(s) at this depth.");
        }
        boolean entry = Boolean.TRUE.equals(d.get("isEntryPoint"));
        if (entry) {
            reason.append(" It is a public entry point, so the change may be externally visible.");
        }
        Map<String, Object> h = hist.getOrDefault(uid, Map.of());
        long changeCount = Neo4jGraphService.num(h.get("changeCount"));
        long bugs = Neo4jGraphService.num(h.get("bugFixCount"));
        int fanIn = (int) Neo4jGraphService.num(d.get("fanIn"));
        boolean isCovered = covered.contains(uid) || Boolean.TRUE.equals(d.get("coveredByAnyTest"));
        double priority = 0.40 / v.level
                + 0.20 * Math.min(1, Math.log1p(fanIn) / Math.log1p(20))
                + 0.15 * Math.min(1, Math.log1p(changeCount) / Math.log1p(10))
                + 0.15 * Math.min(1, bugs / 3.0)
                + 0.10 * (entry ? 1 : 0);
        return new ImpactedMethod(id, label, (String) d.get("classFqn"), (String) d.get("packageName"), (String) d.get("filePath"),
                (int) Neo4jGraphService.num(d.get("startLine")), v.level, MethodIds.localId(changedUid), changeType, direct,
                relationType, path, reason.toString(), v.seeds.stream().map(MethodIds::localId).toList(), v.pathCount, entry, fanIn,
                (int) Neo4jGraphService.num(d.get("complexity")), changeCount, bugs, isCovered, Math.round(priority * 1000) / 1000.0);
    }

    private static String describeChange(String type, MethodChange c) {
        return switch (type) {
            case "ADDED" -> "added";
            case "FIELD_DEPENDENCY" -> "affected by a class-level change" + (c != null ? " (" + c.detail() + ")" : "");
            default -> "modified";
        };
    }

    static List<ImpactStep> path(String uid, Map<String, Visit> visits) {
        List<ImpactStep> reversed = new ArrayList<>();
        Visit v = visits.get(uid);
        while (v != null) {
            String id = MethodIds.localId(v.uid);
            reversed.add(new ImpactStep(id, MethodIds.shortLabel(id),
                    v.relation == null ? null : ("OVERRIDDEN_BY".equals(v.relation) ? "DYNAMIC_DISPATCH" : "CALLS"),
                    v.kinds, v.lines));
            v = v.parent == null ? null : visits.get(v.parent);
        }
        Collections.reverse(reversed);
        return reversed;
    }

    private static String rootOf(String uid, Map<String, Visit> visits) {
        Visit v = visits.get(uid);
        while (v.parent != null) {
            v = visits.get(v.parent);
        }
        return v.uid;
    }

    private List<BrokenReference> brokenReferences(String ns, List<MethodChange> changed) {
        Map<String, String> nameToDeleted = new HashMap<>();
        for (MethodChange c : changed) {
            if ("DELETED".equals(c.changeType())) {
                String name = MethodIds.nameOf(c.id());
                nameToDeleted.put(MethodIds.CONSTRUCTOR.equals(name) ? "new " + com.graphimpact.common.TypeNames.simpleClassName(c.classFqn()) : name, c.id());
            }
        }
        if (nameToDeleted.isEmpty()) {
            return List.of();
        }
        List<BrokenReference> out = new ArrayList<>();
        for (Map<String, Object> r : graph.read(CypherQueries.METHODS_WITH_UNRESOLVED_NAMES,
                Map.of("ns", ns, "names", new ArrayList<>(nameToDeleted.keySet())))) {
            List<String> calls = Neo4jGraphService.strings(r.get("calls"));
            String id = MethodIds.localId((String) r.get("uid"));
            String deleted = calls.isEmpty() ? null : nameToDeleted.get(calls.get(0).substring(0, calls.get(0).indexOf('@')));
            out.add(new BrokenReference(id, MethodIds.shortLabel(id), deleted, calls));
        }
        return out;
    }

    private List<HistoricalCandidate> historicalCandidates(List<String> seeds, Set<String> structural) {
        if (seeds.isEmpty()) {
            return List.of();
        }
        GraphImpactProperties.Impact cfg = properties.getImpact();
        List<Map<String, Object>> rows = graph.read(CypherQueries.CO_CHANGE_PARTNERS, Map.of("uids", seeds,
                "minSupport", cfg.getHistoryCandidateMinSupport(), "minConfidence", cfg.getHistoryCandidateMinConfidence()));
        Set<String> partnerUids = new LinkedHashSet<>();
        rows.forEach(r -> partnerUids.add((String) r.get("partner")));
        Set<String> existing = new HashSet<>();
        if (!partnerUids.isEmpty()) {
            graph.read("MATCH (m:Method) WHERE m.uid IN $uids RETURN m.uid AS uid", Map.of("uids", new ArrayList<>(partnerUids)))
                    .forEach(r -> existing.add((String) r.get("uid")));
        }
        Map<String, HistoricalCandidate> best = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            String partner = (String) r.get("partner");
            if (structural.contains(partner) || best.containsKey(partner)) {
                continue;
            }
            String id = (String) r.get("partnerId");
            String with = MethodIds.localId((String) r.get("source"));
            double conf = Neo4jGraphService.dbl(r.get("confidence"));
            long support = Neo4jGraphService.num(r.get("support"));
            best.put(partner, new HistoricalCandidate(id, MethodIds.shortLabel(id), with, support, conf, existing.contains(partner),
                    Boolean.TRUE.equals(r.get("partnerIsTest")),
                    String.format(Locale.ROOT, "Changed together with %s in %d commit(s) (confidence %.2f), but no dependency path "
                            + "links them within the analysed depth: review it as possible logical coupling, it is not a dependency.",
                            MethodIds.shortLabel(with), support, conf)));
        }
        return new ArrayList<>(best.values());
    }

    private RiskFeatures features(List<String> seeds, List<MethodChange> changed, List<ImpactedMethod> impacted, TraversalResult trav,
                                  Map<String, Map<String, Object>> details, Map<String, Map<String, Object>> hist,
                                  TestRecommendationService.Result tests, boolean historyAvailable, String ns) {
        int maxFanIn = 0;
        int maxComplexity = 0;
        double sumChanges = 0;
        double maxBugs = 0;
        for (String s : seeds) {
            Map<String, Object> d = details.get(s);
            maxFanIn = Math.max(maxFanIn, (int) Neo4jGraphService.num(d.get("fanIn")));
            Map<String, Object> h = hist.getOrDefault(s, Map.of());
            sumChanges += Neo4jGraphService.num(h.get("changeCount"));
            maxBugs = Math.max(maxBugs, Neo4jGraphService.num(h.get("bugFixCount")));
        }
        for (MethodChange c : changed) {
            if (!c.testMethod()) {
                maxComplexity = Math.max(maxComplexity, c.complexity());
            }
        }
        Set<String> packages = new LinkedHashSet<>();
        seeds.forEach(s -> packages.add(String.valueOf(details.get(s).get("packageName"))));
        impacted.forEach(m -> packages.add(m.packageName()));
        double crit = riskService.moduleCriticality(packages);
        String critModule = riskService.matchingCriticalModule(packages);
        String critReason = critModule != null ? "Affects configured critical module " + critModule : "No configured critical module affected";
        long entryPoints = impacted.stream().filter(ImpactedMethod::entryPoint).count()
                + seeds.stream().filter(s -> Boolean.TRUE.equals(details.get(s).get("isEntryPoint"))).count();
        if (entryPoints > 0 && riskService.entryPointCriticality() > crit) {
            crit = riskService.entryPointCriticality();
            critReason = entryPoints + " public entry point(s) (controllers/endpoints/main) are changed or impacted";
        } else if (entryPoints > 0) {
            critReason += "; " + entryPoints + " entry point(s) impacted";
        }
        int untested = (int) seeds.stream().filter(s -> !tests.testedSeeds().containsKey(s)).count();
        Double testGap = seeds.isEmpty() ? null : (double) untested / seeds.size();

        Double missedRatio = null;
        int missed = 0;
        if (historyAvailable && !seeds.isEmpty()) {
            Set<String> changedUids = new HashSet<>();
            changed.forEach(c -> changedUids.add(MethodIds.uid(ns, c.id())));
            Set<String> strong = new HashSet<>();
            graph.read(CypherQueries.CO_CHANGE_PARTNERS, Map.of("uids", seeds, "minSupport", Math.max(2, properties.getHistory().getMinCoChangeSupport()),
                    "minConfidence", 0.5)).forEach(r -> {
                if (!Boolean.TRUE.equals(r.get("partnerIsTest"))) {
                    strong.add((String) r.get("partner"));
                }
            });
            strong.removeAll(seeds);
            if (!strong.isEmpty()) {
                missed = (int) strong.stream().filter(u -> !changedUids.contains(u)).count();
                missedRatio = (double) missed / strong.size();
            } else {
                missedRatio = 0.0;
            }
        }
        return new RiskFeatures(seeds.size(), impacted.size(), trav.maxReachedLevel(), maxFanIn,
                historyAvailable && !seeds.isEmpty() ? sumChanges / seeds.size() : null,
                historyAvailable ? maxBugs : null, maxComplexity, crit, critReason, testGap, untested, missedRatio, missed);
    }

    private VisualGraph visualGraph(List<String> seeds, List<ImpactedMethod> impacted, List<TestRecommendationService.ReachedTest> tests,
                                    Map<String, Map<String, Object>> details, Map<String, MethodChange> changeById) {
        int max = properties.getImpact().getMaxVisualNodes();
        List<VisualGraph.Node> nodes = new ArrayList<>();
        Set<String> uids = new LinkedHashSet<>();
        for (String s : seeds) {
            if (uids.size() >= max) {
                break;
            }
            Map<String, Object> d = details.get(s);
            String id = MethodIds.localId(s);
            MethodChange c = changeById.get(s);
            nodes.add(new VisualGraph.Node(s, MethodIds.shortLabel(id), (String) d.get("classFqn"), "CHANGED", 0, c == null ? null : c.changeType()));
            uids.add(s);
        }
        String ns = seeds.isEmpty() ? null : seeds.get(0).substring(0, seeds.get(0).indexOf("::"));
        for (ImpactedMethod m : impacted) {
            if (uids.size() >= max || ns == null) {
                break;
            }
            String uid = MethodIds.uid(ns, m.id());
            nodes.add(new VisualGraph.Node(uid, m.label(), m.classFqn(), m.entryPoint() ? "ENTRY_POINT" : "IMPACTED", m.level(), null));
            uids.add(uid);
        }
        for (TestRecommendationService.ReachedTest t : tests) {
            if (uids.size() >= max) {
                break;
            }
            String id = MethodIds.localId(t.uid());
            Map<String, Object> d = details.get(t.uid());
            nodes.add(new VisualGraph.Node(t.uid(), MethodIds.shortLabel(id), d == null ? null : (String) d.get("classFqn"), "TEST", t.level(), null));
            uids.add(t.uid());
        }
        List<VisualGraph.Edge> edges = new ArrayList<>();
        if (!uids.isEmpty()) {
            for (Map<String, Object> r : graph.read(CypherQueries.EDGES_AMONG, Map.of("uids", new ArrayList<>(uids)))) {
                edges.add(new VisualGraph.Edge((String) r.get("from"), (String) r.get("to"), (String) r.get("rel")));
            }
        }
        int total = seeds.size() + impacted.size() + tests.size();
        return new VisualGraph(nodes, edges, total > uids.size());
    }

    private Map<String, Map<String, Object>> methodDetails(Collection<String> uids) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        if (uids.isEmpty()) {
            return out;
        }
        for (Map<String, Object> row : graph.read(CypherQueries.METHODS_BY_UIDS, Map.of("uids", new ArrayList<>(uids)))) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) row.get("m");
            out.put((String) m.get("uid"), m);
        }
        return out;
    }

    private Map<String, Map<String, Object>> historyFor(Collection<String> uids) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        if (uids.isEmpty()) {
            return out;
        }
        graph.read(CypherQueries.HISTORY_FOR_UIDS, Map.of("uids", new ArrayList<>(uids))).forEach(r -> out.put((String) r.get("uid"), r));
        return out;
    }

    private static Set<String> union(Collection<String> a, Collection<String> b) {
        Set<String> s = new LinkedHashSet<>(a);
        s.addAll(b);
        return s;
    }

    private static List<Long> longs(Object o) {
        List<Long> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) {
                out.add(((Number) x).longValue());
            }
        }
        return out;
    }

    private static long ms(long t) {
        return (System.nanoTime() - t) / 1_000_000;
    }
}
