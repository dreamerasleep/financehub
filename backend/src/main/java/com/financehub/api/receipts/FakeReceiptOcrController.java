package com.financehub.api.receipts;

import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.Set;

@RestController
@RequestMapping("/api/v1/test/receipts")
@Profile("test")
@ConditionalOnProperty(name = "financehub.receipts.ocr", havingValue = "fake")
class FakeReceiptOcrController {

    private static final Set<String> ALLOWED_FIXTURES = Set.of(
            "/receipts/ok-fullmart.json",
            "/receipts/ok-roc-date.json",
            "/receipts/error-unreadable.json",
            "/receipts/error-no-amount.json"
    );

    private final FakeReceiptOcrClient fake;

    FakeReceiptOcrController(ReceiptOcrClient client) {
        if (!(client instanceof FakeReceiptOcrClient f)) {
            throw new IllegalStateException("FakeReceiptOcrController requires FakeReceiptOcrClient");
        }
        this.fake = f;
    }

    @PostMapping("/enqueue")
    public void enqueue(@RequestParam String fixture) {
        if (!ALLOWED_FIXTURES.contains(fixture)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "fixture not in allowlist");
        }
        fake.enqueue(fixture);
    }

    @PostMapping("/reset")
    public void reset() {
        fake.reset();
    }
}
