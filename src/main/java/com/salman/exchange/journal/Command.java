package com.salman.exchange.journal;

import com.salman.exchange.engine.OrderRequest;

/** An accepted input to the engine. Replaying the same commands in the same order rebuilds the same state. */
public sealed interface Command permits Command.NewOrder, Command.Cancel {

    long timestamp();

    record NewOrder(OrderRequest request, long timestamp) implements Command {
    }

    record Cancel(String symbol, long orderId, String traderId, long timestamp) implements Command {
    }
}
