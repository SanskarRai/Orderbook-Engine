package com.orderbook.controller;

import com.orderbook.dto.BookSnapshotDto;
import com.orderbook.dto.OrderRequestDto;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.service.OrderBookMessagingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for OrderController request validation and REST exception mapping.
 *
 * Pre-fix behaviour (documented here for traceability):
 *   - POST /api/orders with a negative quantity previously reached
 *     MatchingEngine.submit() unguarded. The Order constructor accepted qty=-5,
 *     which could corrupt quantity conservation in the book.
 *   - A LIMIT order with null price, a zero price, a blank symbol, or a blank
 *     order ID were similarly not rejected at the HTTP boundary.
 *
 * Post-fix (what these tests assert):
 *   - All four invalid-input cases are rejected with HTTP 400 before the request
 *     reaches the gateway or matching engine.
 *   - The book state is not mutated by rejected requests (quantity conservation
 *     is never at risk from invalid HTTP input).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class OrderControllerValidationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private OrderBookMessagingService messagingService;

    // ── Cancel edge-cases (from Phase 8) ─────────────────────────────────────

    @Test
    void testCancelNonExistentOrderReturns404() {
        ResponseEntity<String> response = restTemplate.exchange(
                "/api/orders/non_existent_id_9999",
                HttpMethod.DELETE,
                null,
                String.class
        );
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    }

    @Test
    void testDoubleCancelReturns404() {
        OrderRequestDto dto = new OrderRequestDto(
                "val_cancel_1", "AAPL", "user1",
                Side.BUY, OrderType.LIMIT, new BigDecimal("100.00"), 10);
        restTemplate.postForEntity("/api/orders", dto, String.class);

        ResponseEntity<String> cancel1 = restTemplate.exchange(
                "/api/orders/val_cancel_1", HttpMethod.DELETE, null, String.class);
        assertEquals(HttpStatus.OK, cancel1.getStatusCode());

        ResponseEntity<String> cancel2 = restTemplate.exchange(
                "/api/orders/val_cancel_1", HttpMethod.DELETE, null, String.class);
        assertEquals(HttpStatus.NOT_FOUND, cancel2.getStatusCode());
    }

    // ── Input validation: rejected at HTTP boundary with 400 ─────────────────

    /**
     * NEGATIVE QUANTITY — primary book-corruption test.
     *
     * Pre-fix: qty=-5 reached Order constructor and the constraint was absent,
     * so an Order with negative originalQuantity entered the book, breaking
     * quantity conservation.
     *
     * Post-fix path:
     *   HTTP POST → Spring validation (@Positive) fires → 400 returned.
     *   The matching engine is never called, so the book is empty afterward.
     *
     * We assert:
     *  (a) HTTP 400 is returned,
     *  (b) The book for this symbol has zero resting bids and asks — confirming
     *      quantity conservation was never touched.
     */
    @Test
    void negativeQuantityIsRejectedWith400AndBookRemainsEmpty() {
        String symbol = "VALTEST_NEG_QTY";
        OrderRequestDto bad = new OrderRequestDto(
                "neg-qty-order-1", symbol, "user-val",
                Side.BUY, OrderType.LIMIT, new BigDecimal("50.00"), -5);

        ResponseEntity<String> response = restTemplate.postForEntity("/api/orders", bad, String.class);

        // (a) HTTP boundary rejects the request
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode(),
                "Expected 400 for negative quantity, got: " + response.getStatusCode()
                        + " body=" + response.getBody());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("Quantity must be positive"),
                "Error message should mention quantity constraint, got: " + response.getBody());

        // (b) Book is completely untouched — quantity conservation is intact
        BookSnapshotDto snapshot = messagingService.getSnapshot(symbol);
        assertTrue(snapshot.bids().isEmpty(),
                "Book bids must be empty after rejected request, found: " + snapshot.bids());
        assertTrue(snapshot.asks().isEmpty(),
                "Book asks must be empty after rejected request, found: " + snapshot.asks());
    }

    /**
     * ZERO / NEGATIVE PRICE on a LIMIT order.
     * The cross-field @LimitPriceRequired validator catches price <= 0 for LIMIT.
     */
    @Test
    void zeroPriceOnLimitOrderIsRejectedWith400() {
        OrderRequestDto bad = new OrderRequestDto(
                "zero-price-order-1", "VALTEST_ZEROPX", "user-val",
                Side.BUY, OrderType.LIMIT, BigDecimal.ZERO, 10);

        ResponseEntity<String> response = restTemplate.postForEntity("/api/orders", bad, String.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode(),
                "Expected 400 for zero price on LIMIT order, got: " + response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("LIMIT orders must have a positive price"),
                "Error message should mention LIMIT price rule, got: " + response.getBody());
    }

    /**
     * NULL PRICE on a LIMIT order.
     * Same cross-field rule: null price for LIMIT is illegal.
     */
    @Test
    void nullPriceOnLimitOrderIsRejectedWith400() {
        // Serialise as a raw JSON string so Jackson sends price:null explicitly
        String json = """
                {"id":"null-price-order-1","symbol":"VALTEST_NULLPX","userId":"user-val",
                 "side":"BUY","type":"LIMIT","price":null,"quantity":10}
                """;

        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        HttpEntity<String> entity = new HttpEntity<>(json, headers);

        ResponseEntity<String> response = restTemplate.exchange(
                "/api/orders", HttpMethod.POST, entity, String.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode(),
                "Expected 400 for null price on LIMIT order, got: " + response.getStatusCode());
    }

    /**
     * BLANK SYMBOL.
     * @NotBlank on OrderRequestDto.symbol() must fire.
     */
    @Test
    void blankSymbolIsRejectedWith400() {
        OrderRequestDto bad = new OrderRequestDto(
                "blank-sym-order-1", "   ", "user-val",
                Side.BUY, OrderType.LIMIT, new BigDecimal("50.00"), 10);

        ResponseEntity<String> response = restTemplate.postForEntity("/api/orders", bad, String.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode(),
                "Expected 400 for blank symbol, got: " + response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("Symbol must not be blank"),
                "Error message should mention symbol constraint, got: " + response.getBody());
    }
}
