package com.financehub.domain.exchangerate;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "exchange_rates")
public class ExchangeRate {

    @Id
    @Column(length = 3)
    private String currency;

    @Column(name = "rate_to_twd", nullable = false, precision = 20, scale = 8)
    private BigDecimal rateToTwd;

    @Column(name = "fetched_at", nullable = false)
    private OffsetDateTime fetchedAt;

    @Column(nullable = false, length = 16)
    private String source;

    protected ExchangeRate() {}

    public ExchangeRate(String currency, BigDecimal rateToTwd, OffsetDateTime fetchedAt, String source) {
        this.currency = currency;
        this.rateToTwd = rateToTwd;
        this.fetchedAt = fetchedAt;
        this.source = source;
    }

    public String getCurrency() { return currency; }
    public BigDecimal getRateToTwd() { return rateToTwd; }
    public OffsetDateTime getFetchedAt() { return fetchedAt; }
    public String getSource() { return source; }
}
