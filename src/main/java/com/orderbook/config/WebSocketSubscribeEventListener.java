package com.orderbook.config;

import com.orderbook.dto.BookSnapshotDto;
import com.orderbook.dto.CandleDto;
import com.orderbook.service.FinnhubMarketDataService;
import com.orderbook.service.OrderBookMessagingService;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.util.List;
import java.util.concurrent.CompletableFuture;

@Component
public class WebSocketSubscribeEventListener {

    private final SimpMessagingTemplate messagingTemplate;
    private final OrderBookMessagingService messagingService;
    private final FinnhubMarketDataService marketDataService;

    public WebSocketSubscribeEventListener(SimpMessagingTemplate messagingTemplate,
                                          OrderBookMessagingService messagingService,
                                          FinnhubMarketDataService marketDataService) {
        this.messagingTemplate = messagingTemplate;
        this.messagingService = messagingService;
        this.marketDataService = marketDataService;
    }

    @EventListener
    public void handleSubscribeEvent(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String destination = accessor.getDestination();
        if (destination != null) {
            if (destination.startsWith("/topic/book/")) {
                String symbol = destination.substring("/topic/book/".length());
                CompletableFuture.runAsync(() -> {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ignored) {}
                    BookSnapshotDto snapshot = messagingService.getSnapshot(symbol);
                    messagingTemplate.convertAndSend(destination, snapshot);
                });
            } else if (destination.startsWith("/topic/candles/")) {
                String symbol = destination.substring("/topic/candles/".length());
                CompletableFuture.runAsync(() -> {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ignored) {}
                    List<CandleDto> candles = marketDataService.getOrFetchHistoricalCandles(symbol);
                    messagingTemplate.convertAndSend(destination, candles);
                });
            }
        }
    }
}
