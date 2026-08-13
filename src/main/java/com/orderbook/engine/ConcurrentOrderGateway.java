package com.orderbook.engine;

import com.orderbook.exception.QueueFullException;
import com.orderbook.model.Order;
import com.orderbook.model.Trade;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class ConcurrentOrderGateway {

    public record OrderTask(Order order, CompletableFuture<List<Trade>> future) {}

    private final MatchingEngine matchingEngine;
    private final BlockingQueue<OrderTask> queue;
    private final int capacity;
    private final Thread workerThread;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final List<Trade> allExecutedTrades = new CopyOnWriteArrayList<>();
    private final AtomicLong processedOrderCount = new AtomicLong(0);

    public ConcurrentOrderGateway() {
        this(new MatchingEngine(), 10_000);
    }

    public ConcurrentOrderGateway(MatchingEngine matchingEngine, int capacity) {
        this.matchingEngine = Objects.requireNonNull(matchingEngine, "MatchingEngine must not be null");
        this.capacity = capacity;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.workerThread = new Thread(this::processQueue, "OrderBook-SingleWriter-Thread");
        this.workerThread.start();
    }

    public CompletableFuture<List<Trade>> submitAsync(Order order) {
        Objects.requireNonNull(order, "Order must not be null");
        if (!running.get()) {
            throw new IllegalStateException("Gateway is shut down");
        }
        CompletableFuture<List<Trade>> future = new CompletableFuture<>();
        OrderTask task = new OrderTask(order, future);
        if (!queue.offer(task)) {
            throw new QueueFullException("Submission queue is full (capacity: " + capacity + ")");
        }
        return future;
    }

    private void processQueue() {
        while (running.get() || !queue.isEmpty()) {
            try {
                OrderTask task = queue.poll(50, TimeUnit.MILLISECONDS);
                if (task != null) {
                    try {
                        List<Trade> trades = matchingEngine.submit(task.order());
                        if (!trades.isEmpty()) {
                            allExecutedTrades.addAll(trades);
                        }
                        processedOrderCount.incrementAndGet();
                        task.future().complete(trades);
                    } catch (Throwable t) {
                        task.future().completeExceptionally(t);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                System.err.println("Error processing order: " + e.getMessage());
            }
        }
    }

    public void shutdown() throws InterruptedException {
        running.set(false);
        workerThread.join();
    }

    public MatchingEngine getMatchingEngine() {
        return matchingEngine;
    }

    public List<Trade> getAllExecutedTrades() {
        return Collections.unmodifiableList(allExecutedTrades);
    }

    public int getQueueSize() {
        return queue.size();
    }

    public long getProcessedOrderCount() {
        return processedOrderCount.get();
    }
}
