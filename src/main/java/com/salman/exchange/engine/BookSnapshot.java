package com.salman.exchange.engine;

import java.util.List;

/** Aggregated depth (price, total quantity, order count) for the top N levels of each side. */
public record BookSnapshot(String symbol, List<BookLevel> bids, List<BookLevel> asks, long lastTradePriceTicks) {

    public Long bestBid() {
        return bids.isEmpty() ? null : bids.get(0).priceTicks();
    }

    public Long bestAsk() {
        return asks.isEmpty() ? null : asks.get(0).priceTicks();
    }
}
