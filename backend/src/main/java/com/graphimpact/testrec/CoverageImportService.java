package com.graphimpact.testrec;

import com.graphimpact.common.MethodIds;
import com.graphimpact.exception.BadRequestException;
import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.graph.WriteStats;
import com.graphimpact.registry.RepositoryInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Imports JaCoCo coverage to create confirmed {@code (:Test)-[:TESTS {source:'JACOCO'}]->(:Method)} relationships.
 * <p>
 * JaCoCo's standard report aggregates all tests, so per-test traceability needs one report per test (class or
 * method). {@code scripts/per-test-coverage.sh} produces such reports: each XML file is named after the test it
 * was produced for ({@code com.shop.FooTest.xml} or {@code com.shop.FooTest#testBar.xml}). An aggregate report can
 * also be imported; it only marks methods as covered by some test.
 */
@Service
public class CoverageImportService {
    private static final Logger log = LoggerFactory.getLogger(CoverageImportService.class);
    private final Neo4jGraphService graph;

    public CoverageImportService(Neo4jGraphService graph) {
        this.graph = graph;
    }

    public record CoverageImportReport(String mode, int reportsRead, int testsMatched, List<String> unmatchedTests,
                                       int coveredMethodsMatched, int coveredMethodsUnmatched, long relationshipsWritten,
                                       int methodsFlaggedCovered) {
    }

    public CoverageImportReport importCoverage(RepositoryInfo repo, String path, boolean aggregate, boolean replace) {
        String ns = repo.namespace();
        Path p = Path.of(path);
        if (!Files.exists(p)) {
            throw new BadRequestException("Coverage path does not exist: " + path);
        }
        List<Path> reports = new ArrayList<>();
        if (Files.isDirectory(p)) {
            try (Stream<Path> s = Files.list(p)) {
                s.filter(x -> x.toString().endsWith(".xml")).sorted().forEach(reports::add);
            } catch (IOException e) {
                throw new BadRequestException("Cannot list " + path + ": " + e.getMessage(), e);
            }
        } else {
            reports.add(p);
        }
        if (reports.isEmpty()) {
            throw new BadRequestException("No JaCoCo XML reports found in " + path);
        }
        Lookup lookup = new Lookup(graph.read(CypherQueries.METHOD_LOOKUP_FOR_COVERAGE, Map.of("ns", ns)));
        if (replace) {
            graph.write(CypherQueries.DELETE_COVERAGE, Map.of("ns", ns));
            graph.write(CypherQueries.RESET_COVERED_FLAGS, Map.of("ns", ns));
        }
        Set<String> coveredUnion = new LinkedHashSet<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> unmatchedTests = new ArrayList<>();
        int testsMatched = 0;
        int matched = 0;
        int unmatched = 0;
        for (Path report : reports) {
            JacocoReportParser.Report r = JacocoReportParser.parse(report);
            Map<String, Integer> covered = new HashMap<>();
            for (JacocoReportParser.CoveredMethod cm : r.coveredMethods()) {
                String uid = lookup.find(ns, cm);
                if (uid == null) {
                    unmatched++;
                } else {
                    covered.put(uid, cm.coveredLines());
                    matched++;
                }
            }
            coveredUnion.addAll(covered.keySet());
            if (aggregate) {
                continue;
            }
            String testName = report.getFileName().toString().replaceAll("\\.xml$", "");
            List<String> testUids = testUids(ns, testName);
            String granularity = testName.contains("#") ? "METHOD" : "CLASS";
            if (testUids.isEmpty()) {
                unmatchedTests.add(testName);
                continue;
            }
            testsMatched++;
            Set<String> testSet = new HashSet<>(testUids);
            for (String t : testUids) {
                covered.forEach((m, lines) -> {
                    if (!testSet.contains(m) && !lookup.isTestCode(m)) {
                        rows.add(Map.of("test", t, "method", m, "granularity", granularity, "coveredLines", lines));
                    }
                });
            }
        }
        WriteStats stats = new WriteStats();
        long written = graph.writeBatched(CypherQueries.MERGE_COVERAGE, rows, Map.of(), stats);
        graph.write(CypherQueries.SET_COVERED_FLAGS, Map.of("uids", new ArrayList<>(coveredUnion)));
        log.info("Imported coverage for {}: {} reports, {} TESTS relationships", repo.id(), reports.size(), written);
        return new CoverageImportReport(aggregate ? "AGGREGATE" : "PER_TEST", reports.size(), testsMatched, unmatchedTests,
                matched, unmatched, written, coveredUnion.size());
    }

    private List<String> testUids(String ns, String testName) {
        if (testName.contains("#")) {
            String cls = testName.substring(0, testName.indexOf('#'));
            String method = testName.substring(testName.indexOf('#') + 1);
            String uid = MethodIds.uid(ns, MethodIds.of(cls, method, List.of()));
            return graph.read("MATCH (t:Test {uid: $uid}) RETURN t.uid AS uid", Map.of("uid", uid)).stream()
                    .map(r -> (String) r.get("uid")).toList();
        }
        return graph.read(CypherQueries.TEST_METHODS_OF_CLASS_FQNS, Map.of("ns", ns, "classFqns", List.of(testName))).stream()
                .map(r -> (String) r.get("uid")).toList();
    }

    /** Exact identity match first; falls back to class + name + arity when unique (generic erasure differences). */
    private static final class Lookup {
        final Set<String> uids = new HashSet<>();
        final Map<String, List<String>> byArity = new HashMap<>();
        final Set<String> testCode = new HashSet<>();

        Lookup(List<Map<String, Object>> rows) {
            for (Map<String, Object> r : rows) {
                String uid = (String) r.get("uid");
                uids.add(uid);
                if (Boolean.TRUE.equals(r.get("inTestCode"))) {
                    testCode.add(uid);
                }
                byArity.computeIfAbsent(r.get("cls") + "#" + r.get("name") + "/" + r.get("arity"), k -> new ArrayList<>()).add(uid);
            }
        }

        String find(String ns, JacocoReportParser.CoveredMethod cm) {
            String exact = MethodIds.uid(ns, cm.id());
            if (uids.contains(exact)) {
                return exact;
            }
            List<String> c = byArity.get(cm.classFqn() + "#" + cm.name() + "/" + cm.paramTypes().size());
            return c != null && c.size() == 1 ? c.get(0) : null;
        }

        boolean isTestCode(String uid) {
            return testCode.contains(uid);
        }
    }
}
