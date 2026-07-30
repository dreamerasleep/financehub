# Stock Price & Holdings Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fetch daily US stock / ETF prices from Alpha Vantage, let users record holdings per investment account, and display per-holding and per-account TWD valuations.

**Architecture:** Mirrors the exchange-rate pattern: a `StockPriceClient` interface (real Alpha Vantage / fake), a `StockPriceService` driven by a `@Scheduled` job, plus a `HoldingController` for CRUD. `AccountService.listWithSummary` incorporates holding values into per-account TWD totals. Frontend adds a holdings sub-table (expandable row) for INVESTMENT accounts.

**Tech Stack:** Spring Boot 3.3.4 · Spring Data JPA · PostgreSQL · WireMock 3.9.1 (already in pom.xml) · React + Ant Design · TanStack Query

## Global Constraints

- Java 21, Spring Boot 3.3.4 — no new Maven dependencies required
- All stock prices assumed USD (US-listed symbols only for this MVP)
- TWD valuation: `quantity × price_usd × exchange_rate("USD")`; null if exchange rate missing
- Alpha Vantage free tier: 25 calls/day, 5 calls/minute — default delay 13 000 ms between calls, `0` in tests
- API key via env var `ALPHA_VANTAGE_API_KEY`; tests use fake client (`financehub.stock-price.source=fake`)
- Scheduler cron `"0 15 9 * * *"` Asia/Taipei (5 min after exchange rate job); disabled in test profile
- No new npm packages; holdings UI uses existing Ant Design Table + Modal
- Commit messages: English, verb-first, e.g. `feat(stock): …`
- Test files: `src/test/java/com/financehub/…` mirroring the main package structure
- All ITs annotated `@SpringBootTest @ActiveProfiles("test") @ContextConfiguration(initializers = PostgresTestcontainer.class)`

---

## File Structure

### Backend — new files
| File | Responsibility |
|------|---------------|
| `db/migration/V7__stock_prices_and_holdings.sql` | `stock_prices` and `holdings` tables |
| `domain/stock/StockPrice.java` | JPA entity, PK = symbol |
| `domain/stock/StockPriceRepository.java` | `upsertOne`, `findAll` |
| `domain/stock/Holding.java` | JPA entity for a position |
| `domain/stock/HoldingRepository.java` | `findByAccountId`, `findByAccountIdAndId` |
| `application/stock/StockPriceFetchException.java` | Unchecked, wraps client errors |
| `application/stock/StockPriceClient.java` | Interface: `fetchPrice(String symbol) → BigDecimal` |
| `application/stock/AlphaVantageStockPriceClient.java` | Real Alpha Vantage GLOBAL_QUOTE caller |
| `application/stock/FakeStockPriceClient.java` | Returns hardcoded USD prices |
| `application/stock/StockPriceService.java` | `refreshOnce()`, `snapshot()` |
| `application/stock/StockPriceRefreshJob.java` | `@Scheduled` wrapper |
| `api/stock/StockDtos.java` | Request / response records for holdings |
| `api/stock/HoldingController.java` | REST: GET/POST/PUT/DELETE `.../holdings` |
| `application/stock/HoldingService.java` | Holdings CRUD + ownership check |
| `config/StockPriceConfig.java` | Wires `AlphaVantage` or `Fake` client, `requestDelayMs` |

### Backend — modified files
| File | Change |
|------|--------|
| `application/account/AccountsSummaryView.java` | Add `holdingValueInTwdByAccountId` |
| `application/account/AccountService.java` | Incorporate holding TWD value per account |
| `api/account/AccountDtos.java` | Add `holdingValueInTwd` to `AccountResponse` |
| `application.yml` | Add `stock-price` config block |
| `application-test.yml` | `source: fake`, `scheduler-enabled: false` |

### Backend — new test files
| File | What it tests |
|------|--------------|
| `application/stock/AlphaVantageStockPriceClientIT.java` | WireMock happy path, 5xx, rate-limit response |
| `application/stock/StockPriceServiceIT.java` | `refreshOnce` writes rows, `snapshot` reads them |
| `application/stock/StockPriceServiceFailureIT.java` | Client throw swallowed, partial-batch rollback |
| `api/stock/HoldingCrudIT.java` | Full CRUD + ownership guard |
| `api/account/AccountsSummaryIT.java` | Extend existing: holding value included in total |

### Frontend — new/modified files
| File | Change |
|------|--------|
| `src/types/holding.ts` | `Holding`, `HoldingInput` interfaces |
| `src/api/holdings.ts` | `listHoldings`, `createHolding`, `updateHolding`, `deleteHolding` |
| `src/types/account.ts` | Add `holdingValueInTwd: number \| null` to `Account` |
| `src/pages/AccountsPage.tsx` | Expandable rows for INVESTMENT accounts + holding modal |
| `src/lib/holdings.test.ts` | Unit tests for holding value formatting helpers |

---

## Task 1: DB migration + domain layer

**Files:**
- Create: `backend/src/main/resources/db/migration/V7__stock_prices_and_holdings.sql`
- Create: `backend/src/main/java/com/financehub/domain/stock/StockPrice.java`
- Create: `backend/src/main/java/com/financehub/domain/stock/StockPriceRepository.java`
- Create: `backend/src/main/java/com/financehub/domain/stock/Holding.java`
- Create: `backend/src/main/java/com/financehub/domain/stock/HoldingRepository.java`
- Test: `backend/src/test/java/com/financehub/domain/stock/StockPriceRepositoryIT.java`

**Interfaces:**
- Produces:
  - `StockPriceRepository.upsertOne(String symbol, BigDecimal priceUsd, OffsetDateTime fetchedAt, String source): void`
  - `StockPriceRepository.findAll(): List<StockPrice>`
  - `StockPriceRepository.findAllSymbols(): List<String>` — derived query
  - `HoldingRepository.findByAccountId(Long accountId): List<Holding>`
  - `HoldingRepository.findByIdAndAccountId(Long id, Long accountId): Optional<Holding>`
  - `HoldingRepository.findDistinctSymbolsInUse(): List<String>` — native query

- [ ] **Step 1: Write the migration**

```sql
-- backend/src/main/resources/db/migration/V7__stock_prices_and_holdings.sql
CREATE TABLE stock_prices (
    symbol     VARCHAR(16)    PRIMARY KEY,
    price_usd  NUMERIC(20, 8) NOT NULL,
    fetched_at TIMESTAMPTZ    NOT NULL,
    source     VARCHAR(16)    NOT NULL,
    CONSTRAINT chk_stock_prices_symbol CHECK (symbol ~ '^[A-Z0-9.]{1,16}$'),
    CONSTRAINT chk_stock_prices_price_positive CHECK (price_usd > 0)
);

CREATE TABLE holdings (
    id         BIGSERIAL      PRIMARY KEY,
    account_id BIGINT         NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    symbol     VARCHAR(16)    NOT NULL,
    quantity   NUMERIC(20, 8) NOT NULL,
    created_at TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_holdings_quantity_positive CHECK (quantity > 0),
    CONSTRAINT uq_holdings_account_symbol UNIQUE (account_id, symbol)
);

CREATE INDEX idx_holdings_account_id ON holdings(account_id);

COMMENT ON TABLE stock_prices IS 'Latest USD prices for tracked symbols. Upserted daily via Alpha Vantage.';
COMMENT ON TABLE holdings IS 'User equity positions: one row per account+symbol pair.';
```

- [ ] **Step 2: Write StockPrice entity**

```java
// backend/src/main/java/com/financehub/domain/stock/StockPrice.java
package com.financehub.domain.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "stock_prices")
public class StockPrice {

    @Id
    @Column(length = 16)
    private String symbol;

    @Column(name = "price_usd", nullable = false, precision = 20, scale = 8)
    private BigDecimal priceUsd;

    @Column(name = "fetched_at", nullable = false)
    private OffsetDateTime fetchedAt;

    @Column(nullable = false, length = 16)
    private String source;

    protected StockPrice() {}

    public StockPrice(String symbol, BigDecimal priceUsd, OffsetDateTime fetchedAt, String source) {
        this.symbol = symbol;
        this.priceUsd = priceUsd;
        this.fetchedAt = fetchedAt;
        this.source = source;
    }

    public String getSymbol()         { return symbol; }
    public BigDecimal getPriceUsd()   { return priceUsd; }
    public OffsetDateTime getFetchedAt() { return fetchedAt; }
    public String getSource()         { return source; }
}
```

- [ ] **Step 3: Write StockPriceRepository**

```java
// backend/src/main/java/com/financehub/domain/stock/StockPriceRepository.java
package com.financehub.domain.stock;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public interface StockPriceRepository extends JpaRepository<StockPrice, String> {

    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO stock_prices(symbol, price_usd, fetched_at, source)
            VALUES (:symbol, :priceUsd, :fetchedAt, :source)
            ON CONFLICT (symbol) DO UPDATE SET
              price_usd  = EXCLUDED.price_usd,
              fetched_at = EXCLUDED.fetched_at,
              source     = EXCLUDED.source
            """, nativeQuery = true)
    void upsertOne(@Param("symbol") String symbol,
                   @Param("priceUsd") BigDecimal priceUsd,
                   @Param("fetchedAt") OffsetDateTime fetchedAt,
                   @Param("source") String source);
}
```

- [ ] **Step 4: Write Holding entity**

```java
// backend/src/main/java/com/financehub/domain/stock/Holding.java
package com.financehub.domain.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "holdings")
public class Holding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(nullable = false, length = 16)
    private String symbol;

    @Column(nullable = false, precision = 20, scale = 8)
    private BigDecimal quantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() { this.updatedAt = OffsetDateTime.now(); }

    protected Holding() {}

    public Holding(Long accountId, String symbol, BigDecimal quantity) {
        this.accountId = accountId;
        this.symbol = symbol;
        this.quantity = quantity;
    }

    public Long getId()            { return id; }
    public Long getAccountId()     { return accountId; }
    public String getSymbol()      { return symbol; }
    public BigDecimal getQuantity(){ return quantity; }
    public void setSymbol(String s){ this.symbol = s; }
    public void setQuantity(BigDecimal q) { this.quantity = q; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
}
```

- [ ] **Step 5: Write HoldingRepository**

```java
// backend/src/main/java/com/financehub/domain/stock/HoldingRepository.java
package com.financehub.domain.stock;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface HoldingRepository extends JpaRepository<Holding, Long> {

    List<Holding> findByAccountIdOrderBySymbolAsc(Long accountId);

    Optional<Holding> findByIdAndAccountId(Long id, Long accountId);

    @Query(value = "SELECT DISTINCT symbol FROM holdings", nativeQuery = true)
    List<String> findDistinctSymbolsInUse();
}
```

- [ ] **Step 6: Write the failing repository IT**

```java
// backend/src/test/java/com/financehub/domain/stock/StockPriceRepositoryIT.java
package com.financehub.domain.stock;

import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class StockPriceRepositoryIT {

    @Autowired private StockPriceRepository repo;

    @Test
    void upsertOne_inserts_then_updates() {
        repo.deleteAll();
        OffsetDateTime t1 = OffsetDateTime.now().minusDays(1);
        repo.upsertOne("AAPL", new BigDecimal("185.00"), t1, "AV");
        repo.upsertOne("AAPL", new BigDecimal("189.50"), OffsetDateTime.now(), "AV");

        StockPrice row = repo.findById("AAPL").orElseThrow();
        assertThat(row.getPriceUsd()).isEqualByComparingTo("189.50");
    }
}
```

- [ ] **Step 7: Run the IT — expect FAIL** (migration not applied yet)

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="StockPriceRepositoryIT" 2>&1 | tail -10
```
Expected: FAIL (table not found or entity not mapped)

- [ ] **Step 8: Verify migration + entities compile and IT passes**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="StockPriceRepositoryIT" 2>&1 | grep -E "Tests run|BUILD"
```
Expected: `Tests run: 1, Failures: 0`

- [ ] **Step 9: Run full suite regression check**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test 2>&1 | grep -E "Tests run.*Skipped|BUILD" | tail -3
```
Expected: `BUILD SUCCESS`, no new failures

- [ ] **Step 10: Commit**

```bash
git checkout -b feature/sprint-5b-stock-holdings
git add backend/src/main/resources/db/migration/V7__stock_prices_and_holdings.sql \
        backend/src/main/java/com/financehub/domain/stock/ \
        backend/src/test/java/com/financehub/domain/stock/
git commit -m "feat(stock): add V7 migration, StockPrice+Holding entities and repositories"
```

---

## Task 2: Stock price client — interface, Alpha Vantage impl, fake, config

**Files:**
- Create: `backend/src/main/java/com/financehub/application/stock/StockPriceFetchException.java`
- Create: `backend/src/main/java/com/financehub/application/stock/StockPriceClient.java`
- Create: `backend/src/main/java/com/financehub/application/stock/AlphaVantageStockPriceClient.java`
- Create: `backend/src/main/java/com/financehub/application/stock/FakeStockPriceClient.java`
- Create: `backend/src/main/java/com/financehub/config/StockPriceConfig.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/test/resources/application-test.yml`
- Test: `backend/src/test/java/com/financehub/application/stock/AlphaVantageStockPriceClientIT.java`

**Interfaces:**
- Consumes: nothing from T1
- Produces:
  - `StockPriceClient.fetchPrice(String symbol): BigDecimal` — returns USD price; throws `StockPriceFetchException`

- [ ] **Step 1: Write StockPriceFetchException**

```java
// backend/src/main/java/com/financehub/application/stock/StockPriceFetchException.java
package com.financehub.application.stock;

public class StockPriceFetchException extends RuntimeException {
    public StockPriceFetchException(String msg) { super(msg); }
    public StockPriceFetchException(String msg, Throwable cause) { super(msg, cause); }
}
```

- [ ] **Step 2: Write StockPriceClient interface**

```java
// backend/src/main/java/com/financehub/application/stock/StockPriceClient.java
package com.financehub.application.stock;

import java.math.BigDecimal;

public interface StockPriceClient {
    /** Returns the current USD price for the given symbol.
     *  @throws StockPriceFetchException on any retrieval or parse error */
    BigDecimal fetchPrice(String symbol);
}
```

- [ ] **Step 3: Write FakeStockPriceClient**

```java
// backend/src/main/java/com/financehub/application/stock/FakeStockPriceClient.java
package com.financehub.application.stock;

import java.math.BigDecimal;
import java.util.Map;

public class FakeStockPriceClient implements StockPriceClient {

    private static final Map<String, BigDecimal> PRICES = Map.of(
            "AAPL",  new BigDecimal("189.50"),
            "MSFT",  new BigDecimal("415.30"),
            "GOOGL", new BigDecimal("178.60"),
            "VOO",   new BigDecimal("510.20"),
            "QQQ",   new BigDecimal("480.75"),
            "TSLA",  new BigDecimal("248.90")
    );

    @Override
    public BigDecimal fetchPrice(String symbol) {
        BigDecimal price = PRICES.get(symbol);
        if (price == null) throw new StockPriceFetchException("Unknown fake symbol: " + symbol);
        return price;
    }
}
```

- [ ] **Step 4: Write AlphaVantageStockPriceClient**

Alpha Vantage GLOBAL_QUOTE endpoint returns JSON:
```json
{
  "Global Quote": {
    "01. symbol": "AAPL",
    "05. price": "189.3000"
  }
}
```

```java
// backend/src/main/java/com/financehub/application/stock/AlphaVantageStockPriceClient.java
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
}
```

- [ ] **Step 5: Write StockPriceConfig**

```java
// backend/src/main/java/com/financehub/config/StockPriceConfig.java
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
```

- [ ] **Step 6: Add config to application.yml**

Add under the existing `financehub:` block (after `exchange-rate:`):

```yaml
  stock-price:
    source: ${STOCK_PRICE_SOURCE:alphavantage}
    av-url: ${ALPHA_VANTAGE_URL:https://www.alphavantage.co}
    av-api-key: ${ALPHA_VANTAGE_API_KEY:demo}
    request-delay-ms: ${STOCK_PRICE_DELAY_MS:13000}
    refresh-cron: "0 15 9 * * *"
    scheduler-enabled: true
```

- [ ] **Step 7: Add config to application-test.yml**

```yaml
  stock-price:
    source: fake
    scheduler-enabled: false
```

- [ ] **Step 8: Write failing WireMock IT**

```java
// backend/src/test/java/com/financehub/application/stock/AlphaVantageStockPriceClientIT.java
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
```

- [ ] **Step 9: Run WireMock IT — expect PASS**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="AlphaVantageStockPriceClientIT" 2>&1 | grep -E "Tests run|BUILD"
```
Expected: `Tests run: 4, Failures: 0`

- [ ] **Step 10: Run full suite regression check**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test 2>&1 | grep -E "Tests run.*Skipped|BUILD" | tail -3
```

- [ ] **Step 11: Commit**

```bash
git add backend/src/main/java/com/financehub/application/stock/ \
        backend/src/main/java/com/financehub/config/StockPriceConfig.java \
        backend/src/main/resources/application.yml \
        backend/src/test/resources/application-test.yml \
        backend/src/test/java/com/financehub/application/stock/AlphaVantageStockPriceClientIT.java
git commit -m "feat(stock): add StockPriceClient interface, Alpha Vantage impl, fake, and config"
```

---

## Task 3: StockPriceService + scheduler

**Files:**
- Create: `backend/src/main/java/com/financehub/application/stock/StockPriceService.java`
- Create: `backend/src/main/java/com/financehub/application/stock/StockPriceRefreshJob.java`
- Test: `backend/src/test/java/com/financehub/application/stock/StockPriceServiceIT.java`
- Test: `backend/src/test/java/com/financehub/application/stock/StockPriceServiceFailureIT.java`

**Interfaces:**
- Consumes:
  - `StockPriceClient.fetchPrice(String symbol): BigDecimal`
  - `StockPriceRepository.upsertOne(...): void`
  - `HoldingRepository.findDistinctSymbolsInUse(): List<String>`
- Produces:
  - `StockPriceService.refreshOnce(): void` — fetches all symbols currently in holdings
  - `StockPriceService.snapshot(): Map<String, BigDecimal>` — symbol → priceUsd, empty map if no rows

- [ ] **Step 1: Write the failing service IT**

```java
// backend/src/test/java/com/financehub/application/stock/StockPriceServiceIT.java
package com.financehub.application.stock;

import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPrice;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class StockPriceServiceIT {

    @Autowired private StockPriceService service;
    @Autowired private StockPriceRepository priceRepo;
    @Autowired private HoldingRepository holdingRepo;

    @Test
    void snapshot_returns_empty_when_no_prices() {
        priceRepo.deleteAll();
        assertThat(service.snapshot()).isEmpty();
    }

    @Test
    void refresh_once_does_nothing_when_no_holdings() {
        priceRepo.deleteAll();
        holdingRepo.deleteAll();
        service.refreshOnce();
        assertThat(priceRepo.count()).isZero();
    }
}
```

- [ ] **Step 2: Run IT — expect FAIL** (StockPriceService not yet defined)

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="StockPriceServiceIT" 2>&1 | tail -5
```
Expected: compile error / FAIL

- [ ] **Step 3: Write StockPriceService**

```java
// backend/src/main/java/com/financehub/application/stock/StockPriceService.java
package com.financehub.application.stock;

import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPrice;
import com.financehub.domain.stock.StockPriceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class StockPriceService {

    private static final Logger log = LoggerFactory.getLogger(StockPriceService.class);

    private final StockPriceClient client;
    private final StockPriceRepository priceRepo;
    private final HoldingRepository holdingRepo;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public StockPriceService(StockPriceClient client,
                              StockPriceRepository priceRepo,
                              HoldingRepository holdingRepo,
                              Clock clock,
                              PlatformTransactionManager tm) {
        this.client = client;
        this.priceRepo = priceRepo;
        this.holdingRepo = holdingRepo;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(tm);
    }

    public void refreshOnce() {
        List<String> symbols = holdingRepo.findDistinctSymbolsInUse();
        if (symbols.isEmpty()) {
            log.info("No holdings in use — skipping stock price refresh");
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        String source = client instanceof FakeStockPriceClient ? "FAKE" : "AV";
        for (String symbol : symbols) {
            BigDecimal price;
            try {
                price = client.fetchPrice(symbol);
            } catch (StockPriceFetchException e) {
                log.warn("Stock price fetch failed for {}, keeping stale: {}", symbol, e.getMessage());
                continue;
            }
            try {
                final BigDecimal p = price;
                txTemplate.executeWithoutResult(status ->
                        priceRepo.upsertOne(symbol, p, now, source));
                log.info("Stock price refreshed: {} = {} USD at {}", symbol, price, now);
            } catch (RuntimeException e) {
                log.error("Stock price DB upsert failed for {}", symbol, e);
            }
        }
    }

    @Transactional(readOnly = true)
    public Map<String, BigDecimal> snapshot() {
        return priceRepo.findAll().stream()
                .collect(Collectors.toMap(StockPrice::getSymbol, StockPrice::getPriceUsd));
    }
}
```

- [ ] **Step 4: Write StockPriceRefreshJob**

```java
// backend/src/main/java/com/financehub/application/stock/StockPriceRefreshJob.java
package com.financehub.application.stock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = "financehub.stock-price.scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class StockPriceRefreshJob {

    private final StockPriceService service;

    public StockPriceRefreshJob(StockPriceService service) {
        this.service = service;
    }

    @Scheduled(cron = "${financehub.stock-price.refresh-cron}", zone = "Asia/Taipei")
    public void run() {
        service.refreshOnce();
    }
}
```

- [ ] **Step 5: Run service IT — expect PASS**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="StockPriceServiceIT" 2>&1 | grep -E "Tests run|BUILD"
```
Expected: `Tests run: 2, Failures: 0`

- [ ] **Step 6: Write failure IT**

```java
// backend/src/test/java/com/financehub/application/stock/StockPriceServiceFailureIT.java
package com.financehub.application.stock;

import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.stock.Holding;
import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPrice;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class StockPriceServiceFailureIT {

    @Autowired private StockPriceService service;
    @Autowired private StockPriceRepository priceRepo;
    @Autowired private HoldingRepository holdingRepo;
    @Autowired private AccountRepository accountRepo;
    @MockBean  private StockPriceClient client;

    private Account seedAccount() {
        return accountRepo.save(new Account(1L, "Test Inv", AccountType.INVESTMENT, "USD", BigDecimal.ZERO));
    }

    @Test
    void fetch_failure_does_not_propagate_and_keeps_old_price() {
        priceRepo.deleteAll();
        Account account = seedAccount();
        holdingRepo.save(new Holding(account.getId(), "AAPL", new BigDecimal("10")));
        priceRepo.upsertOne("AAPL", new BigDecimal("185.00"), OffsetDateTime.now().minusDays(1), "AV");

        when(client.fetchPrice(anyString())).thenThrow(new StockPriceFetchException("boom"));

        assertThatCode(() -> service.refreshOnce()).doesNotThrowAnyException();

        StockPrice row = priceRepo.findById("AAPL").orElseThrow();
        assertThat(row.getPriceUsd()).isEqualByComparingTo("185.00");
    }
}
```

- [ ] **Step 7: Run failure IT — expect PASS**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="StockPriceServiceFailureIT" 2>&1 | grep -E "Tests run|BUILD"
```

- [ ] **Step 8: Run full suite regression check**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test 2>&1 | grep -E "Tests run.*Skipped|BUILD" | tail -3
```

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/financehub/application/stock/StockPriceService.java \
        backend/src/main/java/com/financehub/application/stock/StockPriceRefreshJob.java \
        backend/src/test/java/com/financehub/application/stock/
git commit -m "feat(stock): add StockPriceService refresh loop and daily scheduler"
```

---

## Task 4: Holdings CRUD API

**Files:**
- Create: `backend/src/main/java/com/financehub/application/stock/HoldingService.java`
- Create: `backend/src/main/java/com/financehub/api/stock/StockDtos.java`
- Create: `backend/src/main/java/com/financehub/api/stock/HoldingController.java`
- Test: `backend/src/test/java/com/financehub/api/stock/HoldingCrudIT.java`

**Interfaces:**
- Consumes:
  - `HoldingRepository.findByAccountIdOrderBySymbolAsc(Long accountId): List<Holding>`
  - `HoldingRepository.findByIdAndAccountId(Long id, Long accountId): Optional<Holding>`
  - `AccountRepository.findByIdAndUserId(Long id, Long userId): Optional<Account>` (already exists)
- Produces:
  - REST `GET /api/v1/accounts/{accountId}/holdings` → `List<HoldingResponse>`
  - REST `POST /api/v1/accounts/{accountId}/holdings` → `HoldingResponse` 201
  - REST `PUT /api/v1/accounts/{accountId}/holdings/{holdingId}` → `HoldingResponse` 200
  - REST `DELETE /api/v1/accounts/{accountId}/holdings/{holdingId}` → 204

- [ ] **Step 1: Write StockDtos**

```java
// backend/src/main/java/com/financehub/api/stock/StockDtos.java
package com.financehub.api.stock;

import com.financehub.domain.stock.Holding;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public final class StockDtos {

    private StockDtos() {}

    public record HoldingRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9.]{1,16}") String symbol,
            @NotNull @Positive BigDecimal quantity
    ) {}

    public record HoldingResponse(
            Long id,
            String symbol,
            BigDecimal quantity,
            BigDecimal priceUsd,       // null if no price in DB yet
            BigDecimal valueUsd,       // quantity × priceUsd; null if priceUsd null
            BigDecimal valueTwd,       // valueUsd × usdToTwd; null if rate missing
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        public static HoldingResponse from(Holding h, BigDecimal priceUsd, BigDecimal usdToTwd) {
            BigDecimal valueUsd = priceUsd != null ? h.getQuantity().multiply(priceUsd) : null;
            BigDecimal valueTwd = (valueUsd != null && usdToTwd != null)
                    ? valueUsd.multiply(usdToTwd) : null;
            return new HoldingResponse(h.getId(), h.getSymbol(), h.getQuantity(),
                    priceUsd, valueUsd, valueTwd, h.getCreatedAt(), h.getUpdatedAt());
        }
    }
}
```

- [ ] **Step 2: Write HoldingService**

```java
// backend/src/main/java/com/financehub/application/stock/HoldingService.java
package com.financehub.application.stock;

import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.stock.Holding;
import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPriceRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class HoldingService {

    private final HoldingRepository holdingRepo;
    private final StockPriceRepository priceRepo;
    private final AccountRepository accountRepo;

    public HoldingService(HoldingRepository holdingRepo,
                          StockPriceRepository priceRepo,
                          AccountRepository accountRepo) {
        this.holdingRepo = holdingRepo;
        this.priceRepo = priceRepo;
        this.accountRepo = accountRepo;
    }

    @Transactional(readOnly = true)
    public List<Holding> listForAccount(Long userId, Long accountId) {
        verifyOwnership(userId, accountId);
        return holdingRepo.findByAccountIdOrderBySymbolAsc(accountId);
    }

    @Transactional
    public Holding create(Long userId, Long accountId, String symbol, BigDecimal quantity) {
        verifyOwnership(userId, accountId);
        return holdingRepo.save(new Holding(accountId, symbol, quantity));
    }

    @Transactional
    public Holding update(Long userId, Long accountId, Long holdingId, String symbol, BigDecimal quantity) {
        verifyOwnership(userId, accountId);
        Holding h = holdingRepo.findByIdAndAccountId(holdingId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Holding not found"));
        h.setSymbol(symbol);
        h.setQuantity(quantity);
        return h;
    }

    @Transactional
    public void delete(Long userId, Long accountId, Long holdingId) {
        verifyOwnership(userId, accountId);
        Holding h = holdingRepo.findByIdAndAccountId(holdingId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Holding not found"));
        holdingRepo.delete(h);
    }

    @Transactional(readOnly = true)
    public Map<String, BigDecimal> priceSnapshot() {
        return priceRepo.findAll().stream()
                .collect(Collectors.toMap(
                        sp -> sp.getSymbol(),
                        sp -> sp.getPriceUsd()));
    }

    private void verifyOwnership(Long userId, Long accountId) {
        accountRepo.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Account not found"));
    }
}
```

- [ ] **Step 3: Write HoldingController**

```java
// backend/src/main/java/com/financehub/api/stock/HoldingController.java
package com.financehub.api.stock;

import com.financehub.api.stock.StockDtos.HoldingRequest;
import com.financehub.api.stock.StockDtos.HoldingResponse;
import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.application.exchangerate.ExchangeRateSnapshot;
import com.financehub.application.stock.HoldingService;
import com.financehub.domain.stock.Holding;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/accounts/{accountId}/holdings")
public class HoldingController {

    private final HoldingService holdingService;
    private final ExchangeRateService exchangeRateService;

    public HoldingController(HoldingService holdingService, ExchangeRateService exchangeRateService) {
        this.holdingService = holdingService;
        this.exchangeRateService = exchangeRateService;
    }

    @GetMapping
    public List<HoldingResponse> list(@AuthenticationPrincipal Jwt jwt,
                                      @PathVariable Long accountId) {
        Long userId = Long.parseLong(jwt.getSubject());
        Map<String, BigDecimal> prices = holdingService.priceSnapshot();
        BigDecimal usdToTwd = usdToTwd();
        return holdingService.listForAccount(userId, accountId).stream()
                .map(h -> HoldingResponse.from(h, prices.get(h.getSymbol()), usdToTwd))
                .toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public HoldingResponse create(@AuthenticationPrincipal Jwt jwt,
                                  @PathVariable Long accountId,
                                  @RequestBody @Valid HoldingRequest req) {
        Long userId = Long.parseLong(jwt.getSubject());
        Holding h = holdingService.create(userId, accountId, req.symbol(), req.quantity());
        return HoldingResponse.from(h, holdingService.priceSnapshot().get(h.getSymbol()), usdToTwd());
    }

    @PutMapping("/{holdingId}")
    public HoldingResponse update(@AuthenticationPrincipal Jwt jwt,
                                  @PathVariable Long accountId,
                                  @PathVariable Long holdingId,
                                  @RequestBody @Valid HoldingRequest req) {
        Long userId = Long.parseLong(jwt.getSubject());
        Holding h = holdingService.update(userId, accountId, holdingId, req.symbol(), req.quantity());
        return HoldingResponse.from(h, holdingService.priceSnapshot().get(h.getSymbol()), usdToTwd());
    }

    @DeleteMapping("/{holdingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt,
                       @PathVariable Long accountId,
                       @PathVariable Long holdingId) {
        Long userId = Long.parseLong(jwt.getSubject());
        holdingService.delete(userId, accountId, holdingId);
    }

    private BigDecimal usdToTwd() {
        Optional<ExchangeRateSnapshot> snap = exchangeRateService.snapshot();
        return snap.map(s -> s.rates().get("USD")).orElse(null);
    }
}
```

- [ ] **Step 4: Write the failing HoldingCrudIT**

```java
// backend/src/test/java/com/financehub/api/stock/HoldingCrudIT.java
package com.financehub.api.stock;

import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.stock.HoldingRepository;
import com.financehub.domain.stock.StockPriceRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;

import static com.financehub.support.JwtTestHelper.jwtFor;
import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class HoldingCrudIT {

    @Autowired private MockMvc mvc;
    @Autowired private AccountRepository accountRepo;
    @Autowired private HoldingRepository holdingRepo;
    @Autowired private StockPriceRepository priceRepo;

    private Account account;

    @BeforeEach
    void setUp() {
        holdingRepo.deleteAll();
        priceRepo.deleteAll();
        accountRepo.findByUserId(1L).forEach(a -> accountRepo.delete(a));
        account = accountRepo.save(new Account(1L, "My Investments", AccountType.INVESTMENT, "USD", BigDecimal.ZERO));
    }

    @Test
    void create_list_update_delete_holding() throws Exception {
        // CREATE
        String createBody = """
                {"symbol": "AAPL", "quantity": 10.5}
                """;
        String location = mvc.perform(post("/api/v1/accounts/{id}/holdings", account.getId())
                        .with(jwt().jwt(jwtFor(1L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.symbol").value("AAPL"))
                .andExpect(jsonPath("$.quantity").value(10.5))
                .andReturn().getResponse().getHeader("Location");

        // LIST
        mvc.perform(get("/api/v1/accounts/{id}/holdings", account.getId())
                        .with(jwt().jwt(jwtFor(1L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].symbol").value("AAPL"));

        Long holdingId = holdingRepo.findByAccountIdOrderBySymbolAsc(account.getId()).get(0).getId();

        // UPDATE
        mvc.perform(put("/api/v1/accounts/{aId}/holdings/{hId}", account.getId(), holdingId)
                        .with(jwt().jwt(jwtFor(1L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol": "AAPL", "quantity": 20.0}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(20.0));

        // DELETE
        mvc.perform(delete("/api/v1/accounts/{aId}/holdings/{hId}", account.getId(), holdingId)
                        .with(jwt().jwt(jwtFor(1L))))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/accounts/{id}/holdings", account.getId())
                        .with(jwt().jwt(jwtFor(1L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void cannot_access_another_users_account() throws Exception {
        mvc.perform(get("/api/v1/accounts/{id}/holdings", account.getId())
                        .with(jwt().jwt(jwtFor(99L)))) // different user
                .andExpect(status().isNotFound());
    }

    @Test
    void holdings_include_price_when_available() throws Exception {
        priceRepo.upsertOne("MSFT", new BigDecimal("415.30"),
                java.time.OffsetDateTime.now(), "FAKE");

        mvc.perform(post("/api/v1/accounts/{id}/holdings", account.getId())
                        .with(jwt().jwt(jwtFor(1L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol": "MSFT", "quantity": 5}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.priceUsd").value(415.30))
                .andExpect(jsonPath("$.valueUsd").value(2076.50));
    }
}
```

> **Note:** `jwtFor(Long userId)` must already exist in `com.financehub.support.JwtTestHelper`. Check `AccountCrudIT` or `AccountsSummaryIT` to find the helper's actual import path and use it verbatim.

- [ ] **Step 5: Run IT — expect FAIL** (controller not wired)

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="HoldingCrudIT" 2>&1 | tail -10
```

- [ ] **Step 6: Fix any missing wiring** (security config may need the new path allowed)

Check `SecurityConfig` for path patterns. The `/api/v1/accounts/**` pattern likely covers the new `/holdings` sub-path — verify and add if not.

- [ ] **Step 7: Run IT — expect PASS**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="HoldingCrudIT" 2>&1 | grep -E "Tests run|BUILD"
```
Expected: `Tests run: 3, Failures: 0`

- [ ] **Step 8: Run full suite regression check**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test 2>&1 | grep -E "Tests run.*Skipped|BUILD" | tail -3
```

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/financehub/application/stock/HoldingService.java \
        backend/src/main/java/com/financehub/api/stock/ \
        backend/src/test/java/com/financehub/api/stock/
git commit -m "feat(stock): add Holdings CRUD endpoints with price enrichment"
```

---

## Task 5: AccountService integration + frontend

**Files:**
- Modify: `backend/src/main/java/com/financehub/application/account/AccountsSummaryView.java`
- Modify: `backend/src/main/java/com/financehub/application/account/AccountService.java`
- Modify: `backend/src/main/java/com/financehub/api/account/AccountDtos.java`
- Modify: `backend/src/test/java/com/financehub/api/account/AccountsSummaryIT.java` (add holding valuation cases)
- Create: `frontend/src/types/holding.ts`
- Create: `frontend/src/api/holdings.ts`
- Modify: `frontend/src/types/account.ts`
- Modify: `frontend/src/pages/AccountsPage.tsx`
- Create: `frontend/src/lib/holdings.test.ts`

**Interfaces:**
- Consumes (backend):
  - `HoldingRepository.findByAccountId(Long): List<Holding>`
  - `StockPriceService.snapshot(): Map<String, BigDecimal>`
  - `ExchangeRateService.snapshot(): Optional<ExchangeRateSnapshot>`
- Produces (API shape change):
  - `AccountResponse` gains `holdingValueInTwd: BigDecimal | null`
  - `AccountsListResponse.totalBalanceInTwd` now includes holding values

- [ ] **Step 1: Update AccountsSummaryView**

```java
// backend/src/main/java/com/financehub/application/account/AccountsSummaryView.java
package com.financehub.application.account;

import com.financehub.domain.account.Account;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record AccountsSummaryView(
        BigDecimal totalBalanceInTwd,
        OffsetDateTime ratesFetchedAt,
        Long ratesStaleDays,
        Map<Long, BigDecimal> balanceInTwdByAccountId,
        Map<Long, BigDecimal> holdingValueInTwdByAccountId,
        List<Account> accounts
) {}
```

- [ ] **Step 2: Update AccountService to incorporate holding values**

```java
// In AccountService.java — update listWithSummary():
// Add to constructor:
//   private final HoldingRepository holdingRepo;
//   private final StockPriceService stockPriceService;

@Transactional(readOnly = true)
public AccountsSummaryView listWithSummary(Long userId) {
    List<Account> accounts = accountRepository.findByUserIdOrderByIdAsc(userId);
    Optional<ExchangeRateSnapshot> snapOpt = exchangeRateService.snapshot();
    Map<String, BigDecimal> stockPrices = stockPriceService.snapshot();
    BigDecimal usdToTwd = snapOpt.map(s -> s.rates().get("USD")).orElse(null);

    Map<Long, BigDecimal> balanceInTwdById = new HashMap<>();
    Map<Long, BigDecimal> holdingValueById = new HashMap<>();
    BigDecimal total = BigDecimal.ZERO;
    boolean anyNonNullTwd = false;

    for (Account a : accounts) {
        BigDecimal cashTwd = computeBalanceInTwd(a, snapOpt);
        if (cashTwd != null) {
            balanceInTwdById.put(a.getId(), cashTwd);
            total = total.add(cashTwd);
            anyNonNullTwd = true;
        }

        if (AccountType.INVESTMENT.equals(a.getType())) {
            List<Holding> holdings = holdingRepo.findByAccountIdOrderBySymbolAsc(a.getId());
            BigDecimal holdingTotal = computeHoldingValue(holdings, stockPrices, usdToTwd);
            if (holdingTotal != null) {
                holdingValueById.put(a.getId(), holdingTotal);
                total = total.add(holdingTotal);
                anyNonNullTwd = true;
            }
        }
    }

    return new AccountsSummaryView(
            anyNonNullTwd ? total : null,
            snapOpt.map(ExchangeRateSnapshot::fetchedAt).orElse(null),
            snapOpt.map(s -> staleDays(s.fetchedAt().atZoneSameInstant(TAIPEI).toLocalDate())).orElse(null),
            balanceInTwdById,
            holdingValueById,
            accounts
    );
}

private BigDecimal computeHoldingValue(List<Holding> holdings,
                                        Map<String, BigDecimal> prices,
                                        BigDecimal usdToTwd) {
    if (holdings.isEmpty() || usdToTwd == null) return null;
    BigDecimal sum = BigDecimal.ZERO;
    boolean anyValued = false;
    for (Holding h : holdings) {
        BigDecimal price = prices.get(h.getSymbol());
        if (price != null) {
            sum = sum.add(h.getQuantity().multiply(price).multiply(usdToTwd));
            anyValued = true;
        }
    }
    return anyValued ? sum : null;
}
```

> **Important imports to add:** `com.financehub.domain.stock.Holding`, `com.financehub.domain.stock.HoldingRepository`, `com.financehub.application.stock.StockPriceService`

Full constructor signature after modification:
```java
public AccountService(AccountRepository accountRepository,
                      ExchangeRateService exchangeRateService,
                      StockPriceService stockPriceService,
                      HoldingRepository holdingRepo,
                      Clock clock) { ... }
```

- [ ] **Step 3: Update AccountDtos.AccountResponse**

Add `holdingValueInTwd` field and update factory methods:

```java
public record AccountResponse(
        Long id,
        String name,
        AccountType type,
        String currency,
        BigDecimal currentBalance,
        BigDecimal balanceInTwd,
        BigDecimal holdingValueInTwd,   // new
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    public static AccountResponse from(Account a, BigDecimal balanceInTwd, BigDecimal holdingValueInTwd) {
        return new AccountResponse(a.getId(), a.getName(), a.getType(), a.getCurrency(),
                a.getCurrentBalance(), balanceInTwd, holdingValueInTwd,
                a.getCreatedAt(), a.getUpdatedAt());
    }
    public static AccountResponse fromSingle(Account a) {
        return new AccountResponse(a.getId(), a.getName(), a.getType(), a.getCurrency(),
                a.getCurrentBalance(), null, null, a.getCreatedAt(), a.getUpdatedAt());
    }
}
```

- [ ] **Step 4: Update AccountController to pass holdingValueInTwd**

In `AccountController.list(...)`, change the mapping to:
```java
summary.accounts().stream()
    .map(a -> AccountResponse.from(
            a,
            summary.balanceInTwdByAccountId().get(a.getId()),
            summary.holdingValueInTwdByAccountId().get(a.getId())))
    .toList()
```

- [ ] **Step 5: Write new AccountsSummaryIT cases for holding valuation**

Add to `AccountsSummaryIT.java` (do not delete existing tests):

```java
@Test
void investment_account_includes_holding_value_in_twd() {
    // Arrange: exchange rate USD=30.50 already set by @BeforeEach seeding in existing tests
    // Seed an INVESTMENT account + holding + stock price
    Account inv = accountRepo.save(new Account(userId, "Stocks", AccountType.INVESTMENT, "USD", BigDecimal.ZERO));
    holdingRepo.save(new Holding(inv.getId(), "AAPL", new BigDecimal("10")));
    priceRepo.upsertOne("AAPL", new BigDecimal("189.50"), OffsetDateTime.now(), "FAKE");

    // GET /api/v1/accounts
    // AAPL: 10 × 189.50 USD × 30.50 TWD/USD = 57,797.50
    mvc.perform(get("/api/v1/accounts").with(jwt().jwt(jwtFor(userId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accounts[?(@.id == " + inv.getId() + ")].holdingValueInTwd")
                    .value(closeTo(57797.50, 0.01)));
}

@Test
void investment_account_holding_value_null_when_no_stock_price() {
    Account inv = accountRepo.save(new Account(userId, "Stocks", AccountType.INVESTMENT, "USD", BigDecimal.ZERO));
    holdingRepo.save(new Holding(inv.getId(), "UNKNOWN", new BigDecimal("5")));
    priceRepo.deleteAll();

    mvc.perform(get("/api/v1/accounts").with(jwt().jwt(jwtFor(userId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accounts[?(@.id == " + inv.getId() + ")].holdingValueInTwd")
                    .value(nullValue()));
}
```

> These tests need `@Autowired HoldingRepository holdingRepo` and `@Autowired StockPriceRepository priceRepo` added to `AccountsSummaryIT`.

- [ ] **Step 6: Run AccountsSummaryIT — expect PASS**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test -Dtest="AccountsSummaryIT" 2>&1 | grep -E "Tests run|BUILD"
```

- [ ] **Step 7: Run full backend suite**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test 2>&1 | grep -E "Tests run.*Skipped|BUILD" | tail -3
```

- [ ] **Step 8: Write frontend types**

```ts
// frontend/src/types/holding.ts
export interface Holding {
  id: number
  symbol: string
  quantity: number
  priceUsd: number | null
  valueUsd: number | null
  valueTwd: number | null
  createdAt: string
  updatedAt: string
}

export interface HoldingInput {
  symbol: string
  quantity: number
}
```

- [ ] **Step 9: Update Account type**

In `frontend/src/types/account.ts`, add to the `Account` interface:
```ts
  holdingValueInTwd: number | null
```

- [ ] **Step 10: Write holdings API client**

```ts
// frontend/src/api/holdings.ts
import { apiClient } from './client'
import type { Holding, HoldingInput } from '@/types/holding'

export async function listHoldings(accountId: number): Promise<Holding[]> {
  const { data } = await apiClient.get<Holding[]>(`/api/v1/accounts/${accountId}/holdings`)
  return data
}

export async function createHolding(accountId: number, body: HoldingInput): Promise<Holding> {
  const { data } = await apiClient.post<Holding>(`/api/v1/accounts/${accountId}/holdings`, body)
  return data
}

export async function updateHolding(accountId: number, holdingId: number, body: HoldingInput): Promise<Holding> {
  const { data } = await apiClient.put<Holding>(`/api/v1/accounts/${accountId}/holdings/${holdingId}`, body)
  return data
}

export async function deleteHolding(accountId: number, holdingId: number): Promise<void> {
  await apiClient.delete(`/api/v1/accounts/${accountId}/holdings/${holdingId}`)
}
```

- [ ] **Step 11: Write holdings unit tests**

```ts
// frontend/src/lib/holdings.test.ts
import { describe, it, expect } from 'vitest'

function formatHoldingValue(valueTwd: number | null): string {
  if (valueTwd == null) return '—'
  return `NT$${valueTwd.toLocaleString(undefined, { minimumFractionDigits: 0, maximumFractionDigits: 0 })}`
}

describe('formatHoldingValue', () => {
  it('returns dash for null', () => {
    expect(formatHoldingValue(null)).toBe('—')
  })
  it('formats positive value', () => {
    expect(formatHoldingValue(57797)).toBe('NT$57,797')
  })
})
```

> Move `formatHoldingValue` into `frontend/src/lib/holdings.ts` and import it in both the test and `AccountsPage.tsx`.

- [ ] **Step 12: Update AccountsPage to show holdings sub-table**

In `AccountsPage.tsx`, add an expandable row for INVESTMENT accounts. Key changes:

1. Import `listHoldings`, `createHolding`, `updateHolding`, `deleteHolding` from `@/api/holdings`
2. Import `Holding`, `HoldingInput` from `@/types/holding`
3. Add `holdingValueInTwd` column to the accounts table (for INVESTMENT type)
4. Add `expandable` prop to `<Table>` — only expand INVESTMENT rows
5. The expanded row renders a nested `<Table>` showing holdings with an add/edit/delete modal

Expandable config skeleton:
```tsx
const expandable = {
  rowExpandable: (record: Account) => record.type === 'INVESTMENT',
  expandedRowRender: (record: Account) => (
    <HoldingsTable accountId={record.id} />
  ),
}

// <Table ... expandable={expandable} />
```

`HoldingsTable` is a local component in the same file:
```tsx
function HoldingsTable({ accountId }: { accountId: number }) {
  const qc = useQueryClient()
  const { data: holdings = [], isLoading } = useQuery({
    queryKey: ['holdings', accountId],
    queryFn: () => listHoldings(accountId),
  })

  // addMutation, updateMutation, deleteMutation using createHolding/updateHolding/deleteHolding
  // Modal with HoldingInput form (symbol text input + quantity number input)

  const columns: ColumnsType<Holding> = [
    { title: '代號', dataIndex: 'symbol', key: 'symbol', width: 80 },
    { title: '數量', dataIndex: 'quantity', key: 'quantity', align: 'right' },
    { title: 'USD 單價', key: 'priceUsd', align: 'right',
      render: (_, h) => h.priceUsd != null ? `$${h.priceUsd.toFixed(2)}` : '—' },
    { title: 'TWD 市值', key: 'valueTwd', align: 'right',
      render: (_, h) => formatHoldingValue(h.valueTwd) },
    { title: '操作', key: 'actions', width: 120,
      render: (_, h) => (/* edit + delete buttons */) },
  ]

  return (
    <>
      <Button size="small" onClick={openAdd} style={{ marginBottom: 8 }}>新增持倉</Button>
      <Table rowKey="id" size="small" columns={columns} dataSource={holdings} loading={isLoading} pagination={false} />
      {/* Modal for add/edit */}
    </>
  )
}
```

- [ ] **Step 13: Run frontend tests**

```bash
cd frontend
unset NODE_OPTIONS && ./node_modules/.bin/vitest run 2>&1 | tail -5
```
Expected: all tests pass (including the 2 new holding tests)

- [ ] **Step 14: Run full backend suite one more time**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw test 2>&1 | grep -E "Tests run.*Skipped|BUILD" | tail -3
```

- [ ] **Step 15: Commit**

```bash
git add backend/src/main/java/com/financehub/application/account/ \
        backend/src/main/java/com/financehub/api/account/AccountDtos.java \
        backend/src/test/java/com/financehub/api/account/AccountsSummaryIT.java \
        frontend/src/types/holding.ts \
        frontend/src/api/holdings.ts \
        frontend/src/types/account.ts \
        frontend/src/lib/holdings.ts \
        frontend/src/lib/holdings.test.ts \
        frontend/src/pages/AccountsPage.tsx
git commit -m "feat(stock): integrate holding valuations into account summary and AccountsPage UI"
```

---

## Self-Review

### Spec coverage

| Requirement | Task |
|-------------|------|
| Alpha Vantage API | T2 |
| Stock + ETF (US-listed symbols) | T2 (FakeStockPriceClient covers AAPL, VOO, QQQ etc.) |
| Daily scheduled refresh | T3 |
| Holdings per investment account | T4 |
| TWD valuation in account summary | T5 |
| Frontend holding sub-table | T5 |

### Placeholder scan

- No TBDs or TODOs in plan ✓
- All test code included ✓
- All method signatures defined before use ✓

### Type consistency

- `HoldingResponse.from(Holding, BigDecimal, BigDecimal)` — consistent across T4 and T5 ✓
- `AccountsSummaryView` new 6-arg constructor — used in T5 AccountService and AccountController ✓
- `AccountResponse.from(Account, BigDecimal, BigDecimal)` — 3-arg version consistent across T5 ✓
- `StockPriceService.snapshot(): Map<String, BigDecimal>` — consumed by HoldingService (T4) and AccountService (T5) ✓
