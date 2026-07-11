# Sprint 5A: Exchange Rates Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Daily-refreshed CBC exchange rates convert multi-currency account balances into TWD in the accounts page, with staleness fallback and graceful empty state.

**Architecture:** New `exchange_rates` table upserted daily by `@Scheduled` job via `CbcExchangeRateClient` (HTTP + Big5 CSV + Commons CSV parser); `AccountService.listWithSummary()` joins rates into account list response; frontend `AccountsPage` shows total + per-row `≈ NT$X` + tri-level stale banner.

**Tech Stack:** Spring Boot 3.3.4 · Java 21 · Postgres 16 · Flyway V6 · Spring `RestClient` · Apache Commons CSV 1.11 · Testcontainers · WireMock (new test dep) · React 19 · AntD 5 · TanStack Query · Playwright MCP.

**Spec:** [`docs/superpowers/specs/2026-07-11-exchange-rates-design.md`](../specs/2026-07-11-exchange-rates-design.md)

**Branch:** `feature/sprint-5a-exchange-rates` (already checked out; commit `20869b5` on it).

## Global Constraints

- Java 21 + Spring Boot 3.3.4; no new major deps beyond WireMock (test scope)
- Home currency hardcoded `TWD`
- Supported currencies (verbatim): `USD, JPY, HKD, EUR, CNY, GBP`
- `rate_to_twd` semantics: `twd = amount * rate_to_twd` (multiplier direction; reversing is a bug)
- `ExchangeRateFetchException` never propagates to HTTP layer
- Scheduler failure → `log.warn` + keep last values; DB failure → `log.error`
- `GET /api/v1/accounts` MUST return 2xx even when rates missing; missing rate ⇒ null field
- Dual-gate fake pattern: `@Profile("test")` + `@ConditionalOnProperty(name="financehub.exchange-rate.source", havingValue="fake")`
- No initial data seed; empty table = valid "not yet ready" state
- URL, cron, currency list all in `application.yml`; nothing hardcoded in Java

---

## File Structure

**Backend new files:**
```
backend/src/main/resources/db/migration/V6__exchange_rates.sql
backend/src/main/java/com/financehub/domain/exchangerate/
    ├── ExchangeRate.java                    (JPA entity)
    ├── ExchangeRateRepository.java          (Spring Data JPA)
    └── SupportedCurrencies.java             (constant Set)
backend/src/main/java/com/financehub/application/exchangerate/
    ├── ExchangeRateClient.java              (interface)
    ├── ExchangeRateFetchException.java
    ├── CbcCsvParser.java                    (Big5 + Commons CSV)
    ├── FakeExchangeRateClient.java          (returns fixed map)
    ├── CbcExchangeRateClient.java           (RestClient + parser)
    ├── ExchangeRateService.java             (refreshOnce + snapshot)
    ├── ExchangeRateRefreshJob.java          (@Scheduled shell)
    └── ExchangeRateSnapshot.java            (record: rates + fetchedAt)
backend/src/main/java/com/financehub/config/ExchangeRateConfig.java  (bean wiring)
backend/src/main/java/com/financehub/api/exchangerate/
    └── ExchangeRateTestController.java      (test profile only; two endpoints)
```

**Backend modified files:**
```
backend/pom.xml                                          (+wiremock test dep)
backend/src/main/resources/application.yml               (+financehub.exchange-rate block)
backend/src/main/resources/application-test.yml          (source=fake, scheduler=false)
backend/src/main/java/com/financehub/api/account/AccountController.java
    (list() returns AccountsListResponse instead of List)
backend/src/main/java/com/financehub/api/account/AccountDtos.java
    (add balanceInTwd field to AccountResponse, add AccountsListResponse record)
backend/src/main/java/com/financehub/application/account/AccountService.java
    (add listWithSummary(userId) method)
```

**Backend test files:**
```
backend/src/test/java/com/financehub/domain/exchangerate/ExchangeRateRepositoryIT.java
backend/src/test/java/com/financehub/application/exchangerate/
    ├── CbcCsvParserTest.java                (unit)
    ├── ExchangeRateServiceIT.java
    ├── ExchangeRateServiceFailureIT.java
    └── CbcExchangeRateClientIT.java         (WireMock)
backend/src/test/java/com/financehub/api/account/AccountCrudIT.java  (MODIFIED — 3 cases)
backend/src/test/java/com/financehub/api/account/AccountsSummaryIT.java  (NEW — ~8 cases)
backend/src/test/resources/cbc/day.csv       (Big5-encoded fixture)
```

**Frontend new/modified files:**
```
frontend/src/types/account.ts                (add AccountsResponse type)
frontend/src/api/accounts.ts                 (listAccounts returns AccountsResponse)
frontend/src/pages/AccountsPage.tsx          (3 UI additions)
frontend/src/pages/TransactionsPage.tsx      (consume data.accounts)
frontend/src/pages/ReceiptsPage.tsx          (consume data.accounts)
frontend/src/pages/ImportPage.tsx            (consume data.accounts)
frontend/src/lib/exchangeRate.ts             (NEW: formatBalanceInTwd, computeStaleLevel)
frontend/src/lib/exchangeRate.test.ts        (NEW: vitest)
```

**Docs:**
```
docs-site/docs/api-reference/accounts.md     (updated response schema)
docs-site/docs/changelog.md                  (Sprint 5A entry)
```

---

## Interfaces Reference

Every task's implementer sees ONLY their own task. This block is the shared vocabulary.

```java
// Constants (T01)
public final class SupportedCurrencies {
    public static final Set<String> ALL = Set.of("USD","JPY","HKD","EUR","CNY","GBP");
    public static final String HOME = "TWD";
    private SupportedCurrencies() {}
}

// Entity (T01)
@Entity @Table(name="exchange_rates")
public class ExchangeRate {
    @Id private String currency;                    // ISO 4217 (e.g. "USD")
    @Column(name="rate_to_twd") private BigDecimal rateToTwd;
    @Column(name="fetched_at") private OffsetDateTime fetchedAt;
    private String source;                          // "CBC" | "FAKE"
    // ctor, getters/setters
}

// Repository (T01)
public interface ExchangeRateRepository extends JpaRepository<ExchangeRate, String> {
    // Native upsert; called from ExchangeRateService.refreshOnce()
    @Modifying
    @Query(value = "INSERT INTO exchange_rates(currency, rate_to_twd, fetched_at, source) " +
                   "VALUES (:currency, :rate, :fetchedAt, :source) " +
                   "ON CONFLICT (currency) DO UPDATE SET " +
                   "rate_to_twd = EXCLUDED.rate_to_twd, " +
                   "fetched_at = EXCLUDED.fetched_at, " +
                   "source = EXCLUDED.source",
           nativeQuery = true)
    void upsertOne(@Param("currency") String currency,
                   @Param("rate") BigDecimal rate,
                   @Param("fetchedAt") OffsetDateTime fetchedAt,
                   @Param("source") String source);

    // For E2E test controller: bulk override fetched_at without touching rates
    @Modifying
    @Query(value = "UPDATE exchange_rates SET fetched_at = :fetchedAt", nativeQuery = true)
    int overrideAllFetchedAt(@Param("fetchedAt") OffsetDateTime fetchedAt);
}

// Client (T02)
public interface ExchangeRateClient {
    /** @return exactly 6 non-TWD currencies (USD/JPY/HKD/EUR/CNY/GBP) → rate_to_twd */
    Map<String, BigDecimal> fetchLatest();
}
public class ExchangeRateFetchException extends RuntimeException {
    public ExchangeRateFetchException(String msg) { super(msg); }
    public ExchangeRateFetchException(String msg, Throwable c) { super(msg, c); }
}

// CSV parser (T02)
public final class CbcCsvParser {
    /**
     * @param body raw bytes of CBC/BOT day CSV (Big5)
     * @return map of the 6 target currencies to their 即期買入 (bank-buy spot) rate
     * @throws ExchangeRateFetchException if header missing, target currency missing,
     *                                     rate is "-", or any parse error
     */
    public static Map<String, BigDecimal> parse(byte[] body) { ... }
}

// Service (T03)
@Service
public class ExchangeRateService {
    public void refreshOnce();                       // called by job + test controller
    public Optional<ExchangeRateSnapshot> snapshot(); // called by AccountService
}
public record ExchangeRateSnapshot(
        Map<String, BigDecimal> rates,               // 6 entries max, keyed by currency
        OffsetDateTime fetchedAt                     // shared timestamp across all rows
) {}

// Config (T03) — bean wiring, mirrors ReceiptOcrConfig
@Configuration
public class ExchangeRateConfig {
    @Bean @ConfigurationProperties("financehub.exchange-rate") Props exchangeRateProps() { ... }
    @Bean ExchangeRateClient exchangeRateClient(Props props, ...) { ... }
    public static class Props {
        private String source = "cbc";        // cbc | fake
        private String cbcUrl = "https://rate.bot.com.tw/xrt/flcsv/0/day";
        private boolean scheduler = true;
        // getters/setters
    }
}

// Account API (T04) — new response shape
public record AccountsListResponse(
        String homeCurrency,               // always "TWD"
        BigDecimal totalBalanceInTwd,      // nullable
        OffsetDateTime ratesFetchedAt,     // nullable
        Long ratesStaleDays,               // nullable
        List<AccountResponse> accounts
) {}
// AccountResponse extended
public record AccountResponse(
        Long id, String name, AccountType type, String currency,
        BigDecimal currentBalance,
        BigDecimal balanceInTwd,           // NEW — nullable
        OffsetDateTime createdAt, OffsetDateTime updatedAt) { ... }

// AccountService (T04) — returns application-layer view; controller assembles API DTO
public record AccountsSummaryView(
        BigDecimal totalBalanceInTwd,        // nullable
        OffsetDateTime ratesFetchedAt,       // nullable
        Long ratesStaleDays,                 // nullable
        Map<Long, BigDecimal> balanceInTwdByAccountId,  // omit key if TWD conversion null
        List<Account> accounts) {}
public AccountsSummaryView listWithSummary(Long userId);

// Test controller (T05) — dual gated
POST /api/v1/test/exchange-rates/refresh          → 200, empty body
POST /api/v1/test/exchange-rates/set-fetched-at   { "fetchedAt": "ISO-8601" } → 200 empty | 409 if table empty
```

**Frontend interface reference:**
```typescript
// T05
export interface AccountsResponse {
  homeCurrency: 'TWD'
  totalBalanceInTwd: string | null
  ratesFetchedAt: string | null
  ratesStaleDays: number | null
  accounts: Account[]
}
export interface Account { /* existing + */ balanceInTwd: string | null }

// T05 helpers
export function formatBalanceInTwd(v: string | null): string
    // null → "無匯率"; "91500.00" → "≈ NT$91,500"
export type StaleLevel = 'empty' | 'ok' | 'warn' | 'error'
export function computeStaleLevel(days: number | null): StaleLevel
    // null → 'empty'; 0..2 → 'ok'; 3..6 → 'warn'; ≥7 → 'error'
```

---

## Task Overview

| # | Title | Files touched | Test count added | Commit msg prefix |
|---|---|---|---|---|
| T01 | Migration + entity + repo | 4 backend + 1 IT | ~4 IT | `feat(exchange-rate): add V6 migration` |
| T02 | Client + CSV parser + WireMock | 6 backend + 2 test + 1 fixture + 1 pom | ~6 unit + ~4 IT | `feat(exchange-rate): add CBC client and parser` |
| T03 | Service + scheduler + config | 4 backend + 2 yaml | ~5 IT | `feat(exchange-rate): add refresh service and daily scheduler` |
| T04 | Account API integration | 3 backend + 1 IT modify + 1 IT new | ~8 IT + edit 3 existing | `feat(accounts): return TWD summary in list response` |
| T05 | Test controller + FE types + FE consumers | 1 backend + 3 FE + 3 pages patch + 1 vitest | ~6 vitest | `feat(exchange-rate): add test controller and wire frontend types` |
| T06 | Accounts UI + E2E + docs | 1 FE page + 2 docs + E2E | 4 E2E scenarios | `feat(accounts): display TWD conversion and stale banner` |

**Total added tests goal:** Backend IT 108 → ~133 (target: **all green**); frontend vitest 5 → ~11; E2E 5/5 → 9/9.

---

### Task 1: V6 migration + entity + repository

**Files:**
- Create: `backend/src/main/resources/db/migration/V6__exchange_rates.sql`
- Create: `backend/src/main/java/com/financehub/domain/exchangerate/SupportedCurrencies.java`
- Create: `backend/src/main/java/com/financehub/domain/exchangerate/ExchangeRate.java`
- Create: `backend/src/main/java/com/financehub/domain/exchangerate/ExchangeRateRepository.java`
- Test: `backend/src/test/java/com/financehub/domain/exchangerate/ExchangeRateRepositoryIT.java`

**Interfaces:**
- Consumes: none (first task)
- Produces: `SupportedCurrencies.ALL/HOME`, `ExchangeRate` entity, `ExchangeRateRepository.upsertOne(...)`, `overrideAllFetchedAt(...)`

- [ ] **Step 1: Write the migration**

Create `backend/src/main/resources/db/migration/V6__exchange_rates.sql`:

```sql
CREATE TABLE exchange_rates (
    currency    VARCHAR(3)      PRIMARY KEY,
    rate_to_twd NUMERIC(20, 8)  NOT NULL,
    fetched_at  TIMESTAMPTZ     NOT NULL,
    source      VARCHAR(16)     NOT NULL,

    CONSTRAINT chk_exchange_rates_currency_iso4217
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_exchange_rates_rate_positive
        CHECK (rate_to_twd > 0)
);

COMMENT ON TABLE exchange_rates IS
    'Latest FX rates against TWD. One row per non-TWD currency. Upserted daily.';
COMMENT ON COLUMN exchange_rates.rate_to_twd IS
    'Multiplier: amount_in_twd = amount_in_currency * rate_to_twd.';
COMMENT ON COLUMN exchange_rates.source IS
    'Provenance tag: CBC | FAKE.';
```

- [ ] **Step 2: Write constants class**

Create `backend/src/main/java/com/financehub/domain/exchangerate/SupportedCurrencies.java`:

```java
package com.financehub.domain.exchangerate;

import java.util.Set;

public final class SupportedCurrencies {
    public static final String HOME = "TWD";
    public static final Set<String> ALL = Set.of("USD", "JPY", "HKD", "EUR", "CNY", "GBP");

    private SupportedCurrencies() {}
}
```

- [ ] **Step 3: Write entity**

Create `backend/src/main/java/com/financehub/domain/exchangerate/ExchangeRate.java`:

```java
package com.financehub.domain.exchangerate;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "exchange_rates")
public class ExchangeRate {

    @Id
    @Column(length = 3)
    private String currency;

    @Column(name = "rate_to_twd", nullable = false, precision = 20, scale = 8)
    private BigDecimal rateToTwd;

    @Column(name = "fetched_at", nullable = false)
    private OffsetDateTime fetchedAt;

    @Column(nullable = false, length = 16)
    private String source;

    protected ExchangeRate() {}

    public ExchangeRate(String currency, BigDecimal rateToTwd, OffsetDateTime fetchedAt, String source) {
        this.currency = currency;
        this.rateToTwd = rateToTwd;
        this.fetchedAt = fetchedAt;
        this.source = source;
    }

    public String getCurrency() { return currency; }
    public BigDecimal getRateToTwd() { return rateToTwd; }
    public OffsetDateTime getFetchedAt() { return fetchedAt; }
    public String getSource() { return source; }
}
```

- [ ] **Step 4: Write repository**

Create `backend/src/main/java/com/financehub/domain/exchangerate/ExchangeRateRepository.java`:

```java
package com.financehub.domain.exchangerate;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public interface ExchangeRateRepository extends JpaRepository<ExchangeRate, String> {

    @Modifying
    @Query(value = "INSERT INTO exchange_rates(currency, rate_to_twd, fetched_at, source) " +
                   "VALUES (:currency, :rate, :fetchedAt, :source) " +
                   "ON CONFLICT (currency) DO UPDATE SET " +
                   "rate_to_twd = EXCLUDED.rate_to_twd, " +
                   "fetched_at = EXCLUDED.fetched_at, " +
                   "source = EXCLUDED.source",
           nativeQuery = true)
    void upsertOne(@Param("currency") String currency,
                   @Param("rate") BigDecimal rate,
                   @Param("fetchedAt") OffsetDateTime fetchedAt,
                   @Param("source") String source);

    @Modifying
    @Query(value = "UPDATE exchange_rates SET fetched_at = :fetchedAt", nativeQuery = true)
    int overrideAllFetchedAt(@Param("fetchedAt") OffsetDateTime fetchedAt);
}
```

- [ ] **Step 5: Write the failing IT**

Create `backend/src/test/java/com/financehub/domain/exchangerate/ExchangeRateRepositoryIT.java`:

```java
package com.financehub.domain.exchangerate;

import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
@Transactional
class ExchangeRateRepositoryIT {

    @Autowired private ExchangeRateRepository repo;

    @Test
    void upsert_inserts_when_currency_missing() {
        OffsetDateTime t = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        repo.upsertOne("USD", new BigDecimal("30.50"), t, "CBC");
        ExchangeRate row = repo.findById("USD").orElseThrow();
        assertThat(row.getRateToTwd()).isEqualByComparingTo("30.50");
        assertThat(row.getFetchedAt()).isEqualTo(t);
        assertThat(row.getSource()).isEqualTo("CBC");
    }

    @Test
    void upsert_updates_when_currency_present() {
        OffsetDateTime t1 = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        OffsetDateTime t2 = OffsetDateTime.parse("2026-07-11T09:10:00Z");
        repo.upsertOne("USD", new BigDecimal("30.50"), t1, "CBC");
        repo.upsertOne("USD", new BigDecimal("30.80"), t2, "CBC");
        ExchangeRate row = repo.findById("USD").orElseThrow();
        assertThat(row.getRateToTwd()).isEqualByComparingTo("30.80");
        assertThat(row.getFetchedAt()).isEqualTo(t2);
    }

    @Test
    void non_iso_currency_rejected_by_check_constraint() {
        OffsetDateTime t = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        assertThatThrownBy(() ->
                repo.upsertOne("usd", new BigDecimal("30.50"), t, "CBC"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void override_all_fetched_at_updates_every_row() {
        OffsetDateTime t = OffsetDateTime.parse("2026-07-10T09:10:00Z");
        repo.upsertOne("USD", new BigDecimal("30.50"), t, "CBC");
        repo.upsertOne("JPY", new BigDecimal("0.216"), t, "CBC");
        OffsetDateTime staleTime = OffsetDateTime.parse("2026-07-05T09:10:00Z");
        int rows = repo.overrideAllFetchedAt(staleTime);
        assertThat(rows).isEqualTo(2);
        assertThat(repo.findById("USD").orElseThrow().getFetchedAt()).isEqualTo(staleTime);
        assertThat(repo.findById("JPY").orElseThrow().getFetchedAt()).isEqualTo(staleTime);
    }
}
```

- [ ] **Step 6: Run the IT to verify it passes**

Run:
```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='ExchangeRateRepositoryIT' test
```
Expected: 4 tests passed.

- [ ] **Step 7: Run full suite regression check**

Run:
```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw test
```
Expected: **112/2 pass** (108 previous + 4 new). If any pre-existing test fails, STOP — likely FK-order regression like Sprint 4 hit; fix before committing.

- [ ] **Step 8: Commit**

```bash
git add backend/src/main/resources/db/migration/V6__exchange_rates.sql \
        backend/src/main/java/com/financehub/domain/exchangerate/ \
        backend/src/test/java/com/financehub/domain/exchangerate/
git commit -m "feat(exchange-rate): add V6 migration, entity, and repository

Introduces exchange_rates table with upsert-on-conflict pattern; 6 target
currencies against TWD. Includes overrideAllFetchedAt for E2E stale testing."
```

---

### Task 2: Client interface + CSV parser + fake + CBC impl + WireMock IT

**Files:**
- Create: `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateClient.java`
- Create: `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateFetchException.java`
- Create: `backend/src/main/java/com/financehub/application/exchangerate/CbcCsvParser.java`
- Create: `backend/src/main/java/com/financehub/application/exchangerate/FakeExchangeRateClient.java`
- Create: `backend/src/main/java/com/financehub/application/exchangerate/CbcExchangeRateClient.java`
- Modify: `backend/pom.xml` (add wiremock test dep)
- Create: `backend/src/test/resources/cbc/day.csv` (Big5 fixture)
- Test: `backend/src/test/java/com/financehub/application/exchangerate/CbcCsvParserTest.java`
- Test: `backend/src/test/java/com/financehub/application/exchangerate/CbcExchangeRateClientIT.java`

**Interfaces:**
- Consumes: `SupportedCurrencies.ALL`, `ExchangeRateFetchException`
- Produces: `ExchangeRateClient.fetchLatest()` returning `Map<String, BigDecimal>` sized 6; `CbcCsvParser.parse(byte[])`; `FakeExchangeRateClient` (no Spring annotations — wired via config in T03)

- [ ] **Step 1: Add WireMock test dep to `backend/pom.xml`**

Locate the `<dependencies>` block; add before `</dependencies>`:

```xml
        <dependency>
            <groupId>org.wiremock</groupId>
            <artifactId>wiremock-standalone</artifactId>
            <version>3.9.1</version>
            <scope>test</scope>
        </dependency>
```

- [ ] **Step 2: Verify pom compiles**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -DskipTests compile
```
Expected: BUILD SUCCESS.

- [ ] **Step 3: Write the exception**

Create `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateFetchException.java`:

```java
package com.financehub.application.exchangerate;

public class ExchangeRateFetchException extends RuntimeException {
    public ExchangeRateFetchException(String message) { super(message); }
    public ExchangeRateFetchException(String message, Throwable cause) { super(message, cause); }
}
```

- [ ] **Step 4: Write the interface**

Create `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateClient.java`:

```java
package com.financehub.application.exchangerate;

import java.math.BigDecimal;
import java.util.Map;

public interface ExchangeRateClient {
    /**
     * @return exactly 6 non-TWD currencies (USD/JPY/HKD/EUR/CNY/GBP) mapped to
     *         rate_to_twd (positive multiplier: twd = amount * rate).
     * @throws ExchangeRateFetchException on network, parse, or missing-currency errors.
     */
    Map<String, BigDecimal> fetchLatest();
}
```

- [ ] **Step 5: Write the failing parser test**

Create `backend/src/test/java/com/financehub/application/exchangerate/CbcCsvParserTest.java`:

```java
package com.financehub.application.exchangerate;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CbcCsvParserTest {

    private static byte[] big5(String s) {
        return s.getBytes(Charset.forName("Big5"));
    }

    private static final String HEADER =
            "幣別,現金匯率-本行買入,現金匯率-本行賣出,即期匯率-本行買入,即期匯率-本行賣出";

    @Test
    void parses_six_target_currencies() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,30.75,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n" +
                "GBP,37.50,39.00,38.60,38.80\n";
        Map<String, BigDecimal> out = CbcCsvParser.parse(big5(csv));
        assertThat(out).hasSize(6);
        assertThat(out.get("USD")).isEqualByComparingTo("30.75");
        assertThat(out.get("JPY")).isEqualByComparingTo("0.21");
        assertThat(out.get("EUR")).isEqualByComparingTo("33.20");
    }

    @Test
    void ignores_non_target_currencies() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,30.75,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n" +
                "GBP,37.50,39.00,38.60,38.80\n" +
                "AUD,20.10,20.90,20.50,20.60\n" +
                "SGD,22.10,22.90,22.50,22.60\n";
        Map<String, BigDecimal> out = CbcCsvParser.parse(big5(csv));
        assertThat(out).hasSize(6).containsOnlyKeys("USD","JPY","HKD","EUR","CNY","GBP");
    }

    @Test
    void throws_when_target_currency_missing() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,30.75,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n";
        assertThatThrownBy(() -> CbcCsvParser.parse(big5(csv)))
                .isInstanceOf(ExchangeRateFetchException.class)
                .hasMessageContaining("GBP");
    }

    @Test
    void throws_when_rate_is_dash() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,-,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n" +
                "GBP,37.50,39.00,38.60,38.80\n";
        assertThatThrownBy(() -> CbcCsvParser.parse(big5(csv)))
                .isInstanceOf(ExchangeRateFetchException.class)
                .hasMessageContaining("USD");
    }

    @Test
    void throws_when_header_missing_target_column() {
        String badHeader = "幣別,現金匯率-本行買入,現金匯率-本行賣出";
        String csv = badHeader + "\n" +
                "USD,30.35,31.05\n";
        assertThatThrownBy(() -> CbcCsvParser.parse(big5(csv)))
                .isInstanceOf(ExchangeRateFetchException.class)
                .hasMessageContaining("即期匯率-本行買入");
    }

    @Test
    void throws_when_empty_body() {
        assertThatThrownBy(() -> CbcCsvParser.parse(new byte[0]))
                .isInstanceOf(ExchangeRateFetchException.class);
    }
}
```

- [ ] **Step 6: Run test — expect FAIL (parser not defined)**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='CbcCsvParserTest' test
```
Expected: COMPILE FAIL — `CbcCsvParser` symbol not found.

- [ ] **Step 7: Write the parser**

Create `backend/src/main/java/com/financehub/application/exchangerate/CbcCsvParser.java`:

```java
package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.SupportedCurrencies;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class CbcCsvParser {

    private static final String RATE_COLUMN = "即期匯率-本行買入";
    private static final Pattern CURRENCY_TOKEN = Pattern.compile("([A-Z]{3})");

    private CbcCsvParser() {}

    public static Map<String, BigDecimal> parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw new ExchangeRateFetchException("empty CBC CSV body");
        }
        String text = new String(body, Charset.forName("Big5"));
        try (CSVParser parser = CSVParser.parse(new StringReader(text),
                CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build())) {
            Map<String, Integer> headers = parser.getHeaderMap();
            Integer rateIdx = headers.get(RATE_COLUMN);
            if (rateIdx == null) {
                throw new ExchangeRateFetchException("CBC CSV missing header column: " + RATE_COLUMN);
            }
            Map<String, BigDecimal> out = new HashMap<>();
            for (CSVRecord row : parser) {
                String currencyCell = row.get(0);
                String iso = extractIsoCode(currencyCell);
                if (iso == null || !SupportedCurrencies.ALL.contains(iso)) continue;
                String rateStr = row.get(rateIdx).trim();
                if ("-".equals(rateStr) || rateStr.isEmpty()) {
                    throw new ExchangeRateFetchException("rate missing for " + iso);
                }
                try {
                    out.put(iso, new BigDecimal(rateStr));
                } catch (NumberFormatException e) {
                    throw new ExchangeRateFetchException("unparseable rate for " + iso + ": " + rateStr, e);
                }
            }
            for (String required : SupportedCurrencies.ALL) {
                if (!out.containsKey(required)) {
                    throw new ExchangeRateFetchException("target currency missing from CBC CSV: " + required);
                }
            }
            return out;
        } catch (IOException e) {
            throw new ExchangeRateFetchException("CBC CSV parse IO error", e);
        }
    }

    private static String extractIsoCode(String cell) {
        if (cell == null) return null;
        var m = CURRENCY_TOKEN.matcher(cell);
        return m.find() ? m.group(1) : cell.trim();
    }
}
```

- [ ] **Step 8: Run parser tests — expect PASS**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='CbcCsvParserTest' test
```
Expected: 6 tests passed.

- [ ] **Step 9: Write the fake client**

Create `backend/src/main/java/com/financehub/application/exchangerate/FakeExchangeRateClient.java`:

```java
package com.financehub.application.exchangerate;

import java.math.BigDecimal;
import java.util.Map;

public class FakeExchangeRateClient implements ExchangeRateClient {

    @Override
    public Map<String, BigDecimal> fetchLatest() {
        return Map.of(
                "USD", new BigDecimal("30.50"),
                "JPY", new BigDecimal("0.216"),
                "HKD", new BigDecimal("3.90"),
                "EUR", new BigDecimal("33.20"),
                "CNY", new BigDecimal("4.30"),
                "GBP", new BigDecimal("38.60")
        );
    }
}
```

- [ ] **Step 10: Write the CBC client**

Create `backend/src/main/java/com/financehub/application/exchangerate/CbcExchangeRateClient.java`:

```java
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
```

- [ ] **Step 11: Create Big5-encoded fixture**

Run these commands to write the fixture as Big5:

```bash
cd backend
mkdir -p src/test/resources/cbc
cat > /tmp/day-utf8.csv <<'EOF'
幣別,現金匯率-本行買入,現金匯率-本行賣出,即期匯率-本行買入,即期匯率-本行賣出
USD,30.35000,31.05000,30.75000,30.85000
JPY,0.20050,0.21850,0.21000,0.21200
HKD,3.80500,4.00500,3.90000,3.95000
EUR,32.50000,33.50000,33.20000,33.30000
CNY,4.10500,4.40500,4.30000,4.35000
GBP,37.50000,39.00000,38.60000,38.80000
AUD,20.10000,20.90000,20.50000,20.60000
EOF
iconv -f UTF-8 -t BIG5 /tmp/day-utf8.csv > src/test/resources/cbc/day.csv
rm /tmp/day-utf8.csv
file src/test/resources/cbc/day.csv
```
Expected: `file` reports non-ASCII / Big5 bytes.

- [ ] **Step 12: Write WireMock integration test**

Create `backend/src/test/java/com/financehub/application/exchangerate/CbcExchangeRateClientIT.java`:

```java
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
```

- [ ] **Step 13: Run WireMock IT — expect PASS**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='CbcExchangeRateClientIT' test
```
Expected: 4 tests passed.

- [ ] **Step 14: Run full suite regression check**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw test
```
Expected: **122/2 pass** (112 previous + 6 unit + 4 WireMock IT).

- [ ] **Step 15: Commit**

```bash
git add backend/pom.xml \
        backend/src/main/java/com/financehub/application/exchangerate/ \
        backend/src/test/java/com/financehub/application/exchangerate/CbcCsvParserTest.java \
        backend/src/test/java/com/financehub/application/exchangerate/CbcExchangeRateClientIT.java \
        backend/src/test/resources/cbc/day.csv
git commit -m "feat(exchange-rate): add CBC client, Big5 CSV parser, and fake

Introduces ExchangeRateClient interface, CbcExchangeRateClient (RestClient
+ Big5 decode + Commons CSV parse), FakeExchangeRateClient, and WireMock
integration tests. Uses 即期匯率-本行買入 as canonical rate."
```

---

### Task 3: Service + scheduler + config wiring

**Files:**
- Create: `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateSnapshot.java`
- Create: `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateService.java`
- Create: `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateRefreshJob.java`
- Create: `backend/src/main/java/com/financehub/config/ExchangeRateConfig.java`
- Modify: `backend/src/main/resources/application.yml` (add financehub.exchange-rate block)
- Modify: `backend/src/main/resources/application-test.yml` (source=fake, scheduler=false)
- Test: `backend/src/test/java/com/financehub/application/exchangerate/ExchangeRateServiceIT.java`
- Test: `backend/src/test/java/com/financehub/application/exchangerate/ExchangeRateServiceFailureIT.java`

**Interfaces:**
- Consumes: `ExchangeRateClient`, `ExchangeRateRepository`, `SupportedCurrencies`, `ExchangeRateFetchException`
- Produces: `ExchangeRateService.refreshOnce()`, `snapshot(): Optional<ExchangeRateSnapshot>`; bean `ExchangeRateClient` wired by profile

- [ ] **Step 1: Write snapshot record**

Create `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateSnapshot.java`:

```java
package com.financehub.application.exchangerate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;

public record ExchangeRateSnapshot(
        Map<String, BigDecimal> rates,
        OffsetDateTime fetchedAt
) {}
```

- [ ] **Step 2: Write the service**

Create `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateService.java`:

```java
package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.ExchangeRate;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class ExchangeRateService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeRateService.class);

    private final ExchangeRateClient client;
    private final ExchangeRateRepository repo;
    private final Clock clock;

    public ExchangeRateService(ExchangeRateClient client, ExchangeRateRepository repo, Clock clock) {
        this.client = client;
        this.repo = repo;
        this.clock = clock;
    }

    @Transactional
    public void refreshOnce() {
        Map<String, BigDecimal> rates;
        try {
            rates = client.fetchLatest();
        } catch (ExchangeRateFetchException e) {
            log.warn("Exchange rate refresh failed, keeping stale values: {}", e.getMessage());
            return;
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        String source = client instanceof FakeExchangeRateClient ? "FAKE" : "CBC";
        try {
            for (Map.Entry<String, BigDecimal> e : rates.entrySet()) {
                repo.upsertOne(e.getKey(), e.getValue(), now, source);
            }
            log.info("Exchange rates refreshed: {} currencies at {}", rates.size(), now);
        } catch (RuntimeException e) {
            log.error("Exchange rate DB upsert failed", e);
            throw e;
        }
    }

    @Transactional(readOnly = true)
    public Optional<ExchangeRateSnapshot> snapshot() {
        List<ExchangeRate> all = repo.findAll();
        if (all.isEmpty()) return Optional.empty();
        Map<String, BigDecimal> rates = new HashMap<>();
        OffsetDateTime latest = all.get(0).getFetchedAt();
        for (ExchangeRate r : all) {
            rates.put(r.getCurrency(), r.getRateToTwd());
            if (r.getFetchedAt().isAfter(latest)) latest = r.getFetchedAt();
        }
        return Optional.of(new ExchangeRateSnapshot(rates, latest));
    }
}
```

- [ ] **Step 3: Write the refresh job**

Create `backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateRefreshJob.java`:

```java
package com.financehub.application.exchangerate;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "financehub.exchange-rate.scheduler",
                       havingValue = "true", matchIfMissing = true)
public class ExchangeRateRefreshJob {

    private final ExchangeRateService service;

    public ExchangeRateRefreshJob(ExchangeRateService service) {
        this.service = service;
    }

    @Scheduled(cron = "${financehub.exchange-rate.cron}", zone = "Asia/Taipei")
    public void run() {
        service.refreshOnce();
    }
}
```

- [ ] **Step 4: Write the config**

Create `backend/src/main/java/com/financehub/config/ExchangeRateConfig.java`:

```java
package com.financehub.config;

import com.financehub.application.exchangerate.CbcExchangeRateClient;
import com.financehub.application.exchangerate.ExchangeRateClient;
import com.financehub.application.exchangerate.FakeExchangeRateClient;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Clock;

@Configuration
public class ExchangeRateConfig {

    public static class Props {
        private String source = "cbc";
        private String cbcUrl = "https://rate.bot.com.tw/xrt/flcsv/0/day";
        private String cron = "0 10 9 * * *";
        private boolean scheduler = true;

        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getCbcUrl() { return cbcUrl; }
        public void setCbcUrl(String cbcUrl) { this.cbcUrl = cbcUrl; }
        public String getCron() { return cron; }
        public void setCron(String cron) { this.cron = cron; }
        public boolean isScheduler() { return scheduler; }
        public void setScheduler(boolean scheduler) { this.scheduler = scheduler; }
    }

    @Bean
    @ConfigurationProperties("financehub.exchange-rate")
    public Props exchangeRateProps() { return new Props(); }

    @Bean
    public ExchangeRateClient exchangeRateClient(Props props) {
        if ("fake".equalsIgnoreCase(props.getSource())) {
            return new FakeExchangeRateClient();
        }
        return new CbcExchangeRateClient(RestClient.builder().build(), props.getCbcUrl());
    }

    @Bean
    public Clock exchangeRateClock() {
        return Clock.systemDefaultZone();
    }
}
```

**Note:** if a `Clock` bean already exists elsewhere in the project, rename this to `Clock exchangeRateClock() {...}` with `@ConditionalOnMissingBean(Clock.class)`; check with:
```bash
grep -rn "public Clock \|@Bean.*Clock" backend/src/main/java/
```
If none, use the above as-is.

- [ ] **Step 5: Update `application.yml`**

Edit `backend/src/main/resources/application.yml`. Under `financehub:` add block (align with `receipts:` sibling):

```yaml
  exchange-rate:
    source: ${EXCHANGE_RATE_SOURCE:cbc}
    cbc-url: ${EXCHANGE_RATE_CBC_URL:https://rate.bot.com.tw/xrt/flcsv/0/day}
    cron: "0 10 9 * * *"
    scheduler: true
```

- [ ] **Step 6: Update or create `application-test.yml`**

Locate `backend/src/main/resources/application-test.yml`. If it exists, add:
```yaml
financehub:
  exchange-rate:
    source: fake
    scheduler: false
```
If it does NOT exist, create it with only these lines. Verify with:
```bash
cat backend/src/main/resources/application-test.yml
```

- [ ] **Step 7: Write failing service IT**

Create `backend/src/test/java/com/financehub/application/exchangerate/ExchangeRateServiceIT.java`:

```java
package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.ExchangeRateRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ExchangeRateServiceIT {

    @Autowired private ExchangeRateService service;
    @Autowired private ExchangeRateRepository repo;

    @Test
    void refresh_once_populates_six_rows() {
        repo.deleteAll();
        service.refreshOnce();
        assertThat(repo.count()).isEqualTo(6);
    }

    @Test
    void snapshot_returns_empty_when_table_empty() {
        repo.deleteAll();
        Optional<ExchangeRateSnapshot> snap = service.snapshot();
        assertThat(snap).isEmpty();
    }

    @Test
    void snapshot_returns_rates_and_latest_fetched_at() {
        repo.deleteAll();
        service.refreshOnce();
        Optional<ExchangeRateSnapshot> snap = service.snapshot();
        assertThat(snap).isPresent();
        assertThat(snap.get().rates()).hasSize(6);
        assertThat(snap.get().rates().get("USD")).isEqualByComparingTo("30.50");
        assertThat(snap.get().fetchedAt()).isNotNull();
    }
}
```

- [ ] **Step 8: Write failure IT (client throws)**

Create `backend/src/test/java/com/financehub/application/exchangerate/ExchangeRateServiceFailureIT.java`:

```java
package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.ExchangeRate;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ExchangeRateServiceFailureIT {

    @Autowired private ExchangeRateService service;
    @Autowired private ExchangeRateRepository repo;

    @MockBean private ExchangeRateClient client;

    @Test
    void fetch_failure_keeps_old_rows() {
        repo.deleteAll();
        OffsetDateTime oldTime = OffsetDateTime.now().minus(2, ChronoUnit.DAYS);
        repo.upsertOne("USD", new BigDecimal("29.00"), oldTime, "CBC");

        when(client.fetchLatest()).thenThrow(new ExchangeRateFetchException("boom"));
        service.refreshOnce();

        ExchangeRate row = repo.findById("USD").orElseThrow();
        assertThat(row.getRateToTwd()).isEqualByComparingTo("29.00");
    }

    @Test
    void fetch_failure_when_table_empty_leaves_it_empty() {
        repo.deleteAll();
        when(client.fetchLatest()).thenThrow(new ExchangeRateFetchException("boom"));
        service.refreshOnce();

        Optional<ExchangeRateSnapshot> snap = service.snapshot();
        assertThat(snap).isEmpty();
    }
}
```

- [ ] **Step 9: Run service ITs — expect PASS**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='ExchangeRateService*IT' test
```
Expected: 5 tests passed.

- [ ] **Step 10: Verify scheduler bean gated off in test**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='ExchangeRateServiceIT#refresh_once_populates_six_rows' test 2>&1 | grep -E "Job|Scheduled|refreshed"
```
Expected: sees "Exchange rates refreshed" from service; does NOT see auto-triggered cron log.

- [ ] **Step 11: Full suite check**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw test
```
Expected: **127/2 pass** (122 + 5 new).

- [ ] **Step 12: Commit**

```bash
git add backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateSnapshot.java \
        backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateService.java \
        backend/src/main/java/com/financehub/application/exchangerate/ExchangeRateRefreshJob.java \
        backend/src/main/java/com/financehub/config/ExchangeRateConfig.java \
        backend/src/main/resources/application.yml \
        backend/src/main/resources/application-test.yml \
        backend/src/test/java/com/financehub/application/exchangerate/ExchangeRateServiceIT.java \
        backend/src/test/java/com/financehub/application/exchangerate/ExchangeRateServiceFailureIT.java
git commit -m "feat(exchange-rate): add refresh service and daily scheduler

Wires ExchangeRateClient by profile (cbc | fake), adds @Scheduled 09:10
Asia/Taipei refresh job, and provides snapshot() for AccountService.
Failures log.warn without disturbing stale values."
```

---

### Task 4: Account API integration (breaking change)

**Files:**
- Modify: `backend/src/main/java/com/financehub/api/account/AccountDtos.java`
- Modify: `backend/src/main/java/com/financehub/application/account/AccountService.java`
- Modify: `backend/src/main/java/com/financehub/api/account/AccountController.java`
- Modify: `backend/src/test/java/com/financehub/api/account/AccountCrudIT.java`
- Test: `backend/src/test/java/com/financehub/api/account/AccountsSummaryIT.java`

**Interfaces:**
- Consumes: `ExchangeRateService.snapshot()`, `SupportedCurrencies.HOME`
- Produces: `GET /api/v1/accounts` returns `AccountsListResponse` (breaking change)

- [ ] **Step 1: Modify `AccountDtos.java`**

Replace file `backend/src/main/java/com/financehub/api/account/AccountDtos.java` with:

```java
package com.financehub.api.account;

import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public final class AccountDtos {

    private AccountDtos() {}

    public record CreateAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            BigDecimal initialBalance
    ) {}

    public record UpdateAccountRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            BigDecimal currentBalance
    ) {}

    public record AccountResponse(
            Long id,
            String name,
            AccountType type,
            String currency,
            BigDecimal currentBalance,
            BigDecimal balanceInTwd,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        public static AccountResponse from(Account a, BigDecimal balanceInTwd) {
            return new AccountResponse(a.getId(), a.getName(), a.getType(), a.getCurrency(),
                    a.getCurrentBalance(), balanceInTwd, a.getCreatedAt(), a.getUpdatedAt());
        }
        public static AccountResponse fromSingle(Account a) {
            // For single-account endpoints (get/create/update): balanceInTwd omitted (null)
            return new AccountResponse(a.getId(), a.getName(), a.getType(), a.getCurrency(),
                    a.getCurrentBalance(), null, a.getCreatedAt(), a.getUpdatedAt());
        }
    }

    public record AccountsListResponse(
            String homeCurrency,
            BigDecimal totalBalanceInTwd,
            OffsetDateTime ratesFetchedAt,
            Long ratesStaleDays,
            List<AccountResponse> accounts
    ) {}
}
```

- [ ] **Step 2a: Create application-layer view record**

Create `backend/src/main/java/com/financehub/application/account/AccountsSummaryView.java`:

```java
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
        List<Account> accounts
) {}
```

- [ ] **Step 2b: Modify `AccountService.java`**

Replace file `backend/src/main/java/com/financehub/application/account/AccountService.java` with:

```java
package com.financehub.application.account;

import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.application.exchangerate.ExchangeRateSnapshot;
import com.financehub.domain.account.Account;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.account.AccountType;
import com.financehub.domain.exchangerate.SupportedCurrencies;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class AccountService {

    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private final AccountRepository accountRepository;
    private final ExchangeRateService exchangeRateService;
    private final Clock clock;

    public AccountService(AccountRepository accountRepository,
                          ExchangeRateService exchangeRateService,
                          Clock clock) {
        this.accountRepository = accountRepository;
        this.exchangeRateService = exchangeRateService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Account> listForUser(Long userId) {
        return accountRepository.findByUserIdOrderByIdAsc(userId);
    }

    @Transactional(readOnly = true)
    public AccountsSummaryView listWithSummary(Long userId) {
        List<Account> accounts = accountRepository.findByUserIdOrderByIdAsc(userId);
        Optional<ExchangeRateSnapshot> snapOpt = exchangeRateService.snapshot();

        Map<Long, BigDecimal> twdByAccount = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        boolean anyNonNullTwd = false;

        for (Account a : accounts) {
            BigDecimal twd = computeBalanceInTwd(a, snapOpt);
            if (twd != null) {
                twdByAccount.put(a.getId(), twd);
                total = total.add(twd);
                anyNonNullTwd = true;
            }
        }

        return new AccountsSummaryView(
                anyNonNullTwd ? total : null,
                snapOpt.map(ExchangeRateSnapshot::fetchedAt).orElse(null),
                snapOpt.map(s -> staleDays(s.fetchedAt().atZone(TAIPEI).toLocalDate())).orElse(null),
                twdByAccount,
                accounts
        );
    }

    private BigDecimal computeBalanceInTwd(Account a, Optional<ExchangeRateSnapshot> snapOpt) {
        if (SupportedCurrencies.HOME.equals(a.getCurrency())) {
            return a.getCurrentBalance();
        }
        if (snapOpt.isEmpty()) return null;
        BigDecimal rate = snapOpt.get().rates().get(a.getCurrency());
        if (rate == null) return null;
        return a.getCurrentBalance().multiply(rate);
    }

    private long staleDays(LocalDate fetchedDate) {
        LocalDate today = LocalDate.now(clock.withZone(TAIPEI));
        return ChronoUnit.DAYS.between(fetchedDate, today);
    }

    @Transactional(readOnly = true)
    public Account getForUser(Long userId, Long accountId) {
        return accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Account not found"));
    }

    @Transactional
    public Account create(Long userId, String name, AccountType type, String currency, BigDecimal initialBalance) {
        Account account = new Account(userId, name, type, currency,
                initialBalance == null ? BigDecimal.ZERO : initialBalance);
        return accountRepository.save(account);
    }

    @Transactional
    public Account update(Long userId, Long accountId, String name, AccountType type, String currency, BigDecimal currentBalance) {
        Account account = getForUser(userId, accountId);
        account.setName(name);
        account.setType(type);
        account.setCurrency(currency);
        if (currentBalance != null) {
            account.setCurrentBalance(currentBalance);
        }
        return account;
    }

    @Transactional
    public void delete(Long userId, Long accountId) {
        Account account = getForUser(userId, accountId);
        accountRepository.delete(account);
    }
}
```

- [ ] **Step 3: Modify `AccountController.java`**

Replace file `backend/src/main/java/com/financehub/api/account/AccountController.java` with:

```java
package com.financehub.api.account;

import com.financehub.application.account.AccountService;
import com.financehub.application.account.AccountsSummaryView;
import com.financehub.domain.account.Account;
import com.financehub.domain.exchangerate.SupportedCurrencies;
import com.financehub.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping
    public AccountDtos.AccountsListResponse list(@AuthenticationPrincipal AuthenticatedUser user) {
        AccountsSummaryView view = accountService.listWithSummary(user.id());
        List<AccountDtos.AccountResponse> items = view.accounts().stream()
                .map(a -> AccountDtos.AccountResponse.from(a, view.balanceInTwdByAccountId().get(a.getId())))
                .toList();
        return new AccountDtos.AccountsListResponse(
                SupportedCurrencies.HOME,
                view.totalBalanceInTwd(),
                view.ratesFetchedAt(),
                view.ratesStaleDays(),
                items);
    }

    @GetMapping("/{id}")
    public AccountDtos.AccountResponse get(@AuthenticationPrincipal AuthenticatedUser user,
                                           @PathVariable Long id) {
        return AccountDtos.AccountResponse.fromSingle(accountService.getForUser(user.id(), id));
    }

    @PostMapping
    public ResponseEntity<AccountDtos.AccountResponse> create(@AuthenticationPrincipal AuthenticatedUser user,
                                                              @Valid @RequestBody AccountDtos.CreateAccountRequest request) {
        Account account = accountService.create(user.id(), request.name(), request.type(),
                request.currency(), request.initialBalance());
        return ResponseEntity.status(201).body(AccountDtos.AccountResponse.fromSingle(account));
    }

    @PutMapping("/{id}")
    public AccountDtos.AccountResponse update(@AuthenticationPrincipal AuthenticatedUser user,
                                              @PathVariable Long id,
                                              @Valid @RequestBody AccountDtos.UpdateAccountRequest request) {
        Account account = accountService.update(user.id(), id, request.name(), request.type(),
                request.currency(), request.currentBalance());
        return AccountDtos.AccountResponse.fromSingle(account);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user,
                                       @PathVariable Long id) {
        accountService.delete(user.id(), id);
        return ResponseEntity.noContent().build();
    }
}
```

- [ ] **Step 4: Update `AccountCrudIT.java` — breaking-change assertions**

Edit `backend/src/test/java/com/financehub/api/account/AccountCrudIT.java`:

**Change 1** — line ~67-70, the list assertion (was `$[0].id`):
```java
        mockMvc.perform(get("/api/v1/accounts")
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homeCurrency").value("TWD"))
                .andExpect(jsonPath("$.accounts[0].id").value(accountId));
```

- [ ] **Step 5: Run AccountCrudIT — expect PASS**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='AccountCrudIT' test
```
Expected: 3 tests passed.

- [ ] **Step 6: Write new summary IT**

Create `backend/src/test/java/com/financehub/api/account/AccountsSummaryIT.java`:

```java
package com.financehub.api.account;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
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
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class AccountsSummaryIT {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ExchangeRateRepository rateRepo;
    @Autowired private ExchangeRateService rateService;

    @BeforeEach
    void resetRates() { rateRepo.deleteAll(); }

    private String registerAndGetToken() throws Exception {
        String email = "summary+" + System.nanoTime() + "@example.com";
        String resp = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email, "name", "T", "password", "Tester1234!"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(resp).get("token").asText();
    }

    private void createAccount(String bearer, String name, String currency, String balance) throws Exception {
        mockMvc.perform(post("/api/v1/accounts")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", name, "type", "SAVING",
                                "currency", currency, "initialBalance", balance))))
                .andExpect(status().isCreated());
    }

    @Test
    void empty_rates_returns_null_summary_and_null_per_account_twd() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "USD 帳戶", "USD", "1000.00");

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homeCurrency").value("TWD"))
                .andExpect(jsonPath("$.totalBalanceInTwd").doesNotExist())
                .andExpect(jsonPath("$.ratesFetchedAt").doesNotExist())
                .andExpect(jsonPath("$.ratesStaleDays").doesNotExist())
                .andExpect(jsonPath("$.accounts[0].balanceInTwd").doesNotExist());
    }

    @Test
    void twd_account_has_balance_in_twd_equal_to_balance_even_without_rates() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD 帳戶", "TWD", "50000.00");

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[0].currency").value("TWD"))
                .andExpect(jsonPath("$.accounts[0].balanceInTwd").value(50000.00))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(50000.00));
    }

    @Test
    void with_rates_multi_currency_accounts_convert_correctly() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        createAccount(bearer, "USD", "USD", "1000.00");
        rateService.refreshOnce();  // fake client: USD=30.50

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[?(@.currency=='TWD')].balanceInTwd").value(10000.00))
                .andExpect(jsonPath("$.accounts[?(@.currency=='USD')].balanceInTwd").value(30500.00))
                .andExpect(jsonPath("$.totalBalanceInTwd").value(40500.00));
    }

    @Test
    void unsupported_currency_gets_null_balance_in_twd_and_is_excluded_from_total() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        createAccount(bearer, "THB", "THB", "1000.00");
        rateService.refreshOnce();

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts[?(@.currency=='THB')].balanceInTwd").doesNotExist())
                .andExpect(jsonPath("$.totalBalanceInTwd").value(10000.00));
    }

    @Test
    void stale_days_reflects_fetched_at_age() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        rateService.refreshOnce();
        OffsetDateTime fiveDaysAgo = OffsetDateTime.now().minus(5, ChronoUnit.DAYS);
        rateRepo.overrideAllFetchedAt(fiveDaysAgo);

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratesStaleDays").value(5));
    }

    @Test
    void fresh_rates_have_stale_days_zero() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        createAccount(bearer, "TWD", "TWD", "10000.00");
        rateService.refreshOnce();

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratesStaleDays").value(0));
    }

    @Test
    void empty_accounts_list_still_returns_valid_response() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();

        mockMvc.perform(get("/api/v1/accounts").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homeCurrency").value("TWD"))
                .andExpect(jsonPath("$.accounts").isArray())
                .andExpect(jsonPath("$.accounts").isEmpty());
    }

    @Test
    void single_account_get_endpoint_returns_no_twd_field_in_body() throws Exception {
        String bearer = "Bearer " + registerAndGetToken();
        String createResp = mockMvc.perform(post("/api/v1/accounts")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "TWD", "type", "SAVING",
                                "currency", "TWD", "initialBalance", "50000.00"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long id = objectMapper.readTree(createResp).get("id").asLong();

        mockMvc.perform(get("/api/v1/accounts/" + id).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceInTwd").doesNotExist());
    }
}
```

- [ ] **Step 7: Run all account IT**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -Dtest='AccountCrudIT,AccountsSummaryIT' test
```
Expected: 3 + 8 = 11 tests passed.

- [ ] **Step 8: Full suite regression**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw test
```
Expected: **135/2 pass** (127 + 8 new). Watch for FK-order regressions from receipt/import ITs — none expected here, but if any pre-existing test fails, STOP and diagnose.

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/financehub/api/account/AccountDtos.java \
        backend/src/main/java/com/financehub/api/account/AccountController.java \
        backend/src/main/java/com/financehub/application/account/AccountService.java \
        backend/src/test/java/com/financehub/api/account/AccountCrudIT.java \
        backend/src/test/java/com/financehub/api/account/AccountsSummaryIT.java
git commit -m "feat(accounts): return TWD summary in list response

GET /api/v1/accounts now returns AccountsListResponse with per-account
balanceInTwd, totalBalanceInTwd, ratesFetchedAt, and ratesStaleDays.
Single-account endpoints (GET/POST/PUT /:id) unchanged. Breaking change:
list response shape changes from array to object."
```

---

### Task 5: Test controller + frontend types/API + non-page consumers

**Files:**
- Create: `backend/src/main/java/com/financehub/api/exchangerate/ExchangeRateTestController.java`
- Modify: `frontend/src/types/account.ts`
- Modify: `frontend/src/api/accounts.ts`
- Modify: `frontend/src/pages/TransactionsPage.tsx`
- Modify: `frontend/src/pages/ReceiptsPage.tsx`
- Modify: `frontend/src/pages/ImportPage.tsx`
- Create: `frontend/src/lib/exchangeRate.ts`
- Create: `frontend/src/lib/exchangeRate.test.ts`

**Interfaces:**
- Consumes: `ExchangeRateService.refreshOnce()`, `ExchangeRateRepository.overrideAllFetchedAt(...)`, `AccountsResponse` shape from T04
- Produces: two POST endpoints under `/api/v1/test/exchange-rates/*`; frontend `AccountsResponse`, `formatBalanceInTwd`, `computeStaleLevel`

- [ ] **Step 1: Create test controller (dual-locked)**

Create `backend/src/main/java/com/financehub/api/exchangerate/ExchangeRateTestController.java`:

```java
package com.financehub.api.exchangerate;

import com.financehub.application.exchangerate.ExchangeRateService;
import com.financehub.domain.exchangerate.ExchangeRateRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

@RestController
@RequestMapping("/api/v1/test/exchange-rates")
@Profile("test")
@ConditionalOnProperty(name = "financehub.exchange-rate.source", havingValue = "fake")
class ExchangeRateTestController {

    private final ExchangeRateService service;
    private final ExchangeRateRepository repo;

    ExchangeRateTestController(ExchangeRateService service, ExchangeRateRepository repo) {
        this.service = service;
        this.repo = repo;
    }

    public record SetFetchedAtRequest(OffsetDateTime fetchedAt) {}

    @PostMapping("/refresh")
    ResponseEntity<Void> refresh() {
        service.refreshOnce();
        return ResponseEntity.ok().build();
    }

    @PostMapping("/set-fetched-at")
    ResponseEntity<Void> setFetchedAt(@RequestBody SetFetchedAtRequest request) {
        int rows = repo.overrideAllFetchedAt(request.fetchedAt());
        if (rows == 0) return ResponseEntity.status(HttpStatus.CONFLICT).build();
        return ResponseEntity.ok().build();
    }
}
```

- [ ] **Step 2: Verify controller wires under test profile only**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw -DskipTests compile
```
Expected: BUILD SUCCESS. (Controller-level IT for it is folded into Task 6 E2E flow.)

- [ ] **Step 3: Modify `frontend/src/types/account.ts`**

Replace file with:

```typescript
export type AccountType = 'CHECKING' | 'SAVING' | 'CREDIT' | 'INVESTMENT' | 'CASH'

export const ACCOUNT_TYPES: AccountType[] = [
  'CHECKING',
  'SAVING',
  'CREDIT',
  'INVESTMENT',
  'CASH',
]

export const ACCOUNT_TYPE_LABEL: Record<AccountType, string> = {
  CHECKING: '支票 / 活存',
  SAVING: '儲蓄',
  CREDIT: '信用卡',
  INVESTMENT: '投資',
  CASH: '現金',
}

export interface Account {
  id: number
  name: string
  type: AccountType
  currency: string
  currentBalance: number
  balanceInTwd: number | null
  createdAt: string
  updatedAt: string
}

export interface AccountInput {
  name: string
  type: AccountType
  currency: string
  currentBalance: number
}

export interface AccountsResponse {
  homeCurrency: 'TWD'
  totalBalanceInTwd: number | null
  ratesFetchedAt: string | null
  ratesStaleDays: number | null
  accounts: Account[]
}
```

- [ ] **Step 4: Modify `frontend/src/api/accounts.ts`**

Replace file with:

```typescript
import { apiClient } from './client'
import type { Account, AccountInput, AccountsResponse } from '@/types/account'

export async function listAccounts(): Promise<AccountsResponse> {
  const { data } = await apiClient.get<AccountsResponse>('/api/v1/accounts')
  return data
}

export async function getAccount(id: number): Promise<Account> {
  const { data } = await apiClient.get<Account>(`/api/v1/accounts/${id}`)
  return data
}

export async function createAccount(body: AccountInput): Promise<Account> {
  const { data } = await apiClient.post<Account>('/api/v1/accounts', body)
  return data
}

export async function updateAccount(id: number, body: AccountInput): Promise<Account> {
  const { data } = await apiClient.put<Account>(`/api/v1/accounts/${id}`, body)
  return data
}

export async function deleteAccount(id: number): Promise<void> {
  await apiClient.delete(`/api/v1/accounts/${id}`)
}
```

- [ ] **Step 5: Create formatting helpers**

Create `frontend/src/lib/exchangeRate.ts`:

```typescript
export type StaleLevel = 'empty' | 'ok' | 'warn' | 'error'

const TWD_FORMATTER = new Intl.NumberFormat('zh-TW', {
  style: 'currency',
  currency: 'TWD',
  maximumFractionDigits: 0,
})

export function formatBalanceInTwd(value: number | null): string {
  if (value == null) return '無匯率'
  return `≈ ${TWD_FORMATTER.format(value)}`
}

export function formatTotalTwd(value: number | null): string {
  if (value == null) return '—'
  return TWD_FORMATTER.format(value)
}

export function computeStaleLevel(days: number | null): StaleLevel {
  if (days == null) return 'empty'
  if (days >= 7) return 'error'
  if (days >= 3) return 'warn'
  return 'ok'
}
```

- [ ] **Step 6: Create vitest for helpers**

Create `frontend/src/lib/exchangeRate.test.ts`:

```typescript
import { describe, it, expect } from 'vitest'
import { formatBalanceInTwd, formatTotalTwd, computeStaleLevel } from './exchangeRate'

describe('formatBalanceInTwd', () => {
  it('returns 無匯率 for null', () => {
    expect(formatBalanceInTwd(null)).toBe('無匯率')
  })
  it('formats value with ≈ prefix and TWD currency, no decimals', () => {
    const s = formatBalanceInTwd(91500)
    expect(s.startsWith('≈')).toBe(true)
    expect(s).toContain('91,500')
    expect(s).not.toContain('.00')
  })
})

describe('formatTotalTwd', () => {
  it('returns em-dash for null', () => {
    expect(formatTotalTwd(null)).toBe('—')
  })
  it('formats numeric total with currency', () => {
    const s = formatTotalTwd(1234567)
    expect(s).toContain('1,234,567')
  })
})

describe('computeStaleLevel', () => {
  it('null → empty', () => { expect(computeStaleLevel(null)).toBe('empty') })
  it('0 → ok', () => { expect(computeStaleLevel(0)).toBe('ok') })
  it('2 → ok', () => { expect(computeStaleLevel(2)).toBe('ok') })
  it('3 → warn', () => { expect(computeStaleLevel(3)).toBe('warn') })
  it('6 → warn', () => { expect(computeStaleLevel(6)).toBe('warn') })
  it('7 → error', () => { expect(computeStaleLevel(7)).toBe('error') })
  it('42 → error', () => { expect(computeStaleLevel(42)).toBe('error') })
})
```

- [ ] **Step 7: Run vitest — expect PASS**

```bash
cd frontend
env -u NODE_OPTIONS npm run test -- --run src/lib/exchangeRate.test.ts
```
Expected: all tests pass.

- [ ] **Step 8: Fix `TransactionsPage.tsx` consumer**

Edit `frontend/src/pages/TransactionsPage.tsx`. Find where `useQuery({ queryFn: listAccounts })` is used (around line 89), find where the query result is spread as an array (something like `const accounts = accountsQ.data ?? []`), and adjust to `accountsQ.data?.accounts ?? []`.

Concrete pattern to replace with:
```tsx
  const accountsQ = useQuery({
    queryKey: ['accounts'],
    queryFn: listAccounts,
  })
  const accounts = accountsQ.data?.accounts ?? []
```

Then find any use of `accountsQ.data` further down that assumed array — change to `accounts`.

- [ ] **Step 9: Fix `ReceiptsPage.tsx` consumer**

Edit `frontend/src/pages/ReceiptsPage.tsx`. Line 42 currently:
```tsx
const accountsQ = useQuery({ queryKey: ['accounts'], queryFn: listAccounts })
```

Line 129 currently:
```tsx
if (accountsQ.isSuccess && (accountsQ.data?.length ?? 0) === 0) {
```

Change line 129 to:
```tsx
if (accountsQ.isSuccess && (accountsQ.data?.accounts?.length ?? 0) === 0) {
```

Line 159 currently:
```tsx
accounts={accountsQ.data ?? []}
```

Change to:
```tsx
accounts={accountsQ.data?.accounts ?? []}
```

- [ ] **Step 10: Fix `ImportPage.tsx` consumer**

Edit `frontend/src/pages/ImportPage.tsx`. Find all references to `accountsQ.data` (search for `accountsQ`). Apply same pattern as steps 8-9. If there's no `.length ?? 0` pattern but only a passthrough to a child component's `accounts` prop, change:
```tsx
accounts={accountsQ.data ?? []}
```
to:
```tsx
accounts={accountsQ.data?.accounts ?? []}
```

- [ ] **Step 11: Run frontend build + typecheck**

```bash
cd frontend
env -u NODE_OPTIONS npm run typecheck
env -u NODE_OPTIONS npm run lint
```
Expected: no errors. If typecheck flags remaining Array-shape assumptions in AccountsPage.tsx (which Task 6 will address), leave those — but no other page should have errors.

**If AccountsPage.tsx typecheck errors block progress:** apply a minimal shim just in this task: temporarily wrap the `useQuery`'s `data` as `data?.accounts ?? []` on line 48 in the same style as ReceiptsPage. Task 6 will replace this with the full UI.

- [ ] **Step 12: Run vitest full suite**

```bash
cd frontend
env -u NODE_OPTIONS npm run test -- --run
```
Expected: all frontend tests pass.

- [ ] **Step 13: Commit**

```bash
git add backend/src/main/java/com/financehub/api/exchangerate/ExchangeRateTestController.java \
        frontend/src/types/account.ts \
        frontend/src/api/accounts.ts \
        frontend/src/lib/exchangeRate.ts \
        frontend/src/lib/exchangeRate.test.ts \
        frontend/src/pages/TransactionsPage.tsx \
        frontend/src/pages/ReceiptsPage.tsx \
        frontend/src/pages/ImportPage.tsx \
        frontend/src/pages/AccountsPage.tsx
git commit -m "feat(exchange-rate): add test controller and wire frontend types

Adds dual-gated /api/v1/test/exchange-rates/{refresh,set-fetched-at} for
E2E control. Updates frontend Account and AccountsResponse types, moves
list callers from array to object shape, and adds formatBalanceInTwd /
computeStaleLevel helpers with vitest coverage."
```

---

### Task 6: AccountsPage UI + E2E + docs

**Files:**
- Modify: `frontend/src/pages/AccountsPage.tsx` (add 3 UI sections)
- Modify: `docs-site/docs/api-reference/accounts.md`
- Modify: `docs-site/docs/changelog.md`
- E2E: run 4 Playwright MCP scenarios (no test-file commit; manual E2E)

**Interfaces:**
- Consumes: `AccountsResponse` shape, `formatBalanceInTwd`, `formatTotalTwd`, `computeStaleLevel`
- Produces: fully-rendered accounts UI with total card + stale banner + per-row conversion

- [ ] **Step 1: Rewrite `AccountsPage.tsx`**

Replace `frontend/src/pages/AccountsPage.tsx` with:

```tsx
import { useState } from 'react'
import {
  Alert,
  Button,
  Card,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Select,
  Space,
  Statistic,
  Table,
  Tag,
  Typography,
  message,
} from 'antd'
import { PlusOutlined, EditOutlined, DeleteOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { ColumnsType } from 'antd/es/table'
import {
  createAccount,
  deleteAccount,
  listAccounts,
  updateAccount,
} from '@/api/accounts'
import {
  ACCOUNT_TYPES,
  ACCOUNT_TYPE_LABEL,
} from '@/types/account'
import type { Account, AccountInput, AccountType } from '@/types/account'
import {
  formatBalanceInTwd,
  formatTotalTwd,
  computeStaleLevel,
} from '@/lib/exchangeRate'

const { Title, Text } = Typography

const typeColor: Record<AccountType, string> = {
  CHECKING: 'blue',
  SAVING: 'green',
  CREDIT: 'volcano',
  INVESTMENT: 'purple',
  CASH: 'gold',
}

function StaleBanner({ days }: { days: number | null }) {
  const level = computeStaleLevel(days)
  if (level === 'ok') return null
  if (level === 'empty') {
    return (
      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        message="匯率資料尚未就緒,外幣帳戶未顯示 TWD 換算"
        data-testid="rates-banner-empty"
      />
    )
  }
  if (level === 'warn') {
    return (
      <Alert
        type="warning"
        showIcon
        style={{ marginBottom: 16 }}
        message={`匯率資料已過期 ${days} 天,換算金額僅供參考`}
        data-testid="rates-banner-warn"
      />
    )
  }
  return (
    <Alert
      type="error"
      showIcon
      style={{ marginBottom: 16 }}
      message={`匯率資料已過期 ${days} 天,請聯絡管理員`}
      data-testid="rates-banner-error"
    />
  )
}

export function AccountsPage() {
  const qc = useQueryClient()
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Account | null>(null)
  const [form] = Form.useForm<AccountInput>()

  const { data, isLoading } = useQuery({
    queryKey: ['accounts'],
    queryFn: listAccounts,
  })
  const accounts = data?.accounts ?? []
  const totalBalanceInTwd = data?.totalBalanceInTwd ?? null
  const ratesFetchedAt = data?.ratesFetchedAt ?? null
  const ratesStaleDays = data?.ratesStaleDays ?? null
  const notCountedCount = accounts.filter(
    (a) => a.currency !== 'TWD' && a.balanceInTwd == null,
  ).length

  const createMutation = useMutation({
    mutationFn: createAccount,
    onSuccess: () => {
      message.success('帳戶已新增')
      qc.invalidateQueries({ queryKey: ['accounts'] })
      closeModal()
    },
    onError: () => message.error('新增失敗'),
  })

  const updateMutation = useMutation({
    mutationFn: (vars: { id: number; body: AccountInput }) =>
      updateAccount(vars.id, vars.body),
    onSuccess: () => {
      message.success('帳戶已更新')
      qc.invalidateQueries({ queryKey: ['accounts'] })
      closeModal()
    },
    onError: () => message.error('更新失敗'),
  })

  const deleteMutation = useMutation({
    mutationFn: deleteAccount,
    onSuccess: () => {
      message.success('帳戶已刪除')
      qc.invalidateQueries({ queryKey: ['accounts'] })
    },
    onError: () => message.error('刪除失敗'),
  })

  const openCreate = () => {
    setEditing(null)
    form.resetFields()
    form.setFieldsValue({ type: 'SAVING', currency: 'TWD', currentBalance: 0 })
    setOpen(true)
  }

  const openEdit = (a: Account) => {
    setEditing(a)
    form.setFieldsValue({
      name: a.name,
      type: a.type,
      currency: a.currency,
      currentBalance: a.currentBalance,
    })
    setOpen(true)
  }

  const closeModal = () => {
    setOpen(false)
    setEditing(null)
    form.resetFields()
  }

  const onSubmit = async () => {
    const values = await form.validateFields()
    if (editing) {
      updateMutation.mutate({ id: editing.id, body: values })
    } else {
      createMutation.mutate(values)
    }
  }

  const columns: ColumnsType<Account> = [
    { title: '名稱', dataIndex: 'name', key: 'name' },
    {
      title: '類型',
      dataIndex: 'type',
      key: 'type',
      render: (t: AccountType) => (
        <Tag color={typeColor[t]}>{ACCOUNT_TYPE_LABEL[t]}</Tag>
      ),
    },
    { title: '幣別', dataIndex: 'currency', key: 'currency', width: 80 },
    {
      title: '當前餘額',
      dataIndex: 'currentBalance',
      key: 'currentBalance',
      align: 'right',
      render: (v: number) =>
        v.toLocaleString(undefined, { minimumFractionDigits: 2 }),
    },
    {
      title: 'TWD 換算',
      key: 'balanceInTwd',
      align: 'right',
      render: (_, record) =>
        record.currency === 'TWD' ? (
          <Text type="secondary">—</Text>
        ) : record.balanceInTwd == null ? (
          <Text type="secondary" data-testid={`no-rate-${record.id}`}>
            無匯率
          </Text>
        ) : (
          <span data-testid={`twd-${record.id}`}>
            {formatBalanceInTwd(record.balanceInTwd)}
          </span>
        ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 160,
      render: (_, record) => (
        <Space>
          <Button
            type="link"
            icon={<EditOutlined />}
            onClick={() => openEdit(record)}
          >
            編輯
          </Button>
          <Popconfirm
            title="確定刪除？"
            okText="刪除"
            cancelText="取消"
            okButtonProps={{ danger: true }}
            onConfirm={() => deleteMutation.mutate(record.id)}
          >
            <Button type="link" danger icon={<DeleteOutlined />}>
              刪除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  return (
    <Card>
      <Space
        style={{ width: '100%', justifyContent: 'space-between', marginBottom: 16 }}
      >
        <Title level={3} style={{ margin: 0 }}>
          帳戶
        </Title>
        <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
          新增帳戶
        </Button>
      </Space>

      <Card size="small" style={{ marginBottom: 16 }} data-testid="totals-card">
        <Space size="large" wrap>
          <Statistic
            title="總資產(TWD 換算)"
            value={formatTotalTwd(totalBalanceInTwd)}
            valueStyle={{ fontSize: 24 }}
          />
          <Statistic
            title="匯率抓取時間"
            value={
              ratesFetchedAt
                ? new Date(ratesFetchedAt).toLocaleString('zh-TW', {
                    dateStyle: 'medium',
                    timeStyle: 'short',
                  })
                : '—'
            }
            valueStyle={{ fontSize: 14 }}
          />
        </Space>
        {notCountedCount > 0 && (
          <div style={{ marginTop: 8 }}>
            <Text type="secondary" data-testid="not-counted">
              ({notCountedCount} 個帳戶未計入)
            </Text>
          </div>
        )}
      </Card>

      <StaleBanner days={ratesStaleDays} />

      <Table
        rowKey="id"
        columns={columns}
        dataSource={accounts}
        loading={isLoading}
        pagination={false}
      />

      <Modal
        title={editing ? '編輯帳戶' : '新增帳戶'}
        open={open}
        onCancel={closeModal}
        onOk={onSubmit}
        confirmLoading={createMutation.isPending || updateMutation.isPending}
        okText="儲存"
        cancelText="取消"
        destroyOnHidden
      >
        <Form<AccountInput> form={form} layout="vertical">
          <Form.Item
            name="name"
            label="名稱"
            rules={[{ required: true, message: '請輸入名稱' }]}
          >
            <Input placeholder="例：玉山活存" />
          </Form.Item>
          <Form.Item name="type" label="類型" rules={[{ required: true }]}>
            <Select
              options={ACCOUNT_TYPES.map((t) => ({
                value: t,
                label: ACCOUNT_TYPE_LABEL[t],
              }))}
            />
          </Form.Item>
          <Form.Item
            name="currency"
            label="幣別"
            rules={[
              { required: true, message: '請輸入幣別' },
              { len: 3, message: '須為 3 字 ISO 代碼' },
            ]}
          >
            <Input maxLength={3} style={{ textTransform: 'uppercase' }} />
          </Form.Item>
          <Form.Item
            name="currentBalance"
            label="當前餘額"
            rules={[{ required: true, message: '請輸入餘額' }]}
          >
            <InputNumber style={{ width: '100%' }} precision={2} />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}
```

- [ ] **Step 2: Run typecheck + build**

```bash
cd frontend
env -u NODE_OPTIONS npm run typecheck
env -u NODE_OPTIONS npm run lint
env -u NODE_OPTIONS npm run build
```
Expected: all pass. Note new bundle size for AccountsPage in output.

- [ ] **Step 3: Update `docs-site/docs/api-reference/accounts.md`**

Locate the `GET /accounts` section and replace the response schema block with the new shape. Read the existing file first to preserve formatting:

```bash
cat docs-site/docs/api-reference/accounts.md | head -60
```

Update the `## 列出帳戶` (or equivalent list section) to describe the object response shape:

```markdown
## 列出帳戶

`GET /accounts` — 回登入者所有帳戶,含 TWD 換算彙總

回應 `200`:

\`\`\`json
{
  "homeCurrency": "TWD",
  "totalBalanceInTwd": "191500.00",
  "ratesFetchedAt": "2026-07-10T09:10:00Z",
  "ratesStaleDays": 0,
  "accounts": [
    {
      "id": 1, "name": "台幣帳戶", "type": "SAVING", "currency": "TWD",
      "currentBalance": "100000.00", "balanceInTwd": "100000.00",
      "createdAt": "...", "updatedAt": "..."
    },
    {
      "id": 2, "name": "美股券商", "type": "INVESTMENT", "currency": "USD",
      "currentBalance": "3000.00", "balanceInTwd": "91500.00",
      "createdAt": "...", "updatedAt": "..."
    }
  ]
}
\`\`\`

**欄位語意:**

| 欄位 | 型別 | 說明 |
|---|---|---|
| `homeCurrency` | string | 恆為 `"TWD"` |
| `totalBalanceInTwd` | string / null | `accounts[].balanceInTwd` 加總 (跳過 null);全 null 為 `null` |
| `ratesFetchedAt` | ISO-8601 / null | 最新一次匯率抓取時間;首次部署前為 `null` |
| `ratesStaleDays` | integer / null | 依 Asia/Taipei 時區計算;`null` = 尚未抓過 |
| `accounts[].balanceInTwd` | string / null | 匯率缺(該幣別不在 USD/JPY/HKD/EUR/CNY/GBP 或表全空)為 `null`;TWD 幣別則等於 currentBalance |

**Breaking change from 0.5.x:** 回應由陣列改為含 summary 的物件;`accounts` 欄位承接原陣列內容並多帶一欄 `balanceInTwd`。
```

- [ ] **Step 4: Update `docs-site/docs/changelog.md`**

Prepend under `# 變更紀錄` heading, above the existing `## [Unreleased] — Sprint 4 收據 OCR` section, add:

```markdown
## [Unreleased] — Sprint 5A 匯率整合

### 新增

- **匯率彙總**:帳戶列表頁顯示每個帳戶 TWD 換算 + 頁面頂端「總資產(TWD 換算)」
- 6 個支援幣別:USD、JPY、HKD、EUR、CNY、GBP(對 TWD)
- 每日 09:10 (Asia/Taipei) 自動抓央行 / 台銀牌告匯率
- 過期匯率三級 banner:0-2 天不顯示、3-6 天黃色、7+ 天紅色、尚未就緒藍色
- 未支援幣別(如 THB)在列表顯示「無匯率」,不計入總資產

### 變更

- **Breaking**:`GET /api/v1/accounts` 回應由 array 改為 `{homeCurrency, totalBalanceInTwd, ratesFetchedAt, ratesStaleDays, accounts[]}` 物件
- `Account.balanceInTwd` 新欄位:匯率可用時填 TWD 換算,否則 null;TWD 帳戶等於 currentBalance

### 測試

- 後端 IT:108 → **~135 全綠**;新增 `ExchangeRateRepositoryIT`、`ExchangeRateServiceIT`、`ExchangeRateServiceFailureIT`、`CbcExchangeRateClientIT`(WireMock)、`AccountsSummaryIT`
- 後端單元:`CbcCsvParserTest` 6 案
- 前端 vitest:`exchangeRate.test.ts` 7 案
- E2E:Playwright MCP 加 4 案(有匯率、清空、5 天前、僅 TWD 帳戶)

```

Then locate the roadmap table at the bottom of the file. Change row `0.6.0 | S5 | 公開 API(匯率 / 股價)| 2 週` to two rows:
```markdown
| 0.6.0 | S5A | 公開 API — 匯率 | 1 週 |
| 0.6.1 | S5B | 公開 API — 股價 | 2 週 |
```

- [ ] **Step 5: E2E Scenario 1 — 有匯率 + 多幣別帳戶**

Preconditions:
- Backend running on `localhost:8080` with `SPRING_PROFILES_ACTIVE=test` and `financehub.exchange-rate.source=fake`
- Frontend `npm run dev` on default port
- New user registered; created a TWD account (100000) and a USD account (3000)

Steps via Playwright MCP:
1. Navigate to `/accounts`
2. Before assertions, POST `/api/v1/test/exchange-rates/refresh` (fake client populates 6 rates)
3. Refresh page

Assertions:
- `[data-testid="totals-card"]` contains "NT$" and a number ≥ 190000 (100000 + 3000×30.50 = 191500)
- `[data-testid^="twd-"]` element present for USD row containing "NT$91,500"
- No banner element visible (`rates-banner-*`)

- [ ] **Step 6: E2E Scenario 2 — 清空匯率**

Steps:
1. From Scenario 1 state, use `curl` or Playwright fetch to POST `/api/v1/accounts` DELETE all rates via direct SQL (or precondition: fresh Testcontainers snapshot). Simpler: call a test-only endpoint or restart backend with `EXCHANGE_RATE_SOURCE=fake` and skip refresh.
2. Alternative:from a fresh Testcontainers snapshot, do NOT call `/refresh` before opening `/accounts`.

Assertions:
- `[data-testid="rates-banner-empty"]` visible with text "匯率資料尚未就緒"
- USD row shows `[data-testid="no-rate-N"]` element with text "無匯率"
- `[data-testid="totals-card"]` contains "—" for total (formatTotalTwd(null))

- [ ] **Step 7: E2E Scenario 3 — 5 天前**

Steps:
1. From Scenario 1 state (rates loaded), POST `/api/v1/test/exchange-rates/set-fetched-at` with body `{"fetchedAt": "<ISO of now - 5 days>"}`
2. Refresh `/accounts`

Assertions:
- `[data-testid="rates-banner-warn"]` visible
- Banner text contains "已過期 5 天"
- USD row still shows `≈ NT$` (rate values unchanged, only fetched_at moved)

- [ ] **Step 8: E2E Scenario 4 — 只有 TWD 帳戶**

Steps:
1. New user, create ONE TWD account (50000), no USD/JPY etc.
2. Ensure rates refreshed
3. Navigate to `/accounts`

Assertions:
- Total card shows "NT$50,000"
- No banner shown (`rates-banner-*` absent)
- TWD row's "TWD 換算" column shows `—` (dash), not "≈"

- [ ] **Step 9: Playwright MCP full-suite regression check**

Re-run any pre-existing Playwright MCP scenarios for accounts / transactions / imports / receipts to confirm nothing regressed from the response-shape change.

Manually verify by opening dev tools Network tab on `/accounts` and confirming the shape matches spec.

- [ ] **Step 10: Full backend suite one more time**

```bash
cd backend
JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH ./mvnw test
```
Expected: **135/2 pass**, all green.

- [ ] **Step 11: Commit**

```bash
git add frontend/src/pages/AccountsPage.tsx \
        docs-site/docs/api-reference/accounts.md \
        docs-site/docs/changelog.md
git commit -m "feat(accounts): display TWD conversion and stale banner

AccountsPage now shows total-assets card (TWD equivalent + fetch time),
per-account TWD conversion column, and tri-level stale banner (blue for
not-ready, yellow ≥3 days, red ≥7 days). Docs updated with new response
schema and Sprint 5A changelog entry."
```

---

## Self-Review Summary (author-run)

1. **Spec coverage check** — every spec section maps to at least one task:
   - Spec § 1 目標/非目標 → constraints in every task
   - Spec § 2 架構 → tasks 1-5 collectively
   - Spec § 3 schema → T01
   - Spec § 4 API → T04
   - Spec § 5 抓取 → T02
   - Spec § 6 排程 + 降級 + staleness → T03 (scheduler) + T04 (staleness calc)
   - Spec § 7 前端 UX → T05 (helpers) + T06 (UI)
   - Spec § 8 錯誤處理 → T03 (log warn/error) + T04 (null handling)
   - Spec § 9 測試 → distributed across all tasks
   - Spec § 10 Global Constraints → header block above
   - Spec § 11 交付 → T06 (docs + roadmap update)

2. **Placeholder scan** — none found; every step has runnable code / commands.

3. **Type consistency**:
   - `Map<String, BigDecimal>` return of `fetchLatest()` — same in T02 interface, T02 CBC impl, T02 Fake impl, T03 service consumer
   - `ExchangeRateSnapshot(rates, fetchedAt)` — same field names in T03 record + T04 consumer
   - `AccountsListResponse(homeCurrency, totalBalanceInTwd, ratesFetchedAt, ratesStaleDays, accounts)` — same order in T04 record, T04 IT assertions, T05 TypeScript interface, T06 UI consumers
   - `computeStaleLevel` thresholds `null|0-2|3-6|7+` — consistent in T05 helper + T06 banner render + spec § 7

---

## Global Notes for Implementers

- **All backend Maven commands** must be prefixed with `JAVA_HOME=/opt/homebrew/opt/openjdk@21 PATH=/opt/homebrew/opt/openjdk@21/bin:$PATH` (system Java is 17, project needs 21). If `./mvnw` still fails with "release version 21 not supported", check `java -version` — user has Zulu 17 as default.
- **All frontend npm commands** must be prefixed with `env -u NODE_OPTIONS` due to a stale VS Code NODE_OPTIONS env issue on this machine.
- **Do NOT read/print `.env` or JWT secret** at any point; if any test needs a secret, use the config default already in `application.yml`.
- **Do NOT push** the branch or open a PR without explicit user request. When all 6 tasks land, tell the user; they'll trigger `push and open PR`.

---

*Plan by Claude Opus 4.7 · 2026-07-11*
