package com.graphimpact.risk;

import com.graphimpact.model.RiskAssessment;

/**
 * Pluggable risk model. The default implementation is a transparent weighted heuristic; an ML model can be added
 * by implementing this interface (e.g. logistic regression over {@link RiskFeatures}) and selecting it with
 * {@code graphimpact.risk.model}.
 */
public interface RiskModel {
    String name();

    RiskAssessment assess(RiskFeatures features);
}
