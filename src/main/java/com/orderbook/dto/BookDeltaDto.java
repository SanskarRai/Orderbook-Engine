package com.orderbook.dto;

import java.util.List;

public record BookDeltaDto(
        String symbol,
        List<PriceLevelDto> updatedBids,
        List<PriceLevelDto> updatedAsks
) {}
