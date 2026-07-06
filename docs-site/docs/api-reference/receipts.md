# 收據 API

> Base path：`/api/v1/receipts`，所有端點需 `Authorization: Bearer <token>`

## 建立工作 + 同步 OCR

`POST /receipts` — `multipart/form-data`，欄位 `files`（1–5 張）

限制：每張 ≤ 5 MB、合計 ≤ 15 MB、mime ∈ {`image/jpeg`, `image/png`, `image/webp`, `image/heic`}

回應 `201`：

```json
{
  "id": 7,
  "status": "PENDING",
  "itemCount": 3, "okCount": 2, "errorCount": 1,
  "createdAt": "2026-06-24T10:00:00Z",
  "expiresAt": "2026-06-25T10:00:00Z",
  "items": [
    {
      "id": 11, "itemIndex": 0, "filename": "a.jpg", "mimeType": "image/jpeg",
      "status": "OK",
      "parsedAmount": "320.00",
      "parsedDate": "2026-06-23",
      "parsedMerchant": "全家便利商店",
      "userAccountId": null, "userCategoryId": null, "userNote": null,
      "errorMessage": null, "committedTxnId": null
    }
  ]
}
```

| HTTP | error | 何時 |
|---|---|---|
| 400 | `invalid_request` | files 為空 / >5 |
| 413 | `file_too_large` | 單檔 >5 MB 或合計 >15 MB(servlet multipart 上限) |
| 415 | `unsupported_media_type` | mime 不支援 |
| 502 | `ocr_unavailable` | 無任何 item 成功 OCR，且至少一張回 `ocr_unavailable`（服務暫時性故障；不建 job，讓 caller 重試） |

## 列出最近匯入

`GET /receipts` — 回 20 筆（id desc），不含 items

## 取得工作細節

`GET /receipts/{jobId}` — 回 job + items（image bytes 不回傳）

| HTTP | error | 何時 |
|---|---|---|
| 404 | `not_found` | 不存在或非本人 |
| 410 | `job_expired` | 已過期 24 h |

## 編輯預覽列

`PATCH /receipts/{jobId}/items/{itemId}` — 修改 draft；不重跑 OCR

Body（七欄全 optional）：

```json
{
  "amount": "150.00",
  "date": "2026-06-24",
  "merchant": "星巴克",
  "accountId": 12,
  "categoryId": 7,
  "note": "下午茶",
  "status": "OK"
}
```

`status` 只能傳 `"OK"`，代表「我已補完此 ERROR 列所有欄位，手動標為可匯入」。
OK 列無法降回 ERROR。

| HTTP | error | 何時 |
|---|---|---|
| 200 | — | 成功；回 `{job, item}` |
| 400 | `invalid_request` | amount/date 格式錯 |
| 400 | `account_not_owned` | accountId 不屬於 caller |
| 400 | `category_not_owned` | categoryId 不屬於 caller |
| 404 | `not_found` | job/item 不存在或非本人 |
| 409 | `job_not_pending` | job ≠ PENDING |
| 409 | `item_already_committed` | item.status = COMMITTED |
| 409 | `incomplete_item` | status=OK 但缺 amount/date/accountId |

## 確認匯入

`POST /receipts/{jobId}/commit`

Body 可省略；省略 = 所有 OK 且 `userAccountId` 已選的 item。

```json
{ "itemIds": [11, 13] }
```

流程（整段 `@Transactional`）：**Validate** → **Write** → **Finalize**（image_bytes NULL 化）。
任一步失敗整批 rollback。

回應 `200`：

```json
{ "jobId": 7, "committedCount": 2, "transactionIds": [201, 202] }
```

| HTTP | error | 何時 |
|---|---|---|
| 409 | `error_item_selected` | 選了 ERROR 列 |
| 409 | `incomplete_item` | 缺 amount/date/accountId |
| 409 | `nothing_to_commit` | 無可匯入 item |
| 409 | `job_not_pending` | 已 commit/cancel/expire |
| 500 | `commit_failed` | TransactionService 失敗，整批 rollback |

## 取消

`POST /receipts/{jobId}/cancel` → `204` — status → CANCELLED + image_bytes NULL

## 自動過期

24 h 內未確認 → 排程每小時掃 → status=EXPIRED + image_bytes NULL；
之後 GET 該 job 回 `410 job_expired`。
