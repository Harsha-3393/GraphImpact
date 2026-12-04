package com.shop.discount;

import com.shop.order.Order;

/** 10% off for larger orders. */
public class SeasonalDiscountPolicy implements DiscountPolicy {
    private static final double THRESHOLD = 100.0;

    @Override
    public double apply(Order order, double amount) {
        if (amount <= THRESHOLD) {
            return amount;
        }
        double rate = order.getItems().size() > 3 ? 0.85 : 0.9;
        return amount * rate;
    }
}
