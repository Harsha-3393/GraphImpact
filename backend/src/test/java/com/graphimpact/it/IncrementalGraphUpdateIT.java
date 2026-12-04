package com.graphimpact.it;

import com.graphimpact.graph.GraphConsistencyService;
import com.graphimpact.graph.IncrementalGraphUpdateService;
import com.graphimpact.graph.Neo4jGraphService;
import com.graphimpact.graph.UpdateMode;
import com.graphimpact.model.ConsistencyReport;
import com.graphimpact.model.GraphUpdateReport;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import com.graphimpact.support.AbstractNeo4jIT;
import com.graphimpact.support.SampleRepositoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncrementalGraphUpdateIT extends AbstractNeo4jIT {
    @TempDir
    static Path tmp;
    static SampleRepositoryBuilder.SampleRepo sample;

    @Autowired
    RepositoryRegistryService registry;
    @Autowired
    IncrementalGraphUpdateService updater;
    @Autowired
    GraphConsistencyService consistency;
    @Autowired
    Neo4jGraphService graph;

    @BeforeAll
    static void createRepo() throws Exception {
        sample = SampleRepositoryBuilder.build(tmp.resolve("shopapp-incremental"));
    }

    private boolean exists(RepositoryInfo repo, String methodId) {
        return !graph.read("MATCH (m:Method {uid: $uid}) RETURN m.uid", Map.of("uid", repo.namespace() + "::" + methodId)).isEmpty();
    }

    private boolean edge(RepositoryInfo repo, String from, String rel, String to) {
        return !graph.read("MATCH (:Method {uid: $a})-[r]->(:Method {uid: $b}) WHERE type(r) = $rel RETURN r",
                Map.of("a", repo.namespace() + "::" + from, "b", repo.namespace() + "::" + to, "rel", rel)).isEmpty();
    }

    @Test
    void incrementalUpdatesMatchFullRebuildAtEveryCommit() {
        RepositoryInfo repo = registry.register(sample.path().toString(), "shop-incremental");
        GraphUpdateReport first = updater.update(repo, sample.commit(1), UpdateMode.INCREMENTAL);
        assertEquals("FULL", first.effectiveMode, "first index is always a full build");
        assertTrue(first.methodsAdded > 30);

        for (int i = 2; i <= sample.commits().size(); i++) {
            GraphUpdateReport r = updater.update(repo, sample.commit(i), UpdateMode.INCREMENTAL);
            assertEquals("INCREMENTAL", r.effectiveMode, "commit " + i);
            assertTrue(r.filesReanalysed < r.totalJavaFiles, "only changed files are re-analysed at commit " + i);
            ConsistencyReport c = consistency.compare(repo, repo.namespace(), sample.commit(i), false);
            assertTrue(c.consistent, "commit " + i + " differs from full rebuild: " + c.onlyInIncremental + " / " + c.onlyInFull);
        }
        // no-op when already at target
        assertEquals("NOOP", updater.update(repo, sample.commit(12), UpdateMode.AUTO).effectiveMode);
        registry.delete(repo.id());
    }

    @Test
    void graphReflectsRenamesDeletionsOverloadsAndDispatch() {
        RepositoryInfo repo = registry.register(sample.path().toString(), "shop-facts");
        updater.update(repo, sample.commit(5), UpdateMode.FULL);
        assertTrue(exists(repo, "com.shop.payment.StripeGateway#charge(String,double)"));
        assertTrue(exists(repo, "com.shop.payment.PaymentService#legacyRefund(Order)"));

        GraphUpdateReport r = updater.update(repo, sample.commit(12), UpdateMode.INCREMENTAL);
        assertEquals("INCREMENTAL", r.effectiveMode);
        assertTrue(r.filesRenamed >= 1);
        assertTrue(r.methodsRemoved > 0);
        // stale nodes removed
        assertFalse(exists(repo, "com.shop.payment.StripeGateway#charge(String,double)"));
        assertFalse(exists(repo, "com.shop.payment.PaymentService#legacyRefund(Order)"));
        // overloads are distinct nodes with a resolved edge between them
        assertTrue(edge(repo, "com.shop.payment.PaymentService#processPayment(Order)", "CALLS",
                "com.shop.payment.PaymentService#processPayment(Order,String)"));
        // interface dispatch through OVERRIDES
        assertTrue(edge(repo, "com.shop.payment.CardPaymentGateway#charge(String,double)", "OVERRIDES",
                "com.shop.payment.PaymentGateway#charge(String,double)"));
        assertTrue(edge(repo, "com.shop.discount.SeasonalDiscountPolicy#apply(Order,double)", "OVERRIDES",
                "com.shop.discount.DiscountPolicy#apply(Order,double)"));
        assertTrue(edge(repo, "com.shop.payment.PaymentService#calculateTotal(Order)", "CALLS",
                "com.shop.discount.DiscountPolicy#apply(Order,double)"));
        // constructor calls
        assertTrue(edge(repo, "com.shop.order.OrderService#createOrder(String,List)", "CALLS", "com.shop.order.Order#<init>(String,String)"));
        // test methods are labelled
        List<Map<String, Object>> tests = graph.read("MATCH (t:Test {repoId: $ns}) RETURN count(t) AS n", Map.of("ns", repo.namespace()));
        assertEquals(14L, ((Number) tests.get(0).get("n")).longValue());
        // update history is tracked
        assertEquals(2, updater.updateHistory(repo.namespace(), 10).size());
        registry.delete(repo.id());
    }
}
