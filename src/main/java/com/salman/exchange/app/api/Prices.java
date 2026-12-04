package com.salman.exchange.app.api;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Converts between dollar amounts on the API and integer cents (ticks) inside the engine. */
public final class Prices {

    private Prices() {
    }

    public static long toTicks(BigDecimal price) {
        if (price == null) {
            return 0;
        }
        if (price.stripTrailingZeros().scale() > 2) {
            throw new InvalidOrderException("Price can have at most 2 decimal places");
        }
        try {
            return price.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
        } catch (ArithmeticException e) {
            throw new InvalidOrderException("Price is out of range");
        }
    }

    public static BigDecimal toDecimal(long ticks) {
        return BigDecimal.valueOf(ticks, 2);
    }
}
