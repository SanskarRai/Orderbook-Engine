package com.orderbook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FinnhubCandleResponseDto(
    List<BigDecimal> c, // close prices
    List<BigDecimal> h, // high prices
    List<BigDecimal> l, // low prices
    List<BigDecimal> o, // open prices
    String s,           // status ("ok" or "no_data")
    List<Long> t,       // timestamps in seconds
    List<Long> v        // volumes
) {}
