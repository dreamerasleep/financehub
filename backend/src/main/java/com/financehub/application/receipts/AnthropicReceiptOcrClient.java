package com.financehub.application.receipts;

import com.anthropic.client.AnthropicClient;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.Model;
import com.anthropic.models.messages.TextBlockParam;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;

public class AnthropicReceiptOcrClient implements ReceiptOcrClient {

    interface ClaudeMessagesGateway {
        Message send(MessageCreateParams params);
    }

    private static final String SYSTEM_PROMPT =
            "You are a receipt OCR extractor for a personal finance app.\n" +
            "Read the receipt image and return a JSON object with EXACTLY these fields:\n" +
            "  - amount: string, total paid in arabic digits with decimal point (e.g. \"320.00\"). No currency symbol, no thousand separator.\n" +
            "  - date: string in ISO format \"YYYY-MM-DD\". If the receipt shows ROC year (e.g. 115/06/24), convert to Gregorian (2026-06-24).\n" +
            "  - merchant: string, the merchant or store name as printed (Chinese OK). Max 100 chars.\n" +
            "  - error: string|null. If you cannot read a required field with reasonable confidence, set error to one of:\n" +
            "      \"unreadable_image\", \"no_amount\", \"no_date\", \"no_merchant\"\n" +
            "    and leave the failed field null. Otherwise null.\n" +
            "Return ONLY the JSON object, no surrounding prose or markdown fences.";

    private final ClaudeMessagesGateway gateway;
    private final ObjectMapper mapper;

    public AnthropicReceiptOcrClient(AnthropicClient anthropic, ObjectMapper mapper) {
        this.gateway = params -> anthropic.messages().create(params);
        this.mapper = mapper;
    }

    AnthropicReceiptOcrClient(ClaudeMessagesGateway gateway, ObjectMapper mapper) {
        this.gateway = gateway;
        this.mapper = mapper;
    }

    @Override
    public ReceiptExtractionResult extract(byte[] imageBytes, String mimeType) {
        try {
            String base64 = Base64.getEncoder().encodeToString(imageBytes);
            Base64ImageSource imageSource = Base64ImageSource.builder()
                    .mediaType(Base64ImageSource.MediaType.of(mimeType))
                    .data(base64)
                    .build();
            ImageBlockParam imageBlock = ImageBlockParam.builder()
                    .source(imageSource)
                    .build();
            TextBlockParam textBlock = TextBlockParam.builder()
                    .text("Extract this receipt.")
                    .build();
            TextBlockParam systemBlock = TextBlockParam.builder()
                    .text(SYSTEM_PROMPT)
                    .cacheControl(CacheControlEphemeral.builder().build())
                    .build();
            MessageCreateParams params = MessageCreateParams.builder()
                    .model(Model.CLAUDE_SONNET_4_6)
                    .maxTokens(300L)
                    .systemOfTextBlockParams(List.of(systemBlock))
                    .addUserMessageOfBlockParams(List.of(
                            ContentBlockParam.ofImage(imageBlock),
                            ContentBlockParam.ofText(textBlock)))
                    .build();
            Message msg = gateway.send(params);
            String raw = msg.content().stream()
                    .flatMap(c -> c.text().stream())
                    .map(t -> t.text())
                    .findFirst()
                    .orElse("");
            return parseJsonOrError(raw);
        } catch (RuntimeException e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }

    private ReceiptExtractionResult parseJsonOrError(String raw) {
        String trimmed = stripFences(raw);
        try {
            JsonNode node = mapper.readTree(trimmed);
            if (node.hasNonNull("error")) {
                return ReceiptExtractionResult.error(node.get("error").asText());
            }
            BigDecimal amount;
            try {
                amount = new BigDecimal(node.get("amount").asText());
            } catch (NumberFormatException | NullPointerException e) {
                return ReceiptExtractionResult.error("amount_parse_failed");
            }
            LocalDate date;
            try {
                date = LocalDate.parse(node.get("date").asText());
            } catch (DateTimeParseException | NullPointerException e) {
                return ReceiptExtractionResult.error("date_parse_failed");
            }
            String merchant = node.has("merchant") ? node.get("merchant").asText("").trim() : "";
            if (merchant.isEmpty()) {
                return ReceiptExtractionResult.error("no_merchant");
            }
            return ReceiptExtractionResult.ok(amount, date, merchant);
        } catch (Exception e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }

    private String stripFences(String s) {
        String t = s.trim();
        if (t.startsWith("```")) {
            int newline = t.indexOf('\n');
            if (newline > 0) t = t.substring(newline + 1);
            if (t.endsWith("```")) t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }
}
