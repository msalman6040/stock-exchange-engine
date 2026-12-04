package com.salman.exchange.marketdata;

/**
 * Session statistics for one symbol. {@code vwapTicks} is the volume-weighted average price;
 * {@code changeBasisPoints} is the move from the reference price in hundredths of a percent.
 */
public record Ticker(String symbol, long lastTicks, long openTicks, long highTicks, long lowTicks, long volume,
                     long tradeCount, long vwapTicks, long referenceTicks, long changeBasisPoints) {
}
