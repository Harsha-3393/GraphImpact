package com.shop.order;

import com.shop.payment.Payment;
import com.shop.payment.PaymentService;

import java.util.List;
import java.util.Optional;

/** Creates and pays orders. */
public class OrderService {
    private final OrderRepository repository;
    private final PaymentService paymentService;
    private int sequence;

    public OrderService(OrderRepository repository, PaymentService paymentService) {
        this.repository = repository;
        this.paymentService = paymentService;
    }

    public Order createOrder(String customerId, List<OrderItem> items) {
        Order order = new Order("ORD-" + (++sequence), customerId);
        for (OrderItem item : items) {
            order.addItem(item);
        }
        validate(order);
        Payment payment = paymentService.processPayment(order);
        order.setStatus(payment.isSuccessful() ? "PAID" : "PAYMENT_FAILED");
        repository.save(order);
        return order;
    }

    public Optional<Order> findOrder(String id) {
        return repository.findById(id);
    }

    private void validate(Order order) {
        if (order.getItems().isEmpty()) {
            throw new IllegalArgumentException("Order must contain at least one item");
        }
    }
}
