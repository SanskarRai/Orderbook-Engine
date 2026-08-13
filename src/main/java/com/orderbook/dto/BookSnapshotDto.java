package com.orderbook.dto;

import java.util.List;

public record BookSnapshotDto(
        String symbol,
        List<PriceLevelDto> bids,
        List<PriceLevelDto> asks
) {}
