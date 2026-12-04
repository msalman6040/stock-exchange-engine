package com.salman.exchange.engine;

import com.salman.exchange.journal.Command;
import com.salman.exchange.journal.CommandJournal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The exchange core: validates orders, routes them to the right {@link OrderBook}, assigns IDs, journals
 * accepted commands and notifies listeners.
 *
 * <p>Deterministic and single-threaded. Given the same sequence of commands (including their timestamps) it
 * always produces the same orders, trades and books, which is what makes {@link #replay(List)} a correct recovery
 * mechanism. Concurrency is handled one level up by {@link SequencedEngine}, which feeds this class from a single
 * writer thread (the design used by LMAX and most modern exchanges).
 */
public final class MatchingEngine {

    private static final Pattern TRADER_ID = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private final Map<String, Instrument> instruments = new LinkedHashMap<>();
    private final Map<String, OrderBook> books = new LinkedHashMap<>();
    private final RiskLimits limits;
    private final CommandJournal journal;
    private final List<EngineListener> listeners = new ArrayList<>();
    private long nextOrderId = 1;
    private long nextTradeId = 1;
    private long tradeCount;

    public MatchingEngine(Collection<Instrument> instruments, RiskLimits limits, CommandJournal journal) {
        for (Instrument instrument : instruments) {
            this.instruments.put(instrument.symbol(), instrument);
            this.books.put(instrument.symbol(), new OrderBook(instrument.symbol()));
        }
        this.limits = limits;
        this.journal = journal;
    }

    public MatchingEngine(Collection<Instrument> instruments) {
        this(instruments, RiskLimits.DEFAULT, CommandJournal.NONE);
    }

    public void addListener(EngineListener listener) {
        listeners.add(listener);
    }

    /** Validates, journals and executes a new order. Rejected orders are not journaled and change nothing. */
    public MatchResult submit(OrderRequest request, long timestamp) {
        String problem = validate(request);
        if (problem != null) {
            return MatchResult.rejected(request, problem, timestamp);
        }
        OrderRequest normalized = normalize(request);
        journal.append(new Command.NewOrder(normalized, timestamp));
        return execute(normalized, timestamp);
    }

    /** Cancels a resting order owned by {@code traderId}. Returns empty if it is not open or not theirs. */
    public Optional<OrderView> cancel(String symbol, long orderId, String traderId, long timestamp) {
        OrderBook book = books.get(symbol);
        if (book == null) {
            return Optional.empty();
        }
        Optional<Order> found = book.find(orderId).filter(o -> o.traderId().equals(traderId));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        journal.append(new Command.Cancel(symbol, orderId, traderId, timestamp));
        return applyCancel(book, orderId, traderId);
    }

    /**
     * Rebuilds state from a journal. Must be called on a fresh engine before any new orders.
     * Commands are applied without being journaled again.
     */
    public void replay(List<Command> commands) {
        if (nextOrderId != 1) {
            throw new IllegalStateException("Replay must run on a fresh engine");
        }
        for (Command command : commands) {
            if (command instanceof Command.NewOrder n) {
                execute(n.request(), n.timestamp());
            } else if (command instanceof Command.Cancel c) {
                applyCancel(books.get(c.symbol()), c.orderId(), c.traderId());
            }
        }
    }

    public BookSnapshot snapshot(String symbol, int depth) {
        OrderBook book = books.get(symbol);
        if (book == null) {
            throw new IllegalArgumentException("Unknown symbol " + symbol);
        }
        return book.snapshot(depth);
    }

    public List<OrderView> openOrders(String traderId) {
        List<OrderView> out = new ArrayList<>();
        for (OrderBook book : books.values()) {
            for (Order order : book.liveOrders()) {
                if (order.traderId().equals(traderId)) {
                    out.add(order.view());
                }
            }
        }
        out.sort(Comparator.comparingLong(OrderView::orderId));
        return out;
    }

    public Collection<Instrument> instruments() {
        return instruments.values();
    }

    public Optional<Instrument> instrument(String symbol) {
        return Optional.ofNullable(instruments.get(symbol));
    }

    public OrderBook book(String symbol) {
        return books.get(symbol);
    }

    public long tradeCount() {
        return tradeCount;
    }

    public long lastOrderId() {
        return nextOrderId - 1;
    }

    /** The price the collar is measured from: the last trade, or the instrument's reference price before any trade. */
    public long referencePrice(String symbol) {
        long last = books.get(symbol).lastTradePriceTicks();
        return last > 0 ? last : instruments.get(symbol).referencePriceTicks();
    }

    private MatchResult execute(OrderRequest request, long timestamp) {
        OrderBook book = books.get(request.symbol());
        Order order = new Order(nextOrderId++, request, timestamp);
        MatchResult result = book.submit(order, () -> nextTradeId++, timestamp);
        tradeCount += result.trades().size();
        for (EngineListener listener : listeners) {
            for (Trade trade : result.trades()) {
                listener.onTrade(trade);
            }
            listener.onOrderUpdate(result.order());
            listener.onBookChanged(book.symbol());
        }
        return result;
    }

    private Optional<OrderView> applyCancel(OrderBook book, long orderId, String traderId) {
        Optional<OrderView> cancelled = book.cancel(orderId, traderId).map(Order::view);
        cancelled.ifPresent(view -> listeners.forEach(l -> {
            l.onOrderUpdate(view);
            l.onBookChanged(book.symbol());
        }));
        return cancelled;
    }

    /** Market orders can never rest, so a market GTC is treated as IOC. */
    private static OrderRequest normalize(OrderRequest request) {
        if (request.type() == OrderType.MARKET && request.timeInForce() == TimeInForce.GTC) {
            return request.withTimeInForce(TimeInForce.IOC);
        }
        return request;
    }

    private String validate(OrderRequest r) {
        if (r.traderId() == null || !TRADER_ID.matcher(r.traderId()).matches()) {
            return "Trader ID must be 1-32 letters, digits, '-' or '_'";
        }
        if (r.side() == null || r.type() == null || r.timeInForce() == null) {
            return "Side, order type and time in force are required";
        }
        Instrument instrument = r.symbol() == null ? null : instruments.get(r.symbol());
        if (instrument == null) {
            return "Unknown symbol " + r.symbol();
        }
        if (r.quantity() <= 0) {
            return "Quantity must be positive";
        }
        if (r.quantity() > limits.maxOrderQuantity()) {
            return "Quantity exceeds the maximum of " + limits.maxOrderQuantity() + " per order";
        }
        if (r.type() == OrderType.LIMIT) {
            if (r.priceTicks() <= 0) {
                return "Limit price must be positive";
            }
            if (r.priceTicks() % instrument.tickSizeTicks() != 0) {
                return "Price must be a multiple of the tick size";
            }
            long reference = referencePrice(r.symbol());
            long band = reference * limits.priceCollarPercent() / 100;
            if (Math.abs(r.priceTicks() - reference) > band) {
                return "Price is outside the " + limits.priceCollarPercent() + "% collar around the reference price";
            }
        }
        return null;
    }
}
