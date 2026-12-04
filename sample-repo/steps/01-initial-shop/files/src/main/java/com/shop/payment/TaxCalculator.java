package com.shop.payment;

/** Computes sales tax. */
public class TaxCalculator {
    private static final double DEFAULT_RATE = 0.18;

    public double taxFor(double amount) {
        return amount * DEFAULT_RATE;
    }

    public double taxFor(double amount, String region) {
        if ("EXEMPT".equals(region)) {
            return 0;
        }
        return taxFor(amount);
    }
}
