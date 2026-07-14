package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.ExchangeRateRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ExchangeRateServiceIT {

    @Autowired private ExchangeRateService service;
    @Autowired private ExchangeRateRepository repo;

    @Test
    void refresh_once_populates_six_rows() {
        repo.deleteAll();
        service.refreshOnce();
        assertThat(repo.count()).isEqualTo(6);
    }

    @Test
    void snapshot_returns_empty_when_table_empty() {
        repo.deleteAll();
        Optional<ExchangeRateSnapshot> snap = service.snapshot();
        assertThat(snap).isEmpty();
    }

    @Test
    void snapshot_returns_rates_and_latest_fetched_at() {
        repo.deleteAll();
        service.refreshOnce();
        Optional<ExchangeRateSnapshot> snap = service.snapshot();
        assertThat(snap).isPresent();
        assertThat(snap.get().rates()).hasSize(6);
        assertThat(snap.get().rates().get("USD")).isEqualByComparingTo("30.50");
        assertThat(snap.get().fetchedAt()).isNotNull();
    }
}
