package com.salman.exchange.engine;

/** A tradable symbol. {@code referencePriceTicks} anchors the price collar until the first trade. */
public record Instrument(String symbol, String name, long referencePriceTicks, long tickSizeTicks) {

    public Instrument {
        if (referencePriceTicks <= 0 || tickSizeTicks <= 0) {
            throw new IllegalArgumentException("Reference price and tick size must be positive");
        }
    }
}
