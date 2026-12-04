package com.graphimpact.testrec;

import com.graphimpact.common.MethodIds;
import com.graphimpact.common.TypeNames;
import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.graph.CypherQueries;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.model.MethodChange;
import com.graphimpact.model.TestEvidence;
import com.graphimpact.model.TestRecommendation;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Context-aware regression test selection. Every candidate test accumulates typed evidence:
 * <ul>
 *   <li><b>JACOCO_COVERAGE</b> (confirmed): per-test runtime coverage links the test to a changed/impacted method.</li>
 *   <li><b>STATIC_CALL_PATH</b>: the test reaches a changed method through the resolved call graph (score decays with
 *   path length).</li>
 *   <li><b>CHANGED_TEST</b>: the test itself was added/modified in the change.</li>
 *   <li><b>NAMING_CONVENTION</b> (heuristic): FooTest / FooTests / TestFoo / FooIT for a changed class Foo.</li>
 *   <li><b>HISTORICAL_CO_CHANGE</b> (heuristic): the test historically changed together with a changed method.</li>
 * </ul>
 * Scores are combined with noisy-OR: score = 1 - prod(1 - s_i). Confirmed coverage is never mixed up with
 * heuristic evidence: the category and each evidence item say which kind it is.
 */
@Service
public class TestRecommendationService {
    private final Neo4jGraphService graph;
    private final GraphImpactProperties properties;

    public TestRecommendationService(Neo4jGraphService graph, GraphImpactProperties properties) {
        this.graph = graph;
        this.properties = properties;
    }

    /** A test method reached by the reverse call-graph traversal. */
    public record ReachedTest(String uid, int level, Set<String> seedUids, List<String> pathLabels) {
    }

    public record Input(String namespace, List<String> seedUids, Map<String, Integer> impactedLevels,
                       List<ReachedTest> reachedTests, List<MethodChange> changedTests, boolean historyAvailable) {
    }

    /**
     * @param testedSeeds seed uid -> strongest evidence type that covers it (JACOCO_COVERAGE or STATIC_CALL_PATH),
     *                    used by the TEST_GAP risk factor
     */
    public record Result(List<TestRecommendation> recommendations, Map<String, String> testedSeeds) {
    }

    public Result recommend(Input in) {
        GraphImpactProperties.Tests cfg = properties.getTests();
        String ns = in.namespace();
        Map<String, List<TestEvidence>> evidence = new LinkedHashMap<>();
        Map<String, Set<String>> related = new HashMap<>();
        Map<String, String> testedSeeds = new HashMap<>();
        Set<String> seeds = new LinkedHashSet<>(in.seedUids());

        // 1. confirmed coverage
        List<String> covUids = new ArrayList<>(seeds);
        covUids.addAll(in.impactedLevels().keySet());
        if (!covUids.isEmpty()) {
            for (Map<String, Object> r : graph.read(CypherQueries.COVERAGE_FOR_METHODS, Map.of("uids", covUids))) {
                String test = (String) r.get("test");
                String method = (String) r.get("method");
                boolean isSeed = seeds.contains(method);
                int level = isSeed ? 0 : in.impactedLevels().getOrDefault(method, 1);
                double s = isSeed ? cfg.getCoverageWeight() : cfg.getCoverageWeight() * 0.7 / level;
                String desc = String.format(Locale.ROOT, "JaCoCo coverage (%s-level report) shows this test executes %s %s",
                        String.valueOf(r.get("granularity")).toLowerCase(Locale.ROOT), MethodIds.shortLabel(MethodIds.localId(method)),
                        isSeed ? "(a changed method)" : "(impacted at depth " + level + ")");
                add(evidence, test, new TestEvidence("JACOCO_COVERAGE", true, s, MethodIds.localId(method), desc));
                if (isSeed) {
                    related.computeIfAbsent(test, k -> new LinkedHashSet<>()).add(MethodIds.localId(method));
                    testedSeeds.put(method, "JACOCO_COVERAGE");
                }
            }
        }

        // 2. static call-graph reachability
        for (ReachedTest t : in.reachedTests()) {
            double s = cfg.getStaticCallWeight() / Math.max(1, t.level());
            for (String seed : t.seedUids()) {
                String target = MethodIds.localId(seed);
                String desc = t.level() == 1
                        ? "Directly calls the changed method " + MethodIds.shortLabel(target)
                        : "Reaches the changed method " + MethodIds.shortLabel(target) + " through a call chain of length "
                        + t.level() + ": " + String.join(" -> ", t.pathLabels());
                add(evidence, t.uid(), new TestEvidence("STATIC_CALL_PATH", false, s, target, desc));
                related.computeIfAbsent(t.uid(), k -> new LinkedHashSet<>()).add(target);
                testedSeeds.putIfAbsent(seed, "STATIC_CALL_PATH");
            }
        }

        // 3. tests changed in the same change
        for (MethodChange c : in.changedTests()) {
            if ("DELETED".equals(c.changeType())) {
                continue;
            }
            String what = "FIELD_DEPENDENCY".equals(c.changeType())
                    ? "A field/fixture used by this test changed (" + c.detail() + ")"
                    : "The test itself was " + c.changeType().toLowerCase(Locale.ROOT) + " in this change";
            add(evidence, MethodIds.uid(ns, c.id()), new TestEvidence("CHANGED_TEST", false, 0.8, c.id(), what));
        }

        // 4. naming convention
        Map<String, List<String>> seedsByClass = new HashMap<>();
        for (String seed : seeds) {
            String cls = TypeNames.simpleClassName(MethodIds.classOf(MethodIds.localId(seed)));
            seedsByClass.computeIfAbsent(cls, k -> new ArrayList<>()).add(MethodIds.localId(seed));
        }
        if (!seedsByClass.isEmpty()) {
            Map<String, String> testClassToProd = new HashMap<>();
            for (String cls : seedsByClass.keySet()) {
                for (String n : List.of(cls + "Test", cls + "Tests", "Test" + cls, cls + "IT")) {
                    testClassToProd.put(n, cls);
                }
            }
            for (Map<String, Object> r : graph.read(CypherQueries.TEST_METHODS_OF_CLASSES,
                    Map.of("ns", ns, "classNames", new ArrayList<>(testClassToProd.keySet())))) {
                String prod = testClassToProd.get((String) r.get("cls"));
                for (String seedId : seedsByClass.getOrDefault(prod, List.of())) {
                    add(evidence, (String) r.get("uid"), new TestEvidence("NAMING_CONVENTION", false, cfg.getNamingWeight(), seedId,
                            "Test class " + r.get("cls") + " follows the naming convention for changed class " + prod));
                    related.computeIfAbsent((String) r.get("uid"), k -> new LinkedHashSet<>()).add(seedId);
                }
            }
        }

        // 5. historical co-change with tests
        if (in.historyAvailable() && !seeds.isEmpty()) {
            List<Map<String, Object>> partners = graph.read(CypherQueries.CO_CHANGE_PARTNERS, Map.of("uids", new ArrayList<>(seeds),
                    "minSupport", properties.getHistory().getMinCoChangeSupport(), "minConfidence", 0.2));
            Set<String> testPartnerUids = new LinkedHashSet<>();
            partners.stream().filter(p -> Boolean.TRUE.equals(p.get("partnerIsTest"))).forEach(p -> testPartnerUids.add((String) p.get("partner")));
            Set<String> existingTests = existingTests(testPartnerUids);
            for (Map<String, Object> p : partners) {
                String partner = (String) p.get("partner");
                if (!existingTests.contains(partner)) {
                    continue;
                }
                double conf = Neo4jGraphService.dbl(p.get("confidence"));
                String seed = MethodIds.localId((String) p.get("source"));
                add(evidence, partner, new TestEvidence("HISTORICAL_CO_CHANGE", false, cfg.getCoChangeWeight() * conf, seed,
                        String.format(Locale.ROOT, "Changed together with %s in %d past commit(s) (confidence %.2f)",
                                MethodIds.shortLabel(seed), Neo4jGraphService.num(p.get("support")), conf)));
                related.computeIfAbsent(partner, k -> new LinkedHashSet<>()).add(seed);
            }
        }

        // details + ranking
        Map<String, Map<String, Object>> details = details(evidence.keySet());
        List<TestRecommendation> recs = new ArrayList<>();
        for (Map.Entry<String, List<TestEvidence>> e : evidence.entrySet()) {
            Map<String, Object> d = details.get(e.getKey());
            if (d == null || !Boolean.TRUE.equals(d.get("isTest"))) {
                continue; // test no longer exists at target commit, or not a test method
            }
            List<TestEvidence> ev = e.getValue().stream().sorted(Comparator.comparingDouble(TestEvidence::score).reversed()).toList();
            double miss = 1;
            for (TestEvidence x : ev) {
                miss *= (1 - Math.min(1, x.score()));
            }
            double score = Math.round((1 - miss) * 1000.0) / 1000.0;
            String category = ev.stream().anyMatch(TestEvidence::confirmed) ? "CONFIRMED_COVERAGE"
                    : ev.stream().anyMatch(x -> x.type().equals("STATIC_CALL_PATH")) ? "STATIC_CALL_GRAPH" : "HEURISTIC";
            String id = (String) d.get("id");
            String explanation = categoryText(category) + " Strongest evidence: " + ev.get(0).description() + "."
                    + (ev.size() > 1 ? " (" + (ev.size() - 1) + " more evidence item(s))" : "");
            recs.add(new TestRecommendation(0, id, MethodIds.shortLabel(id), (String) d.get("classFqn"), (String) d.get("filePath"),
                    score, category, new ArrayList<>(related.getOrDefault(e.getKey(), Set.of())), ev, explanation));
        }
        recs.sort(Comparator.comparingDouble(TestRecommendation::score).reversed()
                .thenComparingInt(r -> categoryRank(r.category()))
                .thenComparing(TestRecommendation::testId));
        List<TestRecommendation> ranked = new ArrayList<>();
        for (int i = 0; i < recs.size() && i < properties.getTests().getMaxRecommendations(); i++) {
            TestRecommendation r = recs.get(i);
            ranked.add(new TestRecommendation(i + 1, r.testId(), r.label(), r.classFqn(), r.filePath(), r.score(), r.category(),
                    r.relatedChangedMethods(), r.evidence(), r.explanation()));
        }
        // methods flagged covered by an aggregate coverage report also count as tested
        if (!seeds.isEmpty()) {
            for (Map<String, Object> r : graph.read("MATCH (m:Method) WHERE m.uid IN $uids AND m.coveredByAnyTest RETURN m.uid AS uid",
                    Map.of("uids", new ArrayList<>(seeds)))) {
                testedSeeds.putIfAbsent((String) r.get("uid"), "JACOCO_COVERAGE");
            }
        }
        return new Result(ranked, testedSeeds);
    }

    private Set<String> existingTests(Collection<String> uids) {
        Set<String> out = new LinkedHashSet<>();
        if (uids.isEmpty()) {
            return out;
        }
        graph.read("MATCH (t:Test) WHERE t.uid IN $uids RETURN t.uid AS uid", Map.of("uids", new ArrayList<>(uids)))
                .forEach(r -> out.add((String) r.get("uid")));
        return out;
    }

    private Map<String, Map<String, Object>> details(Collection<String> uids) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        if (uids.isEmpty()) {
            return out;
        }
        for (Map<String, Object> row : graph.read(CypherQueries.METHODS_BY_UIDS, Map.of("uids", new ArrayList<>(uids)))) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) row.get("m");
            out.put((String) m.get("uid"), m);
        }
        return out;
    }

    private static void add(Map<String, List<TestEvidence>> map, String test, TestEvidence ev) {
        map.computeIfAbsent(test, k -> new ArrayList<>()).add(ev);
    }

    static int categoryRank(String c) {
        return switch (c) {
            case "CONFIRMED_COVERAGE" -> 0;
            case "STATIC_CALL_GRAPH" -> 1;
            default -> 2;
        };
    }

    private static String categoryText(String category) {
        return switch (category) {
            case "CONFIRMED_COVERAGE" -> "Confirmed by runtime coverage.";
            case "STATIC_CALL_GRAPH" -> "Statically linked through the resolved call graph (not runtime-confirmed).";
            default -> "Heuristic recommendation (naming/history/changed test), not confirmed by coverage or call graph.";
        };
    }
}
