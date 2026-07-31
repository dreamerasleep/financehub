package com.financehub.application.stock;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlphaVantageStockPriceClientIT {

    private WireMockServer wm;
    private AlphaVantageStockPriceClient client;

    @BeforeEach
    void up() {
        wm = new WireMockServer(wireMockConfig().dynamicPort());
        wm.start();
        client = new AlphaVantageStockPriceClient(
                RestClient.builder().build(), wm.baseUrl(), "TEST_KEY", 0L);
    }

    @AfterEach
    void down() { wm.stop(); }

    @Test
    void fetches_price_from_global_quote() {
        wm.stubFor(get(urlPathEqualTo("/query"))
                .withQueryParam("function", equalTo("GLOBAL_QUOTE"))
                .withQueryParam("symbol", equalTo("AAPL"))
                .withQueryParam("apikey", equalTo("TEST_KEY"))
                .willReturn(okJson("""
                        {"Global Quote": {"01. symbol": "AAPL", "05. price": "189.5000"}}
                        """)));

        BigDecimal price = client.fetchPrice("AAPL");

        assertThat(price).isEqualByComparingTo("189.5000");
    }

    @Test
    void throws_on_5xx() {
        wm.stubFor(get(urlPathEqualTo("/query"))
                .willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> client.fetchPrice("AAPL"))
                .isInstanceOf(StockPriceFetchException.class);
    }

    @Test
    void throws_when_global_quote_empty() {
        wm.stubFor(get(urlPathEqualTo("/query"))
                .willReturn(okJson("""
                        {"Global Quote": {}}
                        """)));

        assertThatThrownBy(() -> client.fetchPrice("AAPL"))
                .isInstanceOf(StockPriceFetchException.class)
                .hasMessageContaining("No 'Global Quote' node");
    }

    @Test
    void throws_when_price_field_missing() {
        wm.stubFor(get(urlPathEqualTo("/query"))
                .willReturn(okJson("""
                        {"Global Quote": {"01. symbol": "AAPL"}}
                        """)));

        assertThatThrownBy(() -> client.fetchPrice("AAPL"))
                .isInstanceOf(StockPriceFetchException.class)
                .hasMessageContaining("Missing price field");
    }
}
