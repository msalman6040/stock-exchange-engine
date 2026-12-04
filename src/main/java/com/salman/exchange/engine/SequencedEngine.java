package com.salman.exchange.engine;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Puts the {@link MatchingEngine} behind a single writer thread. Any number of threads (HTTP requests, bots,
 * benchmark clients) can submit concurrently; their commands are queued and applied one at a time, in arrival
 * order. That total order is the "sequence" of the exchange, and it is why the engine itself needs no locks.
 *
 * <p>Timestamps are taken on the writer thread, so they never go backwards in sequence order.
 */
public final class SequencedEngine implements AutoCloseable {

    private final MatchingEngine engine;
    private final Clock clock;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "matching-engine");
        t.setDaemon(true);
        return t;
    });

    public SequencedEngine(MatchingEngine engine, Clock clock) {
        this.engine = engine;
        this.clock = clock;
    }

    public CompletableFuture<MatchResult> submit(OrderRequest request) {
        return CompletableFuture.supplyAsync(() -> engine.submit(request, clock.millis()), writer);
    }

    public CompletableFuture<Optional<OrderView>> cancel(String symbol, long orderId, String traderId) {
        return CompletableFuture.supplyAsync(() -> engine.cancel(symbol, orderId, traderId, clock.millis()), writer);
    }

    /** Runs a read on the writer thread, so it sees a consistent state between two commands. */
    public <T> CompletableFuture<T> query(Function<MatchingEngine, T> query) {
        return CompletableFuture.supplyAsync(() -> query.apply(engine), writer);
    }

    public CompletableFuture<BookSnapshot> snapshot(String symbol, int depth) {
        return query(e -> e.snapshot(symbol, depth));
    }

    public CompletableFuture<List<OrderView>> openOrders(String traderId) {
        return query(e -> e.openOrders(traderId));
    }

    @Override
    public void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException e) {
            writer.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
