package com.orderbook.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.math.BigDecimal;

public record PriceLevelDto(
        @JsonSerialize(using = PriceSerializer.class)
        @JsonDeserialize(using = PriceDeserializer.class)
        BigDecimal price,
        long quantity
) {}
