package com.orderbook.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.*;

/**
 * Cross-field constraint: a LIMIT order must carry a strictly positive price.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = LimitPriceRequiredValidator.class)
@Documented
public @interface LimitPriceRequired {
    String message() default "LIMIT orders must have a positive price";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
