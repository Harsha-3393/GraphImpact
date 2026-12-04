package com.shop.payment;

/** Result of charging an order. */
public class Payment {
    private final String orderId;
    private final double amount;
    private final boolean successful;

    public Payment(String orderId, double amount, boolean successful) {
        this.orderId = orderId;
        this.amount = amount;
        this.successful = successful;
    }

    public String getOrderId() {
        return orderId;
    }

    public double getAmount() {
        return amount;
    }

    public boolean isSuccessful() {
        return successful;
    }
}
