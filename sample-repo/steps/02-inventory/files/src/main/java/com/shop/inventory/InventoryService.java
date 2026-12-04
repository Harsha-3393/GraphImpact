package com.shop.inventory;

import java.util.HashMap;
import java.util.Map;

/** Tracks stock levels and reservations. */
public class InventoryService {
    private final Map<String, Integer> stock = new HashMap<>();

    public void restock(String sku, int quantity) {
        stock.merge(sku, quantity, Integer::sum);
    }

    public boolean reserve(String sku, int quantity) {
        int available = stock.getOrDefault(sku, 0);
        if (available < quantity) {
            return false;
        }
        stock.put(sku, available - quantity);
        return true;
    }

    public int available(String sku) {
        return stock.getOrDefault(sku, 0);
    }
}
