package com.orderbook.dto;

public record TradeRecordDto(
    String symbol,
    String side,
    int quantity,
    double price,
    double realizedPnL,
    double cashBalanceAfter
) {}
