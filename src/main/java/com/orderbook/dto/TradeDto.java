package com.orderbook.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.math.BigDecimal;
import java.time.Instant;

public record TradeDto(
        String buyOrderId,
        String sellOrderId,
        @JsonSerialize(using = PriceSerializer.class)
        @JsonDeserialize(using = PriceDeserializer.class)
        BigDecimal price,
        long quantity,
        Instant timestamp
) {}
