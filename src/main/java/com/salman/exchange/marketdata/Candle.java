package com.salman.exchange.marketdata;

/** OHLCV bar for one time bucket. Prices are in ticks. */
public record Candle(long startMillis, long open, long high, long low, long close, long volume) {

    Candle add(long price, long qty) {
        return new Candle(startMillis, open, Math.max(high, price), Math.min(low, price), price, volume + qty);
    }

    static Candle first(long startMillis, long price, long qty) {
        return new Candle(startMillis, price, price, price, price, qty);
    }
}
