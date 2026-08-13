package com.orderbook.controller;

import com.orderbook.dto.CandleDto;
import com.orderbook.service.FinnhubMarketDataService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class CandleController {

    private final FinnhubMarketDataService marketDataService;

    public CandleController(FinnhubMarketDataService marketDataService) {
        this.marketDataService = marketDataService;
    }

    @GetMapping("/candles/{symbol}")
    public ResponseEntity<List<CandleDto>> getCandles(@PathVariable String symbol) {
        List<CandleDto> candles = marketDataService.getOrFetchHistoricalCandles(symbol);
        return ResponseEntity.ok(candles);
    }

    @GetMapping("/symbols")
    public ResponseEntity<List<String>> getSymbols() {
        return ResponseEntity.ok(marketDataService.getSupportedSymbols());
    }
}
