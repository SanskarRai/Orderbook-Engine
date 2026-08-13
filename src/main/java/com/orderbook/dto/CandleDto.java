package com.orderbook.dto;

import java.math.BigDecimal;

public record CandleDto(
    String time,
    long timestamp,
    BigDecimal open,
    BigDecimal high,
    BigDecimal low,
    BigDecimal close,
    long volume
) {}
