package com.salman.exchange.marketdata;

import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.Side;
import com.salman.exchange.engine.Trade;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MarketDataTest {

    private final MarketData md = new MarketData(List.of(new Instrument("ACME", "Acme", 10_000, 1)), 60_000, 100, 3);
    private long tradeId = 1;

    private void trade(long price, long qty, long millis) {
        md.onTrade(new Trade(tradeId++, "ACME", 1, 2, "B", "S", price, qty, Side.BUY, millis));
    }

    @Test
    void tickerTracksSessionStatisticsAndVwap() {
        trade(10_000, 100, 0);
        trade(10_200, 300, 1_000);
        trade(9_900, 100, 2_000);

        Ticker t = md.ticker("ACME");
        assertEquals(9_900L, t.lastTicks());
        assertEquals(10_000L, t.openTicks());
        assertEquals(10_200L, t.highTicks());
        assertEquals(9_900L, t.lowTicks());
        assertEquals(500L, t.volume());
        assertEquals(3L, t.tradeCount());
        // (10000*100 + 10200*300 + 9900*100) / 500 = 10100
        assertEquals(10_100L, t.vwapTicks());
        assertEquals(-100L, t.changeBasisPoints());
    }

    @Test
    void tradesAreBucketedIntoOneMinuteCandles() {
        trade(10_000, 10, 5_000);
        trade(10_050, 10, 30_000);
        trade(9_980, 10, 59_999);
        trade(10_010, 5, 60_000);

        List<Candle> candles = md.candles("ACME");
        assertEquals(2, candles.size());
        assertEquals(new Candle(0, 10_000, 10_050, 9_980, 9_980, 30), candles.get(0));
        assertEquals(new Candle(60_000, 10_010, 10_010, 10_010, 10_010, 5), candles.get(1));
    }

    @Test
    void tradeTapeKeepsTheMostRecentTradesNewestFirst() {
        for (int i = 0; i < 5; i++) {
            trade(10_000 + i, 1, i);
        }
        List<Trade> tape = md.recentTrades("ACME", 10);
        assertEquals(3, tape.size());
        assertEquals(10_004L, tape.get(0).priceTicks());
        assertEquals(10_002L, tape.get(2).priceTicks());
    }

    @Test
    void untradedSymbolShowsTheReferencePrice() {
        Ticker t = md.ticker("ACME");
        assertEquals(0L, t.volume());
        assertEquals(0L, t.changeBasisPoints());
        assertEquals(10_000L, t.referenceTicks());
    }
}
