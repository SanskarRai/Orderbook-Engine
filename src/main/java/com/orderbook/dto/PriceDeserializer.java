package com.orderbook.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Jackson deserializer that always deserializes BigDecimal prices with exactly 2 decimal places.
 * This ensures 100, 100.0, and 100.00 all deserialize to a BigDecimal with value 100.00 (scale 2).
 */
public class PriceDeserializer extends JsonDeserializer<BigDecimal> {

    private static final int PRICE_SCALE = 2;

    @Override
    public BigDecimal deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
        String text = p.getText();
        if (text == null || text.isBlank()) {
            return null;
        }
        return new BigDecimal(text).setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }
}
