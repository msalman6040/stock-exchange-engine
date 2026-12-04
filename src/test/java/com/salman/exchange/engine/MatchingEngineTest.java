package com.salman.exchange.engine;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchingEngineTest {

    private static final Instrument ACME = new Instrument("ACME", "Acme Corp", 10_000, 5);

    private final MatchingEngine engine = new MatchingEngine(List.of(ACME));

    private MatchResult limit(String trader, Side side, long price, long qty) {
        return engine.submit(OrderRequest.limit(trader, "ACME", side, price, qty), 1_000);
    }

    private void assertRejected(OrderRequest request, String reasonFragment) {
        MatchResult result = engine.submit(request, 1_000);
        assertFalse(result.accepted());
        assertEquals(OrderStatus.REJECTED, result.order().status());
        assertTrue(result.reason().contains(reasonFragment), "reason was: " + result.reason());
    }

    @Test
    void preTradeChecksRejectBadOrdersWithoutConsumingIds() {
        assertRejected(OrderRequest.limit("A", "NOPE", Side.BUY, 10_000, 1), "Unknown symbol");
        assertRejected(OrderRequest.limit("A", "ACME", Side.BUY, 10_000, 0), "Quantity must be positive");
        assertRejected(OrderRequest.limit("A", "ACME", Side.BUY, 10_000, 1_000_000), "maximum");
        assertRejected(OrderRequest.limit("A", "ACME", Side.BUY, 10_003, 1), "tick size");
        assertRejected(OrderRequest.limit("A", "ACME", Side.BUY, 12_005, 1), "collar");
        assertRejected(OrderRequest.limit("A", "ACME", Side.BUY, -5, 1), "positive");
        assertRejected(OrderRequest.limit("bad|id", "ACME", Side.BUY, 10_000, 1), "Trader ID");

        assertEquals(0L, engine.lastOrderId());
        assertEquals(1L, limit("A", Side.BUY, 10_000, 1).order().orderId());
    }

    @Test
    void collarMovesWithTheLastTradePrice() {
        limit("S", Side.SELL, 11_000, 10);
        limit("B", Side.BUY, 11_000, 10);
        assertEquals(11_000L, engine.referencePrice("ACME"));

        assertTrue(limit("B", Side.BUY, 13_000, 1).accepted());
        assertFalse(limit("B", Side.BUY, 13_500, 1).accepted());
    }

    @Test
    void marketOrdersAreNeverLeftOnTheBook() {
        MatchResult result = engine.submit(
                new OrderRequest("A", "ACME", Side.BUY, OrderType.MARKET, TimeInForce.GTC, 0, 10), 1_000);

        assertTrue(result.accepted());
        assertEquals(TimeInForce.IOC, result.order().timeInForce());
        assertEquals(OrderStatus.CANCELLED, result.order().status());
        assertTrue(engine.openOrders("A").isEmpty());
    }

    @Test
    void onlyTheOwnerCanCancelAndOpenOrdersAreListedPerTrader() {
        long a1 = limit("A", Side.BUY, 9_900, 10).order().orderId();
        long a2 = limit("A", Side.SELL, 10_100, 10).order().orderId();
        limit("B", Side.BUY, 9_800, 10);

        assertEquals(List.of(a1, a2), engine.openOrders("A").stream().map(OrderView::orderId).toList());
        assertTrue(engine.cancel("ACME", a1, "B", 2_000).isEmpty());
        assertEquals(OrderStatus.CANCELLED, engine.cancel("ACME", a1, "A", 2_000).orElseThrow().status());
        assertEquals(List.of(a2), engine.openOrders("A").stream().map(OrderView::orderId).toList());
        assertTrue(engine.cancel("NOPE", a2, "A", 2_000).isEmpty());
    }

    @Test
    void listenersSeeTradesOrderUpdatesAndBookChanges() {
        List<String> events = new ArrayList<>();
        engine.addListener(new EngineListener() {
            @Override
            public void onTrade(Trade trade) {
                events.add("trade " + trade.quantity() + "@" + trade.priceTicks());
            }

            @Override
            public void onOrderUpdate(OrderView order) {
                events.add("order " + order.orderId() + " " + order.status());
            }

            @Override
            public void onBookChanged(String symbol) {
                events.add("book " + symbol);
            }
        });

        limit("S", Side.SELL, 10_000, 5);
        limit("B", Side.BUY, 10_000, 5);

        assertEquals(List.of("order 1 NEW", "book ACME", "trade 5@10000", "order 2 FILLED", "book ACME"), events);
        assertEquals(1L, engine.tradeCount());
    }
}
