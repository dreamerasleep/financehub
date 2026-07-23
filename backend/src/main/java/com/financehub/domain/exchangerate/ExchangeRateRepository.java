package com.financehub.domain.exchangerate;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;

public interface ExchangeRateRepository extends JpaRepository<ExchangeRate, String> {

    @Transactional
    default void upsertAll(Map<String, BigDecimal> rates, OffsetDateTime fetchedAt, String source) {
        for (var e : rates.entrySet()) {
            upsertOne(e.getKey(), e.getValue(), fetchedAt, source);
        }
    }

    @Transactional
    @Modifying
    @Query(value = "INSERT INTO exchange_rates(currency, rate_to_twd, fetched_at, source) " +
                   "VALUES (:currency, :rate, :fetchedAt, :source) " +
                   "ON CONFLICT (currency) DO UPDATE SET " +
                   "rate_to_twd = EXCLUDED.rate_to_twd, " +
                   "fetched_at = EXCLUDED.fetched_at, " +
                   "source = EXCLUDED.source",
           nativeQuery = true)
    void upsertOne(@Param("currency") String currency,
                   @Param("rate") BigDecimal rate,
                   @Param("fetchedAt") OffsetDateTime fetchedAt,
                   @Param("source") String source);

    @Transactional
    @Modifying
    @Query(value = "UPDATE exchange_rates SET fetched_at = :fetchedAt", nativeQuery = true)
    int overrideAllFetchedAt(@Param("fetchedAt") OffsetDateTime fetchedAt);
}
