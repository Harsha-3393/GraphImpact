package com.shop.notification;

import java.util.ArrayList;
import java.util.List;

/** Sends customer e-mails (recorded in memory for the sample). */
public class EmailService {
    private final List<String> sent = new ArrayList<>();

    public void sendOrderConfirmation(String customerId, String orderId) {
        sent.add("To " + customerId + ": order " + orderId + " confirmed");
    }

    public List<String> getSent() {
        return sent;
    }
}
