package com.salman.exchange.bench;

import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.MatchingEngine;
import com.salman.exchange.engine.OrderRequest;
import com.salman.exchange.engine.OrderType;
import com.salman.exchange.engine.RiskLimits;
import com.salman.exchange.engine.SequencedEngine;
import com.salman.exchange.engine.Side;
import com.salman.exchange.engine.TimeInForce;
import com.salman.exchange.journal.CommandJournal;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

/**
 * Measures the matching engine with a realistic random order flow: mostly limit orders near the touch,
 * some marketable orders and some IOCs.
 *
 * <pre>
 * mvn -q package -DskipTests
 * java -cp target/classes com.salman.exchange.bench.EngineBenchmark [orders]
 * </pre>
 * Plain {@code System.nanoTime} timing with a warm-up phase; good enough to show orders of magnitude.
 * For publication-grade numbers use JMH.
 */
public final class EngineBenchmark {

    private static final Instrument SYMBOL = new Instrument("BENCH", "Benchmark Corp", 10_000, 1);

    public static void main(String[] args) throws Exception {
        int orders = args.length > 0 ? Integer.parseInt(args[0]) : 1_000_000;
        List<OrderRequest> flow = orderFlow(orders, 42);
        List<OrderRequest> warmup = orderFlow(200_000, 7);

        // 1. Raw engine latency, single thread, no queue.
        run(newEngine(), warmup);
        MatchingEngine engine = newEngine();
        long[] latencies = new long[orders];
        long start = System.nanoTime();
        for (int i = 0; i < orders; i++) {
            long t0 = System.nanoTime();
            engine.submit(flow.get(i), i);
            latencies[i] = System.nanoTime() - t0;
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        Arrays.sort(latencies);
        System.out.printf("Core engine:  %,d orders in %.2f s = %,.0f orders/s, %,d trades%n",
                orders, seconds, orders / seconds, engine.tradeCount());
        System.out.printf("  latency p50 %s, p99 %s, p99.9 %s, max %s%n",
                micros(latencies[orders / 2]), micros(latencies[(int) (orders * 0.99)]),
                micros(latencies[(int) (orders * 0.999)]), micros(latencies[orders - 1]));

        // 2. End-to-end through the single-writer sequencer with 4 concurrent producers.
        int producers = 4;
        int perProducer = Math.min(orders, 400_000) / producers;
        try (SequencedEngine sequenced = new SequencedEngine(newEngine(), Clock.systemUTC())) {
            CountDownLatch ready = new CountDownLatch(1);
            List<Thread> threads = new ArrayList<>();
            List<CompletableFuture<?>> last = new ArrayList<>();
            for (int p = 0; p < producers; p++) {
                List<OrderRequest> mine = orderFlow(perProducer, 100 + p);
                CompletableFuture<Void> done = new CompletableFuture<>();
                last.add(done);
                Thread t = new Thread(() -> {
                    try {
                        ready.await();
                        CompletableFuture<?> f = null;
                        for (OrderRequest r : mine) {
                            f = sequenced.submit(r);
                        }
                        f.join();
                        done.complete(null);
                    } catch (Exception e) {
                        done.completeExceptionally(e);
                    }
                });
                threads.add(t);
                t.start();
            }
            long s2 = System.nanoTime();
            ready.countDown();
            CompletableFuture.allOf(last.toArray(new CompletableFuture[0])).join();
            double secs2 = (System.nanoTime() - s2) / 1e9;
            long total = (long) perProducer * producers;
            System.out.printf("Sequenced:    %,d orders from %d threads in %.2f s = %,.0f orders/s%n",
                    total, producers, secs2, total / secs2);
        }
    }

    private static MatchingEngine newEngine() {
        return new MatchingEngine(List.of(SYMBOL), new RiskLimits(1_000_000, 50), CommandJournal.NONE);
    }

    private static void run(MatchingEngine engine, List<OrderRequest> flow) {
        for (int i = 0; i < flow.size(); i++) {
            engine.submit(flow.get(i), i);
        }
    }

    /** Random flow: 80% limit GTC within 50 ticks of 10,000; 10% limit IOC; 10% market. 64 traders. */
    static List<OrderRequest> orderFlow(int n, long seed) {
        SplittableRandom rnd = new SplittableRandom(seed);
        List<OrderRequest> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
            String trader = "T" + rnd.nextInt(64);
            long qty = 1 + rnd.nextInt(500);
            int kind = rnd.nextInt(10);
            if (kind == 0) {
                out.add(new OrderRequest(trader, "BENCH", side, OrderType.MARKET, TimeInForce.IOC, 0, qty));
            } else {
                long offset = rnd.nextInt(50);
                long price = side == Side.BUY ? 10_000 - offset + 10 : 10_000 + offset - 10;
                TimeInForce tif = kind == 1 ? TimeInForce.IOC : TimeInForce.GTC;
                out.add(new OrderRequest(trader, "BENCH", side, OrderType.LIMIT, tif, price, qty));
            }
        }
        return out;
    }

    private static String micros(long nanos) {
        return String.format("%.2f us", nanos / 1000.0);
    }
}
