package com.shop.discount;

import com.shop.order.Order;

/** Strategy for price reductions. */
public interface DiscountPolicy {
    double apply(Order order, double amount);
}
