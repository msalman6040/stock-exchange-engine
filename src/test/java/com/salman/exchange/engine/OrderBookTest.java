package com.salman.exchange.engine;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderBookTest {

    private final OrderBook book = new OrderBook("ACME");
    private long nextOrderId = 1;
    private long nextTradeId = 1;

    private MatchResult send(String trader, Side side, OrderType type, TimeInForce tif, long price, long qty) {
        Order order = new Order(nextOrderId++, new OrderRequest(trader, "ACME", side, type, tif, price, qty), 0);
        MatchResult result = book.submit(order, () -> nextTradeId++, 0);
        book.checkInvariants();
        return result;
    }

    private MatchResult limit(String trader, Side side, long price, long qty) {
        return send(trader, side, OrderType.LIMIT, TimeInForce.GTC, price, qty);
    }

    @Test
    void nonCrossingLimitOrdersRestOnTheBook() {
        limit("A", Side.BUY, 99, 10);
        MatchResult sell = limit("B", Side.SELL, 101, 5);

        assertTrue(sell.trades().isEmpty());
        assertEquals(OrderStatus.NEW, sell.order().status());
        assertEquals(99L, book.bestBid());
        assertEquals(101L, book.bestAsk());
    }

    @Test
    void tradesExecuteAtTheRestingOrdersPrice() {
        limit("SELLER", Side.SELL, 100, 10);
        MatchResult buy = limit("BUYER", Side.BUY, 105, 10);

        assertEquals(1, buy.trades().size());
        Trade trade = buy.trades().get(0);
        assertEquals(100L, trade.priceTicks());
        assertEquals(10L, trade.quantity());
        assertEquals(Side.BUY, trade.aggressorSide());
        assertEquals("BUYER", trade.buyTraderId());
        assertEquals("SELLER", trade.sellTraderId());
        assertEquals(OrderStatus.FILLED, buy.order().status());
        assertNull(book.bestAsk());
    }

    @Test
    void bestPriceFirstThenEarliestOrderFirst() {
        long first = limit("A", Side.SELL, 100, 100).order().orderId();
        long second = limit("B", Side.SELL, 100, 100).order().orderId();
        long better = limit("C", Side.SELL, 99, 100).order().orderId();

        MatchResult buy = limit("D", Side.BUY, 100, 250);

        List<Trade> trades = buy.trades();
        assertEquals(3, trades.size());
        assertEquals(better, trades.get(0).sellOrderId());
        assertEquals(99L, trades.get(0).priceTicks());
        assertEquals(first, trades.get(1).sellOrderId());
        assertEquals(second, trades.get(2).sellOrderId());
        assertEquals(50L, trades.get(2).quantity());
        assertEquals(50L, book.find(second).orElseThrow().remaining());
    }

    @Test
    void partiallyFilledLimitOrderRestsItsRemainder() {
        limit("A", Side.SELL, 100, 30);
        MatchResult buy = limit("B", Side.BUY, 100, 100);

        assertEquals(OrderStatus.PARTIALLY_FILLED, buy.order().status());
        assertEquals(30L, buy.order().filledQuantity());
        assertEquals(70L, buy.order().remainingQuantity());
        assertEquals(100L, book.bestBid());
        assertTrue(buy.rested());
    }

    @Test
    void marketOrderSweepsLevelsAndCancelsWhatCannotFill() {
        limit("A", Side.SELL, 100, 10);
        limit("A", Side.SELL, 101, 10);
        MatchResult buy = send("B", Side.BUY, OrderType.MARKET, TimeInForce.IOC, 0, 50);

        assertEquals(2, buy.trades().size());
        assertEquals(101L, buy.trades().get(1).priceTicks());
        assertEquals(20L, buy.order().filledQuantity());
        assertEquals(OrderStatus.CANCELLED, buy.order().status());
        assertEquals(OrderBook.REASON_MARKET, buy.reason());
        assertNull(book.bestBid());
        assertNull(book.bestAsk());
    }

    @Test
    void immediateOrCancelNeverRests() {
        limit("A", Side.SELL, 100, 10);
        MatchResult ioc = send("B", Side.BUY, OrderType.LIMIT, TimeInForce.IOC, 100, 25);

        assertEquals(10L, ioc.order().filledQuantity());
        assertEquals(OrderStatus.CANCELLED, ioc.order().status());
        assertEquals(OrderBook.REASON_IOC, ioc.reason());
        assertNull(book.bestBid());
    }

    @Test
    void fillOrKillDoesNothingUnlessItCanFillCompletely() {
        limit("A", Side.SELL, 100, 10);
        limit("A", Side.SELL, 102, 10);

        MatchResult killed = send("B", Side.BUY, OrderType.LIMIT, TimeInForce.FOK, 101, 15);
        assertTrue(killed.trades().isEmpty());
        assertEquals(OrderStatus.CANCELLED, killed.order().status());
        assertEquals(OrderBook.REASON_FOK, killed.reason());
        assertEquals(20L, book.snapshot(10).asks().stream().mapToLong(BookLevel::quantity).sum());

        MatchResult filled = send("B", Side.BUY, OrderType.LIMIT, TimeInForce.FOK, 102, 15);
        assertEquals(OrderStatus.FILLED, filled.order().status());
        assertEquals(2, filled.trades().size());
    }

    @Test
    void cancelRemovesTheOrderAndOnlyItsOwnerCanCancel() {
        long id = limit("A", Side.BUY, 100, 10).order().orderId();

        assertTrue(book.cancel(id, "INTRUDER").isEmpty());
        assertEquals(100L, book.bestBid());

        Order cancelled = book.cancel(id, "A").orElseThrow();
        assertEquals(OrderStatus.CANCELLED, cancelled.status());
        assertNull(book.bestBid());
        assertTrue(book.cancel(id, "A").isEmpty());
        book.checkInvariants();
    }

    @Test
    void selfTradePreventionCancelsTheIncomingRemainder() {
        limit("OTHER", Side.SELL, 100, 5);
        limit("ME", Side.SELL, 100, 10);
        MatchResult buy = limit("ME", Side.BUY, 100, 20);

        assertEquals(1, buy.trades().size());
        assertEquals("OTHER", buy.trades().get(0).sellTraderId());
        assertEquals(OrderStatus.CANCELLED, buy.order().status());
        assertEquals(OrderBook.REASON_SELF_TRADE, buy.reason());
        assertEquals(10L, book.snapshot(1).asks().get(0).quantity());
        assertNull(book.bestBid());
    }

    @Test
    void snapshotAggregatesEachPriceLevel() {
        limit("A", Side.BUY, 100, 10);
        limit("B", Side.BUY, 100, 15);
        limit("C", Side.BUY, 98, 5);
        limit("D", Side.SELL, 103, 7);

        BookSnapshot snap = book.snapshot(10);
        assertEquals(List.of(new BookLevel(100, 25, 2), new BookLevel(98, 5, 1)), snap.bids());
        assertEquals(List.of(new BookLevel(103, 7, 1)), snap.asks());
        assertEquals(1, book.snapshot(1).bids().size());
    }

    @Test
    void randomizedOrderFlowKeepsEveryInvariant() {
        SplittableRandom rnd = new SplittableRandom(2026);
        Map<Long, Long> originalQty = new HashMap<>();
        List<Long> ids = new ArrayList<>();
        long boughtQty = 0;
        long soldQty = 0;

        for (int i = 0; i < 20_000; i++) {
            if (!ids.isEmpty() && rnd.nextInt(5) == 0) {
                long id = ids.get(rnd.nextInt(ids.size()));
                book.find(id).ifPresent(o -> book.cancel(id, o.traderId()));
                book.checkInvariants();
                continue;
            }
            Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
            OrderType type = rnd.nextInt(10) == 0 ? OrderType.MARKET : OrderType.LIMIT;
            TimeInForce tif = TimeInForce.values()[rnd.nextInt(3)];
            long qty = 1 + rnd.nextInt(200);
            MatchResult r = send("T" + rnd.nextInt(8), side, type, tif, 90 + rnd.nextInt(21), qty);

            originalQty.put(r.order().orderId(), qty);
            ids.add(r.order().orderId());
            assertEquals(qty, r.order().filledQuantity() + r.order().remainingQuantity());
            long tradedNow = r.trades().stream().mapToLong(Trade::quantity).sum();
            assertEquals(r.order().filledQuantity(), tradedNow);
            for (Trade t : r.trades()) {
                assertFalse(t.buyTraderId().equals(t.sellTraderId()));
                boughtQty += t.quantity();
                soldQty += t.quantity();
            }
        }
        assertEquals(boughtQty, soldQty);
        for (Order o : book.liveOrders()) {
            assertTrue(o.remaining() <= originalQty.get(o.orderId()));
        }
    }
}
