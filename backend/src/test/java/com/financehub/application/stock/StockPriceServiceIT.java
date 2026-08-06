package com.financehub.application.stock;

import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPrice;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class StockPriceServiceIT {

    @Autowired private StockPriceService service;
    @Autowired private StockPriceRepository priceRepo;
    @Autowired private HoldingRepository holdingRepo;

    @Test
    void snapshot_returns_empty_when_no_prices() {
        priceRepo.deleteAll();
        assertThat(service.snapshot()).isEmpty();
    }

    @Test
    void refresh_once_does_nothing_when_no_holdings() {
        priceRepo.deleteAll();
        holdingRepo.deleteAll();
        service.refreshOnce();
        assertThat(priceRepo.count()).isZero();
    }
}
