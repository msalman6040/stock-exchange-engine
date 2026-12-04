package com.salman.exchange.engine;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SequencedEngineTest {

    @Test
    void concurrentProducersAreSerializedWithoutLosingOrCorruptingAnything() throws Exception {
        MatchingEngine engine = new MatchingEngine(List.of(new Instrument("ACME", "Acme", 10_000, 1)));
        int threads = 8;
        int perThread = 2_000;
        ConcurrentLinkedQueue<MatchResult> results = new ConcurrentLinkedQueue<>();

        try (SequencedEngine sequenced = new SequencedEngine(engine, Clock.systemUTC())) {
            CountDownLatch start = new CountDownLatch(1);
            List<Thread> workers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int seed = t;
                Thread worker = new Thread(() -> {
                    SplittableRandom rnd = new SplittableRandom(seed);
                    List<CompletableFuture<MatchResult>> mine = new ArrayList<>();
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                    for (int i = 0; i < perThread; i++) {
                        Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
                        mine.add(sequenced.submit(OrderRequest.limit("T" + seed, "ACME", side,
                                9_990 + rnd.nextInt(21), 1 + rnd.nextInt(100))));
                    }
                    mine.forEach(f -> results.add(f.join()));
                });
                workers.add(worker);
                worker.start();
            }
            start.countDown();
            for (Thread worker : workers) {
                worker.join();
            }

            assertEquals(threads * perThread, results.size());
            Set<Long> ids = new HashSet<>();
            long buyFills = 0;
            long sellFills = 0;
            long tradeQty = 0;
            for (MatchResult r : results) {
                assertTrue(r.accepted());
                ids.add(r.order().orderId());
                if (r.order().side() == Side.BUY) {
                    buyFills += r.order().filledQuantity();
                } else {
                    sellFills += r.order().filledQuantity();
                }
                tradeQty += r.trades().stream().mapToLong(Trade::quantity).sum();
            }
            assertEquals(threads * perThread, ids.size());
            // Each result is the order's state when it arrived, so its fills are exactly the trades it took
            // as the aggressor; fills it receives later while resting show up in the other order's result.
            assertEquals(tradeQty, buyFills + sellFills);
            assertEquals(engine.tradeCount(), results.stream().mapToLong(r -> r.trades().size()).sum());

            sequenced.query(e -> {
                e.book("ACME").checkInvariants();
                return null;
            }).join();
        }
    }
}
