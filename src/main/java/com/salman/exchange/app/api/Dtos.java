package com.salman.exchange.app.api;

import com.salman.exchange.engine.BookLevel;
import com.salman.exchange.engine.BookSnapshot;
import com.salman.exchange.engine.Instrument;
import com.salman.exchange.engine.MatchResult;
import com.salman.exchange.engine.OrderStatus;
import com.salman.exchange.engine.OrderType;
import com.salman.exchange.engine.OrderView;
import com.salman.exchange.engine.Side;
import com.salman.exchange.engine.TimeInForce;
import com.salman.exchange.engine.Trade;
import com.salman.exchange.marketdata.Candle;
import com.salman.exchange.marketdata.Ticker;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.List;

import static com.salman.exchange.app.api.Prices.toDecimal;

/** Request and response bodies. Prices are dollars on the wire and cents inside the engine. */
public final class Dtos {

    private Dtos() {
    }

    public record PlaceOrderRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,32}", message = "must be 1-32 letters, digits, '-' or '_'") String traderId,
            @NotBlank String symbol,
            @NotNull Side side,
            @NotNull OrderType type,
            TimeInForce timeInForce,
            BigDecimal price,
            @Positive long quantity) {
    }

    public record TradeResponse(long tradeId, String symbol, BigDecimal price, long quantity, Side aggressor,
                                long buyOrderId, long sellOrderId, long timestamp) {
        public static TradeResponse of(Trade t) {
            return new TradeResponse(t.tradeId(), t.symbol(), toDecimal(t.priceTicks()), t.quantity(),
                    t.aggressorSide(), t.buyOrderId(), t.sellOrderId(), t.timestamp());
        }
    }

    public record OrderResponse(long orderId, String traderId, String symbol, Side side, OrderType type,
                                TimeInForce timeInForce, BigDecimal price, long quantity, long filledQuantity,
                                long remainingQuantity, OrderStatus status, String reason, List<TradeResponse> trades) {

        public static OrderResponse of(MatchResult r) {
            return of(r.order(), r.reason(), r.trades().stream().map(TradeResponse::of).toList());
        }

        public static OrderResponse of(OrderView o, String reason, List<TradeResponse> trades) {
            return new OrderResponse(o.orderId(), o.traderId(), o.symbol(), o.side(), o.type(), o.timeInForce(),
                    o.type() == OrderType.MARKET ? null : toDecimal(o.priceTicks()), o.quantity(), o.filledQuantity(),
                    o.remainingQuantity(), o.status(), reason, trades);
        }
    }

    public record LevelResponse(BigDecimal price, long quantity, int orders) {
        static LevelResponse of(BookLevel l) {
            return new LevelResponse(toDecimal(l.priceTicks()), l.quantity(), l.orderCount());
        }
    }

    public record BookResponse(String symbol, List<LevelResponse> bids, List<LevelResponse> asks,
                               BigDecimal lastPrice, BigDecimal spread) {
        public static BookResponse of(BookSnapshot s) {
            BigDecimal spread = s.bestBid() != null && s.bestAsk() != null
                    ? toDecimal(s.bestAsk() - s.bestBid()) : null;
            return new BookResponse(s.symbol(), s.bids().stream().map(LevelResponse::of).toList(),
                    s.asks().stream().map(LevelResponse::of).toList(),
                    s.lastTradePriceTicks() == 0 ? null : toDecimal(s.lastTradePriceTicks()), spread);
        }
    }

    public record TickerResponse(String symbol, BigDecimal last, BigDecimal open, BigDecimal high, BigDecimal low,
                                 long volume, long trades, BigDecimal vwap, BigDecimal reference,
                                 BigDecimal changePercent) {
        public static TickerResponse of(Ticker t) {
            long last = t.lastTicks() == 0 ? t.referenceTicks() : t.lastTicks();
            return new TickerResponse(t.symbol(), toDecimal(last), toDecimal(t.openTicks()), toDecimal(t.highTicks()),
                    toDecimal(t.lowTicks()), t.volume(), t.tradeCount(), toDecimal(t.vwapTicks()),
                    toDecimal(t.referenceTicks()), BigDecimal.valueOf(t.changeBasisPoints(), 2));
        }
    }

    public record CandleResponse(long time, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
                                 long volume) {
        public static CandleResponse of(Candle c) {
            return new CandleResponse(c.startMillis(), toDecimal(c.open()), toDecimal(c.high()), toDecimal(c.low()),
                    toDecimal(c.close()), c.volume());
        }
    }

    public record InstrumentResponse(String symbol, String name, BigDecimal referencePrice, BigDecimal tickSize) {
        public static InstrumentResponse of(Instrument i) {
            return new InstrumentResponse(i.symbol(), i.name(), toDecimal(i.referencePriceTicks()),
                    toDecimal(i.tickSizeTicks()));
        }
    }

    public record StatsResponse(long ordersAccepted, long trades) {
    }

    public record ErrorResponse(int status, String error, String message, List<String> details) {
    }
}
