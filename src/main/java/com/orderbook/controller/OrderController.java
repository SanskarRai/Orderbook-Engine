package com.orderbook.controller;

import com.orderbook.dto.BookSnapshotDto;
import com.orderbook.dto.OrderRequestDto;
import com.orderbook.exception.DuplicateOrderException;
import com.orderbook.exception.OrderNotFoundException;
import com.orderbook.exception.QueueFullException;
import com.orderbook.model.Order;
import com.orderbook.service.OrderBookMessagingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/orders")
@CrossOrigin(origins = "${app.cors.allowed-origin:*}")
public class OrderController {

    private final OrderBookMessagingService messagingService;

    public OrderController(OrderBookMessagingService messagingService) {
        this.messagingService = messagingService;
    }

    @PostMapping
    public ResponseEntity<?> submitOrder(@Valid @RequestBody OrderRequestDto request) {
        messagingService.submitOrder(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(request);
    }

    @DeleteMapping("/{orderId}")
    public ResponseEntity<?> cancelOrder(@PathVariable String orderId) {
        Order cancelled = messagingService.cancelOrder(orderId);
        return ResponseEntity.ok(cancelled);
    }

    @GetMapping("/book/{symbol}")
    public ResponseEntity<BookSnapshotDto> getBookSnapshot(@PathVariable String symbol) {
        BookSnapshotDto snapshot = messagingService.getSnapshot(symbol);
        return ResponseEntity.ok(snapshot);
    }

    // ── Exception handlers ────────────────────────────────────────────────────

    /**
     * Bean Validation failures (negative quantity, blank symbol, LIMIT w/o price, etc.)
     * Rejected before the request ever reaches the gateway or matching engine.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<String> handleValidationError(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getAllErrors().stream()
                .map(e -> e.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(message);
    }

    @ExceptionHandler(OrderNotFoundException.class)
    public ResponseEntity<String> handleNotFound(OrderNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
    }

    @ExceptionHandler(DuplicateOrderException.class)
    public ResponseEntity<String> handleDuplicate(DuplicateOrderException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
    }

    @ExceptionHandler(QueueFullException.class)
    public ResponseEntity<String> handleQueueFull(QueueFullException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ex.getMessage());
    }
}
