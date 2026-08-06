package com.financehub.application.stock;

import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPrice;
import com.financehub.domain.stock.StockPriceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class StockPriceService {

    private static final Logger log = LoggerFactory.getLogger(StockPriceService.class);

    private final StockPriceClient client;
    private final StockPriceRepository priceRepo;
    private final HoldingRepository holdingRepo;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public StockPriceService(StockPriceClient client,
                              StockPriceRepository priceRepo,
                              HoldingRepository holdingRepo,
                              Clock clock,
                              PlatformTransactionManager tm) {
        this.client = client;
        this.priceRepo = priceRepo;
        this.holdingRepo = holdingRepo;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(tm);
    }

    public void refreshOnce() {
        List<String> symbols = holdingRepo.findDistinctSymbolsInUse();
        if (symbols.isEmpty()) {
            log.info("No holdings in use — skipping stock price refresh");
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        String source = client instanceof FakeStockPriceClient ? "FAKE" : "AV";
        for (String symbol : symbols) {
            BigDecimal price;
            try {
                price = client.fetchPrice(symbol);
            } catch (StockPriceFetchException e) {
                log.warn("Stock price fetch failed for {}, keeping stale: {}", symbol, e.getMessage());
                continue;
            }
            try {
                final BigDecimal p = price;
                txTemplate.executeWithoutResult(status ->
                        priceRepo.upsertOne(symbol, p, now, source));
                log.info("Stock price refreshed: {} = {} USD at {}", symbol, price, now);
            } catch (RuntimeException e) {
                log.error("Stock price DB upsert failed for {}", symbol, e);
            }
        }
    }

    @Transactional(readOnly = true)
    public Map<String, BigDecimal> snapshot() {
        return priceRepo.findAll().stream()
                .collect(Collectors.toMap(StockPrice::getSymbol, StockPrice::getPriceUsd));
    }
}
