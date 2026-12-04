package com.shop.web;

import com.shop.notification.EmailService;
import com.shop.order.Order;
import com.shop.order.OrderItem;
import com.shop.order.OrderService;

import java.util.List;

/** HTTP-facing checkout endpoint (framework-free for the sample). */
public class CheckoutController {
    private final OrderService orderService;
    private final EmailService emailService;

    public CheckoutController(OrderService orderService, EmailService emailService) {
        this.orderService = orderService;
        this.emailService = emailService;
    }

    public String checkout(String customerId, List<OrderItem> items) {
        Order order = orderService.createOrder(customerId, items);
        if ("PAID".equals(order.getStatus())) {
            emailService.sendOrderConfirmation(customerId, order.getId());
        }
        return order.getId() + ":" + order.getStatus();
    }

    public String orderStatus(String orderId) {
        return orderService.findOrder(orderId).map(Order::getStatus).orElse("NOT_FOUND");
    }
}
