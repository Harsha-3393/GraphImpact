package com.graphimpact.api;

import com.graphimpact.history.HistoricalAnalysisService;
import com.graphimpact.impact.ImpactAnalysisService;
import com.graphimpact.impact.MethodDiffService;
import com.graphimpact.model.ImpactAnalysisResponse;
import com.graphimpact.model.MethodDiffResult;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import com.graphimpact.git.GitAnalysisService;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
@Validated
public class AnalysisController {
    private final RepositoryRegistryService registry;
    private final ImpactAnalysisService impact;
    private final MethodDiffService methodDiff;
    private final HistoricalAnalysisService history;
    private final GitAnalysisService git;

    public AnalysisController(RepositoryRegistryService registry, ImpactAnalysisService impact, MethodDiffService methodDiff,
                              HistoricalAnalysisService history, GitAnalysisService git) {
        this.registry = registry;
        this.impact = impact;
        this.methodDiff = methodDiff;
        this.history = history;
        this.git = git;
    }

    @PostMapping("/repositories/{id}/impact")
    public ImpactAnalysisResponse analyze(@PathVariable String id, @Valid @RequestBody ApiRequests.ImpactRequest req) {
        return impact.analyze(registry.get(id), req.baseCommit(), req.targetCommit(), req.maxDepth());
    }

    @GetMapping("/analyses/{analysisId}")
    public ImpactAnalysisResponse get(@PathVariable String analysisId) {
        return impact.cached(analysisId);
    }

    @GetMapping("/repositories/{id}/method-diff")
    public MethodDiffResult diff(@PathVariable String id, @RequestParam String base, @RequestParam String target) {
        RepositoryInfo repo = registry.get(id);
        return methodDiff.diff(repo.path(), git.resolveCommit(repo.path(), base), git.resolveCommit(repo.path(), target));
    }

    @PostMapping("/repositories/{id}/history/mine")
    public HistoricalAnalysisService.MiningReport mine(@PathVariable String id,
                                                       @Valid @RequestBody(required = false) ApiRequests.MineHistoryRequest req) {
        return history.mine(registry.get(id), req == null ? null : req.revision(), req == null ? null : req.maxCommits());
    }

    @GetMapping("/repositories/{id}/history")
    public Map<String, Object> historySummary(@PathVariable String id, @RequestParam(defaultValue = "15") int limit) {
        return history.summary(registry.get(id), Math.min(Math.max(limit, 1), 200));
    }
}
