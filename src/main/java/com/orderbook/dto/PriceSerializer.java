package com.orderbook.dto;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Jackson serializer that always writes BigDecimal prices with exactly 2 decimal places.
 * This ensures 100, 100.0, and 100.00 all serialize identically as "100.00".
 */
public class PriceSerializer extends JsonSerializer<BigDecimal> {

    private static final int PRICE_SCALE = 2;

    @Override
    public void serialize(BigDecimal value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
        if (value == null) {
            gen.writeNull();
        } else {
            gen.writeNumber(value.setScale(PRICE_SCALE, RoundingMode.HALF_UP));
        }
    }
}
