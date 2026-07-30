package com.financehub.domain.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "stock_prices")
public class StockPrice {

    @Id
    @Column(length = 16)
    private String symbol;

    @Column(name = "price_usd", nullable = false, precision = 20, scale = 8)
    private BigDecimal priceUsd;

    @Column(name = "fetched_at", nullable = false)
    private OffsetDateTime fetchedAt;

    @Column(nullable = false, length = 16)
    private String source;

    protected StockPrice() {}

    public StockPrice(String symbol, BigDecimal priceUsd, OffsetDateTime fetchedAt, String source) {
        this.symbol = symbol;
        this.priceUsd = priceUsd;
        this.fetchedAt = fetchedAt;
        this.source = source;
    }

    public String getSymbol()         { return symbol; }
    public BigDecimal getPriceUsd()   { return priceUsd; }
    public OffsetDateTime getFetchedAt() { return fetchedAt; }
    public String getSource()         { return source; }
}
