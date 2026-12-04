package com.salman.exchange.app.web;

import com.salman.exchange.engine.EngineListener;
import com.salman.exchange.engine.Trade;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Collects engine output between feed publications. Book updates are <b>conflated</b>: if a symbol's book changes
 * 500 times in 200 ms, clients receive one snapshot of its latest state, which is how real exchange feeds stay
 * fast for slow consumers. Trades are buffered (bounded) so the tape can show every print.
 */
@Component
public class FeedBuffer implements EngineListener {

    private static final int MAX_BUFFERED_TRADES = 2_000;

    private final Set<String> dirtySymbols = new LinkedHashSet<>();
    private final ArrayDeque<Trade> trades = new ArrayDeque<>();

    @Override
    public synchronized void onTrade(Trade trade) {
        trades.addLast(trade);
        if (trades.size() > MAX_BUFFERED_TRADES) {
            trades.pollFirst();
        }
    }

    @Override
    public synchronized void onBookChanged(String symbol) {
        dirtySymbols.add(symbol);
    }

    public synchronized Set<String> drainDirtySymbols() {
        Set<String> out = new LinkedHashSet<>(dirtySymbols);
        dirtySymbols.clear();
        return out;
    }

    public synchronized List<Trade> drainTrades() {
        List<Trade> out = new ArrayList<>(trades);
        trades.clear();
        return out;
    }
}
