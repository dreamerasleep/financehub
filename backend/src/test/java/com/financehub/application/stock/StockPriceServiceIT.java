package com.financehub.application.stock;

import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.stock.Holding;
import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.domain.user.User;
import com.financehub.domain.user.UserRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class StockPriceServiceIT {

    @Autowired private StockPriceService service;
    @Autowired private StockPriceRepository priceRepo;
    @Autowired private HoldingRepository holdingRepo;
    @Autowired private AccountRepository accountRepo;
    @Autowired private UserRepository userRepo;

    private Account seedInvestmentAccount() {
        User user = userRepo.saveAndFlush(new User(
                "svc-" + UUID.randomUUID() + "@t.com", "Test", "hash"));
        return accountRepo.save(new Account(user.getId(), "Inv", AccountType.INVESTMENT, "USD", BigDecimal.ZERO));
    }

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

    @Test
    void refresh_once_upserts_price_for_known_symbol_and_snapshot_returns_it() {
        priceRepo.deleteAll();
        Account account = seedInvestmentAccount();
        holdingRepo.save(new Holding(account.getId(), "AAPL", new BigDecimal("5")));

        service.refreshOnce(); // fake client returns AAPL=189.50

        BigDecimal aaplPrice = service.snapshot().get("AAPL");
        assertThat(aaplPrice).isNotNull().isEqualByComparingTo("189.50");
    }
}
