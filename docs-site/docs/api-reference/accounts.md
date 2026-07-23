# 帳戶 API

所有端點皆需 `Authorization: Bearer <JWT>`。回傳資料僅限**自己**的帳戶。

## 列出帳戶

`GET /accounts` — 回登入者所有帳戶,含 TWD 換算彙總

回應 `200`:

```json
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
```

**欄位語意:**

| 欄位 | 型別 | 說明 |
|---|---|---|
| `homeCurrency` | string | 恆為 `"TWD"` |
| `totalBalanceInTwd` | string / null | `accounts[].balanceInTwd` 加總 (跳過 null);全 null 為 `null` |
| `ratesFetchedAt` | ISO-8601 / null | 最新一次匯率抓取時間;首次部署前為 `null` |
| `ratesStaleDays` | integer / null | 依 Asia/Taipei 時區計算;`null` = 尚未抓過 |
| `accounts[].balanceInTwd` | string / null | 匯率缺(該幣別不在 USD/JPY/HKD/EUR/CNY/GBP 或表全空)為 `null`;TWD 幣別則等於 currentBalance |

**Breaking change from 0.5.x:** 回應由陣列改為含 summary 的物件;`accounts` 欄位承接原陣列內容並多帶一欄 `balanceInTwd`。

---

## GET `/api/v1/accounts/{id}`

取得單一帳戶。

### Response

| Code | 情況 |
| ---- | ---- |
| 200 | 成功 |
| 404 | 不存在 / 不屬於你 |

---

## POST `/api/v1/accounts`

新增帳戶。

### Request

```json
{
  "name": "玉山活存",
  "type": "SAVING",
  "currency": "TWD",
  "currentBalance": 50000.00
}
```

| 欄位 | 型別 | 必填 | 規則 |
| ---- | ---- | ---- | ---- |
| `name` | string | ✓ | 非空 |
| `type` | enum | ✓ | `CHECKING`/`SAVING`/`CREDIT`/`INVESTMENT`/`CASH` |
| `currency` | string | ✓ | ISO 4217（3 字大寫） |
| `currentBalance` | number | ✓ | 小數 2 位（信用卡可為負） |

### Response

**201 Created** — 回傳整個建好的帳戶物件

**400 Bad Request** — 欄位驗證失敗

---

## PUT `/api/v1/accounts/{id}`

更新帳戶。Body 同 POST。

### Response

| Code | 情況 |
| ---- | ---- |
| 200 | 成功 |
| 400 | 欄位驗證失敗 |
| 404 | 不存在 / 不屬於你 |

---

## DELETE `/api/v1/accounts/{id}`

刪除帳戶。

### Response

| Code | 情況 |
| ---- | ---- |
| 204 | 成功（無 body） |
| 404 | 不存在 / 不屬於你 |

!!! warning "Sprint 2 之後會改"
    加入交易紀錄後，刪除有交易的帳戶會擋下（回 `409 Conflict`），避免孤兒交易。
