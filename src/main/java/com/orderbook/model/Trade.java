package com.orderbook.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record Trade(
        String buyOrderId,
        String sellOrderId,
        BigDecimal price,
        long quantity,
        Instant timestamp
) {
    public Trade {
        Objects.requireNonNull(buyOrderId, "buyOrderId must not be null");
        Objects.requireNonNull(sellOrderId, "sellOrderId must not be null");
        Objects.requireNonNull(price, "price must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        if (quantity <= 0) {
            throw new IllegalArgumentException("Trade quantity must be positive");
        }
    }
}
