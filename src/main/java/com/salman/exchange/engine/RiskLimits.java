package com.salman.exchange.engine;

/**
 * Pre-trade checks applied to every order before it can reach the book.
 *
 * @param maxOrderQuantity largest quantity accepted in one order ("fat finger" check)
 * @param priceCollarPercent a limit price further than this from the reference price is rejected
 */
public record RiskLimits(long maxOrderQuantity, int priceCollarPercent) {

    public static final RiskLimits DEFAULT = new RiskLimits(100_000, 20);
}
