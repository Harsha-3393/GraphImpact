package com.graphimpact.unit;

import com.graphimpact.source.ParsedFile;
import com.graphimpact.source.ParsedMethod;
import com.graphimpact.source.SourceAnalysisService;
import com.graphimpact.support.TestSupport;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceAnalysisServiceTest {
    private final SourceAnalysisService service = TestSupport.sourceAnalysis(TestSupport.properties());

    private static final String SRC = """
            package com.acme;

            import java.util.List;

            public class Billing {
                private static final double RATE = 0.2;
                private int counter;

                public Billing() { }

                public double total(List<Double> amounts) {
                    double t = 0;
                    for (double a : amounts) {
                        if (a > 0 && a < 1000) { t += a; }
                    }
                    return t * (1 + RATE);
                }

                public double total(double a, String... codes) { return a; }

                static class Line {
                    void print() { System.out.println("x"); }
                }

                void anon() {
                    Runnable r = new Runnable() { public void run() { counter++; } };
                }
            }
            """;

    @Test
    void extractsIdentitiesDistinguishingOverloadsAndNestedTypes() {
        ParsedFile f = service.parse("src/main/java/com/acme/Billing.java", SRC);
        Map<String, ParsedMethod> m = f.methods().stream().collect(Collectors.toMap(ParsedMethod::id, Function.identity()));
        assertTrue(m.containsKey("com.acme.Billing#<init>()"));
        assertTrue(m.containsKey("com.acme.Billing#total(List)"));
        assertTrue(m.containsKey("com.acme.Billing#total(double,String[])"));
        assertTrue(m.containsKey("com.acme.Billing.Line#print()"));
        assertTrue(m.containsKey("com.acme.Billing#anon()"));
        assertFalse(m.keySet().stream().anyMatch(k -> k.contains("run()")), "anonymous class methods are not graph nodes");
        assertEquals(2, f.classes().size());
        assertEquals("com.acme", f.packageName());
        assertFalse(f.testFile());
    }

    @Test
    void computesCyclomaticComplexity() {
        ParsedFile f = service.parse("Billing.java", SRC);
        ParsedMethod total = f.methods().stream().filter(x -> x.id().endsWith("total(List)")).findFirst().orElseThrow();
        // 1 + for + if + && = 4
        assertEquals(4, total.complexity());
    }

    @Test
    void bodyHashIgnoresCommentsAndFormattingButNotLogic() {
        String a = "class A { int f(int x) { return x + 1; } }";
        String b = "class A {\n  // explanation\n  int f(int x) {\n      /* c */ return x + 1;\n  }\n}";
        String c = "class A { int f(int x) { return x + 2; } }";
        String ha = service.parse("A.java", a).methods().get(0).bodyHash();
        assertEquals(ha, service.parse("A.java", b).methods().get(0).bodyHash());
        assertNotEquals(ha, service.parse("A.java", c).methods().get(0).bodyHash());
    }

    @Test
    void detectsTestsEntryPointsAndFieldReferences() {
        String test = """
                package com.acme;
                import org.junit.jupiter.api.Test;
                class BillingTest {
                    @Test void totals() { new Billing().total(1.0); }
                    void helper() { }
                }
                """;
        ParsedFile tf = service.parse("src/test/java/com/acme/BillingTest.java", test);
        assertTrue(tf.testFile());
        assertTrue(tf.methods().stream().filter(x -> x.name().equals("totals")).findFirst().orElseThrow().testMethod());
        assertFalse(tf.methods().stream().filter(x -> x.name().equals("helper")).findFirst().orElseThrow().testMethod());

        String ctrl = """
                package com.acme.web;
                public class OrderController {
                    private final String prefix = "o-";
                    public String show(String id) { return prefix + id; }
                    private void internal() { }
                    public static void main(String[] args) { }
                }
                """;
        ParsedFile cf = service.parse("src/main/java/com/acme/web/OrderController.java", ctrl);
        Map<String, ParsedMethod> m = cf.methods().stream().collect(Collectors.toMap(ParsedMethod::name, Function.identity()));
        assertTrue(m.get("show").entryPoint());
        assertFalse(m.get("internal").entryPoint());
        assertTrue(m.get("main").entryPoint());
        assertTrue(m.get("show").referencedNames().contains("prefix"));
        assertTrue(cf.classes().get(0).memberHashes().containsKey("prefix"));
    }

    @Test
    void reportsParseProblemsInsteadOfFailing() {
        ParsedFile f = service.parse("Broken.java", "class Broken { void x( { }");
        assertFalse(f.problems().isEmpty());
    }

    @Test
    void testPathDetection() {
        assertTrue(SourceAnalysisService.isTestPath("src/test/java/a/B.java"));
        assertTrue(SourceAnalysisService.isTestPath("module/src/test/java/a/B.java"));
        assertFalse(SourceAnalysisService.isTestPath("src/main/java/a/B.java"));
    }
}
