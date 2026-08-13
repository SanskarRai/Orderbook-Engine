package com.orderbook.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderbook.dto.CandleDto;
import com.orderbook.dto.FinnhubCandleResponseDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class FinnhubBackfillTest {

    private FinnhubMarketDataService service;
    private RestTemplate restTemplateMock;

    @BeforeEach
    void setUp() {
        SimpMessagingTemplate messagingTemplate = mock(SimpMessagingTemplate.class);
        ObjectMapper objectMapper = new ObjectMapper();
        restTemplateMock = mock(RestTemplate.class);

        service = new FinnhubMarketDataService(messagingTemplate, objectMapper, restTemplateMock);
        ReflectionTestUtils.setField(service, "apiKey", "test_mock_token_123");
        ReflectionTestUtils.setField(service, "restUrl", "https://finnhub.io/api/v1");

        // Mock Finnhub REST candle response
        FinnhubCandleResponseDto mockResponse = new FinnhubCandleResponseDto(
            List.of(new BigDecimal("180.00"), new BigDecimal("182.50")), // c
            List.of(new BigDecimal("181.00"), new BigDecimal("183.00")), // h
            List.of(new BigDecimal("179.50"), new BigDecimal("181.50")), // l
            List.of(new BigDecimal("180.00"), new BigDecimal("182.00")), // o
            "ok",
            List.of(1700000000L, 1700000060L),                           // t
            List.of(100L, 200L)                                          // v
        );

        when(restTemplateMock.getForObject(anyString(), eq(FinnhubCandleResponseDto.class)))
            .thenReturn(mockResponse);
    }

    @Test
    @DisplayName("Historical REST backfill is fetched exactly once per symbol regardless of subscriber count")
    void testHistoricalBackfillFetchedExactlyOncePerSymbol() throws Exception {
        String symbol = "MSFT";
        int subscriberCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(subscriberCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(subscriberCount);

        for (int i = 0; i < subscriberCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    List<CandleDto> candles = service.getOrFetchHistoricalCandles(symbol);
                    assertNotNull(candles);
                    assertEquals(2, candles.size());
                } catch (Exception e) {
                    fail("Subscriber thread encountered error: " + e.getMessage());
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS), "All subscribers should finish");

        // Verify restTemplate.getForObject was invoked EXACTLY ONCE for MSFT
        verify(restTemplateMock, times(1)).getForObject(anyString(), eq(FinnhubCandleResponseDto.class));

        // Subsequent call on the same symbol returns cached data without calling REST again
        List<CandleDto> cachedCandles = service.getOrFetchHistoricalCandles(symbol);
        assertEquals(2, cachedCandles.size());
        verify(restTemplateMock, times(1)).getForObject(anyString(), eq(FinnhubCandleResponseDto.class));

        executor.shutdown();
    }
}
