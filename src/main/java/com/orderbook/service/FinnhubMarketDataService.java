package com.orderbook.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderbook.dto.CandleDto;
import com.orderbook.dto.FinnhubCandleResponseDto;
import com.orderbook.dto.FinnhubTradeMessageDto;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

@Service
public class FinnhubMarketDataService {

    private static final Logger log = LoggerFactory.getLogger(FinnhubMarketDataService.class);
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final SimpMessagingTemplate messagingTemplate;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Value("${finnhub.api.key:}")
    private String apiKey;

    @Value("${finnhub.symbols:AAPL,TSLA,MSFT}")
    private String symbolsConfig;

    @Value("${finnhub.rest.url:https://finnhub.io/api/v1}")
    private String restUrl;

    @Value("${finnhub.ws.url:wss://ws.finnhub.io}")
    private String wsUrl;

    private final ExecutorService candleBroadcastExecutor = Executors.newSingleThreadExecutor();
    private final Map<String, List<CandleDto>> candleCache = new ConcurrentHashMap<>();
    private final Set<String> backfilledSymbols = ConcurrentHashMap.newKeySet();
    private final Map<String, CandleDto> activeCandles = new ConcurrentHashMap<>();

    private WebSocket webSocket;

    public FinnhubMarketDataService(SimpMessagingTemplate messagingTemplate,
                                  ObjectMapper objectMapper,
                                  RestTemplate restTemplate) {
        this.messagingTemplate = messagingTemplate;
        this.objectMapper = objectMapper;
        this.restTemplate = restTemplate;
    }

    @PostConstruct
    public void start() {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.info("Finnhub API key not configured. MarketDataService running in idle mode.");
            return;
        }

        connectWebSocket();
    }

    @PreDestroy
    public void stop() {
        if (webSocket != null) {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "Application shutdown");
        }
        candleBroadcastExecutor.shutdown();
    }

    private void connectWebSocket() {
        try {
            String fullWsUri = wsUrl + "?token=" + apiKey.trim();
            HttpClient client = HttpClient.newHttpClient();
            client.newWebSocketBuilder()
                .buildAsync(URI.create(fullWsUri), new WebSocketListener())
                .thenAccept(ws -> {
                    this.webSocket = ws;
                    log.info("Finnhub WebSocket connected successfully.");
                    subscribeConfiguredSymbols();
                })
                .exceptionally(ex -> {
                    log.warn("Failed to connect to Finnhub WebSocket: {}", ex.getMessage());
                    return null;
                });
        } catch (Exception e) {
            log.warn("Error initializing Finnhub WebSocket connection: {}", e.getMessage());
        }
    }

    private void subscribeConfiguredSymbols() {
        if (webSocket == null) return;
        List<String> symbols = getSupportedSymbols();
        for (String sym : symbols) {
            String subJson = String.format("{\"type\":\"subscribe\",\"symbol\":\"%s\"}", sym);
            webSocket.sendText(subJson, true);
        }
    }

    public List<String> getSupportedSymbols() {
        if (symbolsConfig == null || symbolsConfig.trim().isEmpty()) {
            return List.of("AAPL", "TSLA", "MSFT");
        }
        return Arrays.stream(symbolsConfig.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
    }

    public List<CandleDto> getOrFetchHistoricalCandles(String symbol) {
        String cleanSymbol = symbol.toUpperCase().trim();
        if (backfilledSymbols.contains(cleanSymbol)) {
            return candleCache.getOrDefault(cleanSymbol, Collections.emptyList());
        }

        synchronized (this) {
            if (backfilledSymbols.contains(cleanSymbol)) {
                return candleCache.getOrDefault(cleanSymbol, Collections.emptyList());
            }

            List<CandleDto> fetched = fetchFromFinnhubRest(cleanSymbol);
            candleCache.put(cleanSymbol, new CopyOnWriteArrayList<>(fetched));
            backfilledSymbols.add(cleanSymbol);
            return candleCache.get(cleanSymbol);
        }
    }

    private List<CandleDto> fetchFromFinnhubRest(String symbol) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return Collections.emptyList();
        }

        try {
            long nowSec = Instant.now().getEpochSecond();
            long fromSec = nowSec - 3600; // past 1 hour
            String url = String.format("%s/stock/candle?symbol=%s&resolution=1&from=%d&to=%d&token=%s",
                restUrl, symbol, fromSec, nowSec, apiKey.trim());

            FinnhubCandleResponseDto response = restTemplate.getForObject(url, FinnhubCandleResponseDto.class);
            if (response == null || !"ok".equalsIgnoreCase(response.s()) || response.c() == null || response.c().isEmpty()) {
                return Collections.emptyList();
            }

            List<CandleDto> result = new ArrayList<>();
            for (int i = 0; i < response.c().size(); i++) {
                long timestampMs = response.t().get(i) * 1000L;
                String timeStr = TIME_FORMATTER.format(Instant.ofEpochMilli(timestampMs));
                BigDecimal open = response.o().get(i).setScale(2, RoundingMode.HALF_UP);
                BigDecimal high = response.h().get(i).setScale(2, RoundingMode.HALF_UP);
                BigDecimal low = response.l().get(i).setScale(2, RoundingMode.HALF_UP);
                BigDecimal close = response.c().get(i).setScale(2, RoundingMode.HALF_UP);
                long volume = response.v().get(i);

                result.add(new CandleDto(timeStr, timestampMs, open, high, low, close, volume));
            }
            return result;
        } catch (Exception e) {
            log.warn("Error fetching historical backfill from Finnhub for symbol {}: {}", symbol, e.getMessage());
            return Collections.emptyList();
        }
    }

    public synchronized CandleDto processTrade(String symbol, BigDecimal price, long volume, long timestampMs, int intervalSeconds) {
        long intervalMs = intervalSeconds * 1000L;
        long bucketTimestamp = (timestampMs / intervalMs) * intervalMs;
        String timeStr = TIME_FORMATTER.format(Instant.ofEpochMilli(bucketTimestamp));
        BigDecimal roundedPrice = price.setScale(2, RoundingMode.HALF_UP);

        CandleDto active = activeCandles.get(symbol);

        if (active != null && active.timestamp() == bucketTimestamp) {
            // Update active candle in-place
            BigDecimal newHigh = active.high().max(roundedPrice);
            BigDecimal newLow = active.low().min(roundedPrice);
            long newVolume = active.volume() + volume;

            CandleDto updated = new CandleDto(active.time(), bucketTimestamp, active.open(), newHigh, newLow, roundedPrice, newVolume);
            activeCandles.put(symbol, updated);
            updateCacheWithCandle(symbol, updated);
            return updated;
        } else {
            // New time-bucket candle created
            BigDecimal open = (active != null) ? active.close() : roundedPrice;
            BigDecimal high = open.max(roundedPrice);
            BigDecimal low = open.min(roundedPrice);

            CandleDto newCandle = new CandleDto(timeStr, bucketTimestamp, open, high, low, roundedPrice, volume);
            activeCandles.put(symbol, newCandle);
            updateCacheWithCandle(symbol, newCandle);
            return newCandle;
        }
    }

    private void updateCacheWithCandle(String symbol, CandleDto candle) {
        List<CandleDto> list = candleCache.computeIfAbsent(symbol, s -> new CopyOnWriteArrayList<>());
        if (!list.isEmpty() && list.get(list.size() - 1).timestamp() == candle.timestamp()) {
            list.set(list.size() - 1, candle);
        } else {
            list.add(candle);
            if (list.size() > 50) {
                list.remove(0);
            }
        }
    }

    private void broadcastCandleAsync(String symbol, CandleDto candle) {
        candleBroadcastExecutor.submit(() -> {
            try {
                messagingTemplate.convertAndSend("/topic/candles/" + symbol, candle);
            } catch (Exception e) {
                log.warn("Failed to broadcast candle for symbol {}: {}", symbol, e.getMessage());
            }
        });
    }

    private class WebSocketListener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String message = buffer.toString();
                buffer.setLength(0);
                parseAndProcessMessage(message);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            log.warn("Finnhub WebSocket error: {}", error.getMessage());
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            log.info("Finnhub WebSocket closed: {} ({})", statusCode, reason);
            return null;
        }
    }

    private void parseAndProcessMessage(String json) {
        try {
            FinnhubTradeMessageDto msg = objectMapper.readValue(json, FinnhubTradeMessageDto.class);
            if ("trade".equalsIgnoreCase(msg.type()) && msg.data() != null) {
                for (FinnhubTradeMessageDto.FinnhubTradeData tradeData : msg.data()) {
                    if (tradeData.s() != null && tradeData.p() != null) {
                        CandleDto updatedCandle = processTrade(tradeData.s(), tradeData.p(), tradeData.v(), tradeData.t(), 15);
                        broadcastCandleAsync(tradeData.s(), updatedCandle);
                    }
                }
            }
        } catch (Exception e) {
            // Non-fatal parse errors (e.g. ping/pong or info messages)
        }
    }

    // Setters / getters for unit testing
    public boolean isBackfilled(String symbol) {
        return backfilledSymbols.contains(symbol.toUpperCase().trim());
    }

    public Map<String, List<CandleDto>> getCandleCache() {
        return candleCache;
    }
}
