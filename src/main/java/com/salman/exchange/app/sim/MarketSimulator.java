package com.salman.exchange.app.sim;

import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.MatchResult;
import com.salman.exchange.engine.OrderRequest;
import com.salman.exchange.engine.OrderType;
import com.salman.exchange.engine.SequencedEngine;
import com.salman.exchange.engine.Side;
import com.salman.exchange.engine.TimeInForce;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Keeps the demo market alive. Market-making bots quote both sides around a mean-reverting "fair value", and
 * taker bots send market and IOC orders that trade against them. Each maker keeps a bounded number of quotes
 * and cancels its oldest ones, so the books stay realistic instead of growing forever.
 *
 * <p>The bots use the same {@link SequencedEngine} entry point as the REST API: no back door.
 * Disable with {@code exchange.simulator.enabled=false}.
 */
@Component
@ConditionalOnProperty(name = "exchange.simulator.enabled", havingValue = "true", matchIfMissing = true)
public class MarketSimulator {

    private static final int MAX_QUOTES_PER_SYMBOL = 60;

    private final SequencedEngine engine;
    private final List<Instrument> instruments;
    private final Random random = new Random();
    private final Map<String, Double> fairValue = new HashMap<>();
    private final Map<String, ConcurrentLinkedDeque<Quote>> quotes = new HashMap<>();

    private record Quote(long orderId, String traderId) {
    }

    public MarketSimulator(SequencedEngine engine, List<Instrument> instruments) {
        this.engine = engine;
        this.instruments = instruments;
        for (Instrument i : instruments) {
            fairValue.put(i.symbol(), (double) i.referencePriceTicks());
            quotes.put(i.symbol(), new ConcurrentLinkedDeque<>());
        }
    }

    @Scheduled(fixedDelayString = "${exchange.simulator.interval-ms:100}", initialDelay = 1_000)
    public void tick() {
        Instrument instrument = instruments.get(random.nextInt(instruments.size()));
        String symbol = instrument.symbol();
        double reference = instrument.referencePriceTicks();
        double fair = fairValue.get(symbol);
        fair += (reference - fair) * 0.01 + random.nextGaussian() * reference * 0.0009;
        fairValue.put(symbol, fair);

        double step = Math.max(1, reference * 0.0003);
        if (random.nextInt(100) < 72) {
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            long offset = Math.round(step * (1 + random.nextInt(12)));
            long price = Math.round(fair) + (side == Side.BUY ? -offset : offset);
            String maker = "MM-" + (1 + random.nextInt(4));
            long qty = 10L * (1 + random.nextInt(40));
            engine.submit(OrderRequest.limit(maker, symbol, side, price, qty))
                    .thenAccept(r -> remember(symbol, r));
        } else {
            boolean buy = random.nextDouble() < 0.5 + Math.signum(fair - reference) * 0.1;
            Side side = buy ? Side.BUY : Side.SELL;
            String taker = "BOT-" + (1 + random.nextInt(3));
            long qty = 10L * (1 + random.nextInt(25));
            if (random.nextBoolean()) {
                engine.submit(OrderRequest.market(taker, symbol, side, qty));
            } else {
                long limit = Math.round(fair) + (buy ? 1 : -1) * Math.round(step * 3);
                engine.submit(new OrderRequest(taker, symbol, side, OrderType.LIMIT, TimeInForce.IOC, limit, qty));
            }
        }
        trim(symbol);
    }

    private void remember(String symbol, MatchResult result) {
        if (result.rested()) {
            quotes.get(symbol).addLast(new Quote(result.order().orderId(), result.order().traderId()));
        }
    }

    private void trim(String symbol) {
        ConcurrentLinkedDeque<Quote> mine = quotes.get(symbol);
        while (mine.size() > MAX_QUOTES_PER_SYMBOL) {
            Quote oldest = mine.pollFirst();
            if (oldest == null) {
                break;
            }
            engine.cancel(symbol, oldest.orderId(), oldest.traderId());
        }
    }
}
