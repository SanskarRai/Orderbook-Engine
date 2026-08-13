package com.orderbook.engine;

import com.orderbook.exception.QueueFullException;
import com.orderbook.model.Order;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.model.Trade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ConcurrentOrderGatewayTest {

    private ConcurrentOrderGateway gateway;
    private static final String SYMBOL = "AAPL";
    private static final int NUM_THREADS = 20;
    private static final int ORDERS_PER_THREAD = 500;
    private static final int TOTAL_ORDERS = NUM_THREADS * ORDERS_PER_THREAD; // Exactly 10,000 orders

    @BeforeEach
    void setUp() {
        // Bounded queue capacity set to 20,000 to provide a 2x safety margin over total orders submitted (10,000)
        gateway = new ConcurrentOrderGateway(new MatchingEngine(), 20_000);
    }

    @Test
    void testConcurrentOrderSubmission20Threads() throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(NUM_THREADS);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(NUM_THREADS);

        AtomicLong totalSubmittedQty = new AtomicLong(0);
        AtomicLong totalAcceptedCount = new AtomicLong(0);
        List<Order> submittedMarketOrders = new CopyOnWriteArrayList<>();

        for (int threadIdx = 0; threadIdx < NUM_THREADS; threadIdx++) {
            final int tId = threadIdx;
            executor.submit(() -> {
                try {
                    startLatch.await(); // Synchronize start of all 20 producer threads
                    Random random = new Random(42 + tId);

                    for (int i = 0; i < ORDERS_PER_THREAD; i++) {
                        // Unique order ID per thread: "t" + threadIndex + "_ord_" + orderIndex
                        // Guarantees zero ID collisions across producer threads without relying on Random for IDs
                        String orderId = "t" + tId + "_ord_" + i;
                        String userId = "user_" + random.nextInt(25);
                        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
                        OrderType type = (random.nextDouble() < 0.8) ? OrderType.LIMIT : OrderType.MARKET;
                        long qty = 1 + random.nextInt(100);
                        BigDecimal price = (type == OrderType.LIMIT) ? BigDecimal.valueOf(95 + random.nextInt(10)) : null;

                        // Pass 0 for sequence so MatchingEngine assigns authoritative arrival sequence on the single-writer thread
                        Order order = new Order(orderId, SYMBOL, userId, side, type, price, qty, 0, Instant.now());
                        totalSubmittedQty.addAndGet(qty);

                        if (type == OrderType.MARKET) {
                            submittedMarketOrders.add(order);
                        }

                        // Submit order asynchronously; if QueueFullException occurs, retry until accepted
                        boolean accepted = false;
                        while (!accepted) {
                            try {
                                gateway.submitAsync(order);
                                accepted = true;
                                totalAcceptedCount.incrementAndGet();
                            } catch (QueueFullException e) {
                                Thread.sleep(1); // Short backoff if queue transiently fills
                            }
                        }
                    }
                } catch (Exception e) {
                    fail("Producer thread " + tId + " threw unexpected exception: " + e.getMessage());
                } finally {
                    finishLatch.countDown();
                }
            });
        }

        // Release all 20 producer threads simultaneously
        startLatch.countDown();
        assertTrue(finishLatch.await(30, TimeUnit.SECONDS), "Producer threads did not finish submission within 30s");
        executor.shutdown();

        // Confirm exactly 10,000 orders were accepted by the gateway
        assertEquals(TOTAL_ORDERS, totalAcceptedCount.get(), "All 10,000 orders must be accepted by the gateway");

        // Deterministic Drain: gateway.shutdown() sets running=false and calls workerThread.join(),
        // blocking until the single-writer thread finishes draining every remaining order in the queue.
        gateway.shutdown();
        assertEquals(0, gateway.getQueueSize(), "Queue must be empty after gateway shutdown");
        assertEquals(TOTAL_ORDERS, gateway.getProcessedOrderCount(), "Consumer thread must process all 10,000 orders");

        // Calculate metrics
        MatchingEngine engine = gateway.getMatchingEngine();
        OrderBook book = engine.getOrderBook(SYMBOL);

        long totalTradedQty = 0;
        List<Trade> allTrades = gateway.getAllExecutedTrades();
        for (Trade trade : allTrades) {
            totalTradedQty += trade.quantity();
        }

        long totalDiscardedMarketQty = 0;
        for (Order mktOrder : submittedMarketOrders) {
            if (!mktOrder.isFilled()) {
                totalDiscardedMarketQty += mktOrder.getRemainingQuantity();
            }
        }

        long totalRestingQty = 0;
        long totalRestingOrders = 0;
        for (Deque<Order> level : book.getBids().values()) {
            totalRestingOrders += level.size();
            for (Order o : level) {
                totalRestingQty += o.getRemainingQuantity();
            }
        }
        for (Deque<Order> level : book.getAsks().values()) {
            totalRestingOrders += level.size();
            for (Order o : level) {
                totalRestingQty += o.getRemainingQuantity();
            }
        }

        System.out.println("=================================================");
        System.out.println("   CONCURRENT 20-THREAD STRESS TEST RESULTS      ");
        System.out.println("=================================================");
        System.out.println("Producer Threads       : " + NUM_THREADS);
        System.out.println("Orders Per Thread      : " + ORDERS_PER_THREAD);
        System.out.println("Total Orders Submitted : " + TOTAL_ORDERS);
        System.out.println("Total Accepted Orders  : " + totalAcceptedCount.get());
        System.out.println("Total Processed Orders : " + gateway.getProcessedOrderCount());
        System.out.println("Total Quantity Submitted: " + totalSubmittedQty.get());
        System.out.println("Total Trades Executed  : " + allTrades.size());
        System.out.println("Total Traded Quantity  : " + totalTradedQty);
        System.out.println("Total Discarded Mkt Qty: " + totalDiscardedMarketQty);
        System.out.println("Resting Orders Remaining: " + totalRestingOrders);
        System.out.println("Resting Quantity Remaining: " + totalRestingQty);
        System.out.println("=================================================");

        // --- Invariant 1: Quantity Conservation ---
        assertEquals(totalSubmittedQty.get(), (2 * totalTradedQty) + totalRestingQty + totalDiscardedMarketQty,
                "Quantity conservation invariant failed!");

        // --- Invariant 2: Uncrossed Book (Cross-User) ---
        for (Map.Entry<BigDecimal, Deque<Order>> bidEntry : book.getBids().entrySet()) {
            BigDecimal bidPrice = bidEntry.getKey();
            for (Order bidOrder : bidEntry.getValue()) {
                for (Map.Entry<BigDecimal, Deque<Order>> askEntry : book.getAsks().entrySet()) {
                    BigDecimal askPrice = askEntry.getKey();
                    if (bidPrice.compareTo(askPrice) >= 0) {
                        for (Order askOrder : askEntry.getValue()) {
                            assertTrue(bidOrder.getUserId().equals(askOrder.getUserId()),
                                    "Found crossed orders between DIFFERENT users: bidPrice=" + bidPrice +
                                            " (user=" + bidOrder.getUserId() + "), askPrice=" + askPrice +
                                            " (user=" + askOrder.getUserId() + ")");
                        }
                    }
                }
            }
        }

        // --- Invariant 3: FIFO / Sequence Order Preservation ---
        for (Deque<Order> level : book.getBids().values()) {
            long prevSeq = -1;
            for (Order o : level) {
                assertTrue(o.getSequence() > prevSeq, "FIFO sequence order violated in bids deque");
                prevSeq = o.getSequence();
            }
        }
        for (Deque<Order> level : book.getAsks().values()) {
            long prevSeq = -1;
            for (Order o : level) {
                assertTrue(o.getSequence() > prevSeq, "FIFO sequence order violated in asks deque");
                prevSeq = o.getSequence();
            }
        }
    }

    @Test
    void testQueueFullExceptionWhenCapacityExceeded() throws InterruptedException {
        ConcurrentOrderGateway smallGateway = new ConcurrentOrderGateway(new MatchingEngine(), 2);

        assertThrows(QueueFullException.class, () -> {
            for (int i = 1; i <= 10_000; i++) {
                Order extra = new Order("overflow_" + i, SYMBOL, "user", Side.BUY, OrderType.LIMIT, new BigDecimal("100.00"), 10, i, Instant.now());
                smallGateway.submitAsync(extra);
            }
        });

        smallGateway.shutdown();
    }
}
