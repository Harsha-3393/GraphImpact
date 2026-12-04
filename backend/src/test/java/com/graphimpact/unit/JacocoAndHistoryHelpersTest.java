package com.graphimpact.unit;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.graph.SnapshotWorkspace;
import com.graphimpact.history.CommitClassifier;
import com.graphimpact.testrec.JacocoReportParser;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JacocoAndHistoryHelpersTest {
    @Test
    void parsesJvmDescriptors() {
        assertEquals(List.of("String", "int[]", "Order", "Inner"),
                JacocoReportParser.descriptorParams("(Ljava/lang/String;[ILcom/shop/order/Order;Lcom/x/Outer$Inner;)V"));
        assertEquals(List.of(), JacocoReportParser.descriptorParams("()V"));
        assertEquals(List.of("double", "long[][]"), JacocoReportParser.descriptorParams("(D[[J)Z"));
    }

    @Test
    void parsesJacocoXmlReport() {
        String xml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">
                <report name="com.shop.payment.PaymentServiceTest">
                  <package name="com/shop/payment">
                    <class name="com/shop/payment/PaymentService" sourcefilename="PaymentService.java">
                      <method name="calculateTotal" desc="(Lcom/shop/order/Order;)D" line="31">
                        <counter type="INSTRUCTION" missed="0" covered="20"/><counter type="LINE" missed="0" covered="5"/>
                      </method>
                      <method name="refund" desc="(Lcom/shop/payment/Payment;Ljava/lang/String;)Z" line="41">
                        <counter type="INSTRUCTION" missed="12" covered="0"/><counter type="LINE" missed="4" covered="0"/>
                      </method>
                      <method name="lambda$x$0" desc="()V" line="50"><counter type="LINE" missed="0" covered="1"/></method>
                    </class>
                  </package>
                </report>
                """;
        JacocoReportParser.Report r = JacocoReportParser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        assertEquals("com.shop.payment.PaymentServiceTest", r.name());
        assertEquals(1, r.coveredMethods().size());
        assertEquals("com.shop.payment.PaymentService#calculateTotal(Order)", r.coveredMethods().get(0).id());
    }

    @Test
    void classifiesBugFixCommits() {
        CommitClassifier c = new CommitClassifier(new GraphImpactProperties());
        assertTrue(c.isBugFix("Fix rounding bug in payment total"));
        assertTrue(c.isBugFix("Fixes #12: NPE on empty cart"));
        assertTrue(c.isBugFix("Hotfix for checkout"));
        assertTrue(c.isBugFix("resolves #44"));
        assertFalse(c.isBugFix("Add email notification after checkout"));
        assertFalse(c.isBugFix("Introduce prefix handling"), "substring 'fix' inside a word is not a fix");
    }

    @Test
    void derivesSourceRootsFromPackages() {
        Set<String> roots = SnapshotWorkspace.sourceRoots(Map.of(
                "src/main/java/com/shop/A.java", "package com.shop;\nclass A {}",
                "module-b/src/test/java/org/x/BTest.java", "package org.x; class BTest {}",
                "Default.java", "class Default {}",
                "weird/place/C.java", "package com.other; class C {}"));
        assertTrue(roots.contains("src/main/java"));
        assertTrue(roots.contains("module-b/src/test/java"));
        assertTrue(roots.contains("."));
        assertTrue(roots.contains("weird/place"));
    }
}
