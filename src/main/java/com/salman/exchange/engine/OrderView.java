package com.salman.exchange.engine;

/** Immutable snapshot of an order, safe to hand to other threads. */
public record OrderView(long orderId, String traderId, String symbol, Side side, OrderType type,
                        TimeInForce timeInForce, long priceTicks, long quantity, long filledQuantity,
                        long remainingQuantity, OrderStatus status, long timestamp) {
}
