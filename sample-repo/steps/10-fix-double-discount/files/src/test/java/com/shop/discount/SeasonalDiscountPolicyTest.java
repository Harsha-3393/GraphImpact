package com.shop.discount;

import com.shop.order.Order;
import com.shop.order.OrderItem;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SeasonalDiscountPolicyTest {
    @Test
    void largeOrdersGetTenPercentOff() {
        Order order = new Order("O", "c");
        order.addItem(new OrderItem("X", 200.0, 1));
        assertEquals(180.0, new SeasonalDiscountPolicy().apply(order, 200.0), 0.001);
    }

    @Test
    void discountIsAppliedOnlyOnce() {
        Order order = new Order("O", "c");
        for (int i = 0; i < 4; i++) {
            order.addItem(new OrderItem("X" + i, 50.0, 1));
        }
        assertEquals(170.0, new SeasonalDiscountPolicy().apply(order, 200.0), 0.001);
    }
}
