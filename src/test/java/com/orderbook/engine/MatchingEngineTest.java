package com.orderbook.engine;

import com.orderbook.exception.DuplicateOrderException;
import com.orderbook.exception.OrderNotFoundException;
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

import static org.junit.jupiter.api.Assertions.*;

class MatchingEngineTest {

    private MatchingEngine engine;
    private static final String SYMBOL = "AAPL";

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine();
    }

    private Order createLimitOrder(String id, String userId, Side side, String priceStr, long qty, long seq) {
        return new Order(id, SYMBOL, userId, side, OrderType.LIMIT, new BigDecimal(priceStr), qty, seq, Instant.now());
    }

    private Order createMarketOrder(String id, String userId, Side side, long qty, long seq) {
        return new Order(id, SYMBOL, userId, side, OrderType.MARKET, null, qty, seq, Instant.now());
    }

    @Test
    void testSimpleFullFillLimitMatch() {
        Order ask = createLimitOrder("ask1", "user1", Side.SELL, "100.00", 10, 1);
        Order bid = createLimitOrder("bid1", "user2", Side.BUY, "100.00", 10, 2);

        assertTrue(engine.submit(ask).isEmpty());
        List<Trade> trades = engine.submit(bid);

        assertEquals(1, trades.size());
        Trade trade = trades.get(0);
        assertEquals("bid1", trade.buyOrderId());
        assertEquals("ask1", trade.sellOrderId());
        assertEquals(new BigDecimal("100.00"), trade.price());
        assertEquals(10, trade.quantity());

        OrderBook book = engine.getOrderBook(SYMBOL);
        assertNull(book.bestAsk());
        assertNull(book.bestBid());
    }

    @Test
    void testPartialFill() {
        Order ask = createLimitOrder("ask1", "user1", Side.SELL, "100.00", 10, 1);
        Order bid = createLimitOrder("bid1", "user2", Side.BUY, "100.00", 4, 2);

        engine.submit(ask);
        List<Trade> trades = engine.submit(bid);

        assertEquals(1, trades.size());
        Trade trade = trades.get(0);
        assertEquals(4, trade.quantity());
        assertEquals(new BigDecimal("100.00"), trade.price());

        OrderBook book = engine.getOrderBook(SYMBOL);
        assertEquals(new BigDecimal("100.00"), book.bestAsk());
        Order remainingAsk = book.getOrder("ask1");
        assertNotNull(remainingAsk);
        assertEquals(6, remainingAsk.getRemainingQuantity());
    }

    @Test
    void testMarketOrderConsumingMultiplePriceLevels() {
        Order ask1 = createLimitOrder("ask1", "user1", Side.SELL, "100.00", 5, 1);
        Order ask2 = createLimitOrder("ask2", "user2", Side.SELL, "101.00", 10, 2);
        Order ask3 = createLimitOrder("ask3", "user3", Side.SELL, "102.00", 15, 3);
        
        // Submit a market buy order for 20 units (exceeds level 1 + level 2, consumes part of level 3)
        Order mktBid = createMarketOrder("mkt1", "user4", Side.BUY, 20, 4);

        engine.submit(ask1);
        engine.submit(ask2);
        engine.submit(ask3);
        List<Trade> trades = engine.submit(mktBid);

        // 3 trades expected across all 3 price levels
        assertEquals(3, trades.size());
        
        // Level 1 match (5 units @ 100.00)
        assertEquals("ask1", trades.get(0).sellOrderId());
        assertEquals(new BigDecimal("100.00"), trades.get(0).price());
        assertEquals(5, trades.get(0).quantity());

        // Level 2 match (10 units @ 101.00)
        assertEquals("ask2", trades.get(1).sellOrderId());
        assertEquals(new BigDecimal("101.00"), trades.get(1).price());
        assertEquals(10, trades.get(1).quantity());

        // Level 3 partial match (5 units @ 102.00)
        assertEquals("ask3", trades.get(2).sellOrderId());
        assertEquals(new BigDecimal("102.00"), trades.get(2).price());
        assertEquals(5, trades.get(2).quantity());

        OrderBook book = engine.getOrderBook(SYMBOL);
        // Level 1 and Level 2 are completely consumed
        assertNull(book.getOrder("ask1"));
        assertNull(book.getOrder("ask2"));
        
        // Level 3 has 10 units remaining
        assertEquals(new BigDecimal("102.00"), book.bestAsk());
        assertEquals(10, book.getOrder("ask3").getRemainingQuantity());

        // Confirm market order remainder (if any) is NEVER resting on the book
        assertNull(book.getOrder("mkt1"), "Market order must never rest on the book");
        assertFalse(book.containsOrder("mkt1"));
    }

    @Test
    void testFifoOrderingWithinPriceLevel() {
        Order ask1 = createLimitOrder("ask1", "user1", Side.SELL, "100.00", 10, 1);
        Order ask2 = createLimitOrder("ask2", "user2", Side.SELL, "100.00", 10, 2);
        Order bid = createLimitOrder("bid1", "user3", Side.BUY, "100.00", 10, 3);

        engine.submit(ask1);
        engine.submit(ask2);
        List<Trade> trades = engine.submit(bid);

        assertEquals(1, trades.size());
        assertEquals("ask1", trades.get(0).sellOrderId());
        assertEquals(10, trades.get(0).quantity());

        OrderBook book = engine.getOrderBook(SYMBOL);
        assertEquals(new BigDecimal("100.00"), book.bestAsk());
        assertNotNull(book.getOrder("ask2"));
        assertNull(book.getOrder("ask1"));
    }

    @Test
    void testCancelRestingOrder() {
        Order ask = createLimitOrder("ask1", "user1", Side.SELL, "100.00", 10, 1);
        engine.submit(ask);

        Order cancelled = engine.cancel("ask1");
        assertEquals("ask1", cancelled.getId());

        OrderBook book = engine.getOrderBook(SYMBOL);
        assertNull(book.bestAsk());
        assertFalse(book.containsOrder("ask1"));
    }

    @Test
    void testCancelNonExistentOrderThrows() {
        assertThrows(OrderNotFoundException.class, () -> engine.cancel("non_existent_id"));
    }

    @Test
    void testDuplicateOrderIdThrows() {
        Order ask1 = createLimitOrder("ord1", "user1", Side.SELL, "100.00", 10, 1);
        Order ask2 = createLimitOrder("ord1", "user2", Side.SELL, "105.00", 5, 2);

        engine.submit(ask1);
        assertThrows(DuplicateOrderException.class, () -> engine.submit(ask2));
    }

    @Test
    void testSelfTradePreventionSameUserDirectCross() {
        Order ask1 = createLimitOrder("ask1", "user1", Side.SELL, "100.00", 10, 1);
        Order bid1 = createLimitOrder("bid1", "user1", Side.BUY, "100.00", 5, 2); // Same userId (user1) crossing at 100.00

        engine.submit(ask1);
        List<Trade> trades = engine.submit(bid1);

        // Assert zero trades occurred due to STP
        assertTrue(trades.isEmpty(), "No trades should occur when matching orders from the same user");

        OrderBook book = engine.getOrderBook(SYMBOL);
        // Confirm resting order ask1 is STILL PRESENT on the book with full quantity 10
        assertNotNull(book.getOrder("ask1"), "Resting order ask1 must still be present on the book");
        assertEquals(10, book.getOrder("ask1").getRemainingQuantity(), "Resting order ask1 quantity must be unchanged");
    }

    @Test
    void testSelfTradePreventionSkippingSameUserRestingOrders() {
        Order ask1 = createLimitOrder("ask1", "user1", Side.SELL, "100.00", 10, 1);
        Order ask2 = createLimitOrder("ask2", "user2", Side.SELL, "100.00", 5, 2);
        Order bid = createLimitOrder("bid1", "user1", Side.BUY, "100.00", 5, 3); // user1 tries to match own ask1

        engine.submit(ask1);
        engine.submit(ask2);
        List<Trade> trades = engine.submit(bid);

        assertEquals(1, trades.size());
        Trade trade = trades.get(0);
        assertEquals("ask2", trade.sellOrderId()); // ask1 was skipped, matched ask2
        assertEquals(5, trade.quantity());

        OrderBook book = engine.getOrderBook(SYMBOL);
        assertNotNull(book.getOrder("ask1"), "Resting order ask1 must still be present on the book"); // ask1 is still resting on book
        assertEquals(10, book.getOrder("ask1").getRemainingQuantity());
    }

    @Test
    void testRandomizedStressTest10kOrders() {
        Random random = new Random(42);
        long totalSubmittedQty = 0;
        long totalTradedQty = 0;
        long totalTradesExecutedCount = 0;
        long totalDiscardedMarketQty = 0;

        for (int i = 1; i <= 10_000; i++) {
            String id = "ord_" + i;
            String userId = "user_" + random.nextInt(25);
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            OrderType type = (random.nextDouble() < 0.8) ? OrderType.LIMIT : OrderType.MARKET;
            long qty = 1 + random.nextInt(100);
            BigDecimal price = (type == OrderType.LIMIT) ? BigDecimal.valueOf(95 + random.nextInt(10)) : null;

            Order order = new Order(id, SYMBOL, userId, side, type, price, qty, i, Instant.now());
            totalSubmittedQty += qty;

            List<Trade> trades = engine.submit(order);
            totalTradesExecutedCount += trades.size();

            for (Trade trade : trades) {
                totalTradedQty += trade.quantity();
            }

            if (type == OrderType.MARKET && !order.isFilled()) {
                totalDiscardedMarketQty += order.getRemainingQuantity();
            }

            // Invariant Checks after each submission
            OrderBook book = engine.getOrderBook(SYMBOL);

            // 1. Quantity Conservation Invariant
            long totalRestingQty = 0;
            for (Deque<Order> level : book.getBids().values()) {
                for (Order o : level) {
                    totalRestingQty += o.getRemainingQuantity();
                }
            }
            for (Deque<Order> level : book.getAsks().values()) {
                for (Order o : level) {
                    totalRestingQty += o.getRemainingQuantity();
                }
            }

            assertEquals(totalSubmittedQty, (2 * totalTradedQty) + totalRestingQty + totalDiscardedMarketQty,
                    "Quantity conservation violated at step " + i);

            // 2. Uncrossed Book Invariant (excluding self-trade prevented orders)
            for (Map.Entry<BigDecimal, Deque<Order>> bidEntry : book.getBids().entrySet()) {
                BigDecimal bidPrice = bidEntry.getKey();
                for (Order bidOrder : bidEntry.getValue()) {
                    for (Map.Entry<BigDecimal, Deque<Order>> askEntry : book.getAsks().entrySet()) {
                        BigDecimal askPrice = askEntry.getKey();
                        if (bidPrice.compareTo(askPrice) >= 0) {
                            for (Order askOrder : askEntry.getValue()) {
                                assertTrue(bidOrder.getUserId().equals(askOrder.getUserId()),
                                        "Found crossed orders between DIFFERENT users at step " + i +
                                                ": bidPrice=" + bidPrice + " (user=" + bidOrder.getUserId() +
                                                "), askPrice=" + askPrice + " (user=" + askOrder.getUserId() + ")");
                            }
                        }
                    }
                }
            }

            // 3. FIFO / Sequence Order Invariant within price levels
            for (Deque<Order> level : book.getBids().values()) {
                long prevSeq = -1;
                for (Order o : level) {
                    assertTrue(o.getSequence() > prevSeq, "FIFO sequence order violated in bids at step " + i);
                    prevSeq = o.getSequence();
                }
            }
            for (Deque<Order> level : book.getAsks().values()) {
                long prevSeq = -1;
                for (Order o : level) {
                    assertTrue(o.getSequence() > prevSeq, "FIFO sequence order violated in asks at step " + i);
                    prevSeq = o.getSequence();
                }
            }
        }

        OrderBook finalBook = engine.getOrderBook(SYMBOL);
        long finalRestingCount = 0;
        long finalRestingQty = 0;
        for (Deque<Order> level : finalBook.getBids().values()) {
            finalRestingCount += level.size();
            for (Order o : level) finalRestingQty += o.getRemainingQuantity();
        }
        for (Deque<Order> level : finalBook.getAsks().values()) {
            finalRestingCount += level.size();
            for (Order o : level) finalRestingQty += o.getRemainingQuantity();
        }

        System.out.println("=================================================");
        System.out.println("   10,000-ORDER RANDOMIZED FUZZ TEST RESULTS     ");
        System.out.println("=================================================");
        System.out.println("Total Orders Submitted : 10,000");
        System.out.println("Total Quantity Submitted: " + totalSubmittedQty);
        System.out.println("Total Trades Executed  : " + totalTradesExecutedCount);
        System.out.println("Total Traded Quantity  : " + totalTradedQty);
        System.out.println("Total Discarded Mkt Qty: " + totalDiscardedMarketQty);
        System.out.println("Resting Orders Remaining: " + finalRestingCount);
        System.out.println("Resting Quantity Remaining: " + finalRestingQty);
        System.out.println("=================================================");
    }
}
