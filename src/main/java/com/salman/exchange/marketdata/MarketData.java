package com.salman.exchange.marketdata;

import com.salman.exchange.engine.EngineListener;
import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.Trade;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Builds tickers, OHLCV candles and a recent-trades tape from the engine's trade stream.
 * Written by the engine thread and read by web threads, so every method is synchronized; the work per trade is
 * tiny (a few arithmetic operations), so contention is negligible.
 */
public final class MarketData implements EngineListener {

    private final long candleMillis;
    private final int maxCandles;
    private final int maxTrades;
    private final Map<String, SymbolStats> stats = new HashMap<>();

    public MarketData(Collection<Instrument> instruments, long candleMillis, int maxCandles, int maxTrades) {
        this.candleMillis = candleMillis;
        this.maxCandles = maxCandles;
        this.maxTrades = maxTrades;
        for (Instrument i : instruments) {
            stats.put(i.symbol(), new SymbolStats(i.symbol(), i.referencePriceTicks()));
        }
    }

    @Override
    public synchronized void onTrade(Trade trade) {
        SymbolStats s = stats.get(trade.symbol());
        if (s == null) {
            return;
        }
        s.record(trade, candleMillis, maxCandles, maxTrades);
    }

    public synchronized Ticker ticker(String symbol) {
        return require(symbol).ticker();
    }

    public synchronized List<Ticker> tickers() {
        List<Ticker> out = new ArrayList<>();
        stats.values().forEach(s -> out.add(s.ticker()));
        out.sort((a, b) -> a.symbol().compareTo(b.symbol()));
        return out;
    }

    public synchronized List<Candle> candles(String symbol) {
        return List.copyOf(require(symbol).candles);
    }

    /** Most recent trades first. */
    public synchronized List<Trade> recentTrades(String symbol, int limit) {
        List<Trade> out = new ArrayList<>(Math.min(limit, maxTrades));
        Iterator<Trade> it = require(symbol).trades.descendingIterator();
        while (it.hasNext() && out.size() < limit) {
            out.add(it.next());
        }
        return out;
    }

    private SymbolStats require(String symbol) {
        SymbolStats s = stats.get(symbol);
        if (s == null) {
            throw new IllegalArgumentException("Unknown symbol " + symbol);
        }
        return s;
    }

    private static final class SymbolStats {
        final String symbol;
        final long reference;
        final Deque<Candle> candles = new ArrayDeque<>();
        final Deque<Trade> trades = new ArrayDeque<>();
        long last;
        long open;
        long high;
        long low;
        long volume;
        long count;
        long notional;

        SymbolStats(String symbol, long reference) {
            this.symbol = symbol;
            this.reference = reference;
        }

        void record(Trade t, long candleMillis, int maxCandles, int maxTrades) {
            long px = t.priceTicks();
            if (count == 0) {
                open = high = low = px;
            }
            last = px;
            high = Math.max(high, px);
            low = Math.min(low, px);
            volume += t.quantity();
            notional += t.notionalTicks();
            count++;

            long bucket = Math.floorDiv(t.timestamp(), candleMillis) * candleMillis;
            Candle current = candles.peekLast();
            if (current != null && current.startMillis() == bucket) {
                candles.pollLast();
                candles.addLast(current.add(px, t.quantity()));
            } else if (current == null || bucket > current.startMillis()) {
                candles.addLast(Candle.first(bucket, px, t.quantity()));
                if (candles.size() > maxCandles) {
                    candles.pollFirst();
                }
            }

            trades.addLast(t);
            if (trades.size() > maxTrades) {
                trades.pollFirst();
            }
        }

        Ticker ticker() {
            long vwap = volume == 0 ? 0 : Math.round((double) notional / volume);
            long base = last == 0 ? reference : last;
            long changeBp = Math.round((base - reference) * 10_000.0 / reference);
            return new Ticker(symbol, last, open, high, low, volume, count, vwap, reference, changeBp);
        }
    }
}
