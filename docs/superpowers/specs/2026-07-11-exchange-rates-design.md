# Sprint 5A: 匯率整合設計 (Exchange Rates)

> **狀態**:設計已核可 → 待寫 implementation plan
> **範圍**:Sprint 5 拆分後的第一段 (5A)。5B (股價 / 投資組合) 為獨立 spec,不在本文件範圍。

---

## 1. 目標與非目標

**目標:**

- 讓多幣別帳戶餘額可在帳戶列表頁顯示 TWD 換算金額
- 每日自動抓取央行 (或台銀) 牌告匯率,失敗以舊值降級
- 系統本位幣硬編碼 TWD (不開放使用者設定)
- 支援 6 個主要幣別 vs TWD:`USD`、`JPY`、`HKD`、`EUR`、`CNY`、`GBP`
- 建立可重用的「外部 API 抓取 + 降級快取」基礎,為 Sprint 5B 股價整合鋪路

**非目標 (明確排除):**

- 不記歷史匯率 (只保留最新值,舊值被 upsert 覆蓋)
- 不儲存交易發生當下的匯率快照 (transaction 表不動)
- 不做投資組合、持股、股價 (5B 主題)
- 不做 Dashboard 頁 (Sprint 6 主題)
- 不做使用者可設定的本位幣
- 不做管理員手動觸發 refresh 端點
- 不做 email / slack 匯率抓取失敗警報

---

## 2. 架構總覽

```
┌─────────────────────────────────────────────────────────────┐
│  Frontend (React)                                            │
│  AccountsPage.tsx                                            │
│   ├─ 每列: balance + "≈ NT$X" (後端算好)                   │
│   ├─ 頂端: 總資產 NT$X + 匯率抓取時間                       │
│   └─ 若 stale > 3 天: 黃/紅色 Alert banner                  │
└──────────────────────┬──────────────────────────────────────┘
                       │ GET /api/v1/accounts
                       ▼
┌─────────────────────────────────────────────────────────────┐
│  Backend (Spring Boot)                                       │
│                                                              │
│  AccountController → AccountService.listWithSummary(userId)  │
│                          │                                   │
│                          ├─→ AccountRepository (原本就有)   │
│                          └─→ ExchangeRateService.snapshot()  │
│                                     │                        │
│                                     ▼                        │
│                              ExchangeRateRepository          │
│                              (exchange_rates 表)             │
│                                                              │
│  ExchangeRateRefreshJob (@Scheduled 09:10 Asia/Taipei)       │
│         │                                                    │
│         └─→ ExchangeRateClient (interface)                   │
│              ├─ CbcExchangeRateClient (@Profile !test)      │
│              │    → HTTP GET 央行 CSV → 解析 → 6 rates      │
│              └─ FakeExchangeRateClient (@Profile test +      │
│                                        source=fake)          │
│                   → 回固定 map                               │
└─────────────────────────────────────────────────────────────┘
```

**元件責任:**

| 元件 | 責任 | 不做的事 |
|---|---|---|
| `ExchangeRateClient` (interface) | 抓 6 幣別 → 回 `Map<currency, rate>` | 不寫 DB、不管排程 |
| `CbcExchangeRateClient` | HTTP + Big5 解碼 + CSV 解析 | 不 retry、不 log warn |
| `FakeExchangeRateClient` | 回固定值 | test profile 專用 |
| `ExchangeRateRepository` | CRUD `exchange_rates` | 不管抓取、不管換算 |
| `ExchangeRateService` | 排程呼叫 client + upsert + 失敗處理 + 提供 `snapshot()` API 給 AccountService | 不直接算 balance |
| `ExchangeRateRefreshJob` | `@Scheduled` 薄殼 | 除了呼 service 什麼都不做 |
| `AccountService` (改) | 讀 snapshot 幫每筆 account 附上 `balanceInTwd` + 算 total | 不管匯率如何來 |

**新增檔案:**

- Backend: 8 個 (client interface、cbc impl、fake impl、CSV parser、service、job、repository、entity、migration V6)
- Frontend: 改 2 個 (`AccountsPage.tsx`、`types/account.ts`)、`api/accounts.ts` 改型別

---

## 3. 資料庫 Schema (V6 migration)

```sql
-- V6__exchange_rates.sql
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

**決策 & 理由:**

| 決策 | 理由 |
|---|---|
| `currency` 當 PK (6 rows 上限) | Upsert 語意天然:`ON CONFLICT (currency) DO UPDATE` |
| 不存 TWD 自己那筆 | TWD → TWD 恆等於 1;`AccountService` 用三元判斷,少一 row 更誠實 |
| `NUMERIC(20, 8)` | JPY 對 TWD ≈ 0.216xx,USD 對 TWD ≈ 30.xxx;20 位總長遠超實務需求 |
| `rate_to_twd` 命名 | 讓公式 `twd = amount * rate_to_twd` 一眼看懂方向 |
| `fetched_at TIMESTAMPTZ` | 一次抓 6 筆共用同一 timestamp;前端據此算「幾天前」 |
| `source` 欄位 | 便於未來加第三方 fallback 時追蹤資料來源 |
| 不加 `updated_at` | `fetched_at` 已足 |
| 不加索引 | 6 rows,全表掃描比 index seek 快 |
| 不 seed 初始資料 | 空表 = 「還沒抓過」的合法狀態,前端顯示藍色 banner |

---

## 4. API 表面

**唯一改動:`GET /api/v1/accounts` 回應結構升級 (breaking change)。**

不新增任何端點。

### Before (現況)

```json
[
  {"id": 1, "name": "台幣帳戶", "currency": "TWD", "balance": "100000.00", ...},
  {"id": 2, "name": "美股券商", "currency": "USD", "balance": "3000.00", ...}
]
```

### After

```json
{
  "homeCurrency": "TWD",
  "totalBalanceInTwd": "191500.00",
  "ratesFetchedAt": "2026-07-10T09:10:00Z",
  "ratesStaleDays": 0,
  "accounts": [
    {
      "id": 1, "name": "台幣帳戶", "currency": "TWD",
      "balance": "100000.00", "balanceInTwd": "100000.00",
      "createdAt": "...", "updatedAt": "..."
    },
    {
      "id": 2, "name": "美股券商", "currency": "USD",
      "balance": "3000.00", "balanceInTwd": "91500.00",
      "createdAt": "...", "updatedAt": "..."
    }
  ]
}
```

### 欄位語意

| 欄位 | 型別 | 說明 |
|---|---|---|
| `homeCurrency` | string | 恆為 `"TWD"` |
| `totalBalanceInTwd` | string / null | `accounts[].balanceInTwd` 加總 (跳過 null);全 null 為 `null` |
| `ratesFetchedAt` | ISO-8601 string / null | 最新一次成功抓取時間;表全空為 `null` |
| `ratesStaleDays` | integer / null | 依 `fetched_at` 的 Asia/Taipei 日期與 today 算天數;表全空為 `null` |
| `accounts[].balanceInTwd` | string / null | 該帳戶當下匯率換算;該幣別 rate 缺為 `null`;若 currency=TWD 則等於 balance |

### Breaking change 處理

- 此 API 目前未對外公開、無版本相容需求
- 前端 (`types/account.ts` + `AccountsPage.tsx` + 3 個消費頁) 在同一 PR 一起改
- IT `AccountControllerIT` 既有 9 案改為斷言新結構

### 不做的其他端點

- `GET /api/v1/exchange-rates` — 前端不會單獨取用匯率
- `POST /api/v1/admin/exchange-rates/refresh` — 排程夠用
- `GET /api/v1/accounts/summary` — 合成一個 response 保證一致性、少一 round trip

---

## 5. 抓取邏輯

### Client 介面

```java
public interface ExchangeRateClient {
    /**
     * @return map of exactly 6 target currencies → rate_to_twd (positive BigDecimal)
     * @throws ExchangeRateFetchException on network / parse / missing-currency errors
     */
    Map<String, BigDecimal> fetchLatest();
}
```

### `CbcExchangeRateClient` (@Profile("!test"))

- 用 Spring `RestClient` (Spring 6.1+ 內建) HTTP GET
- URL 走 config: `financehub.exchange-rate.cbc.url` (**不 hard-code**,測試可注入 WireMock URL)
- **編碼處理**:CSV 為 Big5 → 讀 body bytes 後 `new String(bytes, Charset.forName("Big5"))`
- **解析**:用 Apache Commons CSV (Sprint 3 匯入已引入 dep,直接沿用)
  - 讀第 1 row 找欄位索引 `即期匯率-本行買入`
  - 從第 2 row 起,若 `幣別` 欄位開頭匹配 `USD|JPY|HKD|EUR|CNY|GBP` (`Set<String> TARGET`),就取值
- **rate 語意:即期買入** — 「餘額換算成 TWD」= 假想此刻用戶把外幣賣給銀行拿 TWD → 用「即期本行買入」最貼合
- 若央行 CSV 該欄為 `-` (週末 / 停牌) → 拋 `ExchangeRateFetchException("rate missing for USD")`
- **完整性檢查**:回傳 map size 必須 == 6;缺任何一個就整批拋錯 (絕不部分寫入)

### `FakeExchangeRateClient` (雙鎖 gate)

沿用 Sprint 4 fake OCR 已驗證的 pattern:

```java
@Component
@Profile("test")
@ConditionalOnProperty(name = "financehub.exchange-rate.source", havingValue = "fake")
class FakeExchangeRateClient implements ExchangeRateClient {
    @Override public Map<String, BigDecimal> fetchLatest() {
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

### 測試專用 controller

`ExchangeRateTestController` — 兩個 endpoint,供 IT / E2E 控制匯率狀態:

```
POST /api/v1/test/exchange-rates/refresh
  → 立刻呼叫 service.refreshOnce()(不等排程)
  → 200 空 body

POST /api/v1/test/exchange-rates/set-fetched-at
  Body: {"fetchedAt": "2026-07-06T09:10:00Z"}
  → 更新既有 rows 的 fetched_at 欄位(不動 rate 值)
  → 用於 E2E 測 stale banner (例:設 5 天前 → 驗黃色 banner)
  → 若表全空回 409 conflict
```

- 同樣雙鎖 (`@Profile("test")` + `@ConditionalOnProperty(name="financehub.exchange-rate.source", havingValue="fake")`)
- 沿用 Sprint 4 fake OCR test controller 的 pattern
- IT 內部測試若可直接 autowire repository,優先直接呼叫 repo,不必走此 controller;此 controller 主要為 E2E 而生

### 錯誤類型

```java
public class ExchangeRateFetchException extends RuntimeException {
    // 只在 CbcExchangeRateClient / caller 內部流通,不對外 API expose
}
```

### 依賴

- **不新增** Maven dep (Commons CSV 已在 Sprint 3 引入)
- Spring `RestClient` 已內建於 spring-web 6.1+ (Boot 3.3.4 附帶)
- WireMock dep 為 test scope (見 § 8)

---

## 6. 排程、降級、staleness 計算

### `ExchangeRateRefreshJob`

```java
@Component
@ConditionalOnProperty(name = "financehub.exchange-rate.scheduler",
                       havingValue = "true", matchIfMissing = true)
class ExchangeRateRefreshJob {
    private final ExchangeRateService service;
    // ctor …

    @Scheduled(cron = "0 10 9 * * *", zone = "Asia/Taipei")
    public void run() { service.refreshOnce(); }
}
```

- `@EnableScheduling` — Sprint 3 匯入過期排程已啟用,不再加
- Job 只是薄殼;IT 直接呼叫 `service.refreshOnce()` 測試
- `matchIfMissing=true` — 預設開,測試可用 property override 關掉

### `ExchangeRateService.refreshOnce()`

```
try {
    Map<String, BigDecimal> rates = client.fetchLatest();
    Instant now = clock.instant();
    repository.upsertAll(rates, now, "CBC");     // 單一 @Transactional
    log.info("Exchange rates refreshed: {} currencies", rates.size());
} catch (ExchangeRateFetchException e) {
    log.warn("Exchange rate refresh failed, keeping stale values (fetched_at={}): {}",
             lastKnownFetchedAt(), e.getMessage());
    // 不 rethrow — 排程失敗不該讓 Spring 停用 next tick
}
```

### 降級策略

- **抓失敗 = 什麼都不做**,舊值保留
- 前端下一次 `GET /api/v1/accounts` 讀出舊值 + 舊 `fetched_at`
- Server 算 `ratesStaleDays`,前端 3 級顯示 (見 § 7)
- **不 retry、不 exponential backoff**:每日排程,下一天自然重試

### staleness 計算 (LocalDate 差,非 hours/24)

```java
Optional<ExchangeRateSnapshot> snap = rateRepo.snapshot();
if (snap.isEmpty()) {
    return AccountsResponse(
        homeCurrency="TWD",
        totalBalanceInTwd=null,
        ratesFetchedAt=null,
        ratesStaleDays=null,
        accounts=[...每筆 balanceInTwd=null...]);
}
long staleDays = ChronoUnit.DAYS.between(
        snap.get().fetchedAt().atZone(ZoneId.of("Asia/Taipei")).toLocalDate(),
        clock.instant().atZone(ZoneId.of("Asia/Taipei")).toLocalDate());
```

**為什麼用 LocalDate 差:** 央行是每日發布 → 概念是「日」不是「小時」。09:10 剛抓完下午看 `staleDays = 0`,不出現「0.4 天前」怪異體驗。

**排程時機 09:10 Asia/Taipei:** 央行約 09:00 更新,留 10 分鐘 buffer。

**啟動時不 eager fetch。** 首次部署第一個 09:10 前,前端顯示「匯率尚未就緒」灰 banner 即可。

---

## 7. 前端 UX

### 檔案改動

- `types/account.ts` — 加 `AccountsResponse` 型別,`Account` 加 `balanceInTwd`
- `api/accounts.ts` — `listAccounts` 回 `AccountsResponse` 而非 `Account[]`
- `pages/AccountsPage.tsx` — 加 3 段 UI (見下)
- `pages/ReceiptsPage.tsx` / `pages/TransactionsPage.tsx` / `pages/ImportPage.tsx` — 消費端改為 `data.accounts`

### `AccountsPage.tsx` 三段 UI

**A. 頁面頂端 — 總資產卡片**

```
┌─────────────────────────────────────────────────────┐
│  總資產            NT$ 1,234,567                    │
│  匯率抓取時間        2026-07-11 09:10               │
└─────────────────────────────────────────────────────┘
```

**B. Stale banner (依 `ratesStaleDays`)**

| 值 | Banner |
|---|---|
| `null` | 藍色 Alert:「匯率資料尚未就緒,外幣帳戶未顯示 TWD 換算」 |
| `0` – `2` | 不顯示 banner |
| `3` – `6` | 黃色 Alert:「匯率資料已過期 N 天,換算金額僅供參考」 |
| `≥ 7` | 紅色 Alert:「匯率資料已過期 N 天,請聯絡管理員」 |

**C. 帳戶列表列 — 每筆右邊加換算金額**

```
名稱         幣別   餘額                      操作
─────────────────────────────────────────────────────────
台幣帳戶     TWD    NT$ 100,000               [編輯][刪除]
美股券商     USD    $ 3,000  ≈ NT$ 91,500     [編輯][刪除]
日本旅遊金   JPY    ¥ 250,000  ≈ NT$ 54,000   [編輯][刪除]
未支援幣別   THB    ฿ 5,000  (無匯率)          [編輯][刪除]
```

### 顯示規則

- `currency == 'TWD'` → 不顯示 `≈` 換算 (重複)
- `balanceInTwd == null` → 灰字「無匯率」
- 換算金額用 `Intl.NumberFormat('zh-TW', {style:'currency', currency:'TWD', maximumFractionDigits:0})` 四捨五入到整數
- 原幣別餘額格式維持現況
- 若總資產卡片下有 null 帳戶,加小字「(N 個帳戶未計入)」

### 不做的

- 不改 AntD ConfigProvider locale
- 不加骨架屏動畫 (server 回的是靜態值)
- 不加「切換本位幣」下拉

---

## 8. 錯誤處理

**分兩層:**

### 第 1 層:排程抓失敗

| 失敗類型 | 行為 | 使用者感受 |
|---|---|---|
| HTTP 4xx/5xx / timeout | `CbcExchangeRateClient` 拋 `ExchangeRateFetchException` → service log.warn → 不重試 | 舊值不變;若過 3 天出現黃 banner |
| CSV 解析錯 | 同上 | 同上 |
| 6 幣別缺任何一個 | 同上 (整批拋錯,絕不部分寫入) | 同上 |
| DB `upsertAll` 失敗 | 事務 rollback + log.error | 同上 |

**關鍵原則:排程失敗 = 前端無感,但 log 一定要出。絕不部分寫入。**

### 第 2 層:AccountService 算換算時的資料缺

| 狀況 | 判斷 | 回傳 |
|---|---|---|
| `exchange_rates` 表全空 | `snapshot().isEmpty()` | 所有 `rates*` 與 `balanceInTwd` = null |
| 表有資料,某帳戶幣別不在 6 個內 (如 THB) | `rates.get("THB") == null` | 該筆 `balanceInTwd = null`,其他照常;total 跳過該筆 |
| 表有資料,含 TWD 帳戶 | 硬編碼 `currency == "TWD"` → rate = 1 | `balanceInTwd == balance` |

### HTTP 錯誤映射

- 排程失敗不會變成 5xx 給前端 (跑在背景執行緒)
- `GET /api/v1/accounts` 只要 DB 通就 200,絕不因為匯率缺就 5xx —— 帳戶列表比匯率重要

### Log 級別

| 級別 | 事件 |
|---|---|
| `INFO` | 排程成功 (每日 1 次) |
| `WARN` | 排程失敗 (每日至多 1 次) |
| `ERROR` | DB upsert 失敗 |
| `DEBUG` | CSV response body preview (dev only) |

---

## 9. 測試策略

**目標:Backend IT 從 108 → 133 全綠;前端 vitest 加 6;E2E 加 4。**

### Layer 1 — 單元測試

| 測試 | 案數 |
|---|---|
| `CbcCsvParserTest` — Big5 解碼、header 找欄位索引、6 幣別提取、`-` 值拋錯、缺 header 拋錯 | ~ 6 |
| `AccountSummaryCalcTest` — total 加總 (含跳過 null) | ~ 4 |

### Layer 2 — 整合測試 (Testcontainers)

| 測試 | 案數 |
|---|---|
| `ExchangeRateRepositoryIT` — upsert / 覆蓋既有 / check constraints | ~ 4 |
| `ExchangeRateServiceIT` — 用 Fake client → refreshOnce → 驗表 + fetched_at | ~ 3 |
| `ExchangeRateServiceFailureIT` — stub 拋 `ExchangeRateFetchException` → 舊值不動 + log warn | ~ 2 |
| `AccountControllerIT` (改) — 回傳結構、balanceInTwd 算對、null 幣別跳過、staleDays | 既有 9 案改斷言 + 加 6 |
| `AccountControllerEmptyRatesIT` — 表全空各欄位 null | ~ 2 |
| `CbcExchangeRateClientIT` (WireMock) — 起 mock endpoint → Big5 CSV fixture → 驗解析 / timeout / 5xx / 缺欄 | ~ 4 |

**WireMock:**
- test dep `wiremock-standalone` (若既有無)
- IT setUp 起 mock,`financehub.exchange-rate.cbc.url` 指向 `http://localhost:${wireMockPort}/xrt/flcsv/0/day`
- Fixture:`test/resources/cbc/day.csv` (手工存的真實 Big5 sample)

### Layer 3 — E2E (Playwright MCP)

| # | 情境 | 斷言 |
|---|---|---|
| 1 | 有匯率 + 多幣別帳戶 → /accounts | 頂端「總資產」有數值、USD 列有 `≈ NT$` |
| 2 | `exchange_rates` 清空 → /accounts | 藍色「尚未就緒」banner、每列無 `≈`、總資產 `—` |
| 3 | 手工 UPDATE fetched_at = 5 天前 → /accounts | 黃色 stale banner「已過期 5 天」 |
| 4 | 只有 TWD 帳戶 (無外幣) | 不顯示任何 `≈`,總資產 = TWD 餘額,無 banner |

### Layer 4 — 前端 vitest

- `formatBalanceInTwd(null)` → `"無匯率"`
- `formatBalanceInTwd("91500.00")` → `"≈ NT$91,500"`
- `computeStaleLevel(0/1/2)` → `"ok"`, `(3-6)` → `"warn"`, `(7+)` → `"error"`, `null` → `"empty"`
- ~ 6 案

### Layer 5 — 排程

- **不寫**「跑到 09:10 觸發」的計時測試
- IT 呼叫 `service.refreshOnce()` 驗行為
- `ExchangeRateRefreshJob` 只驗「@Scheduled annotation 存在 + cron 正確」用 reflection (1 案)

### CI 影響

- WireMock 起 mock ≈ 加 3–5 秒 backend CI
- Testcontainers 已在跑,不多開 container

---

## 10. Global Constraints (實作 plan 必守)

- **Java 21 + Spring Boot 3.3.4**;不引入新 major deps
- **本位幣硬編碼 TWD**;所有 config / DB / API 值皆假設 TWD
- **6 幣別支援清單** `USD, JPY, HKD, EUR, CNY, GBP`;寫入 constant class `SupportedCurrencies`
- **`rate_to_twd` 公式方向** `twd = amount * rate_to_twd`,反轉即為 bug
- **`ExchangeRateFetchException`** 為 client 層專屬;service / controller 絕不 rethrow 給前端
- **排程失敗必 log.warn**,絕不吞;**DB 錯必 log.error**
- **`GET /api/v1/accounts`** 絕不因匯率缺回非 2xx;匯率是加值,帳戶列表是主體
- **雙鎖 gate 沿用 Sprint 4 pattern**:`@Profile("test")` + `@ConditionalOnProperty(source=fake)`
- **不 seed 初始匯率資料**;空表 = 合法「尚未就緒」狀態
- **URL、cron、支援幣別清單**皆為 config (`application.yml`),不 hard-code 於 Java

---

## 11. 交付 & 收尾

- **文件同步:** `docs-site/docs/architecture/*`、`docs-site/docs/api-reference/accounts.md`、`docs-site/docs/changelog.md` (Sprint 5A 條目)
- **Roadmap 更新:** changelog.md 底部 roadmap 表 `0.6.0` 拆為 `0.6.0 (5A) 匯率` + `0.6.1 (5B) 股價`
- **PR 慣例:** feature branch `feature/sprint-5a-exchange-rates`,squash-merge (沿用 PR #1、#2 慣例)
- **執行方式:** 用 `superpowers:subagent-driven-development` 依 plan 逐 task 執行

---

*Spec by user + Claude Opus 4.7 · 2026-07-11*
