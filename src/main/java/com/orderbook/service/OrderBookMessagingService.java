package com.orderbook.service;

import com.orderbook.dto.BookDeltaDto;
import com.orderbook.dto.BookSnapshotDto;
import com.orderbook.dto.OrderRequestDto;
import com.orderbook.dto.PriceLevelDto;
import com.orderbook.dto.TradeDto;
import com.orderbook.engine.ConcurrentOrderGateway;
import com.orderbook.engine.MatchingEngine;
import com.orderbook.engine.OrderBook;
import com.orderbook.model.Order;
import com.orderbook.model.Trade;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Service
public class OrderBookMessagingService {

    private static final int PRICE_SCALE = 2;

    private final ConcurrentOrderGateway gateway;
    private final SimpMessagingTemplate messagingTemplate;
    private final ExecutorService broadcastExecutor = Executors.newSingleThreadExecutor();

    // Track last broadcasted aggregated quantities per symbol to compute exact deltas race-free
    private final Map<String, Map<BigDecimal, Long>> lastBroadcastedBids = new ConcurrentHashMap<>();
    private final Map<String, Map<BigDecimal, Long>> lastBroadcastedAsks = new ConcurrentHashMap<>();

    @Autowired
    public OrderBookMessagingService(SimpMessagingTemplate messagingTemplate) {
        this(new ConcurrentOrderGateway(), messagingTemplate);
    }

    public OrderBookMessagingService(ConcurrentOrderGateway gateway, SimpMessagingTemplate messagingTemplate) {
        this.gateway = gateway;
        this.messagingTemplate = messagingTemplate;
    }

    public ConcurrentOrderGateway getGateway() {
        return gateway;
    }

    public MatchingEngine getMatchingEngine() {
        return gateway.getMatchingEngine();
    }

    public void submitOrder(OrderRequestDto request) {
        String symbol = (request.symbol() != null) ? request.symbol() : "DEFAULT";
        OrderBook book = getMatchingEngine().getOrderBook(symbol);

        BigDecimal price = (request.price() != null) ? request.price().setScale(PRICE_SCALE, RoundingMode.HALF_UP) : null;

        Order order = new Order(
                request.id(),
                symbol,
                request.userId(),
                request.side(),
                request.type(),
                price,
                request.quantity(),
                0,
                Instant.now()
        );

        // Submit order asynchronously and obtain a CompletableFuture completed by single-writer thread
        CompletableFuture<List<Trade>> future = gateway.submitAsync(order);

        // Offload delta detection & broadcasting to broadcastExecutor
        broadcastExecutor.submit(() -> {
            try {
                // Deterministic wait for single-writer matching thread to complete processing this specific order
                List<Trade> trades = future.get(5, TimeUnit.SECONDS);

                Map<BigDecimal, Long> oldBids = lastBroadcastedBids.computeIfAbsent(symbol, s -> new HashMap<>());
                Map<BigDecimal, Long> oldAsks = lastBroadcastedAsks.computeIfAbsent(symbol, s -> new HashMap<>());

                Map<BigDecimal, Long> newBids = getAggregatedQuantities(book.getBids());
                Map<BigDecimal, Long> newAsks = getAggregatedQuantities(book.getAsks());

                List<PriceLevelDto> updatedBids = computeDeltas(oldBids, newBids);
                List<PriceLevelDto> updatedAsks = computeDeltas(oldAsks, newAsks);

                if (!updatedBids.isEmpty() || !updatedAsks.isEmpty()) {
                    BookDeltaDto delta = new BookDeltaDto(symbol, updatedBids, updatedAsks);
                    messagingTemplate.convertAndSend("/topic/book/" + symbol, delta);

                    lastBroadcastedBids.put(symbol, newBids);
                    lastBroadcastedAsks.put(symbol, newAsks);
                }

                if (trades != null && !trades.isEmpty()) {
                    for (Trade t : trades) {
                        TradeDto tradeDto = new TradeDto(t.buyOrderId(), t.sellOrderId(), t.price(), t.quantity(), t.timestamp());
                        messagingTemplate.convertAndSend("/topic/trades/" + symbol, tradeDto);
                    }
                }
            } catch (Exception e) {
                System.err.println("Broadcast error: " + e.getMessage());
            }
        });
    }

    public Order cancelOrder(String orderId) {
        Order cancelledOrder = getMatchingEngine().cancel(orderId);
        String symbol = cancelledOrder.getSymbol();

        broadcastExecutor.submit(() -> {
            BookSnapshotDto snapshot = getSnapshot(symbol);
            messagingTemplate.convertAndSend("/topic/book/" + symbol, snapshot);

            OrderBook book = getMatchingEngine().getOrderBook(symbol);
            lastBroadcastedBids.put(symbol, getAggregatedQuantities(book.getBids()));
            lastBroadcastedAsks.put(symbol, getAggregatedQuantities(book.getAsks()));
        });

        return cancelledOrder;
    }

    public BookSnapshotDto getSnapshot(String symbol) {
        OrderBook book = getMatchingEngine().getOrderBook(symbol);
        List<PriceLevelDto> bidLevels = new ArrayList<>();
        for (Map.Entry<BigDecimal, Deque<Order>> entry : book.getBids().entrySet()) {
            long sum = 0;
            for (Order o : entry.getValue()) sum += o.getRemainingQuantity();
            if (sum > 0) bidLevels.add(new PriceLevelDto(entry.getKey().setScale(PRICE_SCALE, RoundingMode.HALF_UP), sum));
        }

        List<PriceLevelDto> askLevels = new ArrayList<>();
        for (Map.Entry<BigDecimal, Deque<Order>> entry : book.getAsks().entrySet()) {
            long sum = 0;
            for (Order o : entry.getValue()) sum += o.getRemainingQuantity();
            if (sum > 0) askLevels.add(new PriceLevelDto(entry.getKey().setScale(PRICE_SCALE, RoundingMode.HALF_UP), sum));
        }

        return new BookSnapshotDto(symbol, bidLevels, askLevels);
    }

    private Map<BigDecimal, Long> getAggregatedQuantities(Map<BigDecimal, Deque<Order>> levels) {
        Map<BigDecimal, Long> result = new HashMap<>();
        for (Map.Entry<BigDecimal, Deque<Order>> entry : levels.entrySet()) {
            long sum = 0;
            for (Order o : entry.getValue()) {
                sum += o.getRemainingQuantity();
            }
            if (sum > 0) {
                result.put(entry.getKey().setScale(PRICE_SCALE, RoundingMode.HALF_UP), sum);
            }
        }
        return result;
    }

    private List<PriceLevelDto> computeDeltas(Map<BigDecimal, Long> oldMap, Map<BigDecimal, Long> newMap) {
        List<PriceLevelDto> deltas = new ArrayList<>();
        Set<BigDecimal> allPrices = new HashSet<>(oldMap.keySet());
        allPrices.addAll(newMap.keySet());

        for (BigDecimal price : allPrices) {
            long oldQty = oldMap.getOrDefault(price, 0L);
            long newQty = newMap.getOrDefault(price, 0L);
            if (oldQty != newQty) {
                deltas.add(new PriceLevelDto(price, newQty));
            }
        }
        return deltas;
    }
}
