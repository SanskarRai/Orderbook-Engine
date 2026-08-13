package com.orderbook.engine;

import com.orderbook.exception.DuplicateOrderException;
import com.orderbook.exception.OrderNotFoundException;
import com.orderbook.model.Order;
import com.orderbook.model.Side;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentSkipListMap;

public class OrderBook {
    private final ConcurrentSkipListMap<BigDecimal, Deque<Order>> bids;
    private final ConcurrentSkipListMap<BigDecimal, Deque<Order>> asks;
    private final Map<String, Order> ordersById;

    public OrderBook() {
        this.bids = new ConcurrentSkipListMap<>(Comparator.reverseOrder());
        this.asks = new ConcurrentSkipListMap<>(Comparator.naturalOrder());
        this.ordersById = new ConcurrentHashMap<>();
    }

    public void addRestingOrder(Order order) {
        Objects.requireNonNull(order, "Order must not be null");
        if (ordersById.containsKey(order.getId())) {
            throw new DuplicateOrderException(order.getId());
        }
        if (order.getPrice() == null) {
            throw new IllegalArgumentException("Resting order must have a price");
        }

        ConcurrentSkipListMap<BigDecimal, Deque<Order>> targetMap = (order.getSide() == Side.BUY) ? bids : asks;
        targetMap.computeIfAbsent(order.getPrice(), k -> new ConcurrentLinkedDeque<>()).addLast(order);
        ordersById.put(order.getId(), order);
    }

    public Order removeOrder(String orderId) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        Order order = ordersById.remove(orderId);
        if (order == null) {
            throw new OrderNotFoundException(orderId);
        }

        ConcurrentSkipListMap<BigDecimal, Deque<Order>> targetMap = (order.getSide() == Side.BUY) ? bids : asks;
        Deque<Order> level = targetMap.get(order.getPrice());
        if (level != null) {
            level.remove(order);
            if (level.isEmpty()) {
                targetMap.remove(order.getPrice(), level);
            }
        }
        return order;
    }

    public void removeOrderFromLookup(String orderId) {
        ordersById.remove(orderId);
    }

    public BigDecimal bestBid() {
        return bids.isEmpty() ? null : bids.firstKey();
    }

    public BigDecimal bestAsk() {
        return asks.isEmpty() ? null : asks.firstKey();
    }

    public NavigableMap<BigDecimal, Deque<Order>> peekBidLevels() {
        return Collections.unmodifiableNavigableMap(bids);
    }

    public NavigableMap<BigDecimal, Deque<Order>> peekAskLevels() {
        return Collections.unmodifiableNavigableMap(asks);
    }

    public ConcurrentSkipListMap<BigDecimal, Deque<Order>> getBids() {
        return bids;
    }

    public ConcurrentSkipListMap<BigDecimal, Deque<Order>> getAsks() {
        return asks;
    }

    public Order getOrder(String orderId) {
        return ordersById.get(orderId);
    }

    public boolean containsOrder(String orderId) {
        return ordersById.containsKey(orderId);
    }
}
