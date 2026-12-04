package com.graphimpact.registry;

import com.graphimpact.exception.RepositoryNotFoundException;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.graph.SnapshotWorkspace;
import com.graphimpact.graph.WriteStats;
import com.graphimpact.source.SourceAnalysisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Registered repositories are stored as :Repository nodes, so the registry survives restarts. */
@Service
public class RepositoryRegistryService {
    private static final Logger log = LoggerFactory.getLogger(RepositoryRegistryService.class);
    private static final List<String> NAMESPACE_LABELS = List.of("Method", "Class", "File", "Package", "Commit",
            "HistoricalMethod", "GraphUpdate", "IndexState");

    private final GitAnalysisService git;
    private final Neo4jGraphService graph;
    private final SnapshotWorkspace workspace;

    public RepositoryRegistryService(GitAnalysisService git, Neo4jGraphService graph, SnapshotWorkspace workspace) {
        this.git = git;
        this.graph = graph;
        this.workspace = workspace;
    }

    public RepositoryInfo register(String path, String name) {
        String canonical = git.validate(path);
        String display = (name == null || name.isBlank()) ? Path.of(canonical).getFileName().toString() : name.trim();
        String id = slug(display) + "-" + SourceAnalysisService.hash(canonical).substring(0, 8);
        graph.write(CypherQueries.UPSERT_REPOSITORY, Map.of("id", id, "name", display, "path", canonical));
        log.info("Registered repository {} at {}", id, canonical);
        return get(id);
    }

    public RepositoryInfo get(String id) {
        List<Map<String, Object>> rows = graph.read(CypherQueries.FIND_REPOSITORY, Map.of("id", id));
        if (rows.isEmpty()) {
            throw new RepositoryNotFoundException("Repository not registered: " + id);
        }
        return toInfo(rows.get(0));
    }

    public List<RepositoryInfo> list() {
        return graph.read(CypherQueries.LIST_REPOSITORIES, Map.of()).stream().map(RepositoryRegistryService::toInfo).toList();
    }

    public void delete(String id) {
        RepositoryInfo repo = get(id);
        for (String ns : List.of(repo.namespace(), repo.verifyNamespace(), repo.evalNamespace())) {
            wipeNamespace(ns, NAMESPACE_LABELS);
            workspace.delete(ns);
        }
        graph.write(CypherQueries.DELETE_REPOSITORY, Map.of("id", id));
    }

    public WriteStats wipeNamespace(String ns, List<String> labels) {
        WriteStats stats = new WriteStats();
        for (String label : labels) {
            if ("IndexState".equals(label)) {
                graph.write("MATCH (s:IndexState {uid: $ns}) DETACH DELETE s", Map.of("ns", ns));
            } else {
                graph.deleteInBatches(CypherQueries.deleteBatch(label), Map.of("ns", ns), stats);
            }
        }
        return stats;
    }

    public void wipeEverything(String ns) {
        wipeNamespace(ns, NAMESPACE_LABELS);
        workspace.delete(ns);
    }

    private static RepositoryInfo toInfo(Map<String, Object> r) {
        return new RepositoryInfo((String) r.get("id"), (String) r.get("name"), (String) r.get("path"),
                Neo4jGraphService.num(r.get("createdAt")));
    }

    static String slug(String s) {
        String out = s.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return out.isEmpty() ? "repo" : out;
    }
}
