package com.salman.exchange.journal;

import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.MatchingEngine;
import com.salman.exchange.engine.OrderRequest;
import com.salman.exchange.engine.OrderType;
import com.salman.exchange.engine.RiskLimits;
import com.salman.exchange.engine.Side;
import com.salman.exchange.engine.TimeInForce;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JournalReplayTest {

    private static final List<Instrument> INSTRUMENTS = List.of(
            new Instrument("ACME", "Acme", 10_000, 1), new Instrument("GLOBX", "Globex", 5_000, 1));

    @Test
    void replayingTheJournalRebuildsIdenticalState() throws Exception {
        Path file = Files.createTempFile("exchange-journal", ".log");
        Files.delete(file);
        MatchingEngine original;
        try (FileCommandJournal journal = new FileCommandJournal(file)) {
            original = new MatchingEngine(INSTRUMENTS, RiskLimits.DEFAULT, journal);
            SplittableRandom rnd = new SplittableRandom(99);
            for (int i = 0; i < 5_000; i++) {
                String symbol = rnd.nextBoolean() ? "ACME" : "GLOBX";
                long mid = symbol.equals("ACME") ? 10_000 : 5_000;
                if (i > 10 && rnd.nextInt(6) == 0) {
                    long id = 1 + rnd.nextLong(original.lastOrderId());
                    original.book(symbol).find(id).ifPresent(o -> original.cancel(symbol, id, o.traderId(), 0));
                    continue;
                }
                Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
                OrderType type = rnd.nextInt(8) == 0 ? OrderType.MARKET : OrderType.LIMIT;
                TimeInForce tif = rnd.nextInt(5) == 0 ? TimeInForce.IOC : TimeInForce.GTC;
                original.submit(new OrderRequest("T" + rnd.nextInt(6), symbol, side, type, tif,
                        mid - 20 + rnd.nextInt(41), 1 + rnd.nextInt(300)), i);
            }
        }

        MatchingEngine recovered = new MatchingEngine(INSTRUMENTS);
        List<Command> commands = FileCommandJournal.readAll(file);
        assertTrue(commands.size() > 4_000);
        recovered.replay(commands);

        assertEquals(original.lastOrderId(), recovered.lastOrderId());
        assertEquals(original.tradeCount(), recovered.tradeCount());
        for (Instrument i : INSTRUMENTS) {
            assertEquals(original.snapshot(i.symbol(), 1_000), recovered.snapshot(i.symbol(), 1_000));
        }
        for (int t = 0; t < 6; t++) {
            assertEquals(original.openOrders("T" + t), recovered.openOrders("T" + t));
        }
        Files.deleteIfExists(file);
    }

    @Test
    void commandsSurviveEncodingRoundTrip() {
        Command order = new Command.NewOrder(
                new OrderRequest("T1", "ACME", Side.SELL, OrderType.LIMIT, TimeInForce.FOK, 10_025, 300), 123);
        Command cancel = new Command.Cancel("ACME", 42, "T1", 456);

        assertEquals(order, FileCommandJournal.decode(FileCommandJournal.encode(order)));
        assertEquals(cancel, FileCommandJournal.decode(FileCommandJournal.encode(cancel)));
    }
}
