package com.salman.exchange.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * A central limit order book for one symbol with price-time priority:
 * the best price trades first, and at the same price the earliest order trades first.
 *
 * <ul>
 *   <li>Trades execute at the <b>resting</b> order's price, so an aggressive buyer gets price improvement.</li>
 *   <li>Market and IOC remainders are cancelled; FOK orders fill completely or not at all.</li>
 *   <li>Self-trade prevention: an order never trades against the same trader's resting order. Matching stops
 *       and the incoming remainder is cancelled (the "cancel newest" policy used by major exchanges).</li>
 * </ul>
 *
 * Not thread-safe by design: exactly one thread (the engine's sequencer) owns a book, which keeps the hot path
 * free of locks.
 */
public final class OrderBook {

    public static final String REASON_IOC = "Unfilled quantity cancelled (immediate-or-cancel)";
    public static final String REASON_MARKET = "Unfilled market order quantity cancelled (no more liquidity)";
    public static final String REASON_FOK = "Fill-or-kill order could not be filled completely";
    public static final String REASON_SELF_TRADE = "Remaining quantity cancelled to prevent a self-trade";

    private final String symbol;
    private final NavigableMap<Long, PriceLevel> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, PriceLevel> asks = new TreeMap<>();
    private final Map<Long, Order> liveOrders = new HashMap<>();
    private long lastTradePriceTicks;

    public OrderBook(String symbol) {
        this.symbol = symbol;
    }

    /**
     * Matches an incoming order against the opposite side, then rests any remainder if its type and
     * time-in-force allow it.
     */
    public MatchResult submit(Order incoming, LongSupplier tradeIds, long timestamp) {
        if (!incoming.symbol().equals(symbol)) {
            throw new IllegalArgumentException("Order for " + incoming.symbol() + " sent to the " + symbol + " book");
        }
        NavigableMap<Long, PriceLevel> opposite = incoming.side() == Side.BUY ? asks : bids;

        if (incoming.timeInForce() == TimeInForce.FOK && fillableQuantity(incoming, opposite) < incoming.remaining()) {
            incoming.cancel();
            return new MatchResult(incoming.view(), List.of(), REASON_FOK);
        }

        List<Trade> trades = new ArrayList<>();
        boolean selfTradeBlocked = false;

        while (incoming.remaining() > 0 && !opposite.isEmpty()) {
            Map.Entry<Long, PriceLevel> best = opposite.firstEntry();
            long price = best.getKey();
            if (!incoming.acceptsPrice(price)) {
                break;
            }
            PriceLevel level = best.getValue();
            Order resting = level.head();
            if (resting.traderId().equals(incoming.traderId())) {
                selfTradeBlocked = true;
                break;
            }

            long qty = Math.min(incoming.remaining(), resting.remaining());
            incoming.fill(qty);
            resting.fill(qty);
            level.reduce(qty);
            lastTradePriceTicks = price;
            trades.add(newTrade(incoming, resting, price, qty, tradeIds.getAsLong(), timestamp));

            if (resting.remaining() == 0) {
                level.removeHead();
                liveOrders.remove(resting.orderId());
                if (level.isEmpty()) {
                    opposite.pollFirstEntry();
                }
            }
        }

        String cancelReason = null;
        if (incoming.remaining() > 0) {
            if (selfTradeBlocked) {
                cancelReason = REASON_SELF_TRADE;
            } else if (incoming.type() == OrderType.MARKET) {
                cancelReason = REASON_MARKET;
            } else if (incoming.timeInForce() != TimeInForce.GTC) {
                cancelReason = REASON_IOC;
            }
            if (cancelReason != null) {
                incoming.cancel();
            } else {
                rest(incoming);
            }
        }
        return new MatchResult(incoming.view(), List.copyOf(trades), cancelReason);
    }

    /** Cancels a resting order. Returns it if it was live and belongs to {@code traderId}. */
    public Optional<Order> cancel(long orderId, String traderId) {
        Order order = liveOrders.get(orderId);
        if (order == null || !order.traderId().equals(traderId)) {
            return Optional.empty();
        }
        NavigableMap<Long, PriceLevel> side = order.side() == Side.BUY ? bids : asks;
        PriceLevel level = side.get(order.priceTicks());
        level.remove(order);
        if (level.isEmpty()) {
            side.remove(order.priceTicks());
        }
        liveOrders.remove(orderId);
        order.cancel();
        return Optional.of(order);
    }

    public BookSnapshot snapshot(int depth) {
        return new BookSnapshot(symbol, levels(bids, depth), levels(asks, depth), lastTradePriceTicks);
    }

    public Optional<Order> find(long orderId) {
        return Optional.ofNullable(liveOrders.get(orderId));
    }

    public Collection<Order> liveOrders() {
        return liveOrders.values();
    }

    public Long bestBid() {
        return bids.isEmpty() ? null : bids.firstKey();
    }

    public Long bestAsk() {
        return asks.isEmpty() ? null : asks.firstKey();
    }

    public long lastTradePriceTicks() {
        return lastTradePriceTicks;
    }

    public String symbol() {
        return symbol;
    }

    /**
     * Verifies the book's structural invariants. Used by the randomized tests after every operation.
     * Throws if the book is crossed, a level's cached total is wrong, or the order index is out of sync.
     */
    public void checkInvariants() {
        Long bid = bestBid();
        Long ask = bestAsk();
        if (bid != null && ask != null && bid >= ask) {
            throw new IllegalStateException("Crossed book: bid " + bid + " >= ask " + ask);
        }
        int counted = verifySide(bids, Side.BUY) + verifySide(asks, Side.SELL);
        if (counted != liveOrders.size()) {
            throw new IllegalStateException("Order index has " + liveOrders.size() + " orders but the book has " + counted);
        }
    }

    private int verifySide(NavigableMap<Long, PriceLevel> side, Side expected) {
        int count = 0;
        for (PriceLevel level : side.values()) {
            if (level.isEmpty()) {
                throw new IllegalStateException("Empty price level left at " + level.priceTicks());
            }
            long sum = 0;
            for (Iterator<Order> it = level.iterator(); it.hasNext(); ) {
                Order o = it.next();
                if (o.side() != expected || o.priceTicks() != level.priceTicks() || !o.status().isOpen()
                        || o.remaining() <= 0 || liveOrders.get(o.orderId()) != o) {
                    throw new IllegalStateException("Corrupt resting order " + o);
                }
                sum += o.remaining();
                count++;
            }
            if (sum != level.totalQuantity()) {
                throw new IllegalStateException("Level " + level.priceTicks() + " total " + level.totalQuantity() + " != " + sum);
            }
        }
        return count;
    }

    /** How much of {@code incoming} could fill right now, honouring price limits and self-trade prevention. */
    private long fillableQuantity(Order incoming, NavigableMap<Long, PriceLevel> opposite) {
        long available = 0;
        for (PriceLevel level : opposite.values()) {
            if (!incoming.acceptsPrice(level.priceTicks())) {
                break;
            }
            for (Iterator<Order> it = level.iterator(); it.hasNext(); ) {
                Order resting = it.next();
                if (resting.traderId().equals(incoming.traderId())) {
                    return available;
                }
                available += resting.remaining();
                if (available >= incoming.remaining()) {
                    return available;
                }
            }
        }
        return available;
    }

    private void rest(Order order) {
        NavigableMap<Long, PriceLevel> side = order.side() == Side.BUY ? bids : asks;
        side.computeIfAbsent(order.priceTicks(), PriceLevel::new).add(order);
        liveOrders.put(order.orderId(), order);
    }

    private Trade newTrade(Order incoming, Order resting, long price, long qty, long tradeId, long timestamp) {
        Order buy = incoming.side() == Side.BUY ? incoming : resting;
        Order sell = incoming.side() == Side.SELL ? incoming : resting;
        return new Trade(tradeId, symbol, buy.orderId(), sell.orderId(), buy.traderId(), sell.traderId(),
                price, qty, incoming.side(), timestamp);
    }

    private static List<BookLevel> levels(NavigableMap<Long, PriceLevel> side, int depth) {
        List<BookLevel> out = new ArrayList<>(Math.min(depth, side.size()));
        for (PriceLevel level : side.values()) {
            if (out.size() == depth) {
                break;
            }
            out.add(new BookLevel(level.priceTicks(), level.totalQuantity(), level.orderCount()));
        }
        return out;
    }
}
