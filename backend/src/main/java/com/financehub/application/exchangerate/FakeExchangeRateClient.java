package com.financehub.application.exchangerate;

import java.math.BigDecimal;
import java.util.Map;

public class FakeExchangeRateClient implements ExchangeRateClient {

    @Override
    public Map<String, BigDecimal> fetchLatest() {
        return Map.of(
                "USD", new BigDecimal("30.50"),
                "JPY", new BigDecimal("0.216"),
                "HKD", new BigDecimal("3.90"),
                "EUR", new BigDecimal("33.20"),
                "CNY", new BigDecimal("4.30"),
                "GBP", new BigDecimal("38.60")
        );
    }
}
