package com.financehub.application.stock;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;

public class AlphaVantageStockPriceClient implements StockPriceClient {

    private final RestClient restClient;
    private final String baseUrl;
    private final String apiKey;
    private final long requestDelayMs;

    public AlphaVantageStockPriceClient(RestClient restClient, String baseUrl,
                                        String apiKey, long requestDelayMs) {
        this.restClient = restClient;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.requestDelayMs = requestDelayMs;
    }

    @Override
    public BigDecimal fetchPrice(String symbol) {
        if (requestDelayMs > 0) {
            try { Thread.sleep(requestDelayMs); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        JsonNode body;
        try {
            body = restClient.get()
                    .uri(baseUrl + "/query?function=GLOBAL_QUOTE&symbol={s}&apikey={k}",
                            symbol, apiKey)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientException e) {
            throw new StockPriceFetchException("Alpha Vantage HTTP error for " + symbol + ": " + e.getMessage(), e);
        }
        if (body == null) throw new StockPriceFetchException("Null response for " + symbol);
        JsonNode quote = body.path("Global Quote");
        if (quote.isMissingNode() || quote.isEmpty()) {
            throw new StockPriceFetchException("No 'Global Quote' node for " + symbol + "; possible rate limit or invalid symbol");
        }
        String priceStr = quote.path("05. price").asText(null);
        if (priceStr == null || priceStr.isBlank()) {
            throw new StockPriceFetchException("Missing price field for " + symbol);
        }
        try {
            return new BigDecimal(priceStr.trim());
        } catch (NumberFormatException e) {
            throw new StockPriceFetchException("Unparseable price '" + priceStr + "' for " + symbol, e);
        }
    }

    @Override
    public String sourceName() { return "AV"; }
}
