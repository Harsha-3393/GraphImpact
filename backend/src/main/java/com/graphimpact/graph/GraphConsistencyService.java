package com.graphimpact.graph;

import com.graphimpact.exception.BadRequestException;
import com.graphimpact.model.ConsistencyReport;
import com.graphimpact.model.GraphUpdateReport;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Verifies the incremental algorithm: rebuilds the graph from scratch in a shadow namespace at the same commit and
 * compares methods, classes, files, CALLS, OVERRIDES, EXTENDS/IMPLEMENTS and unresolved-call sets element by element.
 */
@Service
public class GraphConsistencyService {
    private static final int MAX_DIFFS = 50;

    private static final Map<String, String> FINGERPRINTS = new LinkedHashMap<>();

    static {
        FINGERPRINTS.put("methods", "MATCH (m:Method {repoId: $ns}) RETURN m.id + '|' + m.bodyHash + '|' + m.isTest + '|' + m.filePath + '|' + m.startLine AS k");
        FINGERPRINTS.put("classes", "MATCH (f:File {repoId: $ns})-[:CONTAINS]->(c:Class) RETURN c.fqn + '|' + f.path + '|' + c.kind AS k");
        FINGERPRINTS.put("files", "MATCH (f:File {repoId: $ns}) RETURN f.path + '|' + f.contentHash AS k");
        // list properties are joined client-side (no APOC dependency)
        FINGERPRINTS.put("calls", "MATCH (a:Method {repoId: $ns})-[r:CALLS]->(b:Method) RETURN a.id + '->' + b.id AS k, r.kinds AS kinds, r.lines AS lines");
        FINGERPRINTS.put("overrides", "MATCH (a:Method {repoId: $ns})-[:OVERRIDES]->(b:Method) RETURN a.id + '->' + b.id AS k");
        FINGERPRINTS.put("typeRelations", "MATCH (a:Class {repoId: $ns})-[r:EXTENDS|IMPLEMENTS]->(b:Class) RETURN a.fqn + '-' + type(r) + '->' + b.fqn AS k");
        FINGERPRINTS.put("unresolved", """
                MATCH (m:Method {repoId: $ns}) UNWIND coalesce(m.unresolvedCalls, []) AS u RETURN m.id + ' :: ' + u AS k""");
    }

    private final IncrementalGraphUpdateService updater;
    private final Neo4jGraphService graph;
    private final RepositoryRegistryService registry;

    public GraphConsistencyService(IncrementalGraphUpdateService updater, Neo4jGraphService graph, RepositoryRegistryService registry) {
        this.updater = updater;
        this.graph = graph;
        this.registry = registry;
    }

    /** Compares the main graph (at its indexed commit) with a full rebuild of that commit. */
    public ConsistencyReport verify(RepositoryInfo repo, boolean keepShadow) {
        IncrementalGraphUpdateService.IndexState state = updater.indexState(repo.namespace());
        if (state == null) {
            throw new BadRequestException("Repository has not been indexed yet");
        }
        return compare(repo, repo.namespace(), state.commit(), keepShadow);
    }

    public ConsistencyReport compare(RepositoryInfo repo, String namespace, String commit, boolean keepShadow) {
        String shadow = repo.verifyNamespace();
        GraphUpdateReport full = updater.update(repo, shadow, commit, UpdateMode.FULL);
        ConsistencyReport report = compareNamespaces(namespace, shadow);
        report.commit = commit;
        report.fullRebuildMs = full.timingsMs.getOrDefault("total", 0L);
        if (!keepShadow) {
            registry.wipeEverything(shadow);
        }
        return report;
    }

    /** Element-wise comparison of two namespaces that are expected to describe the same commit. */
    public ConsistencyReport compareNamespaces(String namespace, String shadow) {
        ConsistencyReport report = new ConsistencyReport();
        boolean consistent = true;
        for (Map.Entry<String, String> fp : FINGERPRINTS.entrySet()) {
            Set<String> a = keys(fp.getValue(), namespace);
            Set<String> b = keys(fp.getValue(), shadow);
            Set<String> onlyA = new HashSet<>(a);
            onlyA.removeAll(b);
            Set<String> onlyB = new HashSet<>(b);
            onlyB.removeAll(a);
            report.counts.put(fp.getKey(), new long[]{a.size(), b.size(), onlyA.size(), onlyB.size()});
            onlyA.stream().sorted().limit(MAX_DIFFS).forEach(k -> report.onlyInIncremental.add(fp.getKey() + ": " + k));
            onlyB.stream().sorted().limit(MAX_DIFFS).forEach(k -> report.onlyInFull.add(fp.getKey() + ": " + k));
            consistent &= onlyA.isEmpty() && onlyB.isEmpty();
        }
        report.consistent = consistent;
        return report;
    }

    private Set<String> keys(String cypher, String ns) {
        Set<String> out = new HashSet<>();
        for (Map<String, Object> row : graph.read(cypher, Map.of("ns", ns))) {
            String k = String.valueOf(row.get("k"));
            if (row.containsKey("kinds")) {
                k += "|" + join(row.get("kinds")) + "|" + join(row.get("lines"));
            }
            out.add(k);
        }
        return out;
    }

    private static String join(Object list) {
        return list instanceof List<?> l ? String.join(",", l.stream().map(String::valueOf).toList()) : "";
    }
}
