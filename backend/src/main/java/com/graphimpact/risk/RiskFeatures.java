package com.graphimpact.risk;

/**
 * Model-independent feature vector describing a change. Nullable values mean "data not available"
 * (e.g. history not mined), which models must handle explicitly instead of treating as zero.
 * The same vector can be exported to train a future ML model.
 */
public record RiskFeatures(
        int changedMethods,
        int impactedMethods,
        int maxReachedDepth,
        int maxFanIn,
        Double avgChangeFrequency,
        Double maxBugFixCount,
        int maxComplexity,
        double criticality,
        String criticalityReason,
        Double testGap,
        int untestedChangedMethods,
        Double missedCoChangeRatio,
        int missedCoChangePartners) {
}
