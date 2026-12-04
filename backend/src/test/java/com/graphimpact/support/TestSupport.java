package com.graphimpact.support;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.source.JavaParserFactory;
import com.graphimpact.source.SourceAnalysisService;

/** Plain-Java construction of services for unit tests (no Spring context). */
public final class TestSupport {
    private TestSupport() {
    }

    public static GraphImpactProperties properties() {
        GraphImpactProperties p = new GraphImpactProperties();
        String level = System.getProperty("graphimpact.test.languageLevel");
        if (level != null) {
            p.getAnalysis().setLanguageLevel(level);
        }
        return p;
    }

    public static SourceAnalysisService sourceAnalysis(GraphImpactProperties p) {
        return new SourceAnalysisService(new JavaParserFactory(p), p);
    }
}
