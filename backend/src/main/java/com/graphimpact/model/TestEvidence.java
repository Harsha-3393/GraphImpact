package com.graphimpact.model;

/**
 * Why a test is recommended. type: JACOCO_COVERAGE (confirmed by runtime coverage), STATIC_CALL_PATH (call graph),
 * CHANGED_TEST, NAMING_CONVENTION, HISTORICAL_CO_CHANGE (the last three are heuristics).
 */
public record TestEvidence(String type, boolean confirmed, double score, String targetMethodId, String description) {
}
