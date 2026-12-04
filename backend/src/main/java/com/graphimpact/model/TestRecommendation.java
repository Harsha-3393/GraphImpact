package com.graphimpact.model;

import java.util.List;

/**
 * @param category CONFIRMED_COVERAGE, STATIC_CALL_GRAPH or HEURISTIC
 * @param score    noisy-OR combination of evidence scores, in [0,1]; a relevance score, not a probability of failure
 */
public record TestRecommendation(int priority, String testId, String label, String classFqn, String filePath,
                                 double score, String category, List<String> relatedChangedMethods,
                                 List<TestEvidence> evidence, String explanation) {
}
