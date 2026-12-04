package com.salman.exchange.engine;

/** Receives engine output. Callbacks run on the engine thread, so implementations must be quick and must not block. */
public interface EngineListener {

    default void onTrade(Trade trade) {
    }

    default void onOrderUpdate(OrderView order) {
    }

    default void onBookChanged(String symbol) {
    }
}
