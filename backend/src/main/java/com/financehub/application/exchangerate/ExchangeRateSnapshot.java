package com.financehub.application.exchangerate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;

public record ExchangeRateSnapshot(
        Map<String, BigDecimal> rates,
        OffsetDateTime fetchedAt
) {}
