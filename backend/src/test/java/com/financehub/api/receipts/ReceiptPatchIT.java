package com.financehub.api.receipts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ReceiptPatchIT {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private ReceiptOcrClient ocr;

    private FakeReceiptOcrClient fake() { return (FakeReceiptOcrClient) ocr; }

    @BeforeEach
    void resetFake() { fake().reset(); }

    private String register(String email) throws Exception {
        String resp = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "email", email, "name", "T", "password", "Tester1234!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + om.readTree(resp).get("token").asText();
    }

    private long createAccount(String token, String name) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("type", "SAVING");
        body.put("currency", "TWD");
        body.put("initialBalance", "1000.00");
        String resp = mvc.perform(post("/api/v1/accounts")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return om.readTree(resp).get("id").asLong();
    }

    private long[] createJob(String token, String fixture) throws Exception {
        fake().enqueue(fixture);
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1, 2}))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = om.readTree(body);
        return new long[]{root.get("id").asLong(), root.get("items").get(0).get("id").asLong()};
    }

    @Test
    void patch_amount_and_date_updates_item() throws Exception {
        String token = register("p1@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"500.00\",\"date\":\"2026-06-25\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.parsedAmount").value(500.00))
                .andExpect(jsonPath("$.item.parsedDate").value("2026-06-25"));
    }

    @Test
    void patch_error_item_to_ok_flips_counters() throws Exception {
        String token = register("p2@t.com");
        long acct = createAccount(token, "主帳戶");
        long[] ids = createJob(token, "/receipts/error-unreadable.json");
        String body = String.format(
                "{\"amount\":\"100.00\",\"date\":\"2026-06-24\",\"merchant\":\"星巴克\",\"accountId\":%d,\"status\":\"OK\"}",
                acct);
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.status").value("OK"))
                .andExpect(jsonPath("$.job.okCount").value(1))
                .andExpect(jsonPath("$.job.errorCount").value(0));
    }

    @Test
    void patch_other_users_job_returns_404() throws Exception {
        String tokenA = register("p3a@t.com");
        long[] ids = createJob(tokenA, "/receipts/ok-fullmart.json");
        String tokenB = register("p3b@t.com");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", tokenB)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void patch_after_cancel_returns_409_job_not_pending() throws Exception {
        String token = register("p4@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/cancel")
                        .header("Authorization", token))
                .andExpect(status().isNoContent());
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("job_not_pending"));
    }

    @Test
    void patch_account_id_not_owned_returns_400() throws Exception {
        String token = register("p5@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("account_not_owned"));
    }

    @Test
    void patch_category_id_not_owned_returns_400() throws Exception {
        String token = register("p6@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryId\":999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("category_not_owned"));
    }

    @Test
    void patch_error_to_ok_without_required_fields_returns_409() throws Exception {
        String token = register("p7@t.com");
        long[] ids = createJob(token, "/receipts/error-unreadable.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"OK\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("incomplete_item"));
    }

    @Test
    void patch_with_empty_body_is_noop_200() throws Exception {
        String token = register("p8@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.parsedAmount").value(320.00));
    }
}
