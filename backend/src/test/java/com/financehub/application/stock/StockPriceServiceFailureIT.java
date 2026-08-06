package com.financehub.application.stock;

import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.stock.Holding;
import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPrice;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.domain.user.User;
import com.financehub.domain.user.UserRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class StockPriceServiceFailureIT {

    @Autowired private StockPriceService service;
    @Autowired private StockPriceRepository priceRepo;
    @Autowired private HoldingRepository holdingRepo;
    @Autowired private AccountRepository accountRepo;
    @Autowired private UserRepository userRepo;
    @MockBean  private StockPriceClient client;

    private Account seedAccount() {
        User user = userRepo.saveAndFlush(new User(
                "test-" + UUID.randomUUID() + "@t.com", "Test", "hash"));
        return accountRepo.save(new Account(user.getId(), "Test Inv", AccountType.INVESTMENT, "USD", BigDecimal.ZERO));
    }

    @Test
    void fetch_failure_does_not_propagate_and_keeps_old_price() {
        priceRepo.deleteAll();
        Account account = seedAccount();
        holdingRepo.save(new Holding(account.getId(), "AAPL", new BigDecimal("10")));
        priceRepo.upsertOne("AAPL", new BigDecimal("185.00"), OffsetDateTime.now().minusDays(1), "AV");

        when(client.fetchPrice(anyString())).thenThrow(new StockPriceFetchException("boom"));

        assertThatCode(() -> service.refreshOnce()).doesNotThrowAnyException();

        StockPrice row = priceRepo.findById("AAPL").orElseThrow();
        assertThat(row.getPriceUsd()).isEqualByComparingTo("185.00");
    }
}
