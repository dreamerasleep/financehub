package com.financehub.application.stock;

import java.math.BigDecimal;
import java.util.Map;

public class FakeStockPriceClient implements StockPriceClient {

    private static final Map<String, BigDecimal> PRICES = Map.of(
            "AAPL",  new BigDecimal("189.50"),
            "MSFT",  new BigDecimal("415.30"),
            "GOOGL", new BigDecimal("178.60"),
            "VOO",   new BigDecimal("510.20"),
            "QQQ",   new BigDecimal("480.75"),
            "TSLA",  new BigDecimal("248.90")
    );

    @Override
    public BigDecimal fetchPrice(String symbol) {
        BigDecimal price = PRICES.get(symbol);
        if (price == null) throw new StockPriceFetchException("Unknown fake symbol: " + symbol);
        return price;
    }

    @Override
    public String sourceName() { return "FAKE"; }
}
