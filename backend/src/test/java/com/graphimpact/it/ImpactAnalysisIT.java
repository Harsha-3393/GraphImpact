package com.graphimpact.it;

import com.graphimpact.graph.IncrementalGraphUpdateService;
import com.graphimpact.graph.UpdateMode;
import com.graphimpact.history.HistoricalAnalysisService;
import com.graphimpact.impact.ImpactAnalysisService;
import com.graphimpact.model.ImpactAnalysisResponse;
import com.graphimpact.model.ImpactStep;
import com.graphimpact.model.ImpactedMethod;
import com.graphimpact.model.TestRecommendation;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import com.graphimpact.support.AbstractNeo4jIT;
import com.graphimpact.support.SampleRepositoryBuilder;
import com.graphimpact.testrec.CoverageImportService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ImpactAnalysisIT extends AbstractNeo4jIT {
    @TempDir
    Path tmp;
    SampleRepositoryBuilder.SampleRepo sample;
    RepositoryInfo repo;

    @Autowired
    RepositoryRegistryService registry;
    @Autowired
    ImpactAnalysisService impact;
    @Autowired
    HistoricalAnalysisService history;
    @Autowired
    CoverageImportService coverage;
    @Autowired
    IncrementalGraphUpdateService updater;

    @BeforeAll
    void setUp() throws Exception {
        sample = SampleRepositoryBuilder.build(tmp.resolve("shopapp-impact"));
        repo = registry.register(sample.path().toString(), "shop-impact");
    }

    @AfterAll
    void tearDown() {
        registry.delete(repo.id());
    }

    private static Optional<ImpactedMethod> find(ImpactAnalysisResponse r, String id) {
        return r.impactedMethods().stream().filter(m -> m.id().equals(id)).findFirst();
    }

    @Test
    void explainsMultiLevelPropagationWithCompletePaths() {
        // commit 5 changes PaymentService.processPayment(Order) and processPayment(Order,String)
        ImpactAnalysisResponse r = impact.analyze(repo, sample.commit(4), sample.commit(5), 5);
        ImpactedMethod create = find(r, "com.shop.order.OrderService#createOrder(String,List)").orElseThrow();
        assertEquals(1, create.level());
        assertEquals("com.shop.payment.PaymentService#processPayment(Order)", create.changedMethodId());
        assertTrue(create.relationType().startsWith("CALLS"));
        ImpactedMethod checkout = find(r, "com.shop.web.CheckoutController#checkout(String,List)").orElseThrow();
        assertEquals(2, checkout.level());
        assertEquals("com.shop.order.OrderService#createOrder(String,List)", checkout.directDependencyId());
        List<String> path = checkout.path().stream().map(ImpactStep::label).toList();
        assertEquals(List.of("PaymentService.processPayment(Order)", "OrderService.createOrder(String,List)",
                "CheckoutController.checkout(String,List)"), path);
        assertTrue(checkout.entryPoint());
        assertTrue(checkout.reason().contains("transitively impacted at depth 2"));
        assertTrue(r.impactedByLevel().get(1).contains(create.id()));
        // tests found through the call graph
        assertTrue(r.testRecommendations().stream().anyMatch(t -> t.testId().equals("com.shop.payment.PaymentServiceTest#processPaymentChargesGateway()")
                && t.category().equals("STATIC_CALL_GRAPH")));
        assertTrue(r.testRecommendations().stream().anyMatch(t -> t.testId().equals("com.shop.payment.PaymentServiceTest#processPaymentAcceptsNullCoupon()")));
        assertNotNull(r.risk());
        assertEquals(9, r.risk().factors().size());
        assertFalse(r.graph().nodes().isEmpty());
        assertFalse(r.graph().edges().isEmpty());
        assertEquals(r, impact.cached(r.analysisId()));
    }

    @Test
    void propagatesThroughDynamicDispatch() {
        // commit 10 changes SeasonalDiscountPolicy.apply, which is only called through the DiscountPolicy interface
        ImpactAnalysisResponse r = impact.analyze(repo, sample.commit(9), sample.commit(10), 8);
        ImpactedMethod iface = find(r, "com.shop.discount.DiscountPolicy#apply(Order,double)").orElseThrow();
        assertEquals(1, iface.level());
        assertEquals("DYNAMIC_DISPATCH", iface.relationType());
        ImpactedMethod total = find(r, "com.shop.payment.PaymentService#calculateTotal(Order)").orElseThrow();
        assertEquals(2, total.level());
        ImpactedMethod checkout = find(r, "com.shop.web.CheckoutController#checkout(String,List)").orElseThrow();
        assertEquals(6, checkout.level());
        assertEquals("DYNAMIC_DISPATCH", checkout.path().get(1).relationToPrevious());
        assertTrue(r.testRecommendations().stream().anyMatch(t -> t.testId().endsWith("SeasonalDiscountPolicyTest#discountIsAppliedOnlyOnce()")));
    }

    @Test
    void historyAndCoverageEnrichRiskAndTests() throws Exception {
        HistoricalAnalysisService.MiningReport mined = history.mine(repo, "HEAD", 100);
        assertEquals(12, mined.commitsMined());
        assertEquals(5, mined.bugFixCommits());
        assertEquals(0, history.mine(repo, "HEAD", 100).commitsMined(), "mining is incremental");

        // index the commit the coverage was "measured" on, then import a per-test JaCoCo report:
        // PaymentServiceTest covers calculateTotal and taxFor(double,String)
        updater.update(repo, sample.commit(10), UpdateMode.AUTO);
        Path cov = Files.createDirectories(tmp.resolve("coverage"));
        Files.writeString(cov.resolve("com.shop.payment.PaymentServiceTest.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <report name="PaymentServiceTest"><package name="com/shop/payment">
                  <class name="com/shop/payment/PaymentService" sourcefilename="PaymentService.java">
                    <method name="calculateTotal" desc="(Lcom/shop/order/Order;)D" line="31"><counter type="LINE" missed="0" covered="7"/></method>
                  </class>
                  <class name="com/shop/payment/TaxCalculator" sourcefilename="TaxCalculator.java">
                    <method name="taxFor" desc="(DLjava/lang/String;)D" line="16"><counter type="LINE" missed="0" covered="3"/></method>
                  </class>
                </package></report>
                """);
        CoverageImportService.CoverageImportReport ci = coverage.importCoverage(repo, cov.toString(), false, true);
        assertEquals(1, ci.testsMatched());
        assertTrue(ci.relationshipsWritten() >= 8, "every PaymentServiceTest test method x 2 covered methods");

        // commit 11 changes calculateTotal and TaxCalculator.taxFor(double)
        ImpactAnalysisResponse r = impact.analyze(repo, sample.commit(10), sample.commit(11), 5);
        TestRecommendation top = r.testRecommendations().get(0);
        assertEquals("CONFIRMED_COVERAGE", top.category());
        assertTrue(top.evidence().stream().anyMatch(e -> e.type().equals("JACOCO_COVERAGE") && e.confirmed()));
        assertTrue(r.risk().factors().stream().filter(f -> f.name().equals("BUG_FIX_HISTORY")).allMatch(f -> f.available() && f.rawValue() >= 2));
        Map<String, Object> summary = history.summary(repo, 10);
        assertTrue(((List<?>) summary.get("coChangePatterns")).size() > 0);
    }
}
