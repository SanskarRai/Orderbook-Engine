package com.orderbook.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.orderbook.model.OrderType;
import com.orderbook.model.Side;
import com.orderbook.validation.LimitPriceRequired;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

/**
 * Incoming order request DTO.
 * Validated at the HTTP boundary — invalid requests are rejected with 400 before
 * reaching the gateway or matching engine.
 *
 * Cross-field rule: a LIMIT order must have a strictly positive price.
 * Field rules:
 *   - id, symbol, userId  — must be non-blank
 *   - side, type          — must be non-null (enum parsing handles malformed strings)
 *   - quantity             — must be strictly positive (> 0)
 */
@LimitPriceRequired
public record OrderRequestDto(
        @NotBlank(message = "Order ID must not be blank")
        String id,

        @NotBlank(message = "Symbol must not be blank")
        String symbol,

        @NotBlank(message = "User ID must not be blank")
        String userId,

        @NotNull(message = "Side must not be null")
        Side side,

        @NotNull(message = "Type must not be null")
        OrderType type,

        @JsonSerialize(using = PriceSerializer.class)
        @JsonDeserialize(using = PriceDeserializer.class)
        BigDecimal price,

        @Positive(message = "Quantity must be positive")
        long quantity
) {}
