package com.shop.order;

import java.util.Optional;

/** Persistence port for orders. */
public interface OrderRepository {
    void save(Order order);

    Optional<Order> findById(String id);
}
