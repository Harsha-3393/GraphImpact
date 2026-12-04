package com.shop.payment;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TaxCalculatorTest {
    private final TaxCalculator calculator = new TaxCalculator();

    @Test
    void defaultRateIsApplied() {
        assertEquals(18.0, calculator.taxFor(100.0), 0.001);
    }

    @Test
    void exemptRegionPaysNoTax() {
        assertEquals(0.0, calculator.taxFor(100.0, "EXEMPT"), 0.001);
    }
}
