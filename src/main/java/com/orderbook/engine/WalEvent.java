package com.orderbook.engine;

import com.orderbook.model.Order;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.model.Trade;

import java.math.BigDecimal;
import java.time.Instant;

public sealed interface WalEvent permits OrderSubmittedEvent, OrderCancelledEvent, TradeExecutedEvent {

    String serialize();

    static WalEvent deserialize(String line) {
        String[] parts = line.split("\\|", -1);
        String eventType = parts[0];
        return switch (eventType) {
            case "SUBMIT" -> OrderSubmittedEvent.fromParts(parts);
            case "CANCEL" -> OrderCancelledEvent.fromParts(parts);
            case "TRADE" -> TradeExecutedEvent.fromParts(parts);
            default -> throw new IllegalArgumentException("Unknown WAL event type: " + eventType);
        };
    }
}

record OrderSubmittedEvent(Order order) implements WalEvent {
    @Override
    public String serialize() {
        return "SUBMIT|" +
                order.getId() + "|" +
                (order.getSymbol() != null ? order.getSymbol() : "DEFAULT") + "|" +
                order.getUserId() + "|" +
                order.getSide().name() + "|" +
                order.getType().name() + "|" +
                (order.getPrice() != null ? order.getPrice().toPlainString() : "NULL") + "|" +
                order.getOriginalQuantity() + "|" +
                order.getSequence() + "|" +
                order.getTimestamp().toEpochMilli();
    }

    public static OrderSubmittedEvent fromParts(String[] parts) {
        String id = parts[1];
        String symbol = parts[2];
        String userId = parts[3];
        Side side = Side.valueOf(parts[4]);
        OrderType type = OrderType.valueOf(parts[5]);
        BigDecimal price = parts[6].equals("NULL") ? null : new BigDecimal(parts[6]);
        long qty = Long.parseLong(parts[7]);
        long sequence = Long.parseLong(parts[8]);
        Instant timestamp = Instant.ofEpochMilli(Long.parseLong(parts[9]));

        Order order = new Order(id, symbol, userId, side, type, price, qty, sequence, timestamp);
        return new OrderSubmittedEvent(order);
    }

    public Order toOrder() {
        return order;
    }
}

record OrderCancelledEvent(String orderId, long timestampMillis) implements WalEvent {
    @Override
    public String serialize() {
        return "CANCEL|" + orderId + "|" + timestampMillis;
    }

    public static OrderCancelledEvent fromParts(String[] parts) {
        String orderId = parts[1];
        long timestamp = Long.parseLong(parts[2]);
        return new OrderCancelledEvent(orderId, timestamp);
    }
}

record TradeExecutedEvent(Trade trade) implements WalEvent {
    @Override
    public String serialize() {
        return "TRADE|" +
                trade.buyOrderId() + "|" +
                trade.sellOrderId() + "|" +
                trade.price().toPlainString() + "|" +
                trade.quantity() + "|" +
                trade.timestamp().toEpochMilli();
    }

    public static TradeExecutedEvent fromParts(String[] parts) {
        String buyOrderId = parts[1];
        String sellOrderId = parts[2];
        BigDecimal price = new BigDecimal(parts[3]);
        long quantity = Long.parseLong(parts[4]);
        Instant timestamp = Instant.ofEpochMilli(Long.parseLong(parts[5]));
        Trade trade = new Trade(buyOrderId, sellOrderId, price, quantity, timestamp);
        return new TradeExecutedEvent(trade);
    }
}
