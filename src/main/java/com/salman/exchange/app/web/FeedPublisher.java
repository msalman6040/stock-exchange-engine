package com.salman.exchange.app.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.salman.exchange.app.api.Dtos.BookResponse;
import com.salman.exchange.app.api.Dtos.TickerResponse;
import com.salman.exchange.app.api.Dtos.TradeResponse;
import com.salman.exchange.engine.BookSnapshot;
import com.salman.exchange.engine.SequencedEngine;
import com.salman.exchange.engine.Trade;
import com.salman.exchange.marketdata.MarketData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Every few hundred milliseconds, pushes conflated book snapshots, new trades and tickers to WebSocket clients. */
@Component
public class FeedPublisher {

    private static final Logger log = LoggerFactory.getLogger(FeedPublisher.class);
    private static final int FEED_DEPTH = 12;

    private final FeedBuffer buffer;
    private final MarketSocketHandler sockets;
    private final SequencedEngine engine;
    private final MarketData marketData;
    private final ObjectMapper json;

    public FeedPublisher(FeedBuffer buffer, MarketSocketHandler sockets, SequencedEngine engine,
                         MarketData marketData, ObjectMapper json) {
        this.buffer = buffer;
        this.sockets = sockets;
        this.engine = engine;
        this.marketData = marketData;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${exchange.feed-interval-ms:250}")
    public void publish() {
        Set<String> dirty = buffer.drainDirtySymbols();
        List<Trade> trades = buffer.drainTrades();
        if (!sockets.hasSessions() || (dirty.isEmpty() && trades.isEmpty())) {
            return;
        }
        try {
            Map<String, BookSnapshot> books = engine.query(e -> {
                Map<String, BookSnapshot> out = new LinkedHashMap<>();
                dirty.forEach(symbol -> out.put(symbol, e.snapshot(symbol, FEED_DEPTH)));
                return out;
            }).get(1, TimeUnit.SECONDS);

            for (BookSnapshot snapshot : books.values()) {
                send("book", BookResponse.of(snapshot));
            }
            if (!trades.isEmpty()) {
                List<TradeResponse> tape = new ArrayList<>(trades.size());
                trades.forEach(t -> tape.add(TradeResponse.of(t)));
                send("trades", tape);
            }
            send("tickers", marketData.tickers().stream().map(TickerResponse::of).toList());
        } catch (Exception e) {
            log.warn("Market data publication skipped: {}", e.toString());
        }
    }

    private void send(String type, Object data) throws JsonProcessingException {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", type);
        message.put("data", data);
        sockets.broadcast(json.writeValueAsString(message));
    }
}
