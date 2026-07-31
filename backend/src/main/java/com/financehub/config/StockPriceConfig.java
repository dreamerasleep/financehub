package com.financehub.config;

import com.financehub.application.stock.AlphaVantageStockPriceClient;
import com.financehub.application.stock.FakeStockPriceClient;
import com.financehub.application.stock.StockPriceClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.client.RestClient;

@Configuration
public class StockPriceConfig {

    @Bean
    @ConditionalOnProperty(name = "financehub.stock-price.source", havingValue = "fake")
    public StockPriceClient fakeStockPriceClient() {
        return new FakeStockPriceClient();
    }

    @Bean
    @Profile("!test")
    @ConditionalOnMissingBean(StockPriceClient.class)
    public StockPriceClient alphaVantageStockPriceClient(
            @Value("${financehub.stock-price.av-url}") String avUrl,
            @Value("${financehub.stock-price.av-api-key}") String apiKey,
            @Value("${financehub.stock-price.request-delay-ms:13000}") long delayMs) {
        return new AlphaVantageStockPriceClient(RestClient.builder().build(), avUrl, apiKey, delayMs);
    }
}
