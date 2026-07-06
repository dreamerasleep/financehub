# Sprint 4 — 收據 OCR Design

**狀態:** 待 plan
**日期:** 2026-06-24
**範圍:** 接續 S3.5,FinanceHub 第一個 AI 整合功能。讓使用者上傳收據圖片 → Claude Vision 萃取 amount/date/merchant → 預覽編輯 → 確認後寫成 EXPENSE transaction。
**對應路線圖:** plan.md F-004(OCR 圖片上傳)、R1 風險決議(選 Claude Vision)。

---

## 1. Goal

**一句話:** 拍/上傳收據圖 → 後端用 Claude Sonnet 4.6 vision 萃取金額/日期/商家 → 預覽頁選帳戶/分類 → 確認後產生 transactions。

**Non-goals(MVP 不做):**
- 線上即時相機(交給瀏覽器 `<input capture>`)
- 統一發票 e-invoice 對接
- 收據圖原檔長期保存(commit 後立即丟棄 bytea)
- 收據重複偵測(dedup_hash)
- 多筆明細拆解(一張收據只產一筆 EXPENSE)
- 多語系 prompt(中英文混合即可,prompt 全英文)

---

## 2. Decisions(brainstorming 結論)

| 維度 | 選擇 | 理由 |
|------|------|------|
| OCR 引擎 | Claude Sonnet 4.6 vision | CLAUDE.md 已備 SDK、零新 infra、一次呼叫同時 OCR+結構化、中英混雜表現強 |
| 批次 | 1–5 張 / job(import 同模式) | 行動拍照場景 vs 多筆對帳兩用;5 為 sync 呼叫上限 |
| 影像儲存 | Postgres BYTEA + commit 後 NULL 化 | 零外部依賴、Render free tier 友善、PII 表面最小 |
| 萃取欄位 | 三欄(amount / date / merchant) | prompt 最短最穩;account/category 由使用者選 |
| 執行模式 | 同步串行(N≤5) | 5 張 × 2-3s = 10-15s,Tomcat 60s timeout 內安全;零背景任務 / polling |
| 架構 | 鏡像 import staging | receipt_jobs + receipt_job_items + 24h TTL + COMMITTED 狀態機 |

---

## 3. Global Constraints

- **Java:** 21(`./mvnw` 需 `JAVA_HOME=/opt/homebrew/opt/openjdk@21`)
- **Spring Boot:** 3.3.4(沿用)
- **Anthropic SDK:** `com.anthropic:anthropic-java:0.20.0+`(plan.md 已預列)
- **Anthropic model:** `claude-sonnet-4-6`(系統提示加 `cache_control: {type: "ephemeral"}`)
- **Anthropic API key:** 環境變數 `ANTHROPIC_API_KEY`,僅後端讀,**永不寫入 commit**
- **上傳限制:** 每張 ≤5MB、total ≤15MB、1–5 張、mime ∈ {jpeg, png, webp, heic}
- **TTL:** PENDING job 24h 自動 → EXPIRED + image NULL
- **Logging:** 永遠不寫 image bytes / Claude 原始回覆;只記 status + error code

---

## 4. 架構

```
React /receipts ──upload──▶ POST /receipts (multipart, files[1..5])
                            │
                            ▼
                  ReceiptController
                            │
                            ▼
                  ReceiptJobService
                  ├─ validate uploads (size/mime/count)
                  ├─ create receipt_jobs row (PENDING, expires +24h)
                  ├─ for each file:
                  │    persist image_bytes
                  │    HEIC? → decode to JPEG (libheif)
                  │    ReceiptOcrClient.extract(image)  ◀── claude.messages.create()
                  │    map result → item.parsed_* + status
                  └─ return job + items
                            │
                  PATCH /items/{id}  ←── user edits draft (no Claude re-call)
                            │
                  POST /commit       ←── ReceiptCommitter @Transactional
                            │            ├─ validate selected items complete
                            │            ├─ TransactionService.create() per item
                            │            ├─ item.status=COMMITTED, committed_txn_id 寫入
                            │            └─ job.status=COMMITTED, image_bytes=NULL
                            ▼
                  Postgres receipt_jobs / receipt_job_items
                  + 既有 transactions / accounts
```

**重用既有元件:**
- `TransactionService.create(...)`(餘額同步、`@Transactional`)
- `AuthenticatedUser`(JWT)
- `GlobalExceptionHandler`(新增 4 個 exception mapping)
- `@Scheduled` ImportJobExpirer 同 pattern → ReceiptJobExpirer

---

## 5. 資料模型(Flyway V5)

```sql
CREATE TABLE receipt_jobs (
    id            BIGSERIAL PRIMARY KEY,
    user_id       BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status        VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                  CHECK (status IN ('PENDING','COMMITTED','CANCELLED','EXPIRED')),
    item_count    INT NOT NULL DEFAULT 0,
    ok_count      INT NOT NULL DEFAULT 0,
    error_count   INT NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    committed_at  TIMESTAMPTZ,
    expires_at    TIMESTAMPTZ NOT NULL DEFAULT now() + INTERVAL '24 hours'
);
CREATE INDEX idx_receipt_jobs_user_id    ON receipt_jobs(user_id);
CREATE INDEX idx_receipt_jobs_status_exp ON receipt_jobs(status, expires_at);

CREATE TABLE receipt_job_items (
    id                 BIGSERIAL PRIMARY KEY,
    job_id             BIGINT NOT NULL REFERENCES receipt_jobs(id) ON DELETE CASCADE,
    item_index         INT NOT NULL,
    filename           VARCHAR(255) NOT NULL,
    mime_type          VARCHAR(50)  NOT NULL,
    image_bytes        BYTEA,
    status             VARCHAR(15) NOT NULL
                       CHECK (status IN ('OK','ERROR','COMMITTED')),
    error_message      VARCHAR(500),
    parsed_amount      NUMERIC(18,2),
    parsed_date        DATE,
    parsed_merchant    VARCHAR(255),
    user_account_id    BIGINT REFERENCES accounts(id)   ON DELETE SET NULL,
    user_category_id   BIGINT REFERENCES categories(id) ON DELETE SET NULL,
    user_note          VARCHAR(255),
    committed_txn_id   BIGINT REFERENCES transactions(id) ON DELETE SET NULL,
    UNIQUE (job_id, item_index)
);
CREATE INDEX idx_receipt_job_items_job_id ON receipt_job_items(job_id);
```

**設計重點:**
- 上傳同步呼叫完 Claude → item 落地時就是 OK 或 ERROR(無 PENDING item 狀態)
- `image_bytes` nullable → commit/cancel/expire 後 NULL 化
- `committed_txn_id` 為 audit;`ON DELETE SET NULL` 雙向解耦
- `parsed_*`(Claude)vs `user_*`(覆寫);commit 時 user_* 優先

---

## 6. API 端點

全部 `/api/v1/receipts`,需 `Authorization: Bearer <JWT>`。

### POST `/receipts` — 建 job + 同步 OCR
- Request: `multipart/form-data`,欄位 `files`(1–5 張)
- 限制:每張 ≤5MB、total ≤15MB、mime ∈ {`image/jpeg`,`image/png`,`image/webp`,`image/heic`}
- Response 201:
```json
{
  "id": 7,
  "status": "PENDING",
  "itemCount": 3, "okCount": 2, "errorCount": 1,
  "createdAt": "2026-06-24T10:00:00Z",
  "expiresAt": "2026-06-25T10:00:00Z",
  "items": [
    {
      "id": 11, "itemIndex": 0, "filename": "a.jpg",
      "status": "OK",
      "parsedAmount": "320.00",
      "parsedDate": "2026-06-23",
      "parsedMerchant": "全家便利商店",
      "userAccountId": null, "userCategoryId": null, "userNote": null,
      "errorMessage": null
    },
    {
      "id": 12, "itemIndex": 1, "filename": "b.jpg",
      "status": "ERROR",
      "parsedAmount": null, "parsedDate": null, "parsedMerchant": null,
      "errorMessage": "unreadable_image"
    }
  ]
}
```

### GET `/receipts` — 最近 20 筆 job(id desc)

### GET `/receipts/{jobId}` — job + items(不回 image_bytes)

### PATCH `/receipts/{jobId}/items/{itemId}` — 編輯 draft
- Body(七欄全 optional):`amount`(string)、`date`(ISO)、`merchant`(string)、`accountId`(long)、`categoryId`(long)、`note`(string)、`status`(僅允許值 `"OK"`,代表「我已補完此 ERROR 列所有欄位,手動標為可匯入」;從 `OK` 不可降回 `ERROR`,要捨棄就用 `/cancel`)
- 任何欄位 PATCH 後若該 item 為 ERROR 且使用者沒帶 `status=OK`,維持 ERROR;若帶了 `status=OK` 但 `amount/date/account` 任一缺,回 `409 incomplete_item`
- **不**重跑 Claude
- Response 200:更新後 item + 更新後 job counters

### POST `/receipts/{jobId}/commit`
- Body: `{"itemIds":[11,13]}`,省略 = 所有 OK 且 `user_account_id` 已選的 item
- 流程(整段包 `@Transactional`):
  1. **Validate phase** — 先掃所有選中 item:任一 status=ERROR → 整批拒 `409 error_item_selected`;任一缺 amount/date/accountId → 整批拒 `409 incomplete_item`(列出哪幾張、缺什麼)
  2. **Write phase** — 全部通過後再進迴圈:`TransactionService.create(EXPENSE, accountId, categoryId, amount, date, note = user_note ?? merchant)`,item.status → COMMITTED、committed_txn_id 寫入
  3. **Finalize** — job.status → COMMITTED、committedAt 設、所有 image_bytes = NULL
- 任一步驟失敗 → `@Transactional` rollback,job 維持 PENDING、items 不變、bytea 不清
- 空選單(itemIds 顯式給 `[]` 或省略後無任何 OK+account 完整的 item)→ `409 nothing_to_commit`(不算成功 no-op,提示使用者選或填)
- Response 200: `{"jobId":7,"committedCount":2,"transactionIds":[201,202]}`

### POST `/receipts/{jobId}/cancel` → 204(job → CANCELLED、image NULL)

### Scheduler ReceiptJobExpirer
- `@Scheduled(fixedDelayString = "PT1H")`
- `UPDATE receipt_jobs SET status='EXPIRED' WHERE status='PENDING' AND expires_at < now()` + 對應 items 的 image_bytes NULL

---

## 7. Claude Vision 萃取契約

### Client
`ReceiptOcrClient`(interface)+ `AnthropicReceiptOcrClient`(production)+ `FakeReceiptOcrClient`(test profile,讀 fixture JSON,**不打網路**)。

### 呼叫參數
- `model = "claude-sonnet-4-6"`
- `max_tokens = 300`
- 系統提示加 `cache_control: {type: "ephemeral"}`(>1024 tokens 時生效,降低後續呼叫成本 90%)
- User message:image block(base64 + mime type)+ text `"Extract this receipt."`

### 系統提示(完整,寫死於 client)
```
You are a receipt OCR extractor for a personal finance app.
Read the receipt image and return a JSON object with EXACTLY these fields:
  - amount: string, total paid in arabic digits with decimal point (e.g. "320.00"). No currency symbol, no thousand separator.
  - date: string in ISO format "YYYY-MM-DD". If the receipt shows ROC year (e.g. 115/06/24), convert to Gregorian (2026-06-24).
  - merchant: string, the merchant or store name as printed (Chinese OK). Max 100 chars.
  - error: string|null. If you cannot read a required field with reasonable confidence, set error to one of:
      "unreadable_image", "no_amount", "no_date", "no_merchant"
    and leave the failed field null. Otherwise null.

Return ONLY the JSON object, no surrounding prose or markdown fences.
Examples:
  {"amount":"320.00","date":"2026-06-23","merchant":"全家便利商店","error":null}
  {"amount":null,"date":null,"merchant":null,"error":"unreadable_image"}
```

### Response 解析(`ReceiptExtractionResult`)
1. 拆 markdown fences(防禦性)
2. Jackson `readValue` → `{ String amount, String date, String merchant, String error }`
3. Validate:
   - `amount` → `new BigDecimal(amount)`;失敗 → ERROR + `amount_parse_failed`
   - `date` → `LocalDate.parse(date, DateTimeFormatter.ISO_LOCAL_DATE)`;失敗 → `date_parse_failed`
   - `merchant` → trim,空字串 → null + `no_merchant`
4. 任一 fatal 失敗 → item.status = ERROR、error_message = error code、parsed_* 全 null
5. 否則 → item.status = OK、parsed_* 填入

### 失敗模式
- SDK 拋 exception(網路 / 5xx / rate limit)→ 該 item ERROR + `ocr_unavailable`,**不**retry
- batch ≥1 張成功 → 仍回 201
- batch 全失敗 → 502 `ocr_unavailable`(job 不建立)

### HEIC 處理
- 上傳偵測 mime `image/heic` → 用 `libheif`(透過 JNI bridge `de.digitalcollections.imageio:imageio-heif`)解成 JPEG → 餵 Claude
- 解碼失敗 → 該 item ERROR + `heic_decode_failed`

### 成本估算
- Vision input ≈ 1300 tokens/張(1024×768),系統提示 ~400 tokens(快取後 40)
- 每張 ~$0.005;月 500 張 ≈ $2.5(MVP 自用足夠)

---

## 8. 前端 UX

### 新頁面 `/receipts`(受保護路由)
- 導覽列加「收據」入口
- 兩段式:**上傳區** + **預覽區**(job 建立後顯示)

### 上傳區
- `<Upload.Dragger>`,`accept="image/*"`(行動瀏覽器自帶相機按鈕)
- `multiple={true}`,最多 5 張;達 5 張或 total >15MB 即 disable 並提示
- 按「OCR 辨識」→ POST `/receipts` → spinner「同步辨識中,約 5–15 秒」
- 201 → 切到預覽區、URL 帶 `?jobId=`

### 預覽區
左右兩欄 layout:
- **左欄縮圖列**(每張 96×96 + status badge `OK` / `ERROR` + 點選 highlight)
- **右欄當前 item 的 draft 表單**:
  - `Amount`(InputNumber,NTD)
  - `Date`(DatePicker,Claude 有值就帶,否則 today)
  - `Merchant`(Input)
  - `Account *`(Select,使用者帳戶列表,**必填**)
  - `Category`(Select,選填;前端依 merchant 字串 hint:「便利商店」→ 餐飲、「加油」→ 交通)
  - `Note`(Input,預設 = merchant,可改)
  - 底部 `儲存`(PATCH)
- ERROR 列:顯示原圖縮圖 + 翻譯後 error_message(`unreadable_image` → 「無法辨識,請手動輸入」),欄位空白讓使用者自填,填完 PATCH 帶 `status=OK`

### Sticky toolbar
- `已勾選 N 張` 計數(只計 OK 且 `userAccountId` 已選的 item)
- `確認匯入` → POST commit → toast「已新增 N 筆交易」+ 跳 `/transactions`
- `取消整批` → cancel + 回空白 upload 狀態

### 邊界
- Refresh 不掉:URL `?jobId=` → 自動 GET 回 draft
- Job EXPIRED:`410 Gone` toast「預覽已過期(24h),請重新上傳」
- 無 account:警示「請先去『帳戶』頁建立至少一個帳戶」+ 連結

### 新增檔案
- `frontend/src/pages/ReceiptsPage.tsx`
- `frontend/src/components/receipts/ReceiptUploader.tsx`
- `frontend/src/components/receipts/ReceiptThumbList.tsx`
- `frontend/src/components/receipts/ReceiptDraftForm.tsx`
- `frontend/src/components/receipts/selection.ts`(commitable items helper)
- `frontend/src/api/receipts.ts`(TanStack Query mutations + queries)
- `frontend/src/types/receipt.ts`

---

## 9. 錯誤處理 / Error Code 對照表

| 來源 | 條件 | HTTP | error code | UI 訊息 |
|------|------|------|------------|--------|
| Upload | files 空 / >5 / total >15MB | 400 | `invalid_request` | 「最多 5 張,每張 ≤5MB」 |
| Upload | 單檔 >5MB | 413 | `file_too_large` | 「<filename> 超過 5MB」 |
| Upload | mime 非影像 / 非支援 | 415 | `unsupported_media_type` | 「僅支援 JPEG/PNG/WEBP/HEIC」 |
| Upload | Claude 全失敗 | 502 | `ocr_unavailable` | 「OCR 暫時不可用」(不建 job) |
| Upload | Claude 部分失敗 | 201 | — | item 級 ERROR + 各別原因 |
| Upload | HEIC 解碼失敗 | item ERROR | `heic_decode_failed` | 「無法處理此 HEIC」 |
| PATCH | job ≠ PENDING | 409 | `job_not_pending` | 「已 commit/cancel/expire,無法編輯」 |
| PATCH | item.status=COMMITTED | 409 | `item_already_committed` | 「已匯入過,無法再改」 |
| PATCH | not exist / 非本人 | 404 | `not_found` | 「找不到資料」 |
| PATCH | account/category 非本人 | 400 | `account_not_owned` / `category_not_owned` | 「帳戶/分類無效」 |
| PATCH | amount/date 格式錯 | 400 | `invalid_request` | 「金額或日期格式錯誤」 |
| Commit | 缺 amount/date/accountId | 409 | `incomplete_item` | 「第 N 張缺欄位 X」(abort) |
| Commit | 選中 ERROR item | 409 | `error_item_selected` | 「請先修正第 N 張」 |
| Commit | 選單空(無可匯入 item) | 409 | `nothing_to_commit` | 「請選或補完至少一張」 |
| Commit | TransactionService 失敗 | 500 | `commit_failed` | 「儲存失敗」(rollback) |
| GET | job EXPIRED | 410 | `job_expired` | 「預覽已過期」 |

### Rollback / Tx 保證
- Commit 整批包 `@Transactional`,任一 `TransactionService.create()` 失敗 → 整批回滾(帳戶餘額還原)
- Claude 呼叫只發生在 upload;commit 階段純 DB(可重 commit)

### 敏感資料
- BYTEA 在 commit/cancel/expire 後立即 NULL
- Logging 不寫 image bytes、不寫 Claude raw response
- 只記 `jobId, itemId, status, errorCode`

### 新增 Exception(GlobalExceptionHandler)
- `OcrUnavailableException` → 502
- `ReceiptJobNotPendingException` → 409
- `ReceiptItemNotEditableException` → 409
- `IncompleteReceiptItemException` → 409
- `ReceiptJobExpiredException` → 410

---

## 10. 測試策略

### Backend(Testcontainers + JUnit 5,沿用 BaseIT)

**`ReceiptJobServiceIT`(~12 案)**
- upload 1 張 OK → job + item OK + parsed_* 填(mock OcrClient)
- upload 3 張(2 OK 1 ERROR)→ counters 正確、image_bytes 都存
- upload 0 張 → 400
- upload 6 張 → 400
- upload 單檔 6MB → 413
- upload .pdf → 415
- upload mime image/jpeg 真實內容是 PNG header → 仍以 mime 為準
- Claude 全失敗 → 502 + 無 job 寫入
- Claude 部分失敗 → 201 + ERROR item
- HEIC 解碼失敗 → item ERROR + `heic_decode_failed`
- expires_at = createdAt + 24h
- 不同 user 不可見彼此 job(GET 404)

**`ReceiptPatchIT`(~8 案)**
- PATCH amount/date → 更新
- PATCH ERROR item 補完 + status=OK → 成功 + counters 翻
- PATCH 別人 job → 404
- PATCH job=COMMITTED → 409
- PATCH item=COMMITTED → 409
- PATCH accountId 非本人 → 400
- PATCH categoryId 非本人 → 400
- PATCH 無欄位變更 → 200(no-op)

**`ReceiptCommitIT`(~11 案)**
- commit 全選 OK → transactions 寫 + 餘額同步 + image NULL + job COMMITTED
- commit `itemIds=[11,12]` 子集 → 只那兩張 commit
- commit 缺 accountId → 409 `incomplete_item` + 無 transaction 寫入(rollback)
- commit ERROR item 在選單中 → 409 `error_item_selected`
- commit `itemIds=[]` 或省略後無 commitable → 409 `nothing_to_commit`
- commit 後再 commit → 409 `job_not_pending`
- commit 後刪 transaction → committed_txn_id → NULL、item 仍 COMMITTED
- 跨 user commit 別人 job → 404
- commit 後 image_bytes 全 NULL(DB 直查)
- categoryId NULL 仍可 commit
- note fallback merchant(user_note 為空時)

**`ReceiptOcrClientTest`(unit,mock SDK,~6 案)**
- 正常 JSON → ReceiptExtractionResult
- markdown fences 包裹 → 仍能解
- amount 非數字 → ERROR + `amount_parse_failed`
- ROC 年(115/06/24)→ Gregorian 2026-06-24(信任 Claude 已轉)
- error=`unreadable_image` → ERROR mapping
- SDK 拋 exception → `OcrUnavailableException`

**`ReceiptJobExpirerIT`(~3 案)**
- PENDING 過 24h → EXPIRED + image NULL
- 未到期 → 不動
- 已 COMMITTED → 不動

**目標:** 既有 60 IT + 新增 ~40 IT = **~100 IT 全綠**。

### Frontend(vitest + RTL)
- `receipts/selection.ts` helper(commitable items 計算)~5 案
- `ReceiptDraftForm` 必填驗證紅字 ~3 案

### E2E(Playwright MCP,~5 情境)
1. 上傳 2 張 → 預覽 OK draft → 各選 account → commit → /transactions 多 2 筆 + 帳戶餘額 -金額
2. 上傳 1 張低品質 → ERROR → 手動填欄位 → 翻 OK → commit → 多 1 筆
3. 上傳超 5 張 → 前端擋,不發 request
4. 上傳 → cancel job → image bytea 即時 NULL(DB 直查驗)
5. 上傳 → DB UPDATE 模擬 expires_at 過期 → scheduler 跑 → EXPIRED + image NULL → 前端 GET 回 410

### OCR mock
- 所有測試(unit / IT / E2E)透過 Spring profile 注入 `FakeReceiptOcrClient`(讀 fixture JSON,**不打網路**)
- Fixture 放 `backend/src/test/resources/receipts/`:`ok-fullmart.json`、`error-unreadable.json` 等

---

## 11. 文件更新

完工後同步:
- `docs-site/docs/user-guide/` 新增 `receipts.md`(操作步驟、限制、常見錯誤)
- `docs-site/docs/api-reference/` 新增 `receipts.md`(端點規格、error code)
- `docs-site/docs/changelog.md` 新增 Sprint 4 unreleased
- `docs-site/mkdocs.yml` nav 加新文件
- `docs/workbook.md` 標 S4 完成、更新 S4 changelog
- `mkdocs build --strict` 須綠

---

## 12. 切片預期(供 plan 階段參考)

預估 7 task / 4 commit:
- **C1 (T01-T02):** Flyway V5 + JPA entity + Repository + ReceiptJobService(upload+OCR)+ IT
- **C2 (T03):** ReceiptOcrClient(prod + fake)+ Anthropic SDK 接線 + unit test
- **C3 (T04-T05):** PATCH endpoint + Commit endpoint + cancel + ReceiptJobExpirer + IT
- **C4 (T06-T07):** 前端 ReceiptsPage + components + selection helper + vitest + E2E + docs

---

## 13. Open Risks

| ID | 風險 | 緩解 |
|----|------|------|
| R-S4-1 | Claude vision 對中文手寫收據準確度未測 | E2E 用真實 fixture(便利商店熱感印 + 餐廳手開)蒐 5 張當 baseline;若 <70% 準確,改 Opus 4.7 fallback |
| R-S4-2 | HEIC JNI 在 Render Linux 容器是否能跑 | 部署前在 Dockerfile 加 `libheif1` apt;若不行,改前端用 `heic2any` JS 轉成 JPEG 再上傳 |
| R-S4-3 | Claude API 額度月超 | 加每日 quota 計數 + warn(放 Sprint 5+,MVP 不做) |
| R-S4-4 | BYTEA commit 後若 scheduler 沒跑,DB 短暫占用 | 設定 `@Scheduled(initialDelayString="PT5M", fixedDelayString="PT1H")`,確保啟動 5 分鐘內就跑一輪清理 |
