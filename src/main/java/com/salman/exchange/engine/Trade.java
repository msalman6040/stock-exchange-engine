package com.salman.exchange.engine;

/** One execution between an incoming (aggressor) order and a resting order, always at the resting order's price. */
public record Trade(long tradeId, String symbol, long buyOrderId, long sellOrderId, String buyTraderId,
                    String sellTraderId, long priceTicks, long quantity, Side aggressorSide, long timestamp) {

    public long notionalTicks() {
        return priceTicks * quantity;
    }
}
