package com.shop.payment;

import java.util.ArrayList;
import java.util.List;

/** Card payments through Stripe (simulated). */
public class StripeGateway implements PaymentGateway {
    private final List<String> ledger = new ArrayList<>();

    @Override
    public boolean charge(String customerId, double amount) {
        if (customerId == null || amount <= 0) {
            return false;
        }
        ledger.add("CHARGE " + customerId + " " + amount);
        return true;
    }

    @Override
    public boolean refund(String customerId, double amount) {
        if (customerId == null || amount <= 0) {
            return false;
        }
        ledger.add("REFUND " + customerId + " " + amount);
        return true;
    }

    public List<String> getLedger() {
        return ledger;
    }
}
