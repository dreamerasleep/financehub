package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.ExchangeRate;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class ExchangeRateService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeRateService.class);

    private final ExchangeRateClient client;
    private final ExchangeRateRepository repo;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public ExchangeRateService(ExchangeRateClient client, ExchangeRateRepository repo,
                                Clock clock, PlatformTransactionManager tm) {
        this.client = client;
        this.repo = repo;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(tm);
    }

    public void refreshOnce() {
        Map<String, BigDecimal> rates;
        try {
            rates = client.fetchLatest();
        } catch (ExchangeRateFetchException e) {
            log.warn("Exchange rate fetch failed, keeping stale values: {}", e.getMessage());
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        String source = client instanceof FakeExchangeRateClient ? "FAKE" : "CBC";
        try {
            txTemplate.executeWithoutResult(status -> {
                for (var e : rates.entrySet()) {
                    repo.upsertOne(e.getKey(), e.getValue(), now, source);
                }
            });
            log.info("Exchange rates refreshed: {} currencies at {}", rates.size(), now);
        } catch (RuntimeException e) {
            log.error("Exchange rate DB upsert failed, keeping stale values", e);
        }
    }

    @Transactional(readOnly = true)
    public Optional<ExchangeRateSnapshot> snapshot() {
        List<ExchangeRate> all = repo.findAll();
        if (all.isEmpty()) return Optional.empty();
        Map<String, BigDecimal> rates = new HashMap<>();
        OffsetDateTime latest = all.get(0).getFetchedAt();
        for (ExchangeRate r : all) {
            rates.put(r.getCurrency(), r.getRateToTwd());
            if (r.getFetchedAt().isAfter(latest)) latest = r.getFetchedAt();
        }
        return Optional.of(new ExchangeRateSnapshot(rates, latest));
    }
}
