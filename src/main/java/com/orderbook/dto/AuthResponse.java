package com.orderbook.dto;

public record AuthResponse(String token, Long userId, String username, String email, double cashBalance) {}
