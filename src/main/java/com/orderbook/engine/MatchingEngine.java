package com.orderbook.engine;

import com.orderbook.exception.DuplicateOrderException;
import com.orderbook.exception.OrderNotFoundException;
import com.orderbook.model.Order;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.model.Trade;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;

public class MatchingEngine {
    private final Map<String, OrderBook> books = new HashMap<>();
    private final Set<String> processedOrderIds = new HashSet<>();
    private final Map<String, String> restingOrderSymbolMap = new HashMap<>();
    private long sequenceCounter = 0;
    private WriteAheadLog wal;

    public MatchingEngine() {
        this(null);
    }

    public MatchingEngine(WriteAheadLog wal) {
        this.wal = wal;
    }

    public void setWal(WriteAheadLog wal) {
        this.wal = wal;
    }

    public OrderBook getOrderBook(String symbol) {
        return books.computeIfAbsent(symbol, s -> new OrderBook());
    }

    public List<Trade> submit(Order order) {
        Objects.requireNonNull(order, "Order must not be null");

        if (!processedOrderIds.add(order.getId())) {
            throw new DuplicateOrderException(order.getId());
        }

        if (order.getSequence() <= 0) {
            order.setSequence(++sequenceCounter);
        } else if (order.getSequence() > sequenceCounter) {
            sequenceCounter = order.getSequence();
        }

        if (wal != null) {
            wal.logSubmitted(order);
        }

        String symbol = order.getSymbol() != null ? order.getSymbol() : "DEFAULT";
        OrderBook book = getOrderBook(symbol);
        List<Trade> trades = new ArrayList<>();

        if (order.getSide() == Side.BUY) {
            matchBuyOrder(order, book, trades);
        } else {
            matchSellOrder(order, book, trades);
        }

        if (wal != null && !trades.isEmpty()) {
            for (Trade trade : trades) {
                wal.logTrade(trade);
            }
        }

        if (order.getType() == OrderType.LIMIT && !order.isFilled()) {
            book.addRestingOrder(order);
            restingOrderSymbolMap.put(order.getId(), symbol);
        }

        return trades;
    }

    private void matchBuyOrder(Order incomingOrder, OrderBook book, List<Trade> trades) {
        NavigableMap<BigDecimal, Deque<Order>> asks = book.getAsks();
        Iterator<Map.Entry<BigDecimal, Deque<Order>>> priceLevelIterator = asks.entrySet().iterator();

        while (priceLevelIterator.hasNext() && !incomingOrder.isFilled()) {
            Map.Entry<BigDecimal, Deque<Order>> levelEntry = priceLevelIterator.next();
            BigDecimal askPrice = levelEntry.getKey();

            if (incomingOrder.getType() == OrderType.LIMIT) {
                if (askPrice.compareTo(incomingOrder.getPrice()) > 0) {
                    break;
                }
            }

            Deque<Order> deque = levelEntry.getValue();
            Iterator<Order> orderIterator = deque.iterator();

            while (orderIterator.hasNext() && !incomingOrder.isFilled()) {
                Order restingAsk = orderIterator.next();

                if (restingAsk.getUserId().equals(incomingOrder.getUserId())) {
                    continue;
                }

                long tradeQty = Math.min(incomingOrder.getRemainingQuantity(), restingAsk.getRemainingQuantity());
                BigDecimal tradePrice = restingAsk.getPrice();

                incomingOrder.reduceQuantity(tradeQty);
                restingAsk.reduceQuantity(tradeQty);

                trades.add(new Trade(
                        incomingOrder.getId(),
                        restingAsk.getId(),
                        tradePrice,
                        tradeQty,
                        Instant.now()
                ));

                if (restingAsk.isFilled()) {
                    orderIterator.remove();
                    book.removeOrderFromLookup(restingAsk.getId());
                    restingOrderSymbolMap.remove(restingAsk.getId());
                }
            }

            if (deque.isEmpty()) {
                priceLevelIterator.remove();
            }
        }
    }

    private void matchSellOrder(Order incomingOrder, OrderBook book, List<Trade> trades) {
        NavigableMap<BigDecimal, Deque<Order>> bids = book.getBids();
        Iterator<Map.Entry<BigDecimal, Deque<Order>>> priceLevelIterator = bids.entrySet().iterator();

        while (priceLevelIterator.hasNext() && !incomingOrder.isFilled()) {
            Map.Entry<BigDecimal, Deque<Order>> levelEntry = priceLevelIterator.next();
            BigDecimal bidPrice = levelEntry.getKey();

            if (incomingOrder.getType() == OrderType.LIMIT) {
                if (bidPrice.compareTo(incomingOrder.getPrice()) < 0) {
                    break;
                }
            }

            Deque<Order> deque = levelEntry.getValue();
            Iterator<Order> orderIterator = deque.iterator();

            while (orderIterator.hasNext() && !incomingOrder.isFilled()) {
                Order restingBid = orderIterator.next();

                if (restingBid.getUserId().equals(incomingOrder.getUserId())) {
                    continue;
                }

                long tradeQty = Math.min(incomingOrder.getRemainingQuantity(), restingBid.getRemainingQuantity());
                BigDecimal tradePrice = restingBid.getPrice();

                incomingOrder.reduceQuantity(tradeQty);
                restingBid.reduceQuantity(tradeQty);

                trades.add(new Trade(
                        restingBid.getId(),
                        incomingOrder.getId(),
                        tradePrice,
                        tradeQty,
                        Instant.now()
                ));

                if (restingBid.isFilled()) {
                    orderIterator.remove();
                    book.removeOrderFromLookup(restingBid.getId());
                    restingOrderSymbolMap.remove(restingBid.getId());
                }
            }

            if (deque.isEmpty()) {
                priceLevelIterator.remove();
            }
        }
    }

    public Order cancel(String orderId) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        String symbol = restingOrderSymbolMap.remove(orderId);
        if (symbol == null) {
            throw new OrderNotFoundException(orderId);
        }
        OrderBook book = books.get(symbol);
        if (book == null) {
            throw new OrderNotFoundException(orderId);
        }
        Order cancelled = book.removeOrder(orderId);
        if (wal != null) {
            wal.logCancelled(orderId);
        }
        return cancelled;
    }
}
