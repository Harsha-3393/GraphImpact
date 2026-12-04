package com.graphimpact.unit;

import com.graphimpact.git.FileChange;
import com.graphimpact.git.FileChangeType;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.impact.MethodDiffService;
import com.graphimpact.model.MethodChange;
import com.graphimpact.model.MethodDiffResult;
import com.graphimpact.support.SampleRepositoryBuilder;
import com.graphimpact.support.TestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MethodDiffServiceTest {
    private final MethodDiffService diff = new MethodDiffService(new GitAnalysisService(), TestSupport.sourceAnalysis(TestSupport.properties()));

    private static String type(MethodDiffResult r, String id) {
        return r.methods().stream().filter(m -> m.id().equals(id)).map(MethodChange::changeType).findFirst().orElse("UNCHANGED");
    }

    @Test
    void classifiesAddedModifiedDeletedAndFieldDependencies() {
        String before = """
                package p;
                class C {
                    private int limit = 10;
                    int a() { return 1; }
                    int b() { return limit; }
                    int c() { return 3; }
                    int d(int x) { return x; }
                }
                """;
        String after = """
                package p;
                class C {
                    private int limit = 20;
                    // comment only change below must not count
                    int a() { /* same */ return 1; }
                    int b() { return limit; }
                    int c() { return 4; }
                    int d(long x) { return (int) x; }
                    int e() { return 5; }
                }
                """;
        MethodDiffResult r = diff.diffContents("b", "t", List.of(new FileChange(FileChangeType.MODIFIED, "C.java", "C.java")),
                Map.of("C.java", before), Map.of("C.java", after));
        assertEquals("UNCHANGED", type(r, "p.C#a()"));
        assertEquals("FIELD_DEPENDENCY", type(r, "p.C#b()"));
        assertEquals("MODIFIED", type(r, "p.C#c()"));
        assertEquals("DELETED", type(r, "p.C#d(int)"));
        assertEquals("ADDED", type(r, "p.C#d(long)"));
        assertEquals("ADDED", type(r, "p.C#e()"));
        MethodChange added = r.methods().stream().filter(m -> m.id().equals("p.C#d(long)")).findFirst().orElseThrow();
        assertEquals("p.C#d(int)", added.relatedId(), "signature change is linked");
        assertTrue(r.files().get(0).changedMembers().contains("C.limit"));
    }

    @Test
    void movedClassIsNotReportedAsDeleteAndAdd() {
        String src = "package p; class Moved { int x() { return 1; } }";
        MethodDiffResult r = diff.diffContents("b", "t", List.of(new FileChange(FileChangeType.RENAMED, "old/Moved.java", "new/Moved.java")),
                Map.of("old/Moved.java", src), Map.of("new/Moved.java", src));
        assertTrue(r.methods().isEmpty());
    }

    @Test
    void realCommitOfSampleRepository(@TempDir Path tmp) throws Exception {
        SampleRepositoryBuilder.SampleRepo repo = SampleRepositoryBuilder.build(tmp.resolve("shop"));
        MethodDiffResult r = diff.diff(repo.path().toString(), repo.commit(4), repo.commit(5));
        assertEquals("MODIFIED", type(r, "com.shop.payment.PaymentService#processPayment(Order)"));
        assertEquals("MODIFIED", type(r, "com.shop.payment.PaymentService#processPayment(Order,String)"));
        assertEquals("ADDED", type(r, "com.shop.payment.PaymentServiceTest#processPaymentAcceptsNullCoupon()"));
        assertTrue(r.methods().stream().filter(m -> m.id().contains("PaymentServiceTest")).allMatch(MethodChange::testMethod));
    }
}
