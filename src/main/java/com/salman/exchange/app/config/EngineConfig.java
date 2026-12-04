package com.salman.exchange.app.config;

import com.salman.exchange.app.web.FeedBuffer;
import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.MatchingEngine;
import com.salman.exchange.engine.RiskLimits;
import com.salman.exchange.engine.SequencedEngine;
import com.salman.exchange.journal.Command;
import com.salman.exchange.journal.CommandJournal;
import com.salman.exchange.journal.FileCommandJournal;
import com.salman.exchange.marketdata.MarketData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

@Configuration
public class EngineConfig {

    private static final Logger log = LoggerFactory.getLogger(EngineConfig.class);

    /** Fictional listings; reference prices are in cents. */
    @Bean
    public List<Instrument> instruments() {
        return List.of(
                new Instrument("SALX", "SalX Holdings", 12_500, 1),
                new Instrument("BKLN", "Brooklyn Robotics", 4_820, 1),
                new Instrument("HUDS", "Hudson Health Systems", 21_340, 1),
                new Instrument("NRTH", "Northline Energy", 7_615, 1),
                new Instrument("QNTM", "Quantum Ledger Labs", 33_990, 1));
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public MarketData marketData(List<Instrument> instruments) {
        return new MarketData(instruments, 60_000, 240, 200);
    }

    @Bean(destroyMethod = "close")
    public CommandJournal commandJournal(@Value("${exchange.journal-path:}") String journalPath) {
        if (journalPath == null || journalPath.isBlank()) {
            log.info("Journal disabled: the exchange starts empty on every restart");
            return CommandJournal.NONE;
        }
        return new FileCommandJournal(Path.of(journalPath));
    }

    @Bean
    public MatchingEngine matchingEngine(List<Instrument> instruments, CommandJournal journal, MarketData marketData,
                                         FeedBuffer feedBuffer, @Value("${exchange.journal-path:}") String journalPath,
                                         @Value("${exchange.max-order-quantity:100000}") long maxQty,
                                         @Value("${exchange.price-collar-percent:20}") int collarPercent) {
        MatchingEngine engine = new MatchingEngine(instruments, new RiskLimits(maxQty, collarPercent), journal);
        // Listeners are registered before the engine thread starts, so no synchronization is needed.
        engine.addListener(marketData);
        engine.addListener(feedBuffer);
        if (journalPath != null && !journalPath.isBlank()) {
            long start = System.nanoTime();
            List<Command> commands = FileCommandJournal.readAll(Path.of(journalPath));
            engine.replay(commands);
            log.info("Recovered {} commands ({} trades) from {} in {} ms", commands.size(), engine.tradeCount(),
                    journalPath, (System.nanoTime() - start) / 1_000_000);
        }
        return engine;
    }

    @Bean(destroyMethod = "close")
    public SequencedEngine sequencedEngine(MatchingEngine engine, Clock clock) {
        return new SequencedEngine(engine, clock);
    }
}
