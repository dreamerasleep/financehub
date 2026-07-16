package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.ExchangeRate;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ExchangeRateServiceFailureIT {

    @Autowired private ExchangeRateService service;
    @Autowired private ExchangeRateRepository repo;

    @MockBean private ExchangeRateClient client;
    @SpyBean private ExchangeRateRepository repoSpy;

    @Test
    void fetch_failure_keeps_old_rows() {
        repo.deleteAll();
        OffsetDateTime oldTime = OffsetDateTime.now().minus(2, ChronoUnit.DAYS);
        repo.upsertOne("USD", new BigDecimal("29.00"), oldTime, "CBC");

        when(client.fetchLatest()).thenThrow(new ExchangeRateFetchException("boom"));
        service.refreshOnce();

        ExchangeRate row = repo.findById("USD").orElseThrow();
        assertThat(row.getRateToTwd()).isEqualByComparingTo("29.00");
    }

    @Test
    void fetch_failure_when_table_empty_leaves_it_empty() {
        repo.deleteAll();
        when(client.fetchLatest()).thenThrow(new ExchangeRateFetchException("boom"));
        service.refreshOnce();

        Optional<ExchangeRateSnapshot> snap = service.snapshot();
        assertThat(snap).isEmpty();
    }

    @Test
    void db_upsert_failure_does_not_propagate_and_keeps_last_values() {
        repo.deleteAll();
        OffsetDateTime priorTime = OffsetDateTime.now().minus(1, ChronoUnit.DAYS);
        repo.upsertOne("USD", new BigDecimal("32.0"), priorTime, "CBC");

        when(client.fetchLatest()).thenReturn(Map.of("USD", new BigDecimal("99.0")));
        doThrow(new RuntimeException("simulated DB failure"))
                .when(repoSpy).upsertOne(anyString(), any(), any(), anyString());

        assertThatCode(() -> service.refreshOnce()).doesNotThrowAnyException();

        reset(repoSpy);
        ExchangeRate row = repo.findById("USD").orElseThrow();
        assertThat(row.getRateToTwd()).isEqualByComparingTo("32.0");
    }
}
