package com.graphimpact.model;

import java.util.List;

/**
 * Overall change risk. {@code model} names the scoring model; the current one is a transparent weighted heuristic,
 * not a machine-learning prediction.
 */
public record RiskAssessment(String model, double score, String category, List<RiskFactor> factors,
                             List<String> topDrivers, String explanation) {
}
