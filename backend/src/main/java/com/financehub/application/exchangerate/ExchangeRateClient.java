package com.financehub.application.exchangerate;

import java.math.BigDecimal;
import java.util.Map;

public interface ExchangeRateClient {
    /**
     * @return exactly 6 non-TWD currencies (USD/JPY/HKD/EUR/CNY/GBP) mapped to
     *         rate_to_twd (positive multiplier: twd = amount * rate).
     * @throws ExchangeRateFetchException on network, parse, or missing-currency errors.
     */
    Map<String, BigDecimal> fetchLatest();
}
