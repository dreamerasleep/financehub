# 變更紀錄

採 [Keep a Changelog](https://keepachangelog.com/zh-TW/1.1.0/) 格式。版本號採 [Semantic Versioning](https://semver.org/lang/zh-TW/)。

> 細部任務狀態以 repo 內 `docs/workbook.md` 為準；本檔聚焦**對使用者可感知的變化**。

---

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

---

## [Unreleased] — Sprint 4 收據 OCR

### 新增

- **收據 OCR**：上傳 1–5 張收據圖 → Claude Sonnet 4.6 vision 萃取金額/日期/商家 → 預覽編輯 → 確認後寫 EXPENSE
- 預覽頁三欄式 UX：縮圖列 + 即時編輯表單 + sticky toolbar
- `POST /receipts`、`GET /receipts`、`GET /receipts/{id}`、`PATCH /receipts/{id}/items/{itemId}`、`POST /commit`、`POST /cancel`
- ERROR 列可手動補欄位後翻成 OK
- 影像不長期保存：commit / cancel / expire 後 image_bytes 立即 NULL
- 24 h 自動過期排程
- 新增 FakeReceiptOcrClient 測試 profile，本地 / CI 不打 Claude API

### 修正（whole-branch code review 後 hotfix）

- `PATCH /receipts/{jobId}/items/{itemId}` 遇到不屬於 caller 的 accountId / categoryId，現正確回 `{"error":"account_not_owned"}` / `{"error":"category_not_owned"}`（先前錯誤地被包成 `invalid_request`）
- 上傳超過 servlet 5 MB / 15 MB 上限時，`/api/v1/receipts` 現統一回 `{"error":"file_too_large"}`（先前 production 會回 `payload_too_large`，與文件不一致）
- 移除 `ReceiptJobService.upload` 未使用的 `ocrBytes[][]` 陣列
- `list_recent` IT 補上 id 降冪順序的顯式斷言
- 隱藏 `/api/v1/test/receipts/*` 假 OCR 端點於 `test` profile 且加 fixture 白名單，正式版不再打包假收據 JSON
- 前端拆分路由 chunk，首次載入從 1.43 MB 主 bundle 降至各頁按需載入；`ReceiptsPage` 內「前往帳戶頁」改用 `<Link>`
- `POST /receipts` 502 判準放寬：只要無任何 item 成功 OCR 且至少一張回 `ocr_unavailable`，就整批 502 不建 job（先前要求整批 error code 皆為 `ocr_unavailable`）

### 測試

- 後端：`ReceiptJobServiceIT` 12 案 + `ReceiptPatchIT` 8 案 + `ReceiptCommitIT` 11 案 + `ReceiptExpiryJobIT` 3 案 + OCR / HEIC 單元測試 = 全部整合測試 108 pass + 2 skip 全綠
- 前端：`selection` helper 5 個 vitest；`tsc -b`、`eslint`、`vite build` 全綠

---

## [Unreleased] — Sprint 3.5 預覽頁強化

### 新增

- **預覽頁就地編輯**：ERROR / DUPLICATE 列可開 Drawer 改 7 欄位、重新驗證；改成 OK 會自動勾選
- **狀態篩選**：Radio 切換 全部 / OK / ERROR / DUPLICATE
- **批次選取**：全選 OK 列 / 反選 / 清空，跨頁有效
- **PATCH `/api/v1/imports/{jobId}/rows/{rowId}`**：後端重跑 RowResolver 與 dedup

### 修正

- ImportPage：移除 `effectiveSelection` fallback，使用者「清空」後不再被預設覆寫

### 測試

- 後端：11 個新 IT (`ImportRowPatchIT`) + 既有 49 案 = 60 IT 全綠
- 前端：新增 vitest，7 個 selection helper 單元測試；`tsc -b`、`eslint` 全綠
- E2E：Playwright MCP 自動跑 5/5 情境全通過（filter、bulk、編輯 ERROR→OK、編輯 DUP 仍 DUP、selection 跨 filter 保留）

---

## [Unreleased] — Sprint 3 完成

### 新增（後端）
- Flyway V4:`import_jobs`、`import_job_rows` 雙表 + JSONB raw、SHA-256 dedup hash
- CSV / XLSX 匯入:parser 抽象（Commons CSV + POI streaming）、RowResolver、ImportJobService、ImportCommitter（呼叫既有 TransactionService 完成餘額同步）
- 過期排程:`@Scheduled` 每小時把 24h 未確認的 job 標 EXPIRED
- 整合測試擴充至 39 筆（+19）+ 17 個 parser/resolver 單元測試

### 新增（前端）
- `/import` 頁:拖放上傳、預覽表（OK / 錯誤 / 重複狀態彩色 tag）、checkbox 規則（ERROR/DUPLICATE 不可勾）、部分確認匯入、取消
- 導覽列加「匯入」入口

---

## [0.3.5] — 2026-06-18 — Sprint 2.5

### 新增（後端）
- Flyway V3 migration：`transactions.to_account_id`、`category_id` 改 NULL、`type` CHECK 加 `TRANSFER`、`chk_transactions_transfer_shape` 跨欄位約束
- TRANSFER 交易：單筆 row 同時記錄來源 / 目標帳戶；`TransactionService` 在 `@Transactional` 內同步兩個帳戶餘額；更新 / 刪除會還原雙邊
- 驗證：拒絕相同帳戶轉帳、拒絕跨幣別、拒絕誤帶 `categoryId`
- 整合測試擴充至 20/20（新增 6 個 TRANSFER 案例）

### 新增（前端）
- 交易頁支援轉帳：類型多「轉帳」選項；轉帳模式隱藏分類、改顯示目標帳戶下拉（自動過濾同幣別、排除來源帳戶）
- 列表「帳戶」欄位轉帳顯示「來源 → 目標」
- 帳戶頁兩端餘額即時反映轉帳

---

## [0.3.0] — 2026-06-18 — Sprint 2 完成

### 新增（後端）
- Flyway V2 migration：`categories`、`transactions`、11 個系統分類種子
- 交易 CRUD API（`/api/v1/transactions` GET/POST/PUT/DELETE、`from`/`to` 日期過濾）
- 分類列出 API（`GET /api/v1/categories`，系統 + 自訂）
- `TransactionService` 在 `@Transactional` 內同步更新帳戶 `current_balance`，編輯 / 刪除會先還原再套用
- 後端整合測試 14/14 全綠（原 8 + 新增 6）

### 新增（前端）
- 交易列表頁（`/transactions`，依日期排序、type 顏色標籤、日期區間 filter）
- 新增 / 編輯 modal：類型 → 帳戶 → 分類（kind 連動）→ 金額 → 日期 → 備註
- 帳戶頁餘額即時反映交易變更
- 導覽列加上「交易」入口，預設首頁改 `/transactions`

---

## [0.2.0] — 2026-06-17 — Sprint 1 前端完成

### 新增（前端）
- React 19 + Vite 8 + TypeScript 6 + Ant Design 5 骨架
- 註冊 / 登入頁（tab 切換、AntD 表單驗證、中文化）
- 帳戶列表頁（受保護路由、CRUD modal、Popconfirm 刪除）
- axios JWT interceptor + 401 自動導向登入
- Zustand auth store（persist 至 localStorage）
- TanStack Query 管理 server state
- React Router v7 受保護路由 + 自動跳轉
- frontend-ci.yml（lint + typecheck + build）

---

## [0.1.0] — 2026-06-17

### 新增
- 使用者註冊（`POST /api/v1/auth/register`）
- 使用者登入並取得 JWT（`POST /api/v1/auth/login`）
- 取得自己資訊（`GET /api/v1/auth/me`）
- 帳戶 CRUD（`/api/v1/accounts` GET/POST/PUT/DELETE）
- 多帳戶、多幣別、5 種帳戶類型
- 跨使用者資料隔離
- API 健康檢查（`/api/v1/health`、`/actuator/health`）
- Swagger UI（`/swagger-ui.html`）
- 後端整合測試 8/8 全綠

### 基礎建設
- Java 21 + Spring Boot 3.3.4
- PostgreSQL 16 (Docker Compose 本機)
- Flyway 資料庫 migration V1
- Spring Security 6 + JWT
- GitHub Actions CI（actions/checkout@v5、setup-java@v5）
- Monorepo（`backend/`、`frontend/`、`docs/`）

---

## 路線圖

| 版本 | Sprint | 內容 | 預估 |
| ---- | ------ | ---- | ---- |
| 0.2.0 | S1 完成 | 前端 React UI 上線 | 1 週 |
| 0.3.0 | S2 | 交易紀錄 + 手動輸入 | 2 週 |
| 0.4.0 | S3 | CSV / Excel 匯入 | 2 週 |
| 0.5.0 | S4 | 收據 OCR | 2 週 |
| 0.6.0 | S5A | 公開 API — 匯率 | 1 週 |
| 0.6.1 | S5B | 公開 API — 股價 | 2 週 |
| 0.7.0 | S6 | Dashboard + ECharts | 2 週 |
| 1.0.0 | S7 | Render 上線 + 強化 | 3 週 |
