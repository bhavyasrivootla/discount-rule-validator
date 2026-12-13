package com.discountvalidator.rules;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

public record RuleContext(BigDecimal subtotal,
        Map<String, Integer> userUsage,
        Map<String, Integer> totalUsage,
        LocalDateTime now) {
}
