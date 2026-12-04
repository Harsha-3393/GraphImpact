package com.graphimpact.unit;

import com.graphimpact.common.MethodIds;
import com.graphimpact.common.TypeNames;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TypeNamesTest {
    @Test
    void astAndResolvedFormsNormaliseToTheSameName() {
        assertEquals("List", TypeNames.simpleErasure("List<Order>"));
        assertEquals("List", TypeNames.simpleErasure("java.util.List<com.shop.order.Order>"));
        assertEquals("Entry", TypeNames.simpleErasure("Map.Entry<K, V>"));
        assertEquals("Entry", TypeNames.simpleErasure("java.util.Map.Entry<java.lang.String, java.lang.Integer>"));
        assertEquals("String[]", TypeNames.simpleErasure("String..."));
        assertEquals("String[]", TypeNames.simpleErasure("java.lang.String[]"));
        assertEquals("int[][]", TypeNames.simpleErasure("int[][]"));
        assertEquals("Map", TypeNames.simpleErasure("Map<String, List<Map<String, Integer>>>"));
        assertEquals("Inner", TypeNames.simpleErasure("com.x.Outer$Inner"));
    }

    @Test
    void methodIdentityHelpers() {
        String id = MethodIds.of("com.shop.payment.PaymentService", "processPayment", List.of("Order", "String"));
        assertEquals("com.shop.payment.PaymentService#processPayment(Order,String)", id);
        assertEquals("com.shop.payment.PaymentService", MethodIds.classOf(id));
        assertEquals("processPayment", MethodIds.nameOf(id));
        assertEquals("PaymentService.processPayment(Order,String)", MethodIds.shortLabel(id));
        assertEquals("new Order(String,String)", MethodIds.shortLabel("com.shop.order.Order#<init>(String,String)"));
        assertEquals(id, MethodIds.localId(MethodIds.uid("repo-1", id)));
        assertEquals("com.shop.payment", TypeNames.packageOf("com.shop.payment.PaymentService"));
        assertEquals("com.shop", TypeNames.packageOf("com.shop.Outer.Inner"));
    }
}
