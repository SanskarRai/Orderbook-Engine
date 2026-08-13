package com.orderbook.controller;

import com.orderbook.dto.BookSnapshotDto;
import com.orderbook.service.OrderBookMessagingService;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.simp.annotation.SubscribeMapping;
import org.springframework.stereotype.Controller;

@Controller
public class BookStompController {

    private final OrderBookMessagingService messagingService;

    public BookStompController(OrderBookMessagingService messagingService) {
        this.messagingService = messagingService;
    }

    @SubscribeMapping("/topic/book/{symbol}")
    public BookSnapshotDto onSubscribe(@DestinationVariable String symbol) {
        return messagingService.getSnapshot(symbol);
    }
}
