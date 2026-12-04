package com.salman.exchange.engine;

import java.util.List;

/**
 * What happened to an incoming order: its final state, the trades it produced, and a reason if the order was
 * rejected or some quantity was cancelled instead of resting.
 */
public record MatchResult(OrderView order, List<Trade> trades, String reason) {

    public static MatchResult rejected(OrderRequest request, String reason, long timestamp) {
        OrderView view = new OrderView(0, request.traderId(), request.symbol(), request.side(), request.type(),
                request.timeInForce(), request.priceTicks(), request.quantity(), 0, 0, OrderStatus.REJECTED, timestamp);
        return new MatchResult(view, List.of(), reason);
    }

    public boolean accepted() {
        return order.status() != OrderStatus.REJECTED;
    }

    public boolean rested() {
        return order.status().isOpen();
    }

    public long filledQuantity() {
        return order.filledQuantity();
    }
}
