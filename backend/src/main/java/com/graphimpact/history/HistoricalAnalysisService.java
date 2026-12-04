package com.graphimpact.history;

import com.graphimpact.common.MethodIds;
import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.git.CommitInfo;
import com.graphimpact.git.FileChange;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.graph.WriteStats;
import com.graphimpact.impact.MethodDiffService;
import com.graphimpact.model.MethodChange;
import com.graphimpact.model.MethodDiffResult;
import com.graphimpact.registry.RepositoryInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Mines Git history at method granularity. For every commit (first-parent, merges skipped by default) the methods
 * it added/modified/deleted are computed with {@link MethodDiffService} and stored as
 * {@code (:Commit)-[:MODIFIES]->(:HistoricalMethod)}. From these, the service derives change frequency, bug-fix
 * involvement and co-change ({@code CHANGED_WITH}) associations with support and directional confidence.
 * <p>
 * Historical associations live on {@code :HistoricalMethod} nodes, deliberately separate from {@code :Method}
 * nodes and {@code CALLS} edges: co-change is evidence of logical coupling, not of a dependency.
 * Mining is incremental: commits already mined are skipped.
 */
@Service
public class HistoricalAnalysisService {
    private static final Logger log = LoggerFactory.getLogger(HistoricalAnalysisService.class);

    private final GitAnalysisService git;
    private final MethodDiffService methodDiff;
    private final Neo4jGraphService graph;
    private final CommitClassifier classifier;
    private final GraphImpactProperties properties;

    public HistoricalAnalysisService(GitAnalysisService git, MethodDiffService methodDiff, Neo4jGraphService graph,
                                     CommitClassifier classifier, GraphImpactProperties properties) {
        this.git = git;
        this.methodDiff = methodDiff;
        this.graph = graph;
        this.classifier = classifier;
        this.properties = properties;
    }

    public record MiningReport(int commitsVisited, int commitsMined, int alreadyMined, int mergeCommitsSkipped,
                               int largeCommitsSkipped, int bugFixCommits, int methodChangesRecorded,
                               int coChangePairs, long durationMs) {
    }

    /** Per-commit method change set, also used by the evaluation service. */
    public record CommitChangeSet(CommitInfo commit, boolean bugFix, String skipReason, List<MethodChange> methods) {
    }

    public boolean historyAvailable(String ns) {
        List<Map<String, Object>> r = graph.read(CypherQueries.COMMIT_SUMMARY, Map.of("ns", ns));
        return !r.isEmpty() && Neo4jGraphService.num(r.get(0).get("commits")) > 0;
    }

    public MiningReport mine(RepositoryInfo repo, String revision, Integer maxCommits) {
        long t0 = System.nanoTime();
        String ns = repo.namespace();
        int max = maxCommits == null ? properties.getHistory().getDefaultMaxCommits() : maxCommits;
        List<CommitInfo> commits = git.firstParentHistory(repo.path(), revision == null ? "HEAD" : revision, null, max);
        Set<String> mined = new HashSet<>();
        graph.read(CypherQueries.MINED_COMMITS, Map.of("ns", ns)).forEach(r -> mined.add((String) r.get("sha")));

        int newlyMined = 0, already = 0, merges = 0, large = 0, bugFixes = 0, methodChanges = 0;
        for (CommitInfo c : commits) {
            if (mined.contains(c.sha())) {
                already++;
                continue;
            }
            CommitChangeSet set = changeSet(repo, c);
            if ("MERGE".equals(set.skipReason())) {
                merges++;
            } else if (set.skipReason() != null) {
                large++;
            }
            bugFixes += set.bugFix() ? 1 : 0;
            methodChanges += set.methods().size();
            writeCommit(ns, set);
            newlyMined++;
        }
        graph.write(CypherQueries.RECOMPUTE_HISTORY_AGGREGATES, Map.of("ns", ns));
        int pairs = recomputeCoChange(ns);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        log.info("Mined {} new commits of {} ({} already mined), {} co-change pairs in {} ms", newlyMined, repo.id(), already, pairs, ms);
        return new MiningReport(commits.size(), newlyMined, already, merges, large, bugFixes, methodChanges, pairs, ms);
    }

    /** Computes the method-level change set of one commit relative to its first parent. */
    public CommitChangeSet changeSet(RepositoryInfo repo, CommitInfo c) {
        boolean bugFix = classifier.isBugFix(c.message());
        if (c.parents().size() > 1 && properties.getHistory().isSkipMergeCommits()) {
            return new CommitChangeSet(c, bugFix, "MERGE", List.of());
        }
        List<FileChange> changes = git.commitChanges(repo.path(), c.sha());
        if (changes.size() > properties.getHistory().getMaxFilesPerCommit()) {
            return new CommitChangeSet(c, bugFix, "LARGE_COMMIT", List.of());
        }
        String parent = c.parents().isEmpty() ? null : c.parents().get(0);
        MethodDiffResult diff = methodDiff.diff(repo.path(), parent, c.sha(), changes);
        List<MethodChange> methods = diff.methods().stream().filter(m -> !"FIELD_DEPENDENCY".equals(m.changeType())).toList();
        return new CommitChangeSet(c, bugFix, null, methods);
    }

    private void writeCommit(String ns, CommitChangeSet set) {
        CommitInfo c = set.commit();
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("sha", c.sha());
        props.put("shortSha", c.shortSha());
        props.put("message", c.message().length() > 500 ? c.message().substring(0, 500) : c.message());
        props.put("author", c.author());
        props.put("time", c.timeEpochSeconds());
        props.put("isBugFix", set.bugFix());
        props.put("skipReason", set.skipReason() == null ? "" : set.skipReason());
        props.put("methodsChanged", set.methods().size());
        List<Map<String, Object>> methods = new ArrayList<>();
        for (MethodChange m : set.methods()) {
            methods.add(Map.of("uid", MethodIds.uid(ns, m.id()), "id", m.id(), "classFqn", m.classFqn(),
                    "name", MethodIds.nameOf(m.id()), "isTest", m.testMethod(), "changeType", m.changeType()));
        }
        graph.write(CypherQueries.WRITE_COMMIT, Map.of("ns", ns, "uid", MethodIds.uid(ns, c.sha()), "props", props, "methods", methods));
    }

    /** Recomputes CHANGED_WITH edges from all mined commits. */
    int recomputeCoChange(String ns) {
        int maxMethods = properties.getHistory().getMaxMethodsPerCommitForCoChange();
        int minSupport = properties.getHistory().getMinCoChangeSupport();
        Map<String, Integer> changes = new HashMap<>();
        Map<String, Integer> pairSupport = new HashMap<>();
        for (Map<String, Object> row : graph.read(CypherQueries.COMMIT_METHOD_SETS, Map.of("ns", ns))) {
            List<String> ids = new ArrayList<>(new TreeSet<>(Neo4jGraphService.strings(row.get("ids"))));
            if (ids.size() < 1 || ids.size() > maxMethods) {
                continue;
            }
            ids.forEach(id -> changes.merge(id, 1, Integer::sum));
            for (int i = 0; i < ids.size(); i++) {
                for (int j = i + 1; j < ids.size(); j++) {
                    pairSupport.merge(ids.get(i) + "\u0000" + ids.get(j), 1, Integer::sum);
                }
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        pairSupport.forEach((k, s) -> {
            if (s >= minSupport) {
                String[] p = k.split("\u0000");
                rows.add(Map.of("a", MethodIds.uid(ns, p[0]), "b", MethodIds.uid(ns, p[1]), "support", s,
                        "confAB", round((double) s / changes.get(p[0])), "confBA", round((double) s / changes.get(p[1]))));
            }
        });
        graph.write(CypherQueries.DELETE_CO_CHANGE, Map.of("ns", ns));
        graph.writeBatched(CypherQueries.MERGE_CO_CHANGE, rows, Map.of(), new WriteStats());
        return rows.size();
    }

    // ---------------------------------------------------------------------------------------- summary

    public Map<String, Object> summary(RepositoryInfo repo, int limit) {
        String ns = repo.namespace();
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> s = graph.read(CypherQueries.COMMIT_SUMMARY, Map.of("ns", ns));
        out.put("overview", s.isEmpty() ? Map.of() : s.get(0));
        out.put("historyAvailable", historyAvailable(ns));
        out.put("frequentlyChangedMethods", label(graph.read(CypherQueries.TOP_CHANGED_METHODS, Map.of("ns", ns, "limit", limit))));
        out.put("bugFixMethods", label(graph.read(CypherQueries.TOP_BUGFIX_METHODS, Map.of("ns", ns, "limit", limit))));
        List<Map<String, Object>> hot = graph.read(CypherQueries.HOTSPOT_CLASSES, Map.of("ns", ns, "limit", limit));
        out.put("hotspotClasses", hot);
        Map<String, long[]> pkgs = new LinkedHashMap<>();
        for (Map<String, Object> h : hot) {
            String pkg = com.graphimpact.common.TypeNames.packageOf((String) h.get("cls"));
            long[] v = pkgs.computeIfAbsent(pkg, k -> new long[2]);
            v[0] += Neo4jGraphService.num(h.get("changes"));
            v[1] += Neo4jGraphService.num(h.get("bugFixes"));
        }
        List<Map<String, Object>> pkgRows = new ArrayList<>();
        pkgs.forEach((k, v) -> pkgRows.add(Map.of("package", k, "changes", v[0], "bugFixes", v[1])));
        pkgRows.sort((a, b) -> Long.compare((Long) b.get("changes"), (Long) a.get("changes")));
        out.put("hotspotPackages", pkgRows);
        out.put("coChangePatterns", propagationPatterns(ns, limit));
        out.put("recentCommits", graph.read(CypherQueries.RECENT_COMMITS, Map.of("ns", ns, "limit", limit)));
        return out;
    }

    /**
     * Recurring change propagation patterns: frequently co-changed method pairs, each classified by whether a
     * dependency path connects them in the current graph (structural propagation) or not (logical coupling only).
     */
    public List<Map<String, Object>> propagationPatterns(String ns, int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : graph.read(CypherQueries.TOP_CO_CHANGE, Map.of("ns", ns, "limit", limit))) {
            Map<String, Object> p = new LinkedHashMap<>(r);
            p.put("aLabel", MethodIds.shortLabel((String) r.get("a")));
            p.put("bLabel", MethodIds.shortLabel((String) r.get("b")));
            List<Map<String, Object>> d = graph.read(CypherQueries.CALL_DISTANCE, Map.of("a", r.get("aUid"), "b", r.get("bUid")));
            if (d.isEmpty()) {
                p.put("relation", "NOT_IN_CURRENT_GRAPH");
                p.put("callDistance", -1);
                p.put("explanation", "At least one of the methods no longer exists in the indexed version");
            } else {
                long dist = Neo4jGraphService.num(d.get(0).get("distance"));
                p.put("callDistance", dist);
                p.put("dependencyPath", d.get(0).get("path"));
                if (dist > 0) {
                    p.put("relation", "STRUCTURAL_PROPAGATION");
                    p.put("explanation", "Co-changed and connected by a dependency path of length " + dist
                            + ": a recurring propagation of changes along dependencies");
                } else {
                    p.put("relation", "LOGICAL_COUPLING_ONLY");
                    p.put("explanation", "Co-changed but not connected within 4 dependency hops: evolutionary coupling "
                            + "that static analysis does not see (not treated as a dependency)");
                }
            }
            out.add(p);
        }
        return out;
    }

    private static List<Map<String, Object>> label(List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("label", MethodIds.shortLabel((String) r.get("id")));
            out.add(m);
        }
        return out;
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
