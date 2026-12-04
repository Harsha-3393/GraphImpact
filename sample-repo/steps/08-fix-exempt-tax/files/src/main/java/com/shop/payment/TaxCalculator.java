package com.shop.payment;

/** Computes sales tax. */
public class TaxCalculator {
    private static final double DEFAULT_RATE = 0.18;

    public double taxFor(double amount) {
        double tax = amount * DEFAULT_RATE;
        return Math.round(tax * 100.0) / 100.0;
    }

    public double taxFor(double amount, String region) {
        if (region != null && region.equalsIgnoreCase("EXEMPT")) {
            return 0;
        }
        return taxFor(amount);
    }
}
