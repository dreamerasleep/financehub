package com.financehub.api.stock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.support.PostgresTestcontainer;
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
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class HoldingCrudIT {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private HoldingRepository holdingRepo;
    @Autowired private StockPriceRepository priceRepo;

    private String registerAndGetToken(String email) throws Exception {
        String resp = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "name", "Tester",
                                "password", "Tester1234!"
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(resp).get("token").asText();
    }

    private Long createAccount(String bearer) throws Exception {
        String resp = mockMvc.perform(post("/api/v1/accounts")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "My Investments",
                                "type", "INVESTMENT",
                                "currency", "USD"
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(resp).get("id").asLong();
    }

    @Test
    void create_list_update_delete_holding() throws Exception {
        String token = registerAndGetToken("holding+" + System.nanoTime() + "@example.com");
        String bearer = "Bearer " + token;
        Long accountId = createAccount(bearer);

        // CREATE
        mockMvc.perform(post("/api/v1/accounts/{id}/holdings", accountId)
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol": "AAPL", "quantity": 10.5}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.symbol").value("AAPL"))
                .andExpect(jsonPath("$.quantity").value(10.5));

        // LIST — size 1
        mockMvc.perform(get("/api/v1/accounts/{id}/holdings", accountId)
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].symbol").value("AAPL"));

        Long holdingId = holdingRepo.findByAccountIdOrderBySymbolAsc(accountId).get(0).getId();

        // UPDATE
        mockMvc.perform(put("/api/v1/accounts/{aId}/holdings/{hId}", accountId, holdingId)
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol": "AAPL", "quantity": 20.0}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(20.0));

        // DELETE
        mockMvc.perform(delete("/api/v1/accounts/{aId}/holdings/{hId}", accountId, holdingId)
                        .header("Authorization", bearer))
                .andExpect(status().isNoContent());

        // LIST — size 0
        mockMvc.perform(get("/api/v1/accounts/{id}/holdings", accountId)
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void cannot_access_another_users_account() throws Exception {
        String aliceToken = registerAndGetToken("alice-holding+" + System.nanoTime() + "@example.com");
        String bobToken = registerAndGetToken("bob-holding+" + System.nanoTime() + "@example.com");

        Long accountId = createAccount("Bearer " + aliceToken);

        // Bob cannot list Alice's holdings
        mockMvc.perform(get("/api/v1/accounts/{id}/holdings", accountId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void holdings_include_price_when_available() throws Exception {
        String token = registerAndGetToken("price-holding+" + System.nanoTime() + "@example.com");
        String bearer = "Bearer " + token;
        Long accountId = createAccount(bearer);

        priceRepo.upsertOne("MSFT", new BigDecimal("415.30"), OffsetDateTime.now(), "FAKE");

        mockMvc.perform(post("/api/v1/accounts/{id}/holdings", accountId)
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol": "MSFT", "quantity": 5}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.priceUsd").value(415.30))
                .andExpect(jsonPath("$.valueUsd").value(2076.50));
    }

    @Test
    void invalid_request_is_rejected() throws Exception {
        String token = registerAndGetToken("invalid-holding+" + System.nanoTime() + "@example.com");
        String bearer = "Bearer " + token;
        Long accountId = createAccount(bearer);

        // POST with lowercase symbol — violates @Pattern constraint
        mockMvc.perform(post("/api/v1/accounts/{id}/holdings", accountId)
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol": "aapl", "quantity": 10}
                                """))
                .andExpect(status().isBadRequest());

        // POST with negative quantity — violates @Positive constraint
        mockMvc.perform(post("/api/v1/accounts/{id}/holdings", accountId)
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol": "AAPL", "quantity": -1}
                                """))
                .andExpect(status().isBadRequest());
    }
}
