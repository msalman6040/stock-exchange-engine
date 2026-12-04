package com.salman.exchange.engine;

/**
 * A live order. Mutable on purpose: the engine updates fills in place on its single writer thread,
 * so no locking is needed. Read-only views for other threads are taken with {@link #view()}.
 */
public final class Order {

    private final long orderId;
    private final String traderId;
    private final String symbol;
    private final Side side;
    private final OrderType type;
    private final TimeInForce timeInForce;
    private final long priceTicks;
    private final long quantity;
    private final long timestamp;
    private long remaining;
    private OrderStatus status = OrderStatus.NEW;

    public Order(long orderId, OrderRequest request, long timestamp) {
        this.orderId = orderId;
        this.traderId = request.traderId();
        this.symbol = request.symbol();
        this.side = request.side();
        this.type = request.type();
        this.timeInForce = request.timeInForce();
        this.priceTicks = request.type() == OrderType.MARKET ? 0 : request.priceTicks();
        this.quantity = request.quantity();
        this.remaining = request.quantity();
        this.timestamp = timestamp;
    }

    /** True if this order is willing to trade at the given opposite-side price. */
    boolean acceptsPrice(long oppositePrice) {
        if (type == OrderType.MARKET) {
            return true;
        }
        return side == Side.BUY ? priceTicks >= oppositePrice : priceTicks <= oppositePrice;
    }

    void fill(long qty) {
        if (qty <= 0 || qty > remaining) {
            throw new IllegalStateException("Invalid fill of " + qty + " on order " + orderId + " with " + remaining + " remaining");
        }
        remaining -= qty;
        status = remaining == 0 ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
    }

    void cancel() {
        status = OrderStatus.CANCELLED;
    }

    void reject() {
        status = OrderStatus.REJECTED;
    }

    public OrderView view() {
        return new OrderView(orderId, traderId, symbol, side, type, timeInForce, priceTicks, quantity,
                quantity - remaining, remaining, status, timestamp);
    }

    public long orderId() { return orderId; }
    public String traderId() { return traderId; }
    public String symbol() { return symbol; }
    public Side side() { return side; }
    public OrderType type() { return type; }
    public TimeInForce timeInForce() { return timeInForce; }
    public long priceTicks() { return priceTicks; }
    public long quantity() { return quantity; }
    public long remaining() { return remaining; }
    public long filled() { return quantity - remaining; }
    public OrderStatus status() { return status; }
    public long timestamp() { return timestamp; }

    @Override
    public String toString() {
        return "Order#" + orderId + "[" + traderId + " " + side + " " + remaining + "/" + quantity + " " + symbol
                + (type == OrderType.MARKET ? " MKT" : " @" + priceTicks) + " " + status + "]";
    }
}
