package com.graphimpact.risk;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.exception.BadRequestException;
import com.graphimpact.model.RiskAssessment;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Selects the configured {@link RiskModel} and computes module criticality from configuration. */
@Service
public class RiskAssessmentService {
    private final Map<String, RiskModel> models;
    private final GraphImpactProperties.Risk cfg;

    public RiskAssessmentService(List<RiskModel> models, GraphImpactProperties properties) {
        this.models = new java.util.HashMap<>();
        for (RiskModel m : models) {
            this.models.put(m.name(), m);
        }
        this.cfg = properties.getRisk();
    }

    public RiskModel activeModel() {
        String wanted = cfg.getModel();
        if ("weighted-heuristic".equals(wanted)) {
            wanted = WeightedHeuristicRiskModel.NAME;
        }
        RiskModel m = models.get(wanted);
        if (m == null) {
            throw new BadRequestException("Unknown risk model '" + cfg.getModel() + "'. Available: " + models.keySet());
        }
        return m;
    }

    public RiskAssessment assess(RiskFeatures features) {
        return activeModel().assess(features);
    }

    /** Highest configured criticality among the given packages, falling back to the default. */
    public double moduleCriticality(Collection<String> packages) {
        double best = cfg.getDefaultCriticality();
        for (String pkg : packages) {
            for (Map.Entry<String, Double> e : cfg.getModuleCriticality().entrySet()) {
                if (globMatches(e.getKey(), pkg)) {
                    best = Math.max(best, e.getValue());
                }
            }
        }
        return best;
    }

    public String matchingCriticalModule(Collection<String> packages) {
        String match = null;
        double best = -1;
        for (String pkg : packages) {
            for (Map.Entry<String, Double> e : cfg.getModuleCriticality().entrySet()) {
                if (globMatches(e.getKey(), pkg) && e.getValue() > best) {
                    best = e.getValue();
                    match = pkg + " (rule " + e.getKey() + " = " + e.getValue() + ")";
                }
            }
        }
        return match;
    }

    public double entryPointCriticality() {
        return cfg.getEntryPointCriticality();
    }

    /** Glob over package names: '*' matches one segment, '**' any suffix; "com.x.*" and "com.x.**" also match "com.x". */
    static boolean globMatches(String glob, String pkg) {
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    re.append(".*");
                    i++;
                } else {
                    re.append("[^.]*");
                }
            } else if (c == '.') {
                re.append("\\.");
            } else {
                re.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (pkg.matches(re.toString())) {
            return true;
        }
        String base = glob.endsWith(".**") ? glob.substring(0, glob.length() - 3)
                : glob.endsWith(".*") ? glob.substring(0, glob.length() - 2) : null;
        return base != null && pkg.equals(base);
    }
}
