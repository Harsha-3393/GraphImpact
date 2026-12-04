package com.shop.payment;

import com.shop.discount.SeasonalDiscountPolicy;
import com.shop.order.Order;
import com.shop.order.OrderItem;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentServiceTest {
    private final PaymentService service = new PaymentService(new CardPaymentGateway(), new TaxCalculator(), new SeasonalDiscountPolicy());

    private static Order order(double price) {
        Order order = new Order("O-1", "bob");
        order.addItem(new OrderItem("SKU", price, 1));
        return order;
    }

    @Test
    void calculateTotalAddsTax() {
        assertEquals(59.0, service.calculateTotal(order(50.0)), 0.001);
    }

    @Test
    void processPaymentChargesGateway() {
        Payment payment = service.processPayment(order(10.0));
        assertTrue(payment.isSuccessful());
    }

    @Test
    void calculateTotalRoundsToCents() {
        assertEquals(12.98, service.calculateTotal(order(11.0)), 0.0001);
    }

    @Test
    void processPaymentAcceptsNullCoupon() {
        Payment payment = service.processPayment(order(10.0), null);
        assertTrue(payment.isSuccessful());
    }
}
