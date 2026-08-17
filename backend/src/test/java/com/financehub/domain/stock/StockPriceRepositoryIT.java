package com.financehub.domain.stock;

import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
@Transactional
class StockPriceRepositoryIT {

    @Autowired private StockPriceRepository repo;

    @Test
    void upsertOne_inserts_then_updates() {
        OffsetDateTime t1 = OffsetDateTime.parse("2026-07-10T09:00:00Z");
        repo.upsertOne("AAPL", new BigDecimal("185.00"), t1, "AV");
        repo.upsertOne("AAPL", new BigDecimal("189.50"), OffsetDateTime.parse("2026-07-11T09:00:00Z"), "AV");

        StockPrice row = repo.findById("AAPL").orElseThrow();
        assertThat(row.getPriceUsd()).isEqualByComparingTo("189.50");
        assertThat(row.getSource()).isEqualTo("AV");
    }

    @Test
    void negative_price_rejected_by_constraint() {
        assertThatThrownBy(() -> {
            repo.upsertOne("AAPL", new BigDecimal("-1.00"), OffsetDateTime.now(), "AV");
            repo.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void invalid_symbol_rejected_by_constraint() {
        assertThatThrownBy(() -> {
            repo.upsertOne("aapl", new BigDecimal("185.00"), OffsetDateTime.now(), "AV");
            repo.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }
}
