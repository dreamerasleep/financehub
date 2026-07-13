package com.financehub.application.exchangerate;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CbcExchangeRateClientIT {

    private WireMockServer wm;
    private CbcExchangeRateClient client;

    @BeforeEach
    void up() {
        wm = new WireMockServer(wireMockConfig().dynamicPort());
        wm.start();
        RestClient rc = RestClient.builder().build();
        client = new CbcExchangeRateClient(rc, wm.baseUrl() + "/xrt/flcsv/0/day");
    }

    @AfterEach
    void down() { wm.stop(); }

    @Test
    void fetches_and_parses_all_six_currencies() throws Exception {
        byte[] fixture = Files.readAllBytes(Path.of("src/test/resources/cbc/day.csv"));
        wm.stubFor(get(urlEqualTo("/xrt/flcsv/0/day"))
                .willReturn(aResponse().withStatus(200).withBody(fixture)));

        Map<String, BigDecimal> out = client.fetchLatest();

        assertThat(out).hasSize(6).containsKeys("USD", "JPY", "HKD", "EUR", "CNY", "GBP");
        assertThat(out.get("USD")).isEqualByComparingTo("30.75000");
        assertThat(out.get("JPY")).isEqualByComparingTo("0.21000");
    }

    @Test
    void throws_on_5xx() {
        wm.stubFor(get(urlEqualTo("/xrt/flcsv/0/day"))
                .willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> client.fetchLatest())
                .isInstanceOf(ExchangeRateFetchException.class);
    }

    @Test
    void throws_on_malformed_csv() {
        wm.stubFor(get(urlEqualTo("/xrt/flcsv/0/day"))
                .willReturn(aResponse().withStatus(200).withBody("garbage")));

        assertThatThrownBy(() -> client.fetchLatest())
                .isInstanceOf(ExchangeRateFetchException.class);
    }

    @Test
    void throws_on_missing_currency() {
        byte[] partial = "幣別,即期匯率-本行買入\nUSD,30.75\nJPY,0.21\n"
                .getBytes(java.nio.charset.Charset.forName("Big5"));
        wm.stubFor(get(urlEqualTo("/xrt/flcsv/0/day"))
                .willReturn(aResponse().withStatus(200).withBody(partial)));

        assertThatThrownBy(() -> client.fetchLatest())
                .isInstanceOf(ExchangeRateFetchException.class);
    }
}
