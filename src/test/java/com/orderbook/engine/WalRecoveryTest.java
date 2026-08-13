package com.orderbook.engine;

import com.orderbook.model.Order;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class WalRecoveryTest {

    private static final String SYMBOL = "AAPL";

    @Test
    void testGracefulShutdownRecovery(@TempDir Path tempDir) throws IOException {
        File walFile = tempDir.resolve("wal_graceful.log").toFile();
        WriteAheadLog wal = new WriteAheadLog(walFile);
        MatchingEngine originalEngine = new MatchingEngine(wal);

        List<String> restingOrderIds = populateEngineWith50Orders(originalEngine);

        // Perform 5 cancellations
        for (int i = 0; i < 5 && i < restingOrderIds.size(); i++) {
            String cancelId = restingOrderIds.get(i);
            if (originalEngine.getOrderBook(SYMBOL).containsOrder(cancelId)) {
                originalEngine.cancel(cancelId);
            }
        }

        // Gracefully close WAL
        wal.close();

        // Replay WAL into a fresh MatchingEngine instance
        MatchingEngine recoveredEngine = WriteAheadLog.recoverFromLog(walFile);

        // Assert state equivalence
        assertEngineStateEquals(originalEngine, recoveredEngine);
    }

    @Test
    void testSimulatedCrashRecoveryWithoutGracefulShutdown(@TempDir Path tempDir) throws IOException {
        File crashLogFile = tempDir.resolve("wal_crash.log").toFile();
        WriteAheadLog wal = new WriteAheadLog(crashLogFile);
        MatchingEngine originalEngine = new MatchingEngine(wal);

        List<String> restingOrderIds = populateEngineWith50Orders(originalEngine);

        // Perform cancellations
        for (int i = 0; i < 5 && i < restingOrderIds.size(); i++) {
            String cancelId = restingOrderIds.get(i);
            if (originalEngine.getOrderBook(SYMBOL).containsOrder(cancelId)) {
                originalEngine.cancel(cancelId);
            }
        }

        // Release OS file writer handle
        wal.close();

        // SIMULATE INTERRUPTED MID-WRITE CRASH:
        // Append a truncated, corrupt line with no trailing newline (simulating process death mid-write)
        String truncatedCorruptLine = "SUBMIT|ord_crash99|AAPL|user1|BUY|LIMIT|100"; // Missing quantity, seq, timestamp
        Files.writeString(crashLogFile.toPath(), truncatedCorruptLine, StandardOpenOption.APPEND);

        // Replay directly from crashLogFile on disk.
        // Recovery must safely ignore the truncated trailing line and restore full 50-order state.
        MatchingEngine recoveredEngine = WriteAheadLog.recoverFromLog(crashLogFile);

        // Assert state equivalence proving WAL survives real mid-write crashes
        assertEngineStateEquals(originalEngine, recoveredEngine);
    }

    @Test
    void testCorruptedMidFileWalFailsFast(@TempDir Path tempDir) throws IOException {
        File midCorruptLogFile = tempDir.resolve("wal_mid_corrupt.log").toFile();
        WriteAheadLog wal = new WriteAheadLog(midCorruptLogFile);
        MatchingEngine originalEngine = new MatchingEngine(wal);

        // Submit 2 valid orders
        Order o1 = new Order("ord_1", SYMBOL, "user1", Side.BUY, OrderType.LIMIT, new BigDecimal("100.00"), 10, 1, Instant.now());
        Order o2 = new Order("ord_2", SYMBOL, "user2", Side.SELL, OrderType.LIMIT, new BigDecimal("105.00"), 10, 2, Instant.now());
        originalEngine.submit(o1);
        originalEngine.submit(o2);

        wal.close();

        // Inject corrupt line in the middle of file
        List<String> lines = Files.readAllLines(midCorruptLogFile.toPath());
        lines.add(1, "CORRUPTED_MID_FILE_ENTRY_GARBAGE"); // Insert corrupt entry at index 1 (between line 1 and line 2)
        Files.write(midCorruptLogFile.toPath(), lines);

        // Assert that recoverFromLog fails fast with IllegalStateException when corruption occurs in the middle
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> WriteAheadLog.recoverFromLog(midCorruptLogFile));
        assertTrue(ex.getMessage().contains("Corrupted WAL entry in middle of file"),
                "Exception message should clearly flag mid-file corruption");
    }

    private List<String> populateEngineWith50Orders(MatchingEngine engine) {
        Random random = new Random(12345);
        List<String> submittedIds = new ArrayList<>();

        for (int i = 1; i <= 50; i++) {
            String orderId = "wal_ord_" + i;
            String userId = "user_" + random.nextInt(10);
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            OrderType type = (random.nextDouble() < 0.8) ? OrderType.LIMIT : OrderType.MARKET;
            long qty = 10 + random.nextInt(50);
            BigDecimal price = (type == OrderType.LIMIT) ? BigDecimal.valueOf(100 + random.nextInt(10)) : null;

            Order order = new Order(orderId, SYMBOL, userId, side, type, price, qty, 0, Instant.now());
            engine.submit(order);
            submittedIds.add(orderId);
        }
        return submittedIds;
    }

    private void assertEngineStateEquals(MatchingEngine expectedEngine, MatchingEngine actualEngine) {
        OrderBook expectedBook = expectedEngine.getOrderBook(SYMBOL);
        OrderBook actualBook = actualEngine.getOrderBook(SYMBOL);

        // Best Bid & Best Ask comparison
        assertEquals(expectedBook.bestBid(), actualBook.bestBid(), "Best bids must match");
        assertEquals(expectedBook.bestAsk(), actualBook.bestAsk(), "Best asks must match");

        // Compare Bids Price Levels
        assertEquals(expectedBook.getBids().keySet(), actualBook.getBids().keySet(), "Bid price level keys must match");
        for (Map.Entry<BigDecimal, Deque<Order>> expectedLevel : expectedBook.getBids().entrySet()) {
            BigDecimal price = expectedLevel.getKey();
            Deque<Order> expectedDeque = expectedLevel.getValue();
            Deque<Order> actualDeque = actualBook.getBids().get(price);

            assertNotNull(actualDeque, "Actual bid deque missing at price " + price);
            assertEquals(expectedDeque.size(), actualDeque.size(), "Bid deque size mismatch at price " + price);

            List<Order> expList = new ArrayList<>(expectedDeque);
            List<Order> actList = new ArrayList<>(actualDeque);

            for (int i = 0; i < expList.size(); i++) {
                Order e = expList.get(i);
                Order a = actList.get(i);

                assertEquals(e.getId(), a.getId(), "Order ID mismatch at index " + i);
                assertEquals(e.getUserId(), a.getUserId(), "User ID mismatch");
                assertEquals(e.getSide(), a.getSide(), "Side mismatch");
                assertEquals(e.getType(), a.getType(), "Type mismatch");
                assertEquals(e.getPrice(), a.getPrice(), "Price mismatch");
                assertEquals(e.getRemainingQuantity(), a.getRemainingQuantity(), "Remaining quantity mismatch");
                assertEquals(e.getSequence(), a.getSequence(), "Sequence number mismatch");
            }
        }

        // Compare Asks Price Levels
        assertEquals(expectedBook.getAsks().keySet(), actualBook.getAsks().keySet(), "Ask price level keys must match");
        for (Map.Entry<BigDecimal, Deque<Order>> expectedLevel : expectedBook.getAsks().entrySet()) {
            BigDecimal price = expectedLevel.getKey();
            Deque<Order> expectedDeque = expectedLevel.getValue();
            Deque<Order> actualDeque = actualBook.getAsks().get(price);

            assertNotNull(actualDeque, "Actual ask deque missing at price " + price);
            assertEquals(expectedDeque.size(), actualDeque.size(), "Ask deque size mismatch at price " + price);

            List<Order> expList = new ArrayList<>(expectedDeque);
            List<Order> actList = new ArrayList<>(actualDeque);

            for (int i = 0; i < expList.size(); i++) {
                Order e = expList.get(i);
                Order a = actList.get(i);

                assertEquals(e.getId(), a.getId(), "Order ID mismatch at index " + i);
                assertEquals(e.getUserId(), a.getUserId(), "User ID mismatch");
                assertEquals(e.getSide(), a.getSide(), "Side mismatch");
                assertEquals(e.getType(), a.getType(), "Type mismatch");
                assertEquals(e.getPrice(), a.getPrice(), "Price mismatch");
                assertEquals(e.getRemainingQuantity(), a.getRemainingQuantity(), "Remaining quantity mismatch");
                assertEquals(e.getSequence(), a.getSequence(), "Sequence number mismatch");
            }
        }
    }
}
