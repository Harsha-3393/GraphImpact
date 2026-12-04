package com.graphimpact.model;

/**
 * One factor of the risk score.
 *
 * @param rawValue        the measured value (e.g. 12 impacted methods)
 * @param normalizedValue rawValue mapped to [0,1]
 * @param weight          configured weight
 * @param effectiveWeight weight after renormalising over available factors
 * @param contribution    effectiveWeight * normalizedValue * 100 (points of the 0..100 score)
 * @param available       false when the data needed for the factor does not exist (e.g. history not mined)
 */
public record RiskFactor(String name, double rawValue, double normalizedValue, double weight, double effectiveWeight,
                         double contribution, boolean available, String explanation) {
}
