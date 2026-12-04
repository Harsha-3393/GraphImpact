package com.shop.web;

import com.shop.discount.SeasonalDiscountPolicy;
import com.shop.inventory.InventoryService;
import com.shop.notification.EmailService;
import com.shop.order.InMemoryOrderRepository;
import com.shop.order.OrderItem;
import com.shop.order.OrderService;
import com.shop.payment.CardPaymentGateway;
import com.shop.payment.PaymentService;
import com.shop.payment.TaxCalculator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckoutControllerTest {
    private static CheckoutController controller() {
        InventoryService inventory = new InventoryService();
        inventory.restock("A", 5);
        OrderService orders = new OrderService(new InMemoryOrderRepository(), new PaymentService(new CardPaymentGateway(), new TaxCalculator(), new SeasonalDiscountPolicy()), inventory);
        return new CheckoutController(orders, new EmailService());
    }

    @Test
    void checkoutReturnsPaidStatus() {
        String result = controller().checkout("dave", List.of(new OrderItem("A", 15.0, 1)));
        assertTrue(result.endsWith(":PAID"));
    }

    @Test
    void unknownOrderIsNotFound() {
        assertEquals("NOT_FOUND", controller().orderStatus("nope"));
    }
}
