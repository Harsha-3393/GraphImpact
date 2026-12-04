package com.graphimpact;

import com.graphimpact.config.GraphImpactProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * GraphImpact: an incremental, explainable and history-aware framework for
 * software change impact analysis and regression risk assessment.
 */
@SpringBootApplication
@EnableConfigurationProperties(GraphImpactProperties.class)
public class GraphImpactApplication {
    public static void main(String[] args) {
        SpringApplication.run(GraphImpactApplication.class, args);
    }
}
