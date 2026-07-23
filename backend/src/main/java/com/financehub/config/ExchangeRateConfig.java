package com.financehub.config;

import com.financehub.application.exchangerate.CbcExchangeRateClient;
import com.financehub.application.exchangerate.ExchangeRateClient;
import com.financehub.application.exchangerate.FakeExchangeRateClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.client.RestClient;

import java.time.Clock;

@Configuration
public class ExchangeRateConfig {

    @Bean
    @Profile("test")
    @ConditionalOnProperty(name = "financehub.exchange-rate.source", havingValue = "fake")
    public ExchangeRateClient fakeExchangeRateClient() {
        return new FakeExchangeRateClient();
    }

    @Bean
    @Profile("!test")
    @ConditionalOnMissingBean(ExchangeRateClient.class)
    public ExchangeRateClient cbcExchangeRateClient(
            @Value("${financehub.exchange-rate.cbc-url}") String cbcUrl) {
        return new CbcExchangeRateClient(RestClient.builder().build(), cbcUrl);
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock clock() {
        return Clock.systemDefaultZone();
    }
}
