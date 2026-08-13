package com.orderbook.service;

import com.orderbook.dto.BookDeltaDto;
import com.orderbook.dto.OrderRequestDto;
import com.orderbook.dto.PriceLevelDto;
import com.orderbook.engine.ConcurrentOrderGateway;
import com.orderbook.engine.MatchingEngine;
import com.orderbook.model.Order;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.model.Trade;
import org.junit.jupiter.api.Test;

import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DeterministicBroadcastTest {

    static class SlowMatchingEngine extends MatchingEngine {
        private final long delayMs;
        final CountDownLatch matchingStartedLatch = new CountDownLatch(1);

        SlowMatchingEngine(long delayMs) {
            this.delayMs = delayMs;
        }

        @Override
        public List<Trade> submit(Order order) {
            matchingStartedLatch.countDown();
            try {
                // Inject artificial delay (250ms), far exceeding any old fixed 10ms sleep guess
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return super.submit(order);
        }
    }

    static class CapturingMessagingTemplate extends SimpMessagingTemplate {
        final List<Object> capturedPayloads = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch broadcastLatch = new CountDownLatch(1);

        CapturingMessagingTemplate() {
            super((message, timeout) -> true);
        }

        @Override
        public void convertAndSend(String destination, Object payload) {
            capturedPayloads.add(payload);
            broadcastLatch.countDown();
        }
    }

    @Test
    void testBroadcastWaitsForSlowMatchingEngineProcessing() throws Exception {
        long slowDelayMs = 250; // 250ms processing delay
        SlowMatchingEngine slowEngine = new SlowMatchingEngine(slowDelayMs);
        ConcurrentOrderGateway gateway = new ConcurrentOrderGateway(slowEngine, 1000);
        CapturingMessagingTemplate messagingTemplate = new CapturingMessagingTemplate();

        OrderBookMessagingService service = new OrderBookMessagingService(gateway, messagingTemplate);

        OrderRequestDto orderDto = new OrderRequestDto(
                "slow_ord_1",
                "AAPL",
                "user1",
                Side.BUY,
                OrderType.LIMIT,
                new BigDecimal("150.00"),
                50
        );

        long startTime = System.currentTimeMillis();

        // Submit order through messaging service (triggers gateway submitAsync and broadcastExecutor task)
        service.submitOrder(orderDto);

        // Confirm matching execution started on single-writer thread
        assertTrue(slowEngine.matchingStartedLatch.await(1, TimeUnit.SECONDS), "Matching engine should start processing order");

        // Verify that before slowDelayMs finishes (e.g. at 50ms), the broadcast has NOT yet completed because it is deterministically waiting on future.get()
        assertFalse(messagingTemplate.broadcastLatch.await(50, TimeUnit.MILLISECONDS),
                "Broadcast should NOT complete early while matching engine is still processing!");

        // Now wait for the broadcast to finish deterministically after single-writer thread completes matching
        assertTrue(messagingTemplate.broadcastLatch.await(2, TimeUnit.SECONDS),
                "Broadcast should complete deterministically after matching engine finishes");

        long elapsedTime = System.currentTimeMillis() - startTime;
        assertTrue(elapsedTime >= slowDelayMs, "Elapsed time (" + elapsedTime + "ms) must be >= slow matching delay (" + slowDelayMs + "ms)");

        // Assert accurate book delta was captured
        assertEquals(1, messagingTemplate.capturedPayloads.size(), "Exactly one book delta should be broadcasted");
        Object payload = messagingTemplate.capturedPayloads.get(0);
        assertInstanceOf(BookDeltaDto.class, payload, "Payload must be BookDeltaDto");

        BookDeltaDto delta = (BookDeltaDto) payload;
        assertEquals("AAPL", delta.symbol());
        assertEquals(1, delta.updatedBids().size(), "Should contain 1 updated bid level");

        PriceLevelDto bidLevel = delta.updatedBids().get(0);
        assertEquals(new BigDecimal("150.00"), bidLevel.price());
        assertEquals(50L, bidLevel.quantity());

        gateway.shutdown();
    }
}
