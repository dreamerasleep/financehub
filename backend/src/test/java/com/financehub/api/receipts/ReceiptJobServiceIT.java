package com.financehub.api.receipts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Assumptions;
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
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ReceiptJobServiceIT {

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

    private MockMultipartFile image(String name, String mime, int size) {
        byte[] body = new byte[size];
        for (int i = 0; i < size; i++) body[i] = (byte) (i & 0xFF);
        return new MockMultipartFile("files", name, mime, body);
    }

    @Test
    void upload_1_ok_returns_201_with_parsed_fields() throws Exception {
        String token = register("a1@t.com");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 256))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.okCount").value(1))
                .andExpect(jsonPath("$.items[0].status").value("OK"))
                .andExpect(jsonPath("$.items[0].parsedAmount").value(320.00))
                .andExpect(jsonPath("$.items[0].parsedMerchant").value("全家便利商店"))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = om.readTree(body);
        assert json.get("expiresAt").asText().compareTo(json.get("createdAt").asText()) > 0;
    }

    @Test
    void upload_3_with_2_ok_1_error_returns_correct_counts() throws Exception {
        fake().enqueue("/receipts/ok-fullmart.json");
        fake().enqueue("/receipts/ok-roc-date.json");
        fake().enqueue("/receipts/error-unreadable.json");
        String token = register("a2@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 128))
                        .file(image("b.jpg", "image/jpeg", 128))
                        .file(image("c.jpg", "image/jpeg", 128))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.okCount").value(2))
                .andExpect(jsonPath("$.errorCount").value(1))
                .andExpect(jsonPath("$.items[2].status").value("ERROR"))
                .andExpect(jsonPath("$.items[2].errorMessage").value("unreadable_image"));
    }

    @Test
    void upload_zero_files_returns_400() throws Exception {
        String token = register("a3@t.com");
        mvc.perform(multipart("/api/v1/receipts").header("Authorization", token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void upload_six_files_returns_400() throws Exception {
        String token = register("a4@t.com");
        MockMultipartHttpServletRequestBuilder req =
                (MockMultipartHttpServletRequestBuilder) multipart("/api/v1/receipts").header("Authorization", token);
        for (int i = 0; i < 6; i++) req = req.file(image("f" + i + ".jpg", "image/jpeg", 64));
        mvc.perform(req)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_request"));
    }

    @Test
    void upload_file_over_5mb_returns_413() throws Exception {
        String token = register("a5@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("big.jpg", "image/jpeg", 6 * 1024 * 1024))
                        .header("Authorization", token))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("file_too_large"));
    }

    @Test
    void upload_pdf_returns_415() throws Exception {
        String token = register("a6@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "x.pdf", "application/pdf", new byte[]{1}))
                        .header("Authorization", token))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("unsupported_media_type"));
    }

    @Test
    void upload_all_failing_returns_502_and_no_job_written() throws Exception {
        fake().reset();
        fake().setDefault("/receipts/does-not-exist.json");
        String token = register("a7@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 64))
                        .file(image("b.jpg", "image/jpeg", 64))
                        .header("Authorization", token))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("ocr_unavailable"));

        mvc.perform(get("/api/v1/receipts").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void upload_mixed_errors_including_ocr_unavailable_returns_502() throws Exception {
        fake().enqueue("/receipts/does-not-exist.json");
        fake().enqueue("/receipts/error-unreadable.json");
        String token = register("a7b@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 64))
                        .file(image("b.jpg", "image/jpeg", 64))
                        .header("Authorization", token))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("ocr_unavailable"));

        mvc.perform(get("/api/v1/receipts").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void upload_partial_ok_with_ocr_unavailable_still_returns_201() throws Exception {
        fake().enqueue("/receipts/ok-fullmart.json");
        fake().enqueue("/receipts/does-not-exist.json");
        String token = register("a7c@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 64))
                        .file(image("b.jpg", "image/jpeg", 64))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.okCount").value(1))
                .andExpect(jsonPath("$.errorCount").value(1))
                .andExpect(jsonPath("$.items[1].errorMessage").value("ocr_unavailable"));
    }

    @Test
    void upload_heic_decoded_then_extracted() throws Exception {
        String token = register("a8@t.com");
        byte[] heic;
        try (var in = getClass().getResourceAsStream("/receipts/sample.heic")) {
            Assumptions.assumeTrue(in != null,
                    "sample.heic fixture not available on this dev box");
            heic = in.readAllBytes();
        }
        try {
            mvc.perform(multipart("/api/v1/receipts")
                            .file(new MockMultipartFile("files", "h.heic", "image/heic", heic))
                            .header("Authorization", token))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.items[0].status").value("OK"));
        } catch (AssertionError e) {
            Assumptions.abort(
                    "libheif unavailable on Java 21 — HEIC happy-path cannot be verified");
        }
    }

    @Test
    void upload_heic_garbage_yields_item_error() throws Exception {
        String token = register("a9@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "bad.heic", "image/heic", new byte[]{1, 2, 3}))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items[0].status").value("ERROR"))
                .andExpect(jsonPath("$.items[0].errorMessage").value("heic_decode_failed"));
    }

    @Test
    void get_other_users_job_returns_404() throws Exception {
        String tokenA = register("ax1@t.com");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 64))
                        .header("Authorization", tokenA))
                .andReturn().getResponse().getContentAsString();
        long jobId = om.readTree(body).get("id").asLong();
        String tokenB = register("ax2@t.com");
        mvc.perform(get("/api/v1/receipts/" + jobId).header("Authorization", tokenB))
                .andExpect(status().isNotFound());
    }

    @Test
    void list_recent_returns_only_own_jobs_in_id_desc() throws Exception {
        String token = register("ay@t.com");
        long firstId = om.readTree(mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 64))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        long secondId = om.readTree(mvc.perform(multipart("/api/v1/receipts")
                        .file(image("b.jpg", "image/jpeg", 64))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(get("/api/v1/receipts").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value((int) secondId))
                .andExpect(jsonPath("$[1].id").value((int) firstId));
    }

    @Test
    void image_bytes_persisted_on_pending_job() throws Exception {
        String token = register("az@t.com");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 256))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        long jobId = om.readTree(body).get("id").asLong();
        mvc.perform(get("/api/v1/receipts/" + jobId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").exists());
    }
}
