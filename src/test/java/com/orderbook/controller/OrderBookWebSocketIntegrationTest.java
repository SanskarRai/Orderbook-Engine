package com.orderbook.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderbook.dto.BookDeltaDto;
import com.orderbook.dto.BookSnapshotDto;
import com.orderbook.dto.OrderRequestDto;
import com.orderbook.dto.PriceLevelDto;
import com.orderbook.engine.OrderBook;
import com.orderbook.model.Order;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.service.OrderBookMessagingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderBookWebSocketIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private OrderBookMessagingService messagingService;

    @Autowired
    private ObjectMapper objectMapper;

    private static final String SYMBOL = "AAPL";
    private String wsUrl;

    @BeforeEach
    void setUp() {
        wsUrl = "ws://localhost:" + port + "/ws/websocket";
    }

    private WebSocketStompClient createStompClient() {
        WebSocketStompClient stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(objectMapper);
        stompClient.setMessageConverter(converter);
        return stompClient;
    }

    static class LocalBookClient {
        final Map<BigDecimal, Long> localBids = new ConcurrentHashMap<>();
        final Map<BigDecimal, Long> localAsks = new ConcurrentHashMap<>();
        final CountDownLatch snapshotLatch = new CountDownLatch(1);

        void applySnapshot(BookSnapshotDto snapshot) {
            localBids.clear();
            localAsks.clear();
            for (PriceLevelDto p : snapshot.bids()) {
                if (p.quantity() > 0) localBids.put(p.price(), p.quantity());
            }
            for (PriceLevelDto p : snapshot.asks()) {
                if (p.quantity() > 0) localAsks.put(p.price(), p.quantity());
            }
            snapshotLatch.countDown();
        }

        void applyDelta(BookDeltaDto delta) {
            for (PriceLevelDto p : delta.updatedBids()) {
                if (p.quantity() > 0) {
                    localBids.put(p.price(), p.quantity());
                } else {
                    localBids.remove(p.price());
                }
            }
            for (PriceLevelDto p : delta.updatedAsks()) {
                if (p.quantity() > 0) {
                    localAsks.put(p.price(), p.quantity());
                } else {
                    localAsks.remove(p.price());
                }
            }
        }
    }

    @Test
    void testMultipleSubscribersReconstructIdenticalBookState() throws Exception {
        int numClients = 3;
        List<WebSocketStompClient> stompClients = new ArrayList<>();
        List<StompSession> sessions = new ArrayList<>();
        List<LocalBookClient> bookClients = new ArrayList<>();

        for (int i = 0; i < numClients; i++) {
            WebSocketStompClient stompClient = createStompClient();
            stompClients.add(stompClient);
            LocalBookClient bookClient = new LocalBookClient();
            bookClients.add(bookClient);

            StompSession session = stompClient.connectAsync(wsUrl, new StompSessionHandlerAdapter() {}).get(5, TimeUnit.SECONDS);
            sessions.add(session);

            session.subscribe("/topic/book/" + SYMBOL, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    // Check frame destination or payload type
                    return Map.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    try {
                        String json = objectMapper.writeValueAsString(payload);
                        if (json.contains("updatedBids") || json.contains("updatedAsks")) {
                            BookDeltaDto delta = objectMapper.readValue(json, BookDeltaDto.class);
                            bookClient.applyDelta(delta);
                        } else {
                            BookSnapshotDto snapshot = objectMapper.readValue(json, BookSnapshotDto.class);
                            bookClient.applySnapshot(snapshot);
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            });
        }

        // Wait for all initial snapshots
        for (LocalBookClient c : bookClients) {
            assertTrue(c.snapshotLatch.await(10, TimeUnit.SECONDS), "Client failed to receive initial snapshot");
        }

        // Submit sequence of orders via REST API (POST /api/orders)
        submitRestOrder("ord_1", SYMBOL, "user1", Side.BUY, OrderType.LIMIT, new BigDecimal("100.00"), 10);
        submitRestOrder("ord_2", SYMBOL, "user2", Side.BUY, OrderType.LIMIT, new BigDecimal("99.00"), 20);
        submitRestOrder("ord_3", SYMBOL, "user3", Side.SELL, OrderType.LIMIT, new BigDecimal("102.00"), 15);
        submitRestOrder("ord_4", SYMBOL, "user4", Side.SELL, OrderType.LIMIT, new BigDecimal("101.00"), 5);

        // Submit Market Buy Order to trigger fills across multiple levels
        submitRestOrder("ord_5", SYMBOL, "user5", Side.BUY, OrderType.MARKET, null, 8);

        // Wait briefly for all STOMP messages to be delivered
        Thread.sleep(500);

        // Get authoritative server book state
        OrderBook serverBook = messagingService.getMatchingEngine().getOrderBook(SYMBOL);
        Map<BigDecimal, Long> serverBids = getAggregated(serverBook.getBids());
        Map<BigDecimal, Long> serverAsks = getAggregated(serverBook.getAsks());

        // Assert all 3 subscriber clients reconstructed the exact server book state
        for (int i = 0; i < numClients; i++) {
            LocalBookClient client = bookClients.get(i);
            assertEquals(serverBids, client.localBids, "Client " + i + " bids mismatch server");
            assertEquals(serverAsks, client.localAsks, "Client " + i + " asks mismatch server");
        }

        // Cleanup
        for (StompSession s : sessions) s.disconnect();
        for (WebSocketStompClient c : stompClients) c.stop();
    }

    @Test
    void testMidStreamSubscriberReceivesAccurateInitialSnapshot() throws Exception {
        // Submit initial orders before subscriber connects
        submitRestOrder("mid_1", SYMBOL, "user1", Side.BUY, OrderType.LIMIT, new BigDecimal("500.00"), 100);
        submitRestOrder("mid_2", SYMBOL, "user2", Side.SELL, OrderType.LIMIT, new BigDecimal("505.00"), 50);

        Thread.sleep(200);

        // Connect mid-stream subscriber client
        WebSocketStompClient stompClient = createStompClient();
        StompSession session = stompClient.connectAsync(wsUrl, new StompSessionHandlerAdapter() {}).get(5, TimeUnit.SECONDS);

        LocalBookClient midStreamClient = new LocalBookClient();

        session.subscribe("/topic/book/" + SYMBOL, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                try {
                    String json = objectMapper.writeValueAsString(payload);
                    if (!json.contains("updatedBids")) {
                        BookSnapshotDto snapshot = objectMapper.readValue(json, BookSnapshotDto.class);
                        midStreamClient.applySnapshot(snapshot);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        });

        assertTrue(midStreamClient.snapshotLatch.await(10, TimeUnit.SECONDS), "Mid-stream client failed to receive snapshot");

        // Get server book state
        OrderBook serverBook = messagingService.getMatchingEngine().getOrderBook(SYMBOL);
        Map<BigDecimal, Long> serverBids = getAggregated(serverBook.getBids());
        Map<BigDecimal, Long> serverAsks = getAggregated(serverBook.getAsks());

        assertEquals(serverBids, midStreamClient.localBids, "Mid-stream client bids snapshot mismatch");
        assertEquals(serverAsks, midStreamClient.localAsks, "Mid-stream client asks snapshot mismatch");

        session.disconnect();
        stompClient.stop();
    }

    private void submitRestOrder(String id, String symbol, String userId, Side side, OrderType type, BigDecimal price, long qty) {
        OrderRequestDto dto = new OrderRequestDto(id, symbol, userId, side, type, price, qty);
        ResponseEntity<OrderRequestDto> response = restTemplate.postForEntity("http://localhost:" + port + "/api/orders", dto, OrderRequestDto.class);
        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
    }

    private Map<BigDecimal, Long> getAggregated(Map<BigDecimal, Deque<Order>> map) {
        Map<BigDecimal, Long> res = new HashMap<>();
        for (Map.Entry<BigDecimal, Deque<Order>> entry : map.entrySet()) {
            long sum = 0;
            for (Order o : entry.getValue()) sum += o.getRemainingQuantity();
            if (sum > 0) res.put(entry.getKey().setScale(2, java.math.RoundingMode.HALF_UP), sum);
        }
        return res;
    }
}
