package com.financehub.application.receipts;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import static org.assertj.core.api.Assertions.assertThat;
class FakeReceiptOcrClientTest {
    private final FakeReceiptOcrClient client = new FakeReceiptOcrClient(new ObjectMapper());
    @Test
    void returns_default_ok_fixture() {
        ReceiptExtractionResult r = client.extract(new byte[]{1, 2, 3, 4}, "image/jpeg");
        assertThat(r.isError()).isFalse();
        assertThat(r.amount()).isEqualByComparingTo("320.00");
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 6, 23));
        assertThat(r.merchant()).isEqualTo("全家便利商店");
    }
    @Test
    void enqueued_fixture_is_returned_first() {
        client.enqueue("/receipts/error-unreadable.json");
        ReceiptExtractionResult r = client.extract(new byte[]{9, 9, 9, 9}, "image/jpeg");
        assertThat(r.isError()).isTrue();
        assertThat(r.errorCode()).isEqualTo("unreadable_image");
    }
    @Test
    void prefix_mapping_resolves_by_image_bytes() {
        client.registerPrefix("DEADBEEF", "/receipts/error-no-amount.json");
        ReceiptExtractionResult r = client.extract(
                new byte[]{(byte) 0xDE, (byte) 0xAD, (byte) 0xBE, (byte) 0xEF}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("no_amount");
    }
    @Test
    void missing_fixture_yields_ocr_unavailable() {
        client.setDefault("/receipts/does-not-exist.json");
        ReceiptExtractionResult r = client.extract(new byte[]{0}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("ocr_unavailable");
    }
}
