package com.graphimpact.api;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.git.CommitInfo;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.GraphConsistencyService;
import com.graphimpact.graph.IncrementalGraphUpdateService;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.graph.UpdateMode;
import com.graphimpact.model.ConsistencyReport;
import com.graphimpact.model.GraphUpdateReport;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import com.graphimpact.risk.RiskAssessmentService;
import com.graphimpact.testrec.CoverageImportService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@Validated
public class RepositoryController {
    private final RepositoryRegistryService registry;
    private final GitAnalysisService git;
    private final IncrementalGraphUpdateService updater;
    private final GraphConsistencyService consistency;
    private final Neo4jGraphService graph;
    private final CoverageImportService coverage;
    private final RiskAssessmentService risk;
    private final GraphImpactProperties properties;

    public RepositoryController(RepositoryRegistryService registry, GitAnalysisService git, IncrementalGraphUpdateService updater,
                                GraphConsistencyService consistency, Neo4jGraphService graph, CoverageImportService coverage,
                                RiskAssessmentService risk, GraphImpactProperties properties) {
        this.registry = registry;
        this.git = git;
        this.updater = updater;
        this.consistency = consistency;
        this.graph = graph;
        this.coverage = coverage;
        this.risk = risk;
        this.properties = properties;
    }

    @PostMapping("/repositories")
    public ResponseEntity<RepositoryInfo> register(@Valid @RequestBody ApiRequests.RegisterRepository req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(registry.register(req.path(), req.name()));
    }

    @GetMapping("/repositories")
    public List<RepositoryInfo> list() {
        return registry.list();
    }

    @GetMapping("/repositories/{id}")
    public Map<String, Object> get(@PathVariable String id) {
        RepositoryInfo repo = registry.get(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("repository", repo);
        out.put("indexState", updater.indexState(repo.namespace()));
        return out;
    }

    @DeleteMapping("/repositories/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        registry.delete(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/repositories/{id}/commits")
    public List<CommitInfo> commits(@PathVariable String id, @RequestParam(defaultValue = "HEAD") String from,
                                    @RequestParam(defaultValue = "100") int limit) {
        RepositoryInfo repo = registry.get(id);
        return git.listCommits(repo.path(), from, Math.min(Math.max(limit, 1), 2000));
    }

    @GetMapping("/repositories/{id}/branches")
    public List<String> branches(@PathVariable String id) {
        return git.listBranches(registry.get(id).path());
    }

    @PostMapping("/repositories/{id}/index")
    public GraphUpdateReport index(@PathVariable String id, @RequestBody(required = false) ApiRequests.IndexRequest req) {
        RepositoryInfo repo = registry.get(id);
        String commit = req == null || req.commit() == null || req.commit().isBlank() ? "HEAD" : req.commit();
        UpdateMode mode = req == null || req.mode() == null ? UpdateMode.AUTO : req.mode();
        return updater.update(repo, commit, mode);
    }

    @GetMapping("/repositories/{id}/graph/stats")
    public Map<String, Object> stats(@PathVariable String id) {
        RepositoryInfo repo = registry.get(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("indexState", updater.indexState(repo.namespace()));
        out.put("counts", graph.namespaceCounts(repo.namespace()));
        out.put("unresolved", graph.read(CypherQueries.UNRESOLVED_TOTALS, Map.of("ns", repo.namespace())).get(0));
        out.put("recentUpdates", updater.updateHistory(repo.namespace(), 20));
        return out;
    }

    @PostMapping("/repositories/{id}/graph/verify")
    public ConsistencyReport verify(@PathVariable String id, @RequestParam(defaultValue = "false") boolean keepShadow) {
        return consistency.verify(registry.get(id), keepShadow);
    }

    @GetMapping("/repositories/{id}/methods")
    public List<Map<String, Object>> searchMethods(@PathVariable String id, @RequestParam String q,
                                                   @RequestParam(defaultValue = "25") int limit) {
        RepositoryInfo repo = registry.get(id);
        return graph.read(CypherQueries.SEARCH_METHODS, Map.of("ns", repo.namespace(), "q", q, "limit", Math.min(limit, 200)));
    }

    @PostMapping("/repositories/{id}/coverage")
    public CoverageImportService.CoverageImportReport importCoverage(@PathVariable String id, @Valid @RequestBody ApiRequests.CoverageRequest req) {
        return coverage.importCoverage(registry.get(id), req.path(), req.aggregate(), req.replace() == null || req.replace());
    }

    @GetMapping("/risk/model")
    public Map<String, Object> riskModel() {
        GraphImpactProperties.Risk r = properties.getRisk();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("model", risk.activeModel().name());
        out.put("weights", r.getWeights());
        out.put("saturation", r.getSaturation());
        out.put("thresholds", Map.of("LOW", r.getLowThreshold(), "MEDIUM", r.getMediumThreshold(), "HIGH", r.getHighThreshold()));
        out.put("moduleCriticality", r.getModuleCriticality());
        out.put("entryPointCriticality", r.getEntryPointCriticality());
        return out;
    }
}
