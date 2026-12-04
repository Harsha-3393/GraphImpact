package com.graphimpact.source;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.graphimpact.config.GraphImpactProperties;
import org.springframework.stereotype.Component;

/** Central place for creating consistently configured JavaParser instances (JavaParser is not thread-safe). */
@Component
public class JavaParserFactory {
    private final GraphImpactProperties properties;

    public JavaParserFactory(GraphImpactProperties properties) {
        this.properties = properties;
    }

    public ParserConfiguration configuration() {
        ParserConfiguration cfg = new ParserConfiguration();
        cfg.setLanguageLevel(ParserConfiguration.LanguageLevel.valueOf(properties.getAnalysis().getLanguageLevel()));
        cfg.setAttributeComments(true);
        return cfg;
    }

    public JavaParser parser() {
        return new JavaParser(configuration());
    }
}
