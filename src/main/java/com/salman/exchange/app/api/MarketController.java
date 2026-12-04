package com.salman.exchange.app.api;

import com.salman.exchange.app.api.Dtos.BookResponse;
import com.salman.exchange.app.api.Dtos.CandleResponse;
import com.salman.exchange.app.api.Dtos.InstrumentResponse;
import com.salman.exchange.app.api.Dtos.StatsResponse;
import com.salman.exchange.app.api.Dtos.TickerResponse;
import com.salman.exchange.app.api.Dtos.TradeResponse;
import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.SequencedEngine;
import com.salman.exchange.marketdata.MarketData;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
@Tag(name = "Market data")
public class MarketController {

    private final SequencedEngine engine;
    private final MarketData marketData;
    private final List<Instrument> instruments;

    public MarketController(SequencedEngine engine, MarketData marketData, List<Instrument> instruments) {
        this.engine = engine;
        this.marketData = marketData;
        this.instruments = instruments;
    }

    @GetMapping("/instruments")
    public List<InstrumentResponse> instruments() {
        return instruments.stream().map(InstrumentResponse::of).toList();
    }

    @GetMapping("/book/{symbol}")
    public BookResponse book(@PathVariable String symbol, @RequestParam(defaultValue = "10") int depth) {
        int clamped = Math.max(1, Math.min(depth, 50));
        return BookResponse.of(Await.result(engine.snapshot(symbol, clamped)));
    }

    @GetMapping("/trades/{symbol}")
    public List<TradeResponse> trades(@PathVariable String symbol, @RequestParam(defaultValue = "50") int limit) {
        return marketData.recentTrades(symbol, Math.max(1, Math.min(limit, 200))).stream()
                .map(TradeResponse::of).toList();
    }

    @GetMapping("/candles/{symbol}")
    public List<CandleResponse> candles(@PathVariable String symbol) {
        return marketData.candles(symbol).stream().map(CandleResponse::of).toList();
    }

    @GetMapping("/tickers")
    public List<TickerResponse> tickers() {
        return marketData.tickers().stream().map(TickerResponse::of).toList();
    }

    @GetMapping("/stats")
    public StatsResponse stats() {
        return Await.result(engine.query(e -> new StatsResponse(e.lastOrderId(), e.tradeCount())));
    }
}
