package com.taller.charges;

import java.math.BigDecimal;

public record Charge(
        String id,
        BigDecimal amount,
        String currency,
        String customerEmail,
        String status,
        String createdAt
) {}
