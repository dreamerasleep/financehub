package com.financehub.domain.stock;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public interface StockPriceRepository extends JpaRepository<StockPrice, String> {

    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO stock_prices(symbol, price_usd, fetched_at, source)
            VALUES (:symbol, :priceUsd, :fetchedAt, :source)
            ON CONFLICT (symbol) DO UPDATE SET
              price_usd  = EXCLUDED.price_usd,
              fetched_at = EXCLUDED.fetched_at,
              source     = EXCLUDED.source
            """, nativeQuery = true)
    void upsertOne(@Param("symbol") String symbol,
                   @Param("priceUsd") BigDecimal priceUsd,
                   @Param("fetchedAt") OffsetDateTime fetchedAt,
                   @Param("source") String source);

    @Query("SELECT s.symbol FROM StockPrice s")
    java.util.List<String> findAllSymbols();
}
