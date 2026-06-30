package com.financehub.api.receipts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ReceiptCommitIT {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private ReceiptOcrClient ocr;
    @Autowired private ReceiptJobItemRepository itemRepo;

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

    private long createAccount(String token, String name, String balance) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("type", "SAVING");
        body.put("currency", "TWD");
        body.put("initialBalance", balance);
        String resp = mvc.perform(post("/api/v1/accounts")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return om.readTree(resp).get("id").asLong();
    }

    private long[] setupJob(String token, String fixture, Long accountId) throws Exception {
        fake().enqueue(fixture);
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1, 2}))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = om.readTree(body);
        long jobId = root.get("id").asLong();
        long itemId = root.get("items").get(0).get("id").asLong();
        if (accountId != null) {
            mvc.perform(patch("/api/v1/receipts/" + jobId + "/items/" + itemId)
                    .header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(String.format("{\"accountId\":%d}", accountId)))
                    .andExpect(status().isOk());
        }
        return new long[]{jobId, itemId};
    }

    @Test
    void commit_single_ok_creates_transaction_and_nulls_image() throws Exception {
        String token = register("c1@t.com");
        long acct = createAccount(token, "主帳戶", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);

        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.committedCount").value(1))
                .andExpect(jsonPath("$.transactionIds.length()").value(1));

        List<ReceiptJobItem> items = itemRepo.findByJobIdOrderByItemIndexAsc(ids[0]);
        assertThat(items.get(0).getImageBytes()).isNull();
        assertThat(items.get(0).getStatus().name()).isEqualTo("COMMITTED");
    }

    @Test
    void commit_subset_via_explicit_itemIds() throws Exception {
        String token = register("c2@t.com");
        long acct = createAccount(token, "主帳戶", "1000.00");
        fake().enqueue("/receipts/ok-fullmart.json");
        fake().enqueue("/receipts/ok-roc-date.json");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1}))
                        .file(new MockMultipartFile("files", "b.jpg", "image/jpeg", new byte[]{2}))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = om.readTree(body);
        long jobId = root.get("id").asLong();
        long item0 = root.get("items").get(0).get("id").asLong();
        long item1 = root.get("items").get(1).get("id").asLong();
        for (long iid : new long[]{item0, item1}) {
            mvc.perform(patch("/api/v1/receipts/" + jobId + "/items/" + iid)
                    .header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(String.format("{\"accountId\":%d}", acct)))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/v1/receipts/" + jobId + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"itemIds\":[%d]}", item0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.committedCount").value(1));
    }

    @Test
    void commit_missing_accountId_returns_incomplete_item() throws Exception {
        String token = register("c3@t.com");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", null);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"itemIds\":[%d]}", ids[1])))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("incomplete_item"));
    }

    @Test
    void commit_error_item_in_selection_returns_error_item_selected() throws Exception {
        String token = register("c4@t.com");
        long[] ids = setupJob(token, "/receipts/error-unreadable.json", null);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"itemIds\":[%d]}", ids[1])))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("error_item_selected"));
    }

    @Test
    void commit_empty_selection_returns_nothing_to_commit() throws Exception {
        String token = register("c5@t.com");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", null);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("nothing_to_commit"));
    }

    @Test
    void second_commit_returns_job_not_pending() throws Exception {
        String token = register("c6@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("job_not_pending"));
    }

    @Test
    void cross_user_commit_returns_404() throws Exception {
        String tokenA = register("c7a@t.com");
        long acct = createAccount(tokenA, "主", "1000.00");
        long[] ids = setupJob(tokenA, "/receipts/ok-fullmart.json", acct);
        String tokenB = register("c7b@t.com");
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", tokenB)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void category_null_still_commits() throws Exception {
        String token = register("c8@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.committedCount").value(1));
    }

    @Test
    void note_falls_back_to_merchant_when_user_note_empty() throws Exception {
        String token = register("c9@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        String commitResp = mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getContentAsString();
        long txnId = om.readTree(commitResp).get("transactionIds").get(0).asLong();
        mvc.perform(get("/api/v1/transactions/" + txnId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.note").value("全家便利商店"));
    }

    @Test
    void account_balance_decreases_after_commit() throws Exception {
        String token = register("c10@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/accounts/" + acct).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentBalance").value(680.00));
    }

    @Test
    void cancel_nulls_images_and_blocks_subsequent_commit() throws Exception {
        String token = register("c11@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/cancel")
                .header("Authorization", token))
                .andExpect(status().isNoContent());
        List<ReceiptJobItem> items = itemRepo.findByJobIdOrderByItemIndexAsc(ids[0]);
        assertThat(items.get(0).getImageBytes()).isNull();

        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("job_not_pending"));
    }
}
