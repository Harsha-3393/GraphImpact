package com.graphimpact.config;

import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.Neo4jGraphService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates constraints and indexes at startup (idempotent: IF NOT EXISTS). */
@Component
public class Neo4jSchemaInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(Neo4jSchemaInitializer.class);
    private final Neo4jGraphService graph;

    public Neo4jSchemaInitializer(Neo4jGraphService graph) {
        this.graph = graph;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            graph.verifyConnectivity();
        } catch (RuntimeException e) {
            log.error("Cannot connect to Neo4j ({}). Start Neo4j (docker compose up -d) and check spring.neo4j.* settings.", e.getMessage());
            return;
        }
        CypherQueries.SCHEMA.forEach(graph::runSchemaStatement);
        log.info("Neo4j schema ensured ({} statements)", CypherQueries.SCHEMA.size());
    }
}
