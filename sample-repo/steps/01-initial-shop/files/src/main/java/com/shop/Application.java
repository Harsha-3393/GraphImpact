package com.shop;

import com.shop.order.InMemoryOrderRepository;
import com.shop.order.OrderItem;
import com.shop.order.OrderService;
import com.shop.payment.PaymentService;
import com.shop.payment.StripeGateway;
import com.shop.payment.TaxCalculator;
import com.shop.web.CheckoutController;

import java.util.List;

/** Wires the sample application together. */
public class Application {
    public static void main(String[] args) {
        OrderService orders = new OrderService(new InMemoryOrderRepository(), new PaymentService(new StripeGateway(), new TaxCalculator()));
        CheckoutController controller = new CheckoutController(orders);
        System.out.println(controller.checkout("alice", List.of(new OrderItem("BOOK-1", 25.0, 2))));
    }
}
