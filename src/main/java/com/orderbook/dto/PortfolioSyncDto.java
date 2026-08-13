package com.orderbook.dto;

public record PortfolioSyncDto(
    String symbol,
    int currentQty,
    double avgBuyPrice,
    double avgSellPrice,
    int totalBoughtQty,
    int totalSoldQty,
    double realizedPnL
) {}
