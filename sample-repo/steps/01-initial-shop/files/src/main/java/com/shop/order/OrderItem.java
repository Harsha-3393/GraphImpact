package com.shop.order;

/** One line of an order. */
public class OrderItem {
    private final String sku;
    private final double price;
    private final int quantity;

    public OrderItem(String sku, double price, int quantity) {
        this.sku = sku;
        this.price = price;
        this.quantity = quantity;
    }

    public String getSku() {
        return sku;
    }

    public int getQuantity() {
        return quantity;
    }

    public double lineTotal() {
        return price * quantity;
    }
}
