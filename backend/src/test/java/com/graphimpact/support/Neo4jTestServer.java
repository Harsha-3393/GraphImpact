package com.graphimpact.support;

import org.neo4j.harness.Neo4j;
import org.neo4j.harness.Neo4jBuilders;

/**
 * One in-process Neo4j for the whole test run (no Docker needed). Set GRAPHIMPACT_TEST_NEO4J_URI (and
 * GRAPHIMPACT_TEST_NEO4J_PASSWORD) to run the integration tests against an external Neo4j instead,
 * e.g. the one from docker-compose.yml.
 */
public final class Neo4jTestServer {
    private static Neo4j embedded;

    private Neo4jTestServer() {
    }

    public static synchronized String boltUri() {
        String external = System.getenv("GRAPHIMPACT_TEST_NEO4J_URI");
        if (external != null && !external.isBlank()) {
            return external;
        }
        if (embedded == null) {
            embedded = Neo4jBuilders.newInProcessBuilder().withDisabledServer().build();
            Runtime.getRuntime().addShutdownHook(new Thread(embedded::close));
        }
        return embedded.boltURI().toString();
    }

    public static String password() {
        String p = System.getenv("GRAPHIMPACT_TEST_NEO4J_PASSWORD");
        return p == null ? "test-password-unused" : p;
    }
}
