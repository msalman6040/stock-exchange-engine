package com.salman.exchange.engine;

/**
 * A request to place an order. Prices are in ticks (cents) so the engine never does floating-point math.
 * For market orders {@code priceTicks} is ignored.
 */
public record OrderRequest(String traderId, String symbol, Side side, OrderType type, TimeInForce timeInForce,
                           long priceTicks, long quantity) {

    public static OrderRequest limit(String traderId, String symbol, Side side, long priceTicks, long quantity) {
        return new OrderRequest(traderId, symbol, side, OrderType.LIMIT, TimeInForce.GTC, priceTicks, quantity);
    }

    public static OrderRequest market(String traderId, String symbol, Side side, long quantity) {
        return new OrderRequest(traderId, symbol, side, OrderType.MARKET, TimeInForce.IOC, 0, quantity);
    }

    public OrderRequest withTimeInForce(TimeInForce tif) {
        return new OrderRequest(traderId, symbol, side, type, tif, priceTicks, quantity);
    }
}
