package com.orderbook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FinnhubTradeMessageDto(
    String type,
    List<FinnhubTradeData> data
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FinnhubTradeData(
        BigDecimal p, // price
        String s,     // symbol
        long t,       // timestamp ms
        long v        // volume
    ) {}
}
