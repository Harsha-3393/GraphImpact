package com.graphimpact.unit;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.model.RiskAssessment;
import com.graphimpact.model.RiskFactor;
import com.graphimpact.risk.RiskAssessmentService;
import com.graphimpact.risk.RiskFeatures;
import com.graphimpact.risk.WeightedHeuristicRiskModel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiskModelTest {
    private final GraphImpactProperties props = new GraphImpactProperties();
    private final WeightedHeuristicRiskModel model = new WeightedHeuristicRiskModel(props);

    private static RiskFeatures small() {
        return new RiskFeatures(1, 0, 0, 0, 0.0, 0.0, 1, 0.0, "none", 0.0, 0, 0.0, 0);
    }

    private static RiskFeatures large() {
        return new RiskFeatures(5, 80, 6, 25, 12.0, 4.0, 20, 1.0, "payment", 1.0, 5, 1.0, 3);
    }

    @Test
    void scoreIsMonotonicAndCategorised() {
        RiskAssessment low = model.assess(small());
        RiskAssessment high = model.assess(large());
        assertEquals("LOW", low.category());
        assertEquals("CRITICAL", high.category());
        assertEquals(100.0, high.score(), 0.01);
        assertTrue(low.score() < high.score());
        assertEquals(WeightedHeuristicRiskModel.NAME, high.model());
        assertTrue(high.explanation().contains("not a learned prediction"));
    }

    @Test
    void contributionsSumToScore() {
        RiskFeatures f = new RiskFeatures(2, 7, 3, 4, 2.0, 1.0, 6, 0.6, "entry point", 0.5, 1, 0.0, 0);
        RiskAssessment r = model.assess(f);
        double sum = r.factors().stream().mapToDouble(RiskFactor::contribution).sum();
        assertEquals(r.score(), sum, 0.05);
        assertEquals(9, r.factors().size());
    }

    @Test
    void unavailableFactorsAreExcludedAndWeightsRenormalised() {
        RiskFeatures noHistory = new RiskFeatures(1, 10, 2, 3, null, null, 5, 0.2, "x", 1.0, 1, null, 0);
        RiskAssessment r = model.assess(noHistory);
        List<RiskFactor> unavailable = r.factors().stream().filter(x -> !x.available()).toList();
        assertEquals(3, unavailable.size());
        assertTrue(unavailable.stream().allMatch(x -> x.contribution() == 0 && x.effectiveWeight() == 0));
        double eff = r.factors().stream().filter(RiskFactor::available).mapToDouble(RiskFactor::effectiveWeight).sum();
        assertEquals(1.0, eff, 0.01);
    }

    @Test
    void moduleCriticalityGlobs() {
        props.getRisk().setModuleCriticality(Map.of("com.shop.payment.**", 1.0, "com.shop.*", 0.5));
        RiskAssessmentService service = new RiskAssessmentService(List.of(model), props);
        assertEquals(1.0, service.moduleCriticality(List.of("com.shop.payment.gateway")), 0.001);
        assertEquals(1.0, service.moduleCriticality(List.of("com.shop.payment")), 0.001);
        assertEquals(0.5, service.moduleCriticality(List.of("com.shop.order")), 0.001);
        assertEquals(0.2, service.moduleCriticality(List.of("org.other")), 0.001);
        assertFalse(service.activeModel().name().isEmpty());
    }
}
