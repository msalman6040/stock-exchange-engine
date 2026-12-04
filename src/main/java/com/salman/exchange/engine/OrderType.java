package com.salman.exchange.engine;

public enum OrderType {
    /** Executes at the stated price or better; the remainder may rest on the book. */
    LIMIT,
    /** Executes immediately at the best available prices; never rests on the book. */
    MARKET
}
