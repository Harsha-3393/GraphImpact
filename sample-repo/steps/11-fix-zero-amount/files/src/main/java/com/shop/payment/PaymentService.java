package com.shop.payment;

import com.shop.discount.DiscountPolicy;
import com.shop.order.Order;

/** Charges orders through a payment gateway. */
public class PaymentService {
    private final PaymentGateway gateway;
    private final TaxCalculator taxCalculator;
    private final DiscountPolicy discountPolicy;

    public PaymentService(PaymentGateway gateway, TaxCalculator taxCalculator, DiscountPolicy discountPolicy) {
        this.gateway = gateway;
        this.taxCalculator = taxCalculator;
        this.discountPolicy = discountPolicy;
    }

    public Payment processPayment(Order order) {
        return processPayment(order, null);
    }

    public Payment processPayment(Order order, String couponCode) {
        double total = calculateTotal(order);
        if (couponCode != null && couponCode.startsWith("SAVE")) {
            total = total * 0.9;
        }
        boolean ok = gateway.charge(order.getCustomerId(), total);
        return new Payment(order.getId(), total, ok);
    }

    public double calculateTotal(Order order) {
        double subtotal = order.subtotal();
        if (subtotal <= 0) {
            return 0;
        }
        double discounted = discountPolicy.apply(order, subtotal);
        double total = discounted + taxCalculator.taxFor(discounted, order.getRegion());
        return Math.round(total * 100.0) / 100.0;
    }

    public boolean refund(Payment payment, String customerId) {
        if (!payment.isSuccessful()) {
            return false;
        }
        return gateway.refund(customerId, payment.getAmount());
    }
}
