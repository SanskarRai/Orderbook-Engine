package com.orderbook.exception;

public class DuplicateOrderException extends RuntimeException {
    private final String orderId;

    public DuplicateOrderException(String orderId) {
        super("Order with ID already exists: " + orderId);
        this.orderId = orderId;
    }

    public String getOrderId() {
        return orderId;
    }
}
