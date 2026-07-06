package com.financehub.config;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.AnthropicReceiptOcrClient;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
@Configuration
public class ReceiptOcrConfig {
    public static class Props {
        private String ocr = "anthropic";
        public String getOcr() { return ocr; }
        public void setOcr(String ocr) { this.ocr = ocr; }
    }
    @Bean
    @ConfigurationProperties("financehub.receipts")
    public Props receiptProps() { return new Props(); }
    @Bean
    public ReceiptOcrClient receiptOcrClient(Props props, ObjectMapper mapper) {
        if ("fake".equalsIgnoreCase(props.getOcr())) {
            return new FakeReceiptOcrClient(mapper);
        }
        AnthropicClient anthropic = AnthropicOkHttpClient.fromEnv();
        return new AnthropicReceiptOcrClient(anthropic, mapper);
    }
}
