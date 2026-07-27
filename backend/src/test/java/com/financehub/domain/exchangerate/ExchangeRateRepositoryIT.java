package com.financehub.domain.exchangerate;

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
class ExchangeRateRepositoryIT {

    @Autowired private ExchangeRateRepository repo;

    @Test
    void upsert_inserts_when_currency_missing() {
        OffsetDateTime t = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        repo.upsertOne("USD", new BigDecimal("30.50"), t, "CBC");
        ExchangeRate row = repo.findById("USD").orElseThrow();
        assertThat(row.getRateToTwd()).isEqualByComparingTo("30.50");
        assertThat(row.getFetchedAt()).isEqualTo(t);
        assertThat(row.getSource()).isEqualTo("CBC");
    }

    @Test
    void upsert_updates_when_currency_present() {
        OffsetDateTime t1 = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        OffsetDateTime t2 = OffsetDateTime.parse("2026-07-11T09:10:00Z");
        repo.upsertOne("USD", new BigDecimal("30.50"), t1, "CBC");
        repo.upsertOne("USD", new BigDecimal("30.80"), t2, "ECB");
        ExchangeRate row = repo.findById("USD").orElseThrow();
        assertThat(row.getRateToTwd()).isEqualByComparingTo("30.80");
        assertThat(row.getFetchedAt()).isEqualTo(t2);
        assertThat(row.getSource()).isEqualTo("ECB");
    }

    @Test
    void non_iso_currency_rejected_by_check_constraint() {
        OffsetDateTime t = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        assertThatThrownBy(() ->
                repo.upsertOne("usd", new BigDecimal("30.50"), t, "CBC"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void zero_rate_rejected_by_check_constraint() {
        OffsetDateTime t = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        assertThatThrownBy(() -> {
            repo.upsertOne("USD", BigDecimal.ZERO, t, "CBC");
            repo.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void override_all_fetched_at_updates_every_row() {
        OffsetDateTime t = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        repo.upsertOne("USD", new BigDecimal("30.50"), t, "CBC");
        repo.upsertOne("JPY", new BigDecimal("0.216"), t, "CBC");
        OffsetDateTime staleTime = OffsetDateTime.parse("2026-07-05T09:10:00Z");
        int rows = repo.overrideAllFetchedAt(staleTime);
        assertThat(rows).isEqualTo(2);
        assertThat(repo.findById("USD").orElseThrow().getFetchedAt()).isEqualTo(staleTime);
        assertThat(repo.findById("JPY").orElseThrow().getFetchedAt()).isEqualTo(staleTime);
    }
}
