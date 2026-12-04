package com.graphimpact.api;

import com.graphimpact.eval.EvaluationService;
import com.graphimpact.registry.RepositoryRegistryService;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/repositories/{id}/evaluation")
@Validated
public class EvaluationController {
    private final RepositoryRegistryService registry;
    private final EvaluationService evaluation;

    public EvaluationController(RepositoryRegistryService registry, EvaluationService evaluation) {
        this.registry = registry;
        this.evaluation = evaluation;
    }

    @PostMapping("/incremental")
    public Map<String, Object> incremental(@PathVariable String id, @Valid @RequestBody ApiRequests.IncrementalEvalRequest req) {
        return evaluation.incrementalVsFull(registry.get(id), req.fromCommit(), req.toCommit() == null ? "HEAD" : req.toCommit(),
                req.maxSteps() == null ? 50 : req.maxSteps(), req.checkConsistency() == null || req.checkConsistency());
    }

    @PostMapping("/impact")
    public Map<String, Object> impact(@PathVariable String id, @Valid @RequestBody(required = false) ApiRequests.ImpactEvalRequest req) {
        ApiRequests.ImpactEvalRequest r = req == null ? new ApiRequests.ImpactEvalRequest(null, null, null) : req;
        return evaluation.impactPrediction(registry.get(id), r.toCommit() == null ? "HEAD" : r.toCommit(),
                r.maxCommits() == null ? 200 : r.maxCommits(), r.maxDepth() == null ? 3 : r.maxDepth());
    }

    @PostMapping("/tests")
    public Map<String, Object> tests(@PathVariable String id, @Valid @RequestBody(required = false) ApiRequests.TestEvalRequest req) {
        ApiRequests.TestEvalRequest r = req == null ? new ApiRequests.TestEvalRequest(null, null) : req;
        return evaluation.testRecommendation(registry.get(id), r.maxMethods() == null ? 500 : r.maxMethods(),
                r.maxDepth() == null ? 5 : r.maxDepth());
    }
}
