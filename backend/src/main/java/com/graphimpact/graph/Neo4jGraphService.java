package com.graphimpact.graph;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.exception.AnalysisException;
import org.neo4j.driver.Driver;
import org.neo4j.driver.EagerResult;
import org.neo4j.driver.QueryConfig;
import org.neo4j.driver.Record;
import org.neo4j.driver.RoutingControl;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.exceptions.Neo4jException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thin, typed gateway to Neo4j. All Cypher lives in {@link CypherQueries}; this class executes it, batches large
 * UNWIND writes and aggregates write counters so graph-update statistics are measured, not estimated.
 */
@Service
public class Neo4jGraphService {
    private static final Logger log = LoggerFactory.getLogger(Neo4jGraphService.class);

    private final Driver driver;
    private final GraphImpactProperties properties;

    public Neo4jGraphService(Driver driver, GraphImpactProperties properties) {
        this.driver = driver;
        this.properties = properties;
    }

    private QueryConfig config(boolean read) {
        QueryConfig.Builder b = QueryConfig.builder().withRouting(read ? RoutingControl.READ : RoutingControl.WRITE);
        String db = properties.getDatabase();
        if (db != null && !db.isBlank()) {
            b.withDatabase(db);
        }
        return b.build();
    }

    public List<Map<String, Object>> read(String cypher, Map<String, Object> params) {
        try {
            EagerResult r = driver.executableQuery(cypher).withParameters(params).withConfig(config(true)).execute();
            List<Map<String, Object>> rows = new ArrayList<>(r.records().size());
            for (Record rec : r.records()) {
                rows.add(rec.asMap());
            }
            return rows;
        } catch (Neo4jException e) {
            throw new AnalysisException("Neo4j query failed: " + e.getMessage(), e);
        }
    }

    public WriteStats write(String cypher, Map<String, Object> params) {
        try {
            EagerResult r = driver.executableQuery(cypher).withParameters(params).withConfig(config(false)).execute();
            WriteStats s = new WriteStats();
            s.add(r.summary().counters());
            return s;
        } catch (Neo4jException e) {
            throw new AnalysisException("Neo4j write failed: " + e.getMessage(), e);
        }
    }

    /** Executes a write and returns the first numeric column of the first row (e.g. RETURN count(x)). */
    public long writeReturningCount(String cypher, Map<String, Object> params, WriteStats into) {
        try {
            EagerResult r = driver.executableQuery(cypher).withParameters(params).withConfig(config(false)).execute();
            into.add(r.summary().counters());
            if (r.records().isEmpty()) {
                return 0;
            }
            return r.records().get(0).get(0).asLong(0);
        } catch (Neo4jException e) {
            throw new AnalysisException("Neo4j write failed: " + e.getMessage(), e);
        }
    }

    /** UNWIND-style write in batches; returns accumulated counters and (if the query returns a count) total written. */
    public long writeBatched(String cypher, List<Map<String, Object>> rows, Map<String, Object> extraParams, WriteStats into) {
        int batch = Math.max(1, properties.getIncremental().getWriteBatchSize());
        long written = 0;
        for (int i = 0; i < rows.size(); i += batch) {
            Map<String, Object> params = new HashMap<>(extraParams);
            params.put("rows", rows.subList(i, Math.min(rows.size(), i + batch)));
            written += writeReturningCount(cypher, params, into);
        }
        return written;
    }

    /** Repeats a "delete one batch and RETURN count" statement until nothing is deleted. */
    public void deleteInBatches(String cypher, Map<String, Object> params, WriteStats into) {
        long deleted;
        do {
            deleted = writeReturningCount(cypher, params, into);
        } while (deleted > 0);
    }

    public void runSchemaStatement(String cypher) {
        SessionConfig.Builder b = SessionConfig.builder();
        String db = properties.getDatabase();
        if (db != null && !db.isBlank()) {
            b.withDatabase(db);
        }
        try (Session session = driver.session(b.build())) {
            session.run(cypher).consume();
        } catch (Neo4jException e) {
            log.warn("Schema statement failed ({}): {}", cypher, e.getMessage());
        }
    }

    public void verifyConnectivity() {
        driver.verifyConnectivity();
    }

    /** Counts of nodes per label and relationships per type within a namespace. */
    public Map<String, Long> namespaceCounts(String ns) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map<String, Object> row : read(CypherQueries.NODE_LABEL_COUNTS, Map.of("ns", ns))) {
            long v = ((Number) row.get("v")).longValue();
            for (Object label : (List<?>) row.get("labels")) {
                out.merge("node:" + label, v, Long::sum);
            }
        }
        for (Map<String, Object> row : read(CypherQueries.REL_TYPE_COUNTS, Map.of("ns", ns))) {
            out.merge("rel:" + row.get("type"), ((Number) row.get("v")).longValue(), Long::sum);
        }
        return out;
    }

    public static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    public static double dbl(Object o) {
        return o == null ? 0 : ((Number) o).doubleValue();
    }

    @SuppressWarnings("unchecked")
    public static List<String> strings(Object o) {
        return o == null ? List.of() : (List<String>) o;
    }
}
