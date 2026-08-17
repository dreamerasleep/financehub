package com.financehub.api.account;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
import com.financehub.domain.stock.Holding;
import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class AccountsSummaryIT {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ExchangeRateRepository rateRepo;
    @Autowired private ExchangeRateService rateService;
    @Autowired private HoldingRepository holdingRepo;
    @Autowired private StockPriceRepository priceRepo;

    @BeforeEach
    void resetRates() { rateRepo.deleteAll(); priceRepo.deleteAll(); holdingRepo.deleteAll(); }

    private String registerAndGetToken() throws Exception {
        String email = "summary+" + System.nanoTime() + "@example.com";
        String resp = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email, "name", "T", "password", "Tester1234!"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(resp).get("token").asText();
    }

    private void createAccount(String bearer, String name, String currency, String balance) throws Exception {
        mockMvc.perform(post("/api/v1/accounts")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", name, "type", "SAVING",
                                "currency", currency, "initialBalance", balance))))
                .andExpect(status().isCreated());
    }

    @Test
    void empty_rates_returns_null_summary_and_null_per_account_twd() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "USD 帳戶", "USD", "1000.00");

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homeCurrency").value("TWD"))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(nullValue()))
                .andExpect(jsonPath("$.ratesFetchedAt").value(nullValue()))
                .andExpect(jsonPath("$.ratesStaleDays").value(nullValue()))
                .andExpect(jsonPath("$.accounts[0].balanceInTwd").value(nullValue()));
    }

    @Test
    void twd_account_has_balance_in_twd_equal_to_balance_even_without_rates() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD 帳戶", "TWD", "50000.00");

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[0].currency").value("TWD"))
                .andExpect(jsonPath("$.accounts[0].balanceInTwd").value(50000.00))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(50000.00));
    }

    @Test
    void with_rates_multi_currency_accounts_convert_correctly() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        createAccount(bearer, "USD", "USD", "1000.00");
        rateService.refreshOnce();  // fake client: USD=30.50

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[?(@.currency=='TWD')].balanceInTwd").value(10000.00))
                .andExpect(jsonPath("$.accounts[?(@.currency=='USD')].balanceInTwd").value(30500.00))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(40500.00));
    }

    @Test
    void unsupported_currency_gets_null_balance_in_twd_and_is_excluded_from_total() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        createAccount(bearer, "THB", "THB", "1000.00");
        rateService.refreshOnce();

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[?(@.currency=='THB')].balanceInTwd").value(contains(nullValue())))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(10000.00));
    }

    @Test
    void stale_days_reflects_fetched_at_age() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        rateService.refreshOnce();
        OffsetDateTime fiveDaysAgo = OffsetDateTime.now().minus(5, ChronoUnit.DAYS);
        rateRepo.overrideAllFetchedAt(fiveDaysAgo);

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratesStaleDays").value(5));
    }

    @Test
    void fresh_rates_have_stale_days_zero() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        rateService.refreshOnce();

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratesStaleDays").value(0));
    }

    @Test
    void empty_accounts_list_still_returns_valid_response() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homeCurrency").value("TWD"))
                .andExpect(jsonPath("$.accounts").isArray())
                .andExpect(jsonPath("$.accounts").isEmpty());
    }

    @Test
    void single_account_get_endpoint_returns_no_twd_field_in_body() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        String createResp = mockMvc.perform(post("/api/v1/accounts")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "TWD", "type", "SAVING",
                                "currency", "TWD", "initialBalance", "50000.00"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long id = objectMapper.readTree(createResp).get("id").asLong();

        mockMvc.perform(get("/api/v1/accounts/" + id).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceInTwd").value(nullValue()));
    }

    @Test
    void unauthorized_returns_401() throws Exception {
        mockMvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cross_user_isolation_totals_scoped_to_caller() throws Exception {
        String bearerA = "Bearer " + registerAndGetToken();
        String bearerB = "Bearer " + registerAndGetToken();

        // User A: TWD + USD accounts; seed rates so conversion works
        createAccount(bearerA, "TWD 帳戶", "TWD", "10000.00");
        createAccount(bearerA, "USD 帳戶", "USD", "100.00");
        rateService.refreshOnce();  // fake client: USD=30.50

        // User B: single TWD account
        createAccount(bearerB, "TWD 帳戶", "TWD", "5000.00");

        // Assert user A sees only their 2 accounts and correct total (10000 + 100*30.50 = 13050)
        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts.length()").value(2))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(13050.00));

        // Assert user B sees only their 1 account and correct total
        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearerB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts.length()").value(1))
                .andExpect(jsonPath("$.accounts[0].currency").value("TWD"))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(5000.00));
    }

    @Test
    void investment_account_includes_holding_value_in_twd() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        String resp = mockMvc.perform(post("/api/v1/accounts")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Stocks", "type", "INVESTMENT", "currency", "USD"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long accountId = objectMapper.readTree(resp).get("id").asLong();

        rateRepo.upsertOne("USD", new BigDecimal("30.50"),
                java.time.OffsetDateTime.now().minus(1, java.time.temporal.ChronoUnit.HOURS), "CBC");
        priceRepo.upsertOne("AAPL", new BigDecimal("189.50"), java.time.OffsetDateTime.now(), "FAKE");
        holdingRepo.save(new Holding(accountId, "AAPL", new BigDecimal("10")));

        // 10 × 189.50 × 30.50 = 57,797.50
        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[0].holdingValueInTwd").value(closeTo(new BigDecimal("57797.50"), new BigDecimal("0.01"))));
    }

    @Test
    void investment_account_holding_value_null_when_no_stock_price() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        String resp = mockMvc.perform(post("/api/v1/accounts")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Stocks", "type", "INVESTMENT", "currency", "USD"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long accountId = objectMapper.readTree(resp).get("id").asLong();

        rateRepo.upsertOne("USD", new BigDecimal("30.50"),
                java.time.OffsetDateTime.now().minus(1, java.time.temporal.ChronoUnit.HOURS), "CBC");
        holdingRepo.save(new Holding(accountId, "UNKNOWN", new BigDecimal("5")));
        // no priceRepo entry for UNKNOWN — anyValued stays false → null

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[0].holdingValueInTwd").value(nullValue()));
    }
}
