package com.salman.exchange.engine;

import java.util.ArrayDeque;
import java.util.Iterator;

/** All resting orders at one price, in arrival order (time priority). */
final class PriceLevel {

    private final long priceTicks;
    private final ArrayDeque<Order> orders = new ArrayDeque<>();
    private long totalQuantity;

    PriceLevel(long priceTicks) {
        this.priceTicks = priceTicks;
    }

    void add(Order order) {
        orders.addLast(order);
        totalQuantity += order.remaining();
    }

    Order head() {
        return orders.peekFirst();
    }

    void reduce(long qty) {
        totalQuantity -= qty;
    }

    void removeHead() {
        orders.pollFirst();
    }

    boolean remove(Order order) {
        if (orders.remove(order)) {
            totalQuantity -= order.remaining();
            return true;
        }
        return false;
    }

    Iterator<Order> iterator() {
        return orders.iterator();
    }

    boolean isEmpty() {
        return orders.isEmpty();
    }

    long priceTicks() { return priceTicks; }
    long totalQuantity() { return totalQuantity; }
    int orderCount() { return orders.size(); }
}
