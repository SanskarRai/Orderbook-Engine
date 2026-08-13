package com.orderbook.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PriceLevelDtoSerializationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void testPriceLevelDtoSerializationWithDifferentBigDecimalScales() throws Exception {
        PriceLevelDto dto1 = new PriceLevelDto(new BigDecimal("100.00"), 10);
        PriceLevelDto dto2 = new PriceLevelDto(BigDecimal.valueOf(100), 10);
        PriceLevelDto dto3 = new PriceLevelDto(new BigDecimal("100").setScale(2), 10);

        String json1 = objectMapper.writeValueAsString(dto1);
        String json2 = objectMapper.writeValueAsString(dto2);
        String json3 = objectMapper.writeValueAsString(dto3);

        String expectedJson = "{\"price\":100.00,\"quantity\":10}";

        assertEquals(expectedJson, json1, "dto1 (new BigDecimal(\"100.00\")) serialization mismatch");
        assertEquals(expectedJson, json2, "dto2 (BigDecimal.valueOf(100)) serialization mismatch");
        assertEquals(expectedJson, json3, "dto3 (new BigDecimal(\"100\").setScale(2)) serialization mismatch");

        assertEquals(json1, json2, "json1 and json2 must be identical");
        assertEquals(json1, json3, "json1 and json3 must be identical");
    }
}
