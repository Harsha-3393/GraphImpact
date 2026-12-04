package com.shop.order;

import com.shop.discount.SeasonalDiscountPolicy;
import com.shop.inventory.InventoryService;
import com.shop.payment.CardPaymentGateway;
import com.shop.payment.PaymentService;
import com.shop.payment.TaxCalculator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OrderServiceTest {
    private final InventoryService inventory = new InventoryService();

    {
        inventory.restock("A", 5);
    }

    private final OrderService service = new OrderService(new InMemoryOrderRepository(), new PaymentService(new CardPaymentGateway(), new TaxCalculator(), new SeasonalDiscountPolicy()), inventory);

    @Test
    void createOrderMarksPaid() {
        Order order = service.createOrder("carol", List.of(new OrderItem("A", 20.0, 1)));
        assertEquals("PAID", order.getStatus());
    }

    @Test
    void createOrderRejectsEmptyOrders() {
        assertThrows(IllegalArgumentException.class, () -> service.createOrder("carol", List.of()));
    }

    @Test
    void createOrderFailsWhenOutOfStock() {
        Order order = service.createOrder("carol", List.of(new OrderItem("A", 20.0, 50)));
        assertEquals("OUT_OF_STOCK", order.getStatus());
    }
}
