package com.graphimpact.model;

import com.graphimpact.git.CommitInfo;

import java.util.List;
import java.util.Map;

public record ImpactAnalysisResponse(
        String analysisId,
        String repositoryId,
        CommitInfo base,
        CommitInfo target,
        int maxDepth,
        Map<String, Object> changeSummary,
        List<FileChangeSummary> changedFiles,
        List<MethodChange> changedMethods,
        List<ImpactedMethod> impactedMethods,
        Map<Integer, List<String>> impactedByLevel,
        List<BrokenReference> brokenReferences,
        List<HistoricalCandidate> historicalCandidates,
        RiskAssessment risk,
        List<TestRecommendation> testRecommendations,
        GraphUpdateReport graphUpdate,
        VisualGraph graph,
        Map<String, Long> timingsMs,
        boolean truncated,
        List<String> notes) {
}
