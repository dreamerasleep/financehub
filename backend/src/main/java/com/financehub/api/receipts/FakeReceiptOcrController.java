package com.financehub.api.receipts;

import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/test/receipts")
@ConditionalOnProperty(name = "financehub.receipts.ocr", havingValue = "fake")
class FakeReceiptOcrController {

    private final FakeReceiptOcrClient fake;

    FakeReceiptOcrController(ReceiptOcrClient client) {
        if (!(client instanceof FakeReceiptOcrClient f)) {
            throw new IllegalStateException("FakeReceiptOcrController requires FakeReceiptOcrClient");
        }
        this.fake = f;
    }

    @PostMapping("/enqueue")
    public void enqueue(@RequestParam String fixture) {
        fake.enqueue(fixture);
    }

    @PostMapping("/reset")
    public void reset() {
        fake.reset();
    }
}
