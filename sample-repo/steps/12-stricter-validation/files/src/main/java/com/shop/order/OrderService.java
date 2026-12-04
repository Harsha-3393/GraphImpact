package com.shop.order;

import com.shop.inventory.InventoryService;
import com.shop.payment.Payment;
import com.shop.payment.PaymentService;

import java.util.List;
import java.util.Optional;

/** Creates and pays orders. */
public class OrderService {
    private final OrderRepository repository;
    private final PaymentService paymentService;
    private final InventoryService inventory;
    private int sequence;

    public OrderService(OrderRepository repository, PaymentService paymentService, InventoryService inventory) {
        this.repository = repository;
        this.paymentService = paymentService;
        this.inventory = inventory;
    }

    public Order createOrder(String customerId, List<OrderItem> items) {
        Order order = new Order("ORD-" + (++sequence), customerId);
        for (OrderItem item : items) {
            order.addItem(item);
        }
        validate(order);
        for (OrderItem item : order.getItems()) {
            if (!inventory.isAvailable(item.getSku(), item.getQuantity())) {
                order.setStatus("OUT_OF_STOCK");
                return order;
            }
        }
        for (OrderItem item : order.getItems()) {
            if (!inventory.reserve(item.getSku(), item.getQuantity())) {
                order.setStatus("OUT_OF_STOCK");
                return order;
            }
        }
        Payment payment = paymentService.processPayment(order);
        order.setStatus(payment.isSuccessful() ? "PAID" : "PAYMENT_FAILED");
        repository.save(order);
        return order;
    }

    public Optional<Order> findOrder(String id) {
        return repository.findById(id);
    }

    private void validate(Order order) {
        if (order.getCustomerId() == null || order.getCustomerId().isBlank()) {
            throw new IllegalArgumentException("Order must have a customer");
        }
        if (order.getItems().isEmpty()) {
            throw new IllegalArgumentException("Order must contain at least one item");
        }
        for (OrderItem item : order.getItems()) {
            if (item.getQuantity() <= 0) {
                throw new IllegalArgumentException("Quantity must be positive for " + item.getSku());
            }
        }
    }
}
