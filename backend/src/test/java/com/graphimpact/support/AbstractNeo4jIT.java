package com.graphimpact.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Base class for Spring Boot integration tests backed by a real Neo4j database. */
@SpringBootTest
public abstract class AbstractNeo4jIT {
    protected static final Path WORKSPACE;

    static {
        try {
            WORKSPACE = Files.createTempDirectory("graphimpact-it-workspace");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void neo4jProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.neo4j.uri", Neo4jTestServer::boltUri);
        registry.add("spring.neo4j.authentication.username", () -> "neo4j");
        registry.add("spring.neo4j.authentication.password", Neo4jTestServer::password);
        registry.add("graphimpact.workspace-dir", WORKSPACE::toString);
    }
}
