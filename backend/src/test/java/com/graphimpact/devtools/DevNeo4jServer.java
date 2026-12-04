package com.graphimpact.devtools;

import org.neo4j.harness.Neo4j;
import org.neo4j.harness.Neo4jBuilders;

import java.nio.file.Path;

/**
 * Development helper: runs an in-process Neo4j with Bolt on localhost:7687 (authentication disabled, data kept in
 * ./target/dev-neo4j) for machines without Docker. Start with: {@code mvn -q exec:java@dev-neo4j}.
 * The backend can then connect with any password (e.g. NEO4J_PASSWORD=dev).
 */
public final class DevNeo4jServer {
    private DevNeo4jServer() {
    }

    public static void main(String[] args) throws InterruptedException {
        Neo4j neo4j = Neo4jBuilders.newInProcessBuilder(Path.of("target/dev-neo4j").toAbsolutePath())
                .withDisabledServer()
                .withConfig(org.neo4j.configuration.connectors.BoltConnector.listen_address,
                        new org.neo4j.configuration.helpers.SocketAddress("localhost", 7687))
                .build();
        Runtime.getRuntime().addShutdownHook(new Thread(neo4j::close));
        System.out.println("Dev Neo4j running at " + neo4j.boltURI() + " (auth disabled). Press Ctrl+C to stop.");
        Thread.currentThread().join();
    }
}
