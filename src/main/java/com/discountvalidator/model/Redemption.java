package com.discountvalidator.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record Redemption(long id, String couponCode, String userId, String orderId,
                         BigDecimal discountAmount, BigDecimal cartSubtotal, LocalDateTime redeemedAt) { }
