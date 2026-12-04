package com.shop.payment;

/** Abstraction over an external payment provider. */
public interface PaymentGateway {
    boolean charge(String customerId, double amount);

    boolean refund(String customerId, double amount);
}
