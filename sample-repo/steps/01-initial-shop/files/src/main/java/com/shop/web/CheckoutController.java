package com.shop.web;

import com.shop.order.Order;
import com.shop.order.OrderItem;
import com.shop.order.OrderService;

import java.util.List;

/** HTTP-facing checkout endpoint (framework-free for the sample). */
public class CheckoutController {
    private final OrderService orderService;

    public CheckoutController(OrderService orderService) {
        this.orderService = orderService;
    }

    public String checkout(String customerId, List<OrderItem> items) {
        Order order = orderService.createOrder(customerId, items);
        return order.getId() + ":" + order.getStatus();
    }

    public String orderStatus(String orderId) {
        return orderService.findOrder(orderId).map(Order::getStatus).orElse("NOT_FOUND");
    }
}
