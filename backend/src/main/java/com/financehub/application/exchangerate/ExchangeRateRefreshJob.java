package com.financehub.application.exchangerate;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "financehub.exchange-rate.scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ExchangeRateRefreshJob {

    private final ExchangeRateService service;

    public ExchangeRateRefreshJob(ExchangeRateService service) {
        this.service = service;
    }

    @Scheduled(cron = "${financehub.exchange-rate.refresh-cron}", zone = "Asia/Taipei")
    public void run() {
        service.refreshOnce();
    }
}
