package com.shop;

import com.shop.discount.SeasonalDiscountPolicy;
import com.shop.inventory.InventoryService;
import com.shop.notification.EmailService;
import com.shop.order.InMemoryOrderRepository;
import com.shop.order.OrderItem;
import com.shop.order.OrderService;
import com.shop.payment.CardPaymentGateway;
import com.shop.payment.PaymentService;
import com.shop.payment.TaxCalculator;
import com.shop.web.CheckoutController;

import java.util.List;

/** Wires the sample application together. */
public class Application {
    public static void main(String[] args) {
        InventoryService inventory = new InventoryService();
        inventory.restock("BOOK-1", 10);
        OrderService orders = new OrderService(new InMemoryOrderRepository(), new PaymentService(new CardPaymentGateway(), new TaxCalculator(), new SeasonalDiscountPolicy()), inventory);
        CheckoutController controller = new CheckoutController(orders, new EmailService());
        System.out.println(controller.checkout("alice", List.of(new OrderItem("BOOK-1", 25.0, 2))));
    }
}
