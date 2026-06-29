package com.financehub.application.receipts;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.TextBlock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
class AnthropicReceiptOcrClientTest {
    private AnthropicReceiptOcrClient.ClaudeMessagesGateway gateway;
    private AnthropicReceiptOcrClient client;
    @BeforeEach
    void setUp() {
        gateway = mock(AnthropicReceiptOcrClient.ClaudeMessagesGateway.class);
        client = new AnthropicReceiptOcrClient(gateway, new ObjectMapper());
    }
    private void mockResponse(String text) {
        Message msg = mock(Message.class);
        TextBlock block = mock(TextBlock.class);
        when(block.text()).thenReturn(text);
        when(msg.content()).thenReturn(List.of(ContentBlock.ofText(block)));
        when(gateway.send(any(MessageCreateParams.class))).thenReturn(msg);
    }
    @Test
    void parses_clean_json_response() {
        mockResponse("{\"amount\":\"320.00\",\"date\":\"2026-06-23\",\"merchant\":\"全家便利商店\",\"error\":null}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.isError()).isFalse();
        assertThat(r.amount()).isEqualByComparingTo("320.00");
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 6, 23));
        assertThat(r.merchant()).isEqualTo("全家便利商店");
    }
    @Test
    void strips_markdown_fences() {
        String json = "{\"amount\":\"99.00\",\"date\":\"2026-06-24\",\"merchant\":\"麥當勞\",\"error\":null}";
        mockResponse("```json\n" + json + "\n```");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.merchant()).isEqualTo("麥當勞");
    }
    @Test
    void amount_not_a_number_returns_amount_parse_failed() {
        mockResponse("{\"amount\":\"NTabc\",\"date\":\"2026-06-23\",\"merchant\":\"X\",\"error\":null}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("amount_parse_failed");
    }
    @Test
    void error_code_passthrough_for_unreadable() {
        mockResponse("{\"amount\":null,\"date\":null,\"merchant\":null,\"error\":\"unreadable_image\"}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("unreadable_image");
    }
    @Test
    void empty_merchant_returns_no_merchant() {
        mockResponse("{\"amount\":\"50.00\",\"date\":\"2026-06-24\",\"merchant\":\"   \",\"error\":null}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("no_merchant");
    }
    @Test
    void sdk_exception_maps_to_ocr_unavailable() {
        when(gateway.send(any(MessageCreateParams.class))).thenThrow(new RuntimeException("network down"));
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("ocr_unavailable");
    }
}
