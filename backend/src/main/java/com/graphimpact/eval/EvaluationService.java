package com.graphimpact.eval;

import com.graphimpact.common.MethodIds;
import com.graphimpact.common.TypeNames;
import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.exception.BadRequestException;
import com.graphimpact.git.CommitInfo;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.GraphConsistencyService;
import com.graphimpact.graph.IncrementalGraphUpdateService;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.graph.UpdateMode;
import com.graphimpact.history.HistoricalAnalysisService;
import com.graphimpact.impact.ImpactAnalysisService;
import com.graphimpact.model.ConsistencyReport;
import com.graphimpact.model.GraphUpdateReport;
import com.graphimpact.model.MethodChange;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reproducible experiments over a repository's real history. Every number comes from running the system; nothing is
 * simulated. Each experiment uses shadow namespaces ({@code <id>__eval}, {@code <id>__verify}) so the main graph is
 * not disturbed, and writes a CSV file to {@code <workspace>/evaluation/}.
 */
@Service
public class EvaluationService {
    private static final Logger log = LoggerFactory.getLogger(EvaluationService.class);

    private final GitAnalysisService git;
    private final IncrementalGraphUpdateService updater;
    private final GraphConsistencyService consistency;
    private final RepositoryRegistryService registry;
    private final HistoricalAnalysisService history;
    private final ImpactAnalysisService impact;
    private final Neo4jGraphService graph;
    private final GraphImpactProperties properties;

    public EvaluationService(GitAnalysisService git, IncrementalGraphUpdateService updater, GraphConsistencyService consistency,
                             RepositoryRegistryService registry, HistoricalAnalysisService history, ImpactAnalysisService impact,
                             Neo4jGraphService graph, GraphImpactProperties properties) {
        this.git = git;
        this.updater = updater;
        this.consistency = consistency;
        this.registry = registry;
        this.history = history;
        this.impact = impact;
        this.graph = graph;
        this.properties = properties;
    }

    // ------------------------------------------------------------------------ E1: incremental vs full rebuild

    /**
     * Replays first-parent history from {@code fromRev} (exclusive) to {@code toRev}. At every commit it applies an
     * incremental update to one shadow graph and a full rebuild to another, measures both, and checks that the two
     * graphs are identical.
     */
    public Map<String, Object> incrementalVsFull(RepositoryInfo repo, String fromRev, String toRev, int maxSteps, boolean checkConsistency) {
        String evalNs = repo.evalNamespace();
        String fullNs = repo.verifyNamespace();
        String from = git.resolveCommit(repo.path(), fromRev);
        List<CommitInfo> commits = new ArrayList<>(git.firstParentHistory(repo.path(), toRev, from, maxSteps));
        Collections.reverse(commits);
        if (commits.isEmpty()) {
            throw new BadRequestException("No commits between " + fromRev + " and " + toRev + " on the first-parent chain");
        }
        registry.wipeEverything(evalNs);
        registry.wipeEverything(fullNs);
        // warm-up: index the starting point in both namespaces (also warms the JVM / Neo4j caches)
        updater.update(repo, evalNs, from, UpdateMode.FULL);
        updater.update(repo, fullNs, from, UpdateMode.FULL);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (CommitInfo c : commits) {
            GraphUpdateReport inc = updater.update(repo, evalNs, c.sha(), UpdateMode.INCREMENTAL);
            GraphUpdateReport full = updater.update(repo, fullNs, c.sha(), UpdateMode.FULL);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("commit", c.shortSha());
            row.put("message", firstLine(c.message()));
            row.put("javaFiles", full.totalJavaFiles);
            row.put("filesChanged", inc.filesAdded + inc.filesModified + inc.filesDeleted + inc.filesRenamed);
            row.put("dependentFiles", inc.dependentFilesReanalysed);
            row.put("incrementalMode", inc.effectiveMode);
            row.put("incrementalMs", inc.timingsMs.getOrDefault("total", 0L));
            row.put("fullRebuildMs", full.timingsMs.getOrDefault("total", 0L));
            long incMs = Math.max(1, inc.timingsMs.getOrDefault("total", 1L));
            row.put("speedup", round((double) full.timingsMs.getOrDefault("total", 0L) / incMs));
            row.put("incNodesChanged", inc.nodesCreated + inc.nodesDeleted);
            row.put("incRelationshipsChanged", inc.relationshipsCreated + inc.relationshipsDeleted);
            row.put("fullNodesWritten", full.nodesCreated);
            row.put("fullRelationshipsWritten", full.relationshipsCreated);
            row.put("methodsAdded", inc.methodsAdded);
            row.put("methodsModified", inc.methodsModified);
            row.put("methodsRemoved", inc.methodsRemoved);
            if (checkConsistency) {
                ConsistencyReport cr = consistency.compareNamespaces(evalNs, fullNs);
                row.put("consistent", cr.consistent);
                row.put("differences", cr.onlyInIncremental.size() + cr.onlyInFull.size());
                if (!cr.consistent) {
                    row.put("sampleDifferences", cr.onlyInIncremental.stream().limit(5).toList() + " / " + cr.onlyInFull.stream().limit(5).toList());
                }
            }
            rows.add(row);
        }
        registry.wipeEverything(evalNs);
        registry.wipeEverything(fullNs);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("steps", rows.size());
        summary.put("meanIncrementalMs", round(mean(rows, "incrementalMs")));
        summary.put("meanFullRebuildMs", round(mean(rows, "fullRebuildMs")));
        summary.put("medianSpeedup", round(median(rows, "speedup")));
        summary.put("meanIncNodesChanged", round(mean(rows, "incNodesChanged")));
        summary.put("meanFullNodesWritten", round(mean(rows, "fullNodesWritten")));
        if (checkConsistency) {
            summary.put("consistentSteps", rows.stream().filter(r -> Boolean.TRUE.equals(r.get("consistent"))).count());
        }
        return result("incremental-vs-full", repo, summary, rows);
    }

    // ------------------------------------------------------------------------ E2: impact prediction accuracy

    /**
     * Change-impact prediction against co-change ground truth (the standard evaluation design in CIA research):
     * for every commit with 2..N changed methods, the graph is placed at the commit's parent (incrementally), each
     * changed method in turn is the seed, and the predicted impact set is compared with the other methods changed
     * in the same commit. Historical predictions use only commits <b>before</b> the evaluated commit (no leakage).
     */
    public Map<String, Object> impactPrediction(RepositoryInfo repo, String toRev, int maxCommits, int maxDepth) {
        String evalNs = repo.evalNamespace();
        List<CommitInfo> commits = new ArrayList<>(git.firstParentHistory(repo.path(), toRev, null, maxCommits + 1));
        Collections.reverse(commits);
        if (commits.size() < 2) {
            throw new BadRequestException("Need at least two commits");
        }
        registry.wipeEverything(evalNs);
        int maxMethods = properties.getHistory().getMaxMethodsPerCommitForCoChange();
        int minSupport = Math.max(1, properties.getHistory().getMinCoChangeSupport());
        double minConf = properties.getImpact().getHistoryCandidateMinConfidence();

        Map<String, Integer> changeCounts = new HashMap<>();
        Map<String, Map<String, Integer>> pairCounts = new HashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, double[]> agg = new LinkedHashMap<>(); // approach -> [sumP, nP, sumR, nR, sumF]
        for (String a : List.of("STRUCTURAL", "HISTORICAL", "COMBINED")) {
            agg.put(a, new double[5]);
        }
        int samples = 0;
        for (int i = 0; i < commits.size(); i++) {
            CommitInfo c = commits.get(i);
            HistoricalAnalysisService.CommitChangeSet set = history.changeSet(repo, c);
            List<String> changedIds = set.methods().stream().map(MethodChange::id).distinct().toList();
            if (i > 0 && set.skipReason() == null) {
                updater.update(repo, evalNs, commits.get(i - 1).sha(), UpdateMode.INCREMENTAL);
                Set<String> production = productionMethods(evalNs, set.methods().stream()
                        .filter(m -> !m.testMethod() && !"ADDED".equals(m.changeType())).map(m -> MethodIds.uid(evalNs, m.id())).toList());
                if (production.size() >= 2 && production.size() <= maxMethods) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("commit", c.shortSha());
                    row.put("message", firstLine(c.message()));
                    row.put("changedMethodsInParentGraph", production.size());
                    Map<String, double[]> commitAgg = new LinkedHashMap<>();
                    for (String seed : production) {
                        Set<String> truth = new HashSet<>(production);
                        truth.remove(seed);
                        Set<String> structural = structuralPrediction(seed, maxDepth);
                        Set<String> historical = historicalPrediction(MethodIds.localId(seed), changeCounts, pairCounts, minSupport, minConf)
                                .stream().map(id -> MethodIds.uid(evalNs, id)).collect(java.util.stream.Collectors.toSet());
                        historical.retainAll(productionMethods(evalNs, historical));
                        Set<String> combined = new HashSet<>(structural);
                        combined.addAll(historical);
                        score(agg.get("STRUCTURAL"), commitAgg.computeIfAbsent("STRUCTURAL", k -> new double[5]), structural, truth);
                        score(agg.get("HISTORICAL"), commitAgg.computeIfAbsent("HISTORICAL", k -> new double[5]), historical, truth);
                        score(agg.get("COMBINED"), commitAgg.computeIfAbsent("COMBINED", k -> new double[5]), combined, truth);
                        samples++;
                    }
                    commitAgg.forEach((k, v) -> {
                        row.put(k + "_precision", v[1] == 0 ? null : round(v[0] / v[1]));
                        row.put(k + "_recall", v[3] == 0 ? null : round(v[2] / v[3]));
                    });
                    rows.add(row);
                }
            }
            // learn history from this commit AFTER evaluating it
            if (changedIds.size() >= 1 && changedIds.size() <= maxMethods) {
                for (String a : changedIds) {
                    changeCounts.merge(a, 1, Integer::sum);
                    for (String b : changedIds) {
                        if (!a.equals(b)) {
                            pairCounts.computeIfAbsent(a, k -> new HashMap<>()).merge(b, 1, Integer::sum);
                        }
                    }
                }
            }
        }
        registry.wipeEverything(evalNs);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("evaluatedCommits", rows.size());
        summary.put("samples", samples);
        summary.put("maxDepth", maxDepth);
        agg.forEach((k, v) -> {
            double p = v[1] == 0 ? 0 : v[0] / v[1];
            double r = v[3] == 0 ? 0 : v[2] / v[3];
            summary.put(k, Map.of("precision", round(p), "recall", round(r), "f1", round(p + r == 0 ? 0 : 2 * p * r / (p + r)),
                    "samplesWithPrediction", (long) v[1]));
        });
        summary.put("groundTruth", "Other production methods modified/deleted in the same commit (co-change proxy); methods added by the commit are excluded because they cannot exist in the parent graph");
        return result("impact-prediction", repo, summary, rows);
    }

    private Set<String> structuralPrediction(String seed, int maxDepth) {
        ImpactAnalysisService.TraversalResult t = impact.traverse(List.of(seed), maxDepth, properties.getImpact().getMaxImpactedMethods());
        Set<String> visited = new HashSet<>(t.visits().keySet());
        visited.remove(seed);
        return productionMethods(null, visited);
    }

    private static Set<String> historicalPrediction(String seed, Map<String, Integer> changeCounts, Map<String, Map<String, Integer>> pairs,
                                                    int minSupport, double minConf) {
        Set<String> out = new HashSet<>();
        int n = changeCounts.getOrDefault(seed, 0);
        if (n == 0) {
            return out;
        }
        pairs.getOrDefault(seed, Map.of()).forEach((b, s) -> {
            if (s >= minSupport && (double) s / n >= minConf) {
                out.add(b);
            }
        });
        return out;
    }

    private Set<String> productionMethods(String ns, Collection<String> uids) {
        Set<String> out = new LinkedHashSet<>();
        if (uids.isEmpty()) {
            return out;
        }
        graph.read("MATCH (m:Method) WHERE m.uid IN $uids AND NOT coalesce(m.inTestCode, false) RETURN m.uid AS uid",
                Map.of("uids", new ArrayList<>(uids))).forEach(r -> out.add((String) r.get("uid")));
        return out;
    }

    /** agg arrays: [sumPrecision, nPrecision, sumRecall, nRecall, unused]. Empty predictions add recall 0 only. */
    private static void score(double[] global, double[] local, Set<String> predicted, Set<String> truth) {
        Set<String> hit = new HashSet<>(predicted);
        hit.retainAll(truth);
        for (double[] a : new double[][]{global, local}) {
            if (!predicted.isEmpty()) {
                a[0] += (double) hit.size() / predicted.size();
                a[1]++;
            }
            if (!truth.isEmpty()) {
                a[2] += (double) hit.size() / truth.size();
                a[3]++;
            }
        }
    }

    // ------------------------------------------------------------------------ E3: test recommendation relevance

    /**
     * Uses imported per-test JaCoCo coverage as ground truth: for production methods with coverage, compares the
     * tests predicted by static call-graph reachability and by naming convention with the tests that actually
     * execute the method.
     */
    public Map<String, Object> testRecommendation(RepositoryInfo repo, int maxMethods, int maxDepth) {
        String ns = repo.namespace();
        List<Map<String, Object>> covered = graph.read("""
                MATCH (t:Test {repoId: $ns})-[:TESTS]->(m:Method)
                RETURN m.uid AS method, m.classFqn AS cls, collect(DISTINCT t.uid) AS tests LIMIT $limit""",
                Map.of("ns", ns, "limit", maxMethods));
        if (covered.isEmpty()) {
            throw new BadRequestException("No coverage relationships found: import per-test JaCoCo reports first (POST /coverage)");
        }
        Map<String, double[]> agg = new LinkedHashMap<>();
        for (String a : List.of("STATIC_CALL_GRAPH", "NAMING_CONVENTION", "STATIC_OR_NAMING")) {
            agg.put(a, new double[5]);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : covered) {
            String method = (String) r.get("method");
            Set<String> truth = new HashSet<>(Neo4jGraphService.strings(r.get("tests")));
            ImpactAnalysisService.TraversalResult t = impact.traverse(List.of(method), maxDepth, properties.getImpact().getMaxImpactedMethods());
            Set<String> staticTests = new HashSet<>();
            if (t.visits().size() > 1) {
                graph.read("MATCH (x:Test) WHERE x.uid IN $uids RETURN x.uid AS uid", Map.of("uids", new ArrayList<>(t.visits().keySet())))
                        .forEach(x -> staticTests.add((String) x.get("uid")));
            }
            String simple = TypeNames.simpleClassName((String) r.get("cls"));
            Set<String> naming = new HashSet<>();
            graph.read(CypherQueries.TEST_METHODS_OF_CLASSES, Map.of("ns", ns,
                    "classNames", List.of(simple + "Test", simple + "Tests", "Test" + simple, simple + "IT"))).forEach(x -> naming.add((String) x.get("uid")));
            Set<String> both = new HashSet<>(staticTests);
            both.addAll(naming);
            double[] dummy = new double[5];
            score(agg.get("STATIC_CALL_GRAPH"), dummy, staticTests, truth);
            score(agg.get("NAMING_CONVENTION"), new double[5], naming, truth);
            score(agg.get("STATIC_OR_NAMING"), new double[5], both, truth);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("method", MethodIds.shortLabel(MethodIds.localId(method)));
            row.put("coveringTests", truth.size());
            row.put("staticPredicted", staticTests.size());
            row.put("namingPredicted", naming.size());
            Set<String> hit = new HashSet<>(staticTests);
            hit.retainAll(truth);
            row.put("staticHits", hit.size());
            rows.add(row);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("methodsEvaluated", rows.size());
        agg.forEach((k, v) -> {
            double p = v[1] == 0 ? 0 : v[0] / v[1];
            double rc = v[3] == 0 ? 0 : v[2] / v[3];
            summary.put(k, Map.of("precision", round(p), "recall", round(rc), "f1", round(p + rc == 0 ? 0 : 2 * p * rc / (p + rc))));
        });
        summary.put("groundTruth", "Tests whose per-test JaCoCo report covers the method (runtime execution, not semantic relevance)");
        return result("test-recommendation", repo, summary, rows);
    }

    // ------------------------------------------------------------------------ helpers

    private Map<String, Object> result(String experiment, RepositoryInfo repo, Map<String, Object> summary, List<Map<String, Object>> rows) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("experiment", experiment);
        out.put("repository", repo.id());
        out.put("summary", summary);
        out.put("rows", rows);
        out.put("csvFile", writeCsv(experiment, repo, rows));
        log.info("Evaluation {} on {}: {}", experiment, repo.id(), summary);
        return out;
    }

    private String writeCsv(String experiment, RepositoryInfo repo, List<Map<String, Object>> rows) {
        if (rows.isEmpty()) {
            return null;
        }
        Set<String> headers = new LinkedHashSet<>();
        rows.forEach(r -> headers.addAll(r.keySet()));
        StringBuilder sb = new StringBuilder(String.join(",", headers)).append('\n');
        for (Map<String, Object> r : rows) {
            List<String> cells = new ArrayList<>();
            for (String h : headers) {
                Object v = r.get(h);
                String s = v == null ? "" : String.valueOf(v);
                cells.add(s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s);
            }
            sb.append(String.join(",", cells)).append('\n');
        }
        try {
            Path dir = Path.of(properties.getWorkspaceDir(), "evaluation");
            Files.createDirectories(dir);
            Path file = dir.resolve(repo.id() + "-" + experiment + "-" + System.currentTimeMillis() + ".csv");
            Files.writeString(file, sb.toString());
            return file.toAbsolutePath().toString();
        } catch (IOException e) {
            log.warn("Cannot write CSV: {}", e.getMessage());
            return null;
        }
    }

    private static double mean(List<Map<String, Object>> rows, String key) {
        return rows.stream().mapToDouble(r -> ((Number) r.get(key)).doubleValue()).average().orElse(0);
    }

    private static double median(List<Map<String, Object>> rows, String key) {
        List<Double> v = new ArrayList<>(rows.stream().map(r -> ((Number) r.get(key)).doubleValue()).toList());
        if (v.isEmpty()) {
            return 0;
        }
        Collections.sort(v);
        int n = v.size();
        return n % 2 == 1 ? v.get(n / 2) : (v.get(n / 2 - 1) + v.get(n / 2)) / 2;
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return (i < 0 ? s : s.substring(0, i)).trim();
    }

    @SuppressWarnings("unused")
    private static String fmt(double d) {
        return String.format(Locale.ROOT, "%.3f", d);
    }
}
