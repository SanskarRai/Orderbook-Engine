package com.orderbook.validation;

import com.orderbook.dto.OrderRequestDto;
import com.orderbook.model.OrderType;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.math.BigDecimal;

/**
 * Enforces that every LIMIT order carries a strictly positive price.
 * MARKET orders are allowed to have a null price and are skipped.
 */
public class LimitPriceRequiredValidator implements ConstraintValidator<LimitPriceRequired, OrderRequestDto> {

    @Override
    public boolean isValid(OrderRequestDto dto, ConstraintValidatorContext ctx) {
        if (dto == null || dto.type() != OrderType.LIMIT) {
            return true; // non-LIMIT orders, or null dto handled by @NotNull on individual fields
        }
        return dto.price() != null && dto.price().compareTo(BigDecimal.ZERO) > 0;
    }
}
