package com.orderbook.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderbook.dto.CandleDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class CandleAggregationTest {

    private FinnhubMarketDataService service;

    @BeforeEach
    void setUp() {
        SimpMessagingTemplate messagingTemplate = mock(SimpMessagingTemplate.class);
        ObjectMapper objectMapper = new ObjectMapper();
        RestTemplate restTemplate = mock(RestTemplate.class);
        service = new FinnhubMarketDataService(messagingTemplate, objectMapper, restTemplate);
    }

    @Test
    @DisplayName("Aggregates trades into OHLC candle correctly within interval")
    void testOhlcAggregationWithinInterval() {
        String symbol = "AAPL";
        int intervalSec = 15;
        // 1700000010000L % 15000 == 0
        long baseTimestampMs = 1700000010000L;

        // Trade 1: Open
        CandleDto c1 = service.processTrade(symbol, new BigDecimal("150.00"), 100, baseTimestampMs + 1000, intervalSec);
        assertEquals(new BigDecimal("150.00"), c1.open());
        assertEquals(new BigDecimal("150.00"), c1.high());
        assertEquals(new BigDecimal("150.00"), c1.low());
        assertEquals(new BigDecimal("150.00"), c1.close());
        assertEquals(100, c1.volume());

        // Trade 2: High
        CandleDto c2 = service.processTrade(symbol, new BigDecimal("155.50"), 50, baseTimestampMs + 3000, intervalSec);
        assertEquals(new BigDecimal("150.00"), c2.open());
        assertEquals(new BigDecimal("155.50"), c2.high());
        assertEquals(new BigDecimal("150.00"), c2.low());
        assertEquals(new BigDecimal("155.50"), c2.close());
        assertEquals(150, c2.volume());

        // Trade 3: Low
        CandleDto c3 = service.processTrade(symbol, new BigDecimal("148.20"), 200, baseTimestampMs + 5000, intervalSec);
        assertEquals(new BigDecimal("150.00"), c3.open());
        assertEquals(new BigDecimal("155.50"), c3.high());
        assertEquals(new BigDecimal("148.20"), c3.low());
        assertEquals(new BigDecimal("148.20"), c3.close());
        assertEquals(350, c3.volume());

        // Trade 4: Close
        CandleDto c4 = service.processTrade(symbol, new BigDecimal("152.00"), 80, baseTimestampMs + 14000, intervalSec);
        assertEquals(new BigDecimal("150.00"), c4.open());
        assertEquals(new BigDecimal("155.50"), c4.high());
        assertEquals(new BigDecimal("148.20"), c4.low());
        assertEquals(new BigDecimal("152.00"), c4.close());
        assertEquals(430, c4.volume());
    }

    @Test
    @DisplayName("Trade landing exactly on time-bucket boundary starts new candle bucket")
    void testTradeLandingExactlyOnTimeBucketBoundary() {
        String symbol = "TSLA";
        int intervalSec = 15;
        long bucket1Ms = 1700000010000L;
        long bucket2Ms = bucket1Ms + 15000L; // Exactly 15 seconds later (time-bucket boundary)

        // Trade in bucket 1
        CandleDto c1 = service.processTrade(symbol, new BigDecimal("200.00"), 100, bucket1Ms + 500, intervalSec);
        assertEquals(bucket1Ms, c1.timestamp());
        assertEquals(new BigDecimal("200.00"), c1.close());

        // Trade landing EXACTLY on bucket 2 boundary (timestamp = bucket2Ms)
        CandleDto c2 = service.processTrade(symbol, new BigDecimal("205.00"), 150, bucket2Ms, intervalSec);
        assertEquals(bucket2Ms, c2.timestamp());
        assertEquals(new BigDecimal("200.00"), c2.open()); // Previous close carries over as open
        assertEquals(new BigDecimal("205.00"), c2.high());
        assertEquals(new BigDecimal("200.00"), c2.low());
        assertEquals(new BigDecimal("205.00"), c2.close());
        assertEquals(150, c2.volume());

        // Verify cache contains 2 distinct candles for bucket 1 and bucket 2
        List<CandleDto> cached = service.getCandleCache().get(symbol);
        assertNotNull(cached);
        assertEquals(2, cached.size());
        assertEquals(bucket1Ms, cached.get(0).timestamp());
        assertEquals(bucket2Ms, cached.get(1).timestamp());
    }
}
