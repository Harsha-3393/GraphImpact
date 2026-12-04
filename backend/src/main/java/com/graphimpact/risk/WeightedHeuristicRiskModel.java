package com.graphimpact.risk;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.model.RiskAssessment;
import com.graphimpact.model.RiskFactor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * score = 100 * sum_i(w_i * n_i) / sum_i(w_i) over available factors, where n_i in [0,1] is the normalised factor.
 * Count-like factors use logarithmic saturation n = ln(1+x)/ln(1+s), so the first few impacted methods matter more
 * than the hundredth. Factors whose data is unavailable are reported as such and excluded from the weight sum.
 */
@Component
public class WeightedHeuristicRiskModel implements RiskModel {
    public static final String NAME = "weighted-heuristic-v1";
    private final GraphImpactProperties.Risk cfg;

    public WeightedHeuristicRiskModel(GraphImpactProperties properties) {
        this.cfg = properties.getRisk();
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public RiskAssessment assess(RiskFeatures f) {
        List<Raw> raws = new ArrayList<>();
        raws.add(new Raw("IMPACT_BREADTH", f.impactedMethods(), logNorm(f.impactedMethods(), sat("IMPACT_BREADTH")), true,
                f.impactedMethods() + " production method(s) depend directly or transitively on the change"));
        raws.add(new Raw("PROPAGATION_DEPTH", f.maxReachedDepth(), linNorm(f.maxReachedDepth(), sat("PROPAGATION_DEPTH")), true,
                "Impact propagates up to " + f.maxReachedDepth() + " dependency level(s)"));
        raws.add(new Raw("FAN_IN", f.maxFanIn(), logNorm(f.maxFanIn(), sat("FAN_IN")), true,
                "A changed method has up to " + f.maxFanIn() + " direct caller(s)"));
        raws.add(f.avgChangeFrequency() == null
                ? unavailable("CHANGE_FREQUENCY", "History not mined: run history mining to enable")
                : new Raw("CHANGE_FREQUENCY", f.avgChangeFrequency(), logNorm(f.avgChangeFrequency(), sat("CHANGE_FREQUENCY")), true,
                String.format(Locale.ROOT, "Changed methods were modified in %.1f commit(s) on average", f.avgChangeFrequency())));
        raws.add(f.maxBugFixCount() == null
                ? unavailable("BUG_FIX_HISTORY", "History not mined: run history mining to enable")
                : new Raw("BUG_FIX_HISTORY", f.maxBugFixCount(), linNorm(f.maxBugFixCount(), sat("BUG_FIX_HISTORY")), true,
                String.format(Locale.ROOT, "A changed method was touched by %.0f bug-fixing commit(s)", f.maxBugFixCount())));
        raws.add(new Raw("COMPLEXITY", f.maxComplexity(), linNorm(Math.max(0, f.maxComplexity() - 1), sat("COMPLEXITY")), true,
                "Highest cyclomatic complexity among changed methods is " + f.maxComplexity()));
        raws.add(new Raw("CRITICALITY", f.criticality(), clamp(f.criticality()), true, f.criticalityReason()));
        raws.add(f.testGap() == null
                ? unavailable("TEST_GAP", "No changed production methods")
                : new Raw("TEST_GAP", f.testGap(), clamp(f.testGap()), true,
                f.untestedChangedMethods() + " changed production method(s) have no coverage or call-graph test evidence"));
        raws.add(f.missedCoChangeRatio() == null
                ? unavailable("MISSED_CO_CHANGE", "History not mined or no strong co-change partners")
                : new Raw("MISSED_CO_CHANGE", f.missedCoChangeRatio(), clamp(f.missedCoChangeRatio()), true,
                f.missedCoChangePartners() + " method(s) that usually change together with the changed methods were not changed"));

        double weightSum = raws.stream().filter(r -> r.available).mapToDouble(r -> weight(r.name)).sum();
        List<RiskFactor> factors = new ArrayList<>();
        double score = 0;
        for (Raw r : raws) {
            double w = weight(r.name);
            double eff = r.available && weightSum > 0 ? w / weightSum : 0;
            double contribution = eff * r.norm * 100;
            score += contribution;
            factors.add(new RiskFactor(r.name, round(r.raw), round(r.norm), w, round(eff), round(contribution), r.available, r.explanation));
        }
        score = round(score);
        String category = category(score);
        List<String> drivers = factors.stream().filter(RiskFactor::available)
                .sorted(Comparator.comparingDouble(RiskFactor::contribution).reversed())
                .limit(3).filter(x -> x.contribution() > 0)
                .map(x -> x.name() + " (+" + x.contribution() + ")").toList();
        String explanation = String.format(Locale.ROOT,
                "Score %.1f/100 (%s) from a transparent weighted heuristic over %d available factor(s). Main drivers: %s. "
                        + "This is a rule-based estimate, not a learned prediction.",
                score, category, factors.stream().filter(RiskFactor::available).count(),
                drivers.isEmpty() ? "none" : String.join(", ", drivers));
        return new RiskAssessment(NAME, score, category, factors, drivers, explanation);
    }

    String category(double score) {
        if (score < cfg.getLowThreshold()) {
            return "LOW";
        }
        if (score < cfg.getMediumThreshold()) {
            return "MEDIUM";
        }
        if (score < cfg.getHighThreshold()) {
            return "HIGH";
        }
        return "CRITICAL";
    }

    private double weight(String name) {
        return cfg.getWeights().getOrDefault(name, 0.0);
    }

    private double sat(String name) {
        Map<String, Double> s = cfg.getSaturation();
        return s.getOrDefault(name, 10.0);
    }

    static double logNorm(double x, double saturation) {
        if (x <= 0) {
            return 0;
        }
        return clamp(Math.log1p(x) / Math.log1p(saturation));
    }

    static double linNorm(double x, double saturation) {
        return saturation <= 0 ? 0 : clamp(x / saturation);
    }

    static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static Raw unavailable(String name, String why) {
        return new Raw(name, 0, 0, false, why);
    }

    private record Raw(String name, double raw, double norm, boolean available, String explanation) {
    }
}
