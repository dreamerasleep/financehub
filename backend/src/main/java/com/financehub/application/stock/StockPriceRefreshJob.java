package com.financehub.application.stock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "financehub.stock-price.scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class StockPriceRefreshJob {

    private final StockPriceService service;

    public StockPriceRefreshJob(StockPriceService service) {
        this.service = service;
    }

    @Scheduled(cron = "${financehub.stock-price.refresh-cron}", zone = "Asia/Taipei")
    public void run() {
        service.refreshOnce();
    }
}
