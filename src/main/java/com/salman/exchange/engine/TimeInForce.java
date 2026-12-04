package com.salman.exchange.engine;

public enum TimeInForce {
    /** Good 'til cancelled: any unfilled quantity rests on the book. */
    GTC,
    /** Immediate or cancel: fill what is possible now, cancel the rest. */
    IOC,
    /** Fill or kill: fill the whole quantity immediately or do nothing at all. */
    FOK
}
