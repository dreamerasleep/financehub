package com.financehub.application.exchangerate;

import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.util.Map;

public class CbcExchangeRateClient implements ExchangeRateClient {

    private final RestClient restClient;
    private final String url;

    public CbcExchangeRateClient(RestClient restClient, String url) {
        this.restClient = restClient;
        this.url = url;
    }

    @Override
    public Map<String, BigDecimal> fetchLatest() {
        byte[] body;
        try {
            body = restClient.get().uri(url).retrieve().body(byte[].class);
        } catch (RestClientException e) {
            throw new ExchangeRateFetchException("CBC HTTP fetch failed: " + e.getMessage(), e);
        }
        if (body == null) {
            throw new ExchangeRateFetchException("CBC returned null body");
        }
        return CbcCsvParser.parse(body);
    }
}
