package com.financehub.application.receipts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
public class FakeReceiptOcrClient implements ReceiptOcrClient {
    private final ObjectMapper mapper;
    private final Map<String, String> fixtureByPrefix = new ConcurrentHashMap<>();
    private final java.util.Deque<String> queuedFixtures = new java.util.ArrayDeque<>();
    private String defaultFixture = "/receipts/ok-fullmart.json";
    public FakeReceiptOcrClient(ObjectMapper mapper) {
        this.mapper = mapper;
    }
    public void enqueue(String classpathFixture) {
        queuedFixtures.add(classpathFixture);
    }
    public void registerPrefix(String hexPrefix, String classpathFixture) {
        fixtureByPrefix.put(hexPrefix.toUpperCase(), classpathFixture);
    }
    public void setDefault(String classpathFixture) {
        this.defaultFixture = classpathFixture;
    }
    public void reset() {
        queuedFixtures.clear();
        fixtureByPrefix.clear();
        defaultFixture = "/receipts/ok-fullmart.json";
    }
    @Override
    public ReceiptExtractionResult extract(byte[] imageBytes, String mimeType) {
        String fixturePath = pickFixture(imageBytes);
        try (InputStream in = getClass().getResourceAsStream(fixturePath)) {
            if (in == null) {
                return ReceiptExtractionResult.error("ocr_unavailable");
            }
            return parse(mapper.readTree(in));
        } catch (IOException e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }
    private String pickFixture(byte[] imageBytes) {
        if (!queuedFixtures.isEmpty()) {
            return queuedFixtures.pollFirst();
        }
        if (imageBytes != null && imageBytes.length >= 4) {
            String prefix = String.format("%02X%02X%02X%02X",
                    imageBytes[0], imageBytes[1], imageBytes[2], imageBytes[3]);
            String hit = fixtureByPrefix.get(prefix);
            if (hit != null) return hit;
        }
        return defaultFixture;
    }
    private ReceiptExtractionResult parse(JsonNode node) {
        if (node.hasNonNull("error")) {
            return ReceiptExtractionResult.error(node.get("error").asText());
        }
        try {
            BigDecimal amount = new BigDecimal(node.get("amount").asText());
            LocalDate date = LocalDate.parse(node.get("date").asText());
            String merchant = node.get("merchant").asText();
            return ReceiptExtractionResult.ok(amount, date, merchant);
        } catch (NumberFormatException | DateTimeParseException | NullPointerException e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }
}
