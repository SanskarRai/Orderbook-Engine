package com.orderbook.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public class Order {
    private final String id;
    private final String symbol;
    private final String userId;
    private final Side side;
    private final OrderType type;
    private final BigDecimal price; // Nullable for MARKET orders
    private final long originalQuantity;
    private long remainingQuantity;
    private long sequence;
    private final Instant timestamp;

    public Order(String id, String symbol, String userId, Side side, OrderType type, BigDecimal price, long originalQuantity, long sequence, Instant timestamp) {
        this(id, symbol, userId, side, type, price, originalQuantity, originalQuantity, sequence, timestamp);
    }

    public Order(String id, String userId, Side side, OrderType type, BigDecimal price, long originalQuantity, long sequence, Instant timestamp) {
        this(id, "DEFAULT", userId, side, type, price, originalQuantity, originalQuantity, sequence, timestamp);
    }

    public Order(String id, String symbol, String userId, Side side, OrderType type, BigDecimal price, long originalQuantity, long remainingQuantity, long sequence, Instant timestamp) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.symbol = Objects.requireNonNull(symbol, "symbol must not be null");
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.side = Objects.requireNonNull(side, "side must not be null");
        this.type = Objects.requireNonNull(type, "type must not be null");
        if (originalQuantity <= 0) {
            throw new IllegalArgumentException("Quantity must be positive");
        }
        if (type == OrderType.LIMIT) {
            if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("Price must be positive for LIMIT orders");
            }
        }
        this.price = price;
        this.originalQuantity = originalQuantity;
        this.remainingQuantity = remainingQuantity;
        this.sequence = sequence;
        this.timestamp = Objects.requireNonNull(timestamp, "timestamp must not be null");
    }

    public String getId() {
        return id;
    }

    public String getSymbol() {
        return symbol;
    }

    public String getUserId() {
        return userId;
    }

    public Side getSide() {
        return side;
    }

    public OrderType getType() {
        return type;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public long getOriginalQuantity() {
        return originalQuantity;
    }

    public long getRemainingQuantity() {
        return remainingQuantity;
    }

    public void setRemainingQuantity(long remainingQuantity) {
        this.remainingQuantity = remainingQuantity;
    }

    public long getSequence() {
        return sequence;
    }

    public void setSequence(long sequence) {
        this.sequence = sequence;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public boolean isFilled() {
        return remainingQuantity <= 0;
    }

    public void reduceQuantity(long quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Quantity to reduce must be positive");
        }
        if (quantity > remainingQuantity) {
            throw new IllegalArgumentException("Cannot reduce quantity by more than remaining quantity");
        }
        this.remainingQuantity -= quantity;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Order order = (Order) o;
        return Objects.equals(id, order.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "Order{" +
                "id='" + id + '\'' +
                ", symbol='" + symbol + '\'' +
                ", userId='" + userId + '\'' +
                ", side=" + side +
                ", type=" + type +
                ", price=" + price +
                ", originalQuantity=" + originalQuantity +
                ", remainingQuantity=" + remainingQuantity +
                ", sequence=" + sequence +
                ", timestamp=" + timestamp +
                '}';
    }
}
