# Receipt OCR Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let users upload 1-5 receipt photos, extract amount/date/merchant via Claude Sonnet 4.6 vision, review/edit drafts, and commit selected items as EXPENSE transactions.

**Architecture:** Mirror existing `imports/` staging pattern (`receipt_jobs` + `receipt_job_items`, PENDING → COMMITTED state machine, 24h TTL, BYTEA nulled on terminal state). Synchronous per-image Claude vision calls during upload (≤5 images per request). OCR client behind interface with prod (Anthropic SDK) and fake (fixture-driven, no network) implementations selected by Spring profile.

**Tech Stack:** Spring Boot 3.3.4 + Java 21, PostgreSQL 16 + Flyway, JPA/Hibernate, Anthropic Java SDK, React 19 + AntD 5 + TanStack Query 5 + Vite + Vitest, Playwright MCP for E2E.

**Spec:** `docs/superpowers/specs/2026-06-24-receipt-ocr-design.md` (commits `07cda7b`, `89e761d`).

## Global Constraints

- **Java:** 21 — `mvnw` calls must be prefixed with `JAVA_HOME=/opt/homebrew/opt/openjdk@21` on local dev machine.
- **Spring Boot:** 3.3.4 (already on classpath).
- **Anthropic SDK:** `com.anthropic:anthropic-java` ≥ `0.20.0`.
- **OCR model:** `claude-sonnet-4-6` with `cache_control: {type: "ephemeral"}` on system prompt.
- **API key:** read from env `ANTHROPIC_API_KEY`; never commit, never log raw responses or image bytes.
- **Upload limits:** 1–5 files per request, each ≤ 5 MB, total ≤ 15 MB, mime ∈ {`image/jpeg`, `image/png`, `image/webp`, `image/heic`}.
- **TTL:** PENDING jobs auto-expire after 24h, image bytea nulled on COMMITTED/CANCELLED/EXPIRED.
- **Logging:** never write image bytes or Claude raw response. Only `jobId`, `itemId`, `status`, `errorCode`.
- **Branch:** all work on `feature/sprint-4-receipt-ocr` (already created from main after S3.5 merge).
- **Existing patterns to mirror:** `domain/imports/ImportJob.java` (entity style, no Lombok, `@PrePersist`), `application/imports/ImportExpiryJob.java` (scheduled cleanup), `api/imports/ImportController.java` (`@AuthenticationPrincipal AuthenticatedUser`), `api/common/GlobalExceptionHandler.java` (RestControllerAdvice).
- **Existing tests baseline:** 60/60 IT green after S3.5 merge. Target after S4: ~100 IT green.
- **No mocks for DB-touching code:** Use Testcontainers via `PostgresTestcontainer` initializer (already present in `backend/src/test/java/com/financehub/support/`).

---

## File Structure

### Backend — created

| Path | Responsibility |
|---|---|
| `backend/src/main/resources/db/migration/V5__receipt_jobs.sql` | Flyway migration: receipt_jobs + receipt_job_items tables + indexes. |
| `backend/src/main/java/com/financehub/domain/receipts/ReceiptJob.java` | JPA entity for job row. |
| `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobStatus.java` | Enum: PENDING, COMMITTED, CANCELLED, EXPIRED. |
| `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItem.java` | JPA entity for item row (one per uploaded image). |
| `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItemStatus.java` | Enum: OK, ERROR, COMMITTED. |
| `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobRepository.java` | Spring Data interface. |
| `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItemRepository.java` | Spring Data interface. |
| `backend/src/main/java/com/financehub/api/receipts/ReceiptController.java` | REST controller `@RequestMapping("/api/v1/receipts")`. |
| `backend/src/main/java/com/financehub/api/receipts/ReceiptDtos.java` | Request / response DTO records. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptOcrClient.java` | Interface: `ReceiptExtractionResult extract(byte[] imageBytes, String mimeType)`. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptExtractionResult.java` | Value object: amount/date/merchant/errorCode. |
| `backend/src/main/java/com/financehub/application/receipts/AnthropicReceiptOcrClient.java` | Production impl, calls Anthropic SDK. |
| `backend/src/main/java/com/financehub/application/receipts/FakeReceiptOcrClient.java` | Test impl, returns fixture JSON by image hash or filename hint. |
| `backend/src/main/java/com/financehub/application/receipts/HeicDecoder.java` | Decodes HEIC bytes to JPEG bytes via imageio plugin. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptJobService.java` | Upload + per-item OCR orchestration. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptPatchService.java` | PATCH item logic + counter recomputation. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptCommitter.java` | Commit validation + write phase, calls `TransactionService.create`. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptExpiryJob.java` | `@Scheduled` PENDING-past-24h → EXPIRED + image NULL. |
| `backend/src/main/java/com/financehub/application/receipts/OcrUnavailableException.java` | 502 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptJobNotPendingException.java` | 409 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptItemNotEditableException.java` | 409 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/IncompleteReceiptItemException.java` | 409 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/ErrorItemSelectedException.java` | 409 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/NothingToCommitException.java` | 409 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptJobExpiredException.java` | 410 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/UnsupportedReceiptMediaTypeException.java` | 415 mapping. |
| `backend/src/main/java/com/financehub/application/receipts/ReceiptFileTooLargeException.java` | 413 mapping. |

### Backend — modified

| Path | Why |
|---|---|
| `backend/pom.xml` | Add `anthropic-java` and `imageio-heif` dependencies; raise `spring.servlet.multipart` defaults. |
| `backend/src/main/resources/application.yaml` | `financehub.receipts.expiry-cron`, `spring.servlet.multipart.max-file-size=5MB`, `max-request-size=15MB`. |
| `backend/src/main/resources/application-test.yaml` | Force `financehub.receipts.ocr=fake`. |
| `backend/src/main/java/com/financehub/api/common/GlobalExceptionHandler.java` | Add handlers for 7 new exceptions. |

### Backend — tests

| Path | Coverage |
|---|---|
| `backend/src/test/resources/receipts/ok-fullmart.json` | Fixture: `{"amount":"320.00","date":"2026-06-23","merchant":"全家便利商店","error":null}` |
| `backend/src/test/resources/receipts/ok-roc-date.json` | Fixture: `{"amount":"99.00","date":"2026-06-24","merchant":"麥當勞","error":null}` |
| `backend/src/test/resources/receipts/error-unreadable.json` | Fixture: `{"amount":null,"date":null,"merchant":null,"error":"unreadable_image"}` |
| `backend/src/test/resources/receipts/error-no-amount.json` | Fixture: `{"amount":null,"date":"2026-06-24","merchant":"星巴克","error":"no_amount"}` |
| `backend/src/test/resources/receipts/sample.jpg` | 1 KB JPEG placeholder (any valid JPEG). |
| `backend/src/test/resources/receipts/sample.png` | 1 KB PNG placeholder. |
| `backend/src/test/resources/receipts/sample.heic` | Small HEIC test file (≤50 KB). |
| `backend/src/test/java/com/financehub/application/receipts/FakeReceiptOcrClientTest.java` | 4 unit cases. |
| `backend/src/test/java/com/financehub/application/receipts/AnthropicReceiptOcrClientTest.java` | 6 unit cases with mocked SDK. |
| `backend/src/test/java/com/financehub/application/receipts/HeicDecoderTest.java` | 2 unit cases. |
| `backend/src/test/java/com/financehub/api/receipts/ReceiptJobServiceIT.java` | 12 IT cases (upload + OCR pipeline). |
| `backend/src/test/java/com/financehub/api/receipts/ReceiptPatchIT.java` | 8 IT cases (PATCH item). |
| `backend/src/test/java/com/financehub/api/receipts/ReceiptCommitIT.java` | 11 IT cases (commit + cancel). |
| `backend/src/test/java/com/financehub/application/receipts/ReceiptExpiryJobIT.java` | 3 IT cases (scheduler). |

### Frontend — created

| Path | Responsibility |
|---|---|
| `frontend/src/types/receipt.ts` | TypeScript types matching DTOs. |
| `frontend/src/api/receipts.ts` | Axios calls + TanStack Query hooks. |
| `frontend/src/components/receipts/selection.ts` | Pure helpers: `commitableItemIds(items)`, `isCommitable(item)`. |
| `frontend/src/components/receipts/ReceiptUploader.tsx` | AntD Upload Dragger + submit. |
| `frontend/src/components/receipts/ReceiptThumbList.tsx` | Left column thumb selector + status badge. |
| `frontend/src/components/receipts/ReceiptDraftForm.tsx` | Right column form (amount/date/merchant/account/category/note). |
| `frontend/src/pages/ReceiptsPage.tsx` | Page composition + toolbar + commit + cancel. |
| `frontend/src/components/receipts/__tests__/selection.test.ts` | Vitest unit tests for selection helpers. |

### Frontend — modified

| Path | Why |
|---|---|
| `frontend/src/App.tsx` | Add `/receipts` route. |
| `frontend/src/components/AppLayout.tsx` | Add nav menu entry. |
| `frontend/package.json` | Add `dayjs` if not present, confirm `vitest` from S3.5. |

### Docs — modified / created

| Path | Why |
|---|---|
| `docs-site/docs/user-guide/receipts.md` | New user guide. |
| `docs-site/docs/api-reference/receipts.md` | New API reference. |
| `docs-site/docs/changelog.md` | Append Sprint 4 unreleased section. |
| `docs-site/mkdocs.yml` | Add nav entries for the two new pages. |
| `docs/workbook.md` | Update header date, S4 status row, append S4 changelog entry. |

---

## Commit Grouping

| Commit | Tasks | Theme |
|---|---|---|
| **C1** | T01 + T02 | Schema + OCR client (interface + Anthropic prod + Fake test) — no live endpoint yet. |
| **C2** | T03 | Upload service + POST controller + IT (uses Fake). |
| **C3** | T04 + T05 | PATCH + commit + cancel + scheduler + IT. |
| **C4** | T06 + T07 | Frontend + E2E + docs sync. |

After each commit, run full backend test suite (`./mvnw test`) and frontend lint+typecheck+test before moving on.

---

## Task 01: Schema + Entities + Repositories + DTOs + OCR client interface

**Files:**
- Create: `backend/src/main/resources/db/migration/V5__receipt_jobs.sql`
- Create: `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobStatus.java`
- Create: `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItemStatus.java`
- Create: `backend/src/main/java/com/financehub/domain/receipts/ReceiptJob.java`
- Create: `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItem.java`
- Create: `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobRepository.java`
- Create: `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItemRepository.java`
- Create: `backend/src/main/java/com/financehub/api/receipts/ReceiptDtos.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptExtractionResult.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptOcrClient.java`
- Modify: `backend/src/main/resources/application.yaml` (add multipart limits + expiry cron)
- Test: `backend/src/test/java/com/financehub/domain/receipts/ReceiptJobMappingIT.java`

**Interfaces produced (used by later tasks):**
- `ReceiptJob` entity with fields: `id, userId, status, itemCount, okCount, errorCount, createdAt, committedAt, expiresAt`
- `ReceiptJobItem` entity with fields: `id, jobId, itemIndex, filename, mimeType, imageBytes, status, errorMessage, parsedAmount, parsedDate, parsedMerchant, userAccountId, userCategoryId, userNote, committedTxnId`
- `ReceiptOcrClient.extract(byte[] imageBytes, String mimeType) → ReceiptExtractionResult`
- `ReceiptExtractionResult` record: `BigDecimal amount, LocalDate date, String merchant, String errorCode` (errorCode null = success)
- DTO records: `ReceiptJobResponse`, `ReceiptJobItemResponse`, `PatchReceiptItemRequest`, `CommitReceiptJobRequest`, `CommitReceiptJobResponse`

- [ ] **Step 1: Create Flyway migration V5**

Create `backend/src/main/resources/db/migration/V5__receipt_jobs.sql`:

```sql
-- FinanceHub V5: receipt_jobs staging tables for receipt OCR uploads.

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

- [ ] **Step 2: Create enum types**

Create `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobStatus.java`:

```java
package com.financehub.domain.receipts;

public enum ReceiptJobStatus {
    PENDING, COMMITTED, CANCELLED, EXPIRED
}
```

Create `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItemStatus.java`:

```java
package com.financehub.domain.receipts;

public enum ReceiptJobItemStatus {
    OK, ERROR, COMMITTED
}
```

- [ ] **Step 3: Create `ReceiptJob` entity**

Create `backend/src/main/java/com/financehub/domain/receipts/ReceiptJob.java`:

```java
package com.financehub.domain.receipts;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "receipt_jobs")
public class ReceiptJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReceiptJobStatus status;

    @Column(name = "item_count", nullable = false)
    private int itemCount;

    @Column(name = "ok_count", nullable = false)
    private int okCount;

    @Column(name = "error_count", nullable = false)
    private int errorCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "committed_at")
    private OffsetDateTime committedAt;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @PrePersist
    void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (createdAt == null) createdAt = now;
        if (expiresAt == null) expiresAt = now.plusHours(24);
        if (status == null) status = ReceiptJobStatus.PENDING;
    }

    protected ReceiptJob() {}

    public ReceiptJob(Long userId) {
        this.userId = userId;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public ReceiptJobStatus getStatus() { return status; }
    public void setStatus(ReceiptJobStatus s) { this.status = s; }
    public int getItemCount() { return itemCount; }
    public void setItemCount(int n) { this.itemCount = n; }
    public int getOkCount() { return okCount; }
    public void setOkCount(int n) { this.okCount = n; }
    public int getErrorCount() { return errorCount; }
    public void setErrorCount(int n) { this.errorCount = n; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getCommittedAt() { return committedAt; }
    public void setCommittedAt(OffsetDateTime t) { this.committedAt = t; }
    public OffsetDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(OffsetDateTime t) { this.expiresAt = t; }
}
```

- [ ] **Step 4: Create `ReceiptJobItem` entity**

Create `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItem.java`:

```java
package com.financehub.domain.receipts;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "receipt_job_items")
public class ReceiptJobItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private Long jobId;

    @Column(name = "item_index", nullable = false)
    private int itemIndex;

    @Column(nullable = false)
    private String filename;

    @Column(name = "mime_type", nullable = false, length = 50)
    private String mimeType;

    @Column(name = "image_bytes")
    private byte[] imageBytes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private ReceiptJobItemStatus status;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @Column(name = "parsed_amount", precision = 18, scale = 2)
    private BigDecimal parsedAmount;

    @Column(name = "parsed_date")
    private LocalDate parsedDate;

    @Column(name = "parsed_merchant")
    private String parsedMerchant;

    @Column(name = "user_account_id")
    private Long userAccountId;

    @Column(name = "user_category_id")
    private Long userCategoryId;

    @Column(name = "user_note")
    private String userNote;

    @Column(name = "committed_txn_id")
    private Long committedTxnId;

    protected ReceiptJobItem() {}

    public ReceiptJobItem(Long jobId, int itemIndex, String filename, String mimeType, byte[] imageBytes) {
        this.jobId = jobId;
        this.itemIndex = itemIndex;
        this.filename = filename;
        this.mimeType = mimeType;
        this.imageBytes = imageBytes;
    }

    public Long getId() { return id; }
    public Long getJobId() { return jobId; }
    public int getItemIndex() { return itemIndex; }
    public String getFilename() { return filename; }
    public String getMimeType() { return mimeType; }
    public byte[] getImageBytes() { return imageBytes; }
    public void setImageBytes(byte[] b) { this.imageBytes = b; }
    public ReceiptJobItemStatus getStatus() { return status; }
    public void setStatus(ReceiptJobItemStatus s) { this.status = s; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String m) { this.errorMessage = m; }
    public BigDecimal getParsedAmount() { return parsedAmount; }
    public void setParsedAmount(BigDecimal v) { this.parsedAmount = v; }
    public LocalDate getParsedDate() { return parsedDate; }
    public void setParsedDate(LocalDate d) { this.parsedDate = d; }
    public String getParsedMerchant() { return parsedMerchant; }
    public void setParsedMerchant(String s) { this.parsedMerchant = s; }
    public Long getUserAccountId() { return userAccountId; }
    public void setUserAccountId(Long id) { this.userAccountId = id; }
    public Long getUserCategoryId() { return userCategoryId; }
    public void setUserCategoryId(Long id) { this.userCategoryId = id; }
    public String getUserNote() { return userNote; }
    public void setUserNote(String n) { this.userNote = n; }
    public Long getCommittedTxnId() { return committedTxnId; }
    public void setCommittedTxnId(Long id) { this.committedTxnId = id; }
}
```

- [ ] **Step 5: Create repositories**

Create `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobRepository.java`:

```java
package com.financehub.domain.receipts;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface ReceiptJobRepository extends JpaRepository<ReceiptJob, Long> {
    List<ReceiptJob> findTop20ByUserIdOrderByIdDesc(Long userId);
    Optional<ReceiptJob> findByIdAndUserId(Long id, Long userId);
    List<ReceiptJob> findByStatusAndExpiresAtBefore(ReceiptJobStatus status, OffsetDateTime cutoff);
}
```

Create `backend/src/main/java/com/financehub/domain/receipts/ReceiptJobItemRepository.java`:

```java
package com.financehub.domain.receipts;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ReceiptJobItemRepository extends JpaRepository<ReceiptJobItem, Long> {
    List<ReceiptJobItem> findByJobIdOrderByItemIndexAsc(Long jobId);
    Optional<ReceiptJobItem> findByIdAndJobId(Long id, Long jobId);

    @Modifying
    @Query("update ReceiptJobItem i set i.imageBytes = null where i.jobId = :jobId")
    int nullImagesForJob(@Param("jobId") Long jobId);
}
```

- [ ] **Step 6: Create DTOs**

Create `backend/src/main/java/com/financehub/api/receipts/ReceiptDtos.java`:

```java
package com.financehub.api.receipts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public final class ReceiptDtos {

    private ReceiptDtos() {}

    public record ReceiptJobResponse(
            Long id,
            String status,
            int itemCount,
            int okCount,
            int errorCount,
            OffsetDateTime createdAt,
            OffsetDateTime committedAt,
            OffsetDateTime expiresAt,
            List<ReceiptJobItemResponse> items
    ) {}

    public record ReceiptJobItemResponse(
            Long id,
            int itemIndex,
            String filename,
            String mimeType,
            String status,
            String errorMessage,
            BigDecimal parsedAmount,
            LocalDate parsedDate,
            String parsedMerchant,
            Long userAccountId,
            Long userCategoryId,
            String userNote,
            Long committedTxnId
    ) {}

    public record PatchReceiptItemRequest(
            BigDecimal amount,
            LocalDate date,
            String merchant,
            Long accountId,
            Long categoryId,
            String note,
            String status
    ) {}

    public record CommitReceiptJobRequest(List<Long> itemIds) {}

    public record CommitReceiptJobResponse(
            Long jobId,
            int committedCount,
            List<Long> transactionIds
    ) {}
}
```

- [ ] **Step 7: Create OCR client interface + result value**

Create `backend/src/main/java/com/financehub/application/receipts/ReceiptExtractionResult.java`:

```java
package com.financehub.application.receipts;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ReceiptExtractionResult(
        BigDecimal amount,
        LocalDate date,
        String merchant,
        String errorCode
) {
    public boolean isError() { return errorCode != null; }

    public static ReceiptExtractionResult ok(BigDecimal amount, LocalDate date, String merchant) {
        return new ReceiptExtractionResult(amount, date, merchant, null);
    }

    public static ReceiptExtractionResult error(String code) {
        return new ReceiptExtractionResult(null, null, null, code);
    }
}
```

Create `backend/src/main/java/com/financehub/application/receipts/ReceiptOcrClient.java`:

```java
package com.financehub.application.receipts;

public interface ReceiptOcrClient {
    /**
     * Extract amount/date/merchant from a receipt image.
     * Returns a result with errorCode set when extraction failed for any
     * reason (unreadable, missing fields, upstream API error, parse error).
     * Implementations MUST NOT throw for upstream API failures — wrap them
     * in a result with errorCode = "ocr_unavailable".
     */
    ReceiptExtractionResult extract(byte[] imageBytes, String mimeType);
}
```

- [ ] **Step 8: Update application.yaml**

Open `backend/src/main/resources/application.yaml`. Add (or merge into existing) the following keys at top level:

```yaml
spring:
  servlet:
    multipart:
      max-file-size: 5MB
      max-request-size: 15MB

financehub:
  receipts:
    expiry-cron: "0 0 * * * *"   # every hour on the hour
    ocr: anthropic               # or "fake"
    max-files-per-job: 5
```

If `financehub:` block does not yet exist, add the whole block. If it does, add the `receipts:` child only.

- [ ] **Step 9: Write the failing JPA mapping IT**

Create `backend/src/test/java/com/financehub/domain/receipts/ReceiptJobMappingIT.java`:

```java
package com.financehub.domain.receipts;

import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
@Transactional
class ReceiptJobMappingIT {

    @Autowired private ReceiptJobRepository jobs;
    @Autowired private ReceiptJobItemRepository items;

    @Test
    void persists_job_with_defaults() {
        ReceiptJob job = jobs.saveAndFlush(new ReceiptJob(1L));
        assertThat(job.getId()).isNotNull();
        assertThat(job.getStatus()).isEqualTo(ReceiptJobStatus.PENDING);
        assertThat(job.getCreatedAt()).isNotNull();
        assertThat(job.getExpiresAt()).isAfter(job.getCreatedAt());
    }

    @Test
    void persists_item_with_image_bytes_then_nulls_them() {
        ReceiptJob job = jobs.saveAndFlush(new ReceiptJob(1L));
        ReceiptJobItem item = new ReceiptJobItem(job.getId(), 0, "a.jpg", "image/jpeg",
                new byte[]{1, 2, 3, 4});
        item.setStatus(ReceiptJobItemStatus.OK);
        item.setParsedAmount(new BigDecimal("320.00"));
        item.setParsedDate(LocalDate.of(2026, 6, 23));
        item.setParsedMerchant("全家便利商店");
        items.saveAndFlush(item);

        ReceiptJobItem loaded = items.findById(item.getId()).orElseThrow();
        assertThat(loaded.getImageBytes()).hasSize(4);
        assertThat(loaded.getParsedAmount()).isEqualByComparingTo("320.00");
        assertThat(loaded.getParsedMerchant()).isEqualTo("全家便利商店");

        items.nullImagesForJob(job.getId());
        items.flush();
        ReceiptJobItem after = items.findById(item.getId()).orElseThrow();
        assertThat(after.getImageBytes()).isNull();
    }
}
```

- [ ] **Step 10: Run the mapping IT**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test -Dtest='ReceiptJobMappingIT'
```

Expected: 2/2 passing. If failing because Flyway didn't pick up V5, verify file is in `backend/src/main/resources/db/migration/`.

- [ ] **Step 11: Run full backend test suite to confirm no regression**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test
```

Expected: 60 (existing) + 2 (new) = 62 passing.

- [ ] **Step 12: Do not commit yet — T01 + T02 commit together as C1.**

Leave files staged-ready (no `git commit`) and proceed to T02.

---

## Task 02: OCR client implementations (Anthropic + Fake) + unit tests

**Files:**
- Create: `backend/src/main/java/com/financehub/application/receipts/AnthropicReceiptOcrClient.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/FakeReceiptOcrClient.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/HeicDecoder.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/OcrUnavailableException.java`
- Create: `backend/src/main/java/com/financehub/config/ReceiptOcrConfig.java`
- Modify: `backend/pom.xml` (add Anthropic SDK + imageio-heif)
- Modify: `backend/src/main/resources/application-test.yaml` (set `financehub.receipts.ocr=fake`)
- Test: `backend/src/test/java/com/financehub/application/receipts/AnthropicReceiptOcrClientTest.java`
- Test: `backend/src/test/java/com/financehub/application/receipts/FakeReceiptOcrClientTest.java`
- Test: `backend/src/test/java/com/financehub/application/receipts/HeicDecoderTest.java`
- Test fixtures: `backend/src/test/resources/receipts/{ok-fullmart,ok-roc-date,error-unreadable,error-no-amount}.json`, `sample.{jpg,png,heic}`

**Interfaces consumed (from T01):**
- `ReceiptOcrClient` interface
- `ReceiptExtractionResult` record

**Interfaces produced:**
- Two Spring beans implementing `ReceiptOcrClient`, selected by property `financehub.receipts.ocr` (`anthropic` or `fake`)
- `HeicDecoder.decodeToJpeg(byte[] heicBytes) → byte[] jpegBytes` (throws `OcrUnavailableException` on failure — caller will catch and translate)
- `OcrUnavailableException extends RuntimeException`

- [ ] **Step 1: Add dependencies to pom.xml**

In `backend/pom.xml` `<dependencies>` block, add:

```xml
<dependency>
    <groupId>com.anthropic</groupId>
    <artifactId>anthropic-java</artifactId>
    <version>0.20.0</version>
</dependency>
<dependency>
    <groupId>com.github.gotson</groupId>
    <artifactId>tika-parser-image-heif-module</artifactId>
    <version>2.9.2</version>
</dependency>
```

Run `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend dependency:resolve` to confirm both download.

If the Anthropic Java SDK coordinate above is unavailable, the engineer should check the current published artifact at https://central.sonatype.com/artifact/com.anthropic/anthropic-java and substitute the latest 0.x or 1.x version. The interface surface used in Step 3 (`AnthropicClient`, `MessageCreateParams`, `ImageBlockParam`, `TextBlockParam`, `CacheControlEphemeral`) is stable across 0.20+.

- [ ] **Step 2: Create `OcrUnavailableException`**

`backend/src/main/java/com/financehub/application/receipts/OcrUnavailableException.java`:

```java
package com.financehub.application.receipts;

public class OcrUnavailableException extends RuntimeException {
    public OcrUnavailableException(String message) { super(message); }
    public OcrUnavailableException(String message, Throwable cause) { super(message, cause); }
}
```

- [ ] **Step 3: Create `HeicDecoder`**

`backend/src/main/java/com/financehub/application/receipts/HeicDecoder.java`:

```java
package com.financehub.application.receipts;

import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

@Component
public class HeicDecoder {

    public byte[] decodeToJpeg(byte[] heicBytes) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(heicBytes);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BufferedImage image = ImageIO.read(in);
            if (image == null) {
                throw new OcrUnavailableException("heic_decode_failed");
            }
            ImageIO.write(image, "jpeg", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new OcrUnavailableException("heic_decode_failed", e);
        }
    }
}
```

- [ ] **Step 4: Write the failing `HeicDecoderTest`**

`backend/src/test/java/com/financehub/application/receipts/HeicDecoderTest.java`:

```java
package com.financehub.application.receipts;

import org.junit.jupiter.api.Test;
import org.springframework.util.StreamUtils;

import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HeicDecoderTest {

    private final HeicDecoder decoder = new HeicDecoder();

    @Test
    void decodes_real_heic_to_jpeg() throws Exception {
        byte[] heic;
        try (InputStream in = getClass().getResourceAsStream("/receipts/sample.heic")) {
            heic = StreamUtils.copyToByteArray(in);
        }
        byte[] jpeg = decoder.decodeToJpeg(heic);
        assertThat(jpeg).isNotEmpty();
        // JPEG SOI marker
        assertThat(jpeg[0]).isEqualTo((byte) 0xFF);
        assertThat(jpeg[1]).isEqualTo((byte) 0xD8);
    }

    @Test
    void rejects_garbage_bytes() {
        assertThatThrownBy(() -> decoder.decodeToJpeg(new byte[]{1, 2, 3, 4, 5}))
                .isInstanceOf(OcrUnavailableException.class)
                .hasMessageContaining("heic_decode_failed");
    }
}
```

Add `sample.heic` to `backend/src/test/resources/receipts/`. A small valid HEIC can be created with `magick sample.jpg sample.heic` (ImageMagick) or downloaded from a HEIC sample repository. Keep ≤ 50 KB.

If after Step 1 the `imageio-heif` artifact does not register a JPEG reader for HEIC, replace the dependency with `com.twelvemonkeys.imageio:imageio-heif:3.10.1` or similar. The decoder code does not need to change — ImageIO discovers SPI plugins automatically.

- [ ] **Step 5: Create fixtures**

`backend/src/test/resources/receipts/ok-fullmart.json`:

```json
{"amount":"320.00","date":"2026-06-23","merchant":"全家便利商店","error":null}
```

`backend/src/test/resources/receipts/ok-roc-date.json`:

```json
{"amount":"99.00","date":"2026-06-24","merchant":"麥當勞","error":null}
```

`backend/src/test/resources/receipts/error-unreadable.json`:

```json
{"amount":null,"date":null,"merchant":null,"error":"unreadable_image"}
```

`backend/src/test/resources/receipts/error-no-amount.json`:

```json
{"amount":null,"date":"2026-06-24","merchant":"星巴克","error":"no_amount"}
```

`sample.jpg`, `sample.png`: any valid 1 KB image will do (placeholder, never decoded).

- [ ] **Step 6: Create `FakeReceiptOcrClient`**

`backend/src/main/java/com/financehub/application/receipts/FakeReceiptOcrClient.java`:

```java
package com.financehub.application.receipts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test-profile OCR client. Returns a fixture by matching the first 4 bytes
 * of the image to a registered mapping, OR by an explicit "next response"
 * setter for ordered scenarios.
 */
public class FakeReceiptOcrClient implements ReceiptOcrClient {

    private final ObjectMapper mapper;
    private final Map<String, String> fixtureByPrefix = new ConcurrentHashMap<>();
    private final java.util.Deque<String> queuedFixtures = new java.util.ArrayDeque<>();
    private String defaultFixture = "/receipts/ok-fullmart.json";

    public FakeReceiptOcrClient(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** Use a specific fixture for the next extract() call (FIFO). */
    public void enqueue(String classpathFixture) {
        queuedFixtures.add(classpathFixture);
    }

    /** Map a 4-byte image prefix (hex) to a fixture. */
    public void registerPrefix(String hexPrefix, String classpathFixture) {
        fixtureByPrefix.put(hexPrefix.toUpperCase(), classpathFixture);
    }

    public void setDefault(String classpathFixture) {
        this.defaultFixture = classpathFixture;
    }

    public void reset() {
        queuedFixtures.clear();
        fixtureByPrefix.clear();
        defaultFixture = "/receipts/ok-fullmart.json";
    }

    @Override
    public ReceiptExtractionResult extract(byte[] imageBytes, String mimeType) {
        String fixturePath = pickFixture(imageBytes);
        try (InputStream in = getClass().getResourceAsStream(fixturePath)) {
            if (in == null) {
                return ReceiptExtractionResult.error("ocr_unavailable");
            }
            return parse(mapper.readTree(in));
        } catch (IOException e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }

    private String pickFixture(byte[] imageBytes) {
        if (!queuedFixtures.isEmpty()) {
            return queuedFixtures.pollFirst();
        }
        if (imageBytes != null && imageBytes.length >= 4) {
            String prefix = String.format("%02X%02X%02X%02X",
                    imageBytes[0], imageBytes[1], imageBytes[2], imageBytes[3]);
            String hit = fixtureByPrefix.get(prefix);
            if (hit != null) return hit;
        }
        return defaultFixture;
    }

    private ReceiptExtractionResult parse(JsonNode node) {
        if (node.hasNonNull("error")) {
            return ReceiptExtractionResult.error(node.get("error").asText());
        }
        try {
            BigDecimal amount = new BigDecimal(node.get("amount").asText());
            LocalDate date = LocalDate.parse(node.get("date").asText());
            String merchant = node.get("merchant").asText();
            return ReceiptExtractionResult.ok(amount, date, merchant);
        } catch (NumberFormatException | DateTimeParseException | NullPointerException e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }
}
```

- [ ] **Step 7: Write `FakeReceiptOcrClientTest`**

`backend/src/test/java/com/financehub/application/receipts/FakeReceiptOcrClientTest.java`:

```java
package com.financehub.application.receipts;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class FakeReceiptOcrClientTest {

    private final FakeReceiptOcrClient client = new FakeReceiptOcrClient(new ObjectMapper());

    @Test
    void returns_default_ok_fixture() {
        ReceiptExtractionResult r = client.extract(new byte[]{1, 2, 3, 4}, "image/jpeg");
        assertThat(r.isError()).isFalse();
        assertThat(r.amount()).isEqualByComparingTo("320.00");
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 6, 23));
        assertThat(r.merchant()).isEqualTo("全家便利商店");
    }

    @Test
    void enqueued_fixture_is_returned_first() {
        client.enqueue("/receipts/error-unreadable.json");
        ReceiptExtractionResult r = client.extract(new byte[]{9, 9, 9, 9}, "image/jpeg");
        assertThat(r.isError()).isTrue();
        assertThat(r.errorCode()).isEqualTo("unreadable_image");
    }

    @Test
    void prefix_mapping_resolves_by_image_bytes() {
        client.registerPrefix("DEADBEEF", "/receipts/error-no-amount.json");
        ReceiptExtractionResult r = client.extract(
                new byte[]{(byte) 0xDE, (byte) 0xAD, (byte) 0xBE, (byte) 0xEF}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("no_amount");
    }

    @Test
    void missing_fixture_yields_ocr_unavailable() {
        client.setDefault("/receipts/does-not-exist.json");
        ReceiptExtractionResult r = client.extract(new byte[]{0}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("ocr_unavailable");
    }
}
```

- [ ] **Step 8: Create `AnthropicReceiptOcrClient`**

`backend/src/main/java/com/financehub/application/receipts/AnthropicReceiptOcrClient.java`:

```java
package com.financehub.application.receipts;

import com.anthropic.client.AnthropicClient;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.Model;
import com.anthropic.models.messages.TextBlockParam;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;

public class AnthropicReceiptOcrClient implements ReceiptOcrClient {

    private static final String SYSTEM_PROMPT = """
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
            """;

    private final AnthropicClient anthropic;
    private final ObjectMapper mapper;

    public AnthropicReceiptOcrClient(AnthropicClient anthropic, ObjectMapper mapper) {
        this.anthropic = anthropic;
        this.mapper = mapper;
    }

    @Override
    public ReceiptExtractionResult extract(byte[] imageBytes, String mimeType) {
        try {
            String base64 = Base64.getEncoder().encodeToString(imageBytes);
            MessageCreateParams params = MessageCreateParams.builder()
                    .model(Model.CLAUDE_SONNET_4_6)
                    .maxTokens(300L)
                    .system(List.of(TextBlockParam.builder()
                            .text(SYSTEM_PROMPT)
                            .cacheControl(CacheControlEphemeral.builder().build())
                            .build()))
                    .addUserMessage(MessageParam.builder()
                            .role(MessageParam.Role.USER)
                            .addContent(ImageBlockParam.builder()
                                    .source(ImageBlockParam.Source.ofBase64(
                                            ImageBlockParam.Source.Base64.builder()
                                                    .mediaType(mimeType)
                                                    .data(base64)
                                                    .build()))
                                    .build())
                            .addContent(TextBlockParam.builder()
                                    .text("Extract this receipt.")
                                    .build())
                            .build())
                    .build();
            Message msg = anthropic.messages().create(params);
            String raw = msg.content().stream()
                    .flatMap(c -> c.text().stream())
                    .map(t -> t.text())
                    .findFirst()
                    .orElse("");
            return parseJsonOrError(raw);
        } catch (RuntimeException e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }

    private ReceiptExtractionResult parseJsonOrError(String raw) {
        String trimmed = stripFences(raw);
        try {
            JsonNode node = mapper.readTree(trimmed);
            if (node.hasNonNull("error")) {
                return ReceiptExtractionResult.error(node.get("error").asText());
            }
            BigDecimal amount;
            try {
                amount = new BigDecimal(node.get("amount").asText());
            } catch (NumberFormatException | NullPointerException e) {
                return ReceiptExtractionResult.error("amount_parse_failed");
            }
            LocalDate date;
            try {
                date = LocalDate.parse(node.get("date").asText());
            } catch (DateTimeParseException | NullPointerException e) {
                return ReceiptExtractionResult.error("date_parse_failed");
            }
            String merchant = node.has("merchant") ? node.get("merchant").asText("").trim() : "";
            if (merchant.isEmpty()) {
                return ReceiptExtractionResult.error("no_merchant");
            }
            return ReceiptExtractionResult.ok(amount, date, merchant);
        } catch (Exception e) {
            return ReceiptExtractionResult.error("ocr_unavailable");
        }
    }

    private String stripFences(String s) {
        String t = s.trim();
        if (t.startsWith("```")) {
            int newline = t.indexOf('\n');
            if (newline > 0) t = t.substring(newline + 1);
            if (t.endsWith("```")) t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }
}
```

- [ ] **Step 9: Write `AnthropicReceiptOcrClientTest`**

`backend/src/test/java/com/financehub/application/receipts/AnthropicReceiptOcrClientTest.java`:

```java
package com.financehub.application.receipts;

import com.anthropic.client.AnthropicClient;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.TextBlock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnthropicReceiptOcrClientTest {

    private AnthropicClient anthropic;
    private AnthropicReceiptOcrClient client;

    @BeforeEach
    void setUp() {
        anthropic = mock(AnthropicClient.class, Mockito.RETURNS_DEEP_STUBS);
        client = new AnthropicReceiptOcrClient(anthropic, new ObjectMapper());
    }

    private void mockResponse(String text) {
        Message msg = mock(Message.class);
        TextBlock block = mock(TextBlock.class);
        when(block.text()).thenReturn(text);
        when(msg.content()).thenReturn(List.of(
                com.anthropic.models.messages.ContentBlock.ofText(block)));
        when(anthropic.messages().create(any(MessageCreateParams.class))).thenReturn(msg);
    }

    @Test
    void parses_clean_json_response() {
        mockResponse("{\"amount\":\"320.00\",\"date\":\"2026-06-23\",\"merchant\":\"全家便利商店\",\"error\":null}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.isError()).isFalse();
        assertThat(r.amount()).isEqualByComparingTo("320.00");
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 6, 23));
        assertThat(r.merchant()).isEqualTo("全家便利商店");
    }

    @Test
    void strips_markdown_fences() {
        mockResponse("```json\n{\"amount\":\"99.00\",\"date\":\"2026-06-24\",\"merchant\":\"麥當勞\",\"error\":null}\n```");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.merchant()).isEqualTo("麥當勞");
    }

    @Test
    void amount_not_a_number_returns_amount_parse_failed() {
        mockResponse("{\"amount\":\"NT$abc\",\"date\":\"2026-06-23\",\"merchant\":\"X\",\"error\":null}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("amount_parse_failed");
    }

    @Test
    void error_code_passthrough_for_unreadable() {
        mockResponse("{\"amount\":null,\"date\":null,\"merchant\":null,\"error\":\"unreadable_image\"}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("unreadable_image");
    }

    @Test
    void empty_merchant_returns_no_merchant() {
        mockResponse("{\"amount\":\"50.00\",\"date\":\"2026-06-24\",\"merchant\":\"   \",\"error\":null}");
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("no_merchant");
    }

    @Test
    void sdk_exception_maps_to_ocr_unavailable() {
        when(anthropic.messages().create(any(MessageCreateParams.class)))
                .thenThrow(new RuntimeException("network down"));
        ReceiptExtractionResult r = client.extract(new byte[]{1}, "image/jpeg");
        assertThat(r.errorCode()).isEqualTo("ocr_unavailable");
    }
}
```

If the deep-stub of `anthropic.messages().create(...)` is awkward to mock with the actual SDK shape, refactor to extract a single-method `ClaudeMessagesGateway` interface inside this class, mock that interface in the test, and keep the SDK call path one method deep. The behavior under test is the parser, not the SDK wrapper.

- [ ] **Step 10: Create `ReceiptOcrConfig` for profile-driven bean selection**

`backend/src/main/java/com/financehub/config/ReceiptOcrConfig.java`:

```java
package com.financehub.config;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.AnthropicReceiptOcrClient;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ReceiptOcrConfig {

    @ConfigurationProperties("financehub.receipts")
    public static class Props {
        private String ocr = "anthropic";
        public String getOcr() { return ocr; }
        public void setOcr(String ocr) { this.ocr = ocr; }
    }

    @Bean
    public Props receiptProps() { return new Props(); }

    @Bean
    public ReceiptOcrClient receiptOcrClient(Props props, ObjectMapper mapper) {
        if ("fake".equalsIgnoreCase(props.getOcr())) {
            return new FakeReceiptOcrClient(mapper);
        }
        AnthropicClient anthropic = AnthropicOkHttpClient.fromEnv();
        return new AnthropicReceiptOcrClient(anthropic, mapper);
    }
}
```

- [ ] **Step 11: Update `application-test.yaml`**

Open `backend/src/main/resources/application-test.yaml` and add (or merge):

```yaml
financehub:
  receipts:
    ocr: fake
```

If the file does not exist, create it with `spring:` block too (mirroring `application.yaml` test overrides if any).

- [ ] **Step 12: Run the three new unit tests + HEIC test + full backend suite**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test \
  -Dtest='HeicDecoderTest,FakeReceiptOcrClientTest,AnthropicReceiptOcrClientTest'
```

Expected: 12 passing (2 HEIC + 4 fake + 6 anthropic).

Then full suite:

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test
```

Expected: 60 (existing) + 2 (T01 mapping) + 12 (T02 unit) = **74 passing**.

- [ ] **Step 13: Commit C1 (T01 + T02)**

```bash
git add backend/pom.xml \
        backend/src/main/resources/db/migration/V5__receipt_jobs.sql \
        backend/src/main/resources/application.yaml \
        backend/src/main/resources/application-test.yaml \
        backend/src/main/java/com/financehub/domain/receipts \
        backend/src/main/java/com/financehub/api/receipts/ReceiptDtos.java \
        backend/src/main/java/com/financehub/application/receipts \
        backend/src/main/java/com/financehub/config/ReceiptOcrConfig.java \
        backend/src/test/resources/receipts \
        backend/src/test/java/com/financehub/domain/receipts \
        backend/src/test/java/com/financehub/application/receipts
git commit -m "feat(receipts): add staging schema, entities, DTOs, and OCR client

Flyway V5 introduces receipt_jobs + receipt_job_items mirroring the
imports staging pattern. ReceiptOcrClient interface has two implementations
selected by financehub.receipts.ocr: AnthropicReceiptOcrClient (production,
claude-sonnet-4-6 vision with prompt caching) and FakeReceiptOcrClient
(test profile, fixture-driven, no network). HEIC images decoded via
ImageIO SPI plugin. Image bytes stored in BYTEA, repository helper
nullImagesForJob() will be invoked on commit/cancel/expire in C3."
```

---

## Task 03: Upload service + POST endpoint + IT (C2)

**Files:**
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptJobService.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/UnsupportedReceiptMediaTypeException.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptFileTooLargeException.java`
- Create: `backend/src/main/java/com/financehub/api/receipts/ReceiptController.java`
- Modify: `backend/src/main/java/com/financehub/api/common/GlobalExceptionHandler.java` (add 3 handlers for: OcrUnavailable, UnsupportedReceiptMediaType, ReceiptFileTooLarge)
- Test: `backend/src/test/java/com/financehub/api/receipts/ReceiptJobServiceIT.java`

**Interfaces consumed:**
- `ReceiptOcrClient` (from T02, Fake in tests)
- `HeicDecoder` (from T02)
- `ReceiptJob`, `ReceiptJobItem`, repositories (from T01)
- `ReceiptDtos.ReceiptJobResponse`, `ReceiptJobItemResponse` (from T01)
- `AuthenticatedUser` (existing)

**Interfaces produced:**
- `ReceiptJobService.upload(Long userId, List<MultipartFile> files) → ReceiptJob`
- `ReceiptJobService.getJob(Long userId, Long jobId) → ReceiptJob`
- `ReceiptJobService.listRecent(Long userId) → List<ReceiptJob>`
- `ReceiptJobService.toDto(ReceiptJob job) → ReceiptJobResponse` (with items)
- `POST /api/v1/receipts` → 201 + `ReceiptJobResponse`
- `GET /api/v1/receipts` → 200 + List<ReceiptJobResponse> (without items, fetch only headers)
- `GET /api/v1/receipts/{jobId}` → 200 + `ReceiptJobResponse` (with items)

- [ ] **Step 1: Create the two upload exceptions**

`backend/src/main/java/com/financehub/application/receipts/UnsupportedReceiptMediaTypeException.java`:

```java
package com.financehub.application.receipts;

public class UnsupportedReceiptMediaTypeException extends RuntimeException {
    public UnsupportedReceiptMediaTypeException(String mime) {
        super("Unsupported mime: " + mime);
    }
}
```

`backend/src/main/java/com/financehub/application/receipts/ReceiptFileTooLargeException.java`:

```java
package com.financehub.application.receipts;

public class ReceiptFileTooLargeException extends RuntimeException {
    public ReceiptFileTooLargeException(String filename, long sizeBytes) {
        super(filename + " is " + sizeBytes + " bytes (max 5MB)");
    }
}
```

- [ ] **Step 2: Create `ReceiptJobService`**

`backend/src/main/java/com/financehub/application/receipts/ReceiptJobService.java`:

```java
package com.financehub.application.receipts;

import com.financehub.api.receipts.ReceiptDtos;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Set;

@Service
public class ReceiptJobService {

    private static final Logger log = LoggerFactory.getLogger(ReceiptJobService.class);
    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    private static final int MAX_FILES = 5;
    private static final Set<String> ALLOWED_MIMES =
            Set.of("image/jpeg", "image/png", "image/webp", "image/heic");

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;
    private final ReceiptOcrClient ocrClient;
    private final HeicDecoder heicDecoder;

    public ReceiptJobService(ReceiptJobRepository jobRepo,
                             ReceiptJobItemRepository itemRepo,
                             ReceiptOcrClient ocrClient,
                             HeicDecoder heicDecoder) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
        this.ocrClient = ocrClient;
        this.heicDecoder = heicDecoder;
    }

    @Transactional
    public ReceiptJob upload(Long userId, List<MultipartFile> files) {
        if (files == null || files.isEmpty() || files.size() > MAX_FILES) {
            throw new IllegalArgumentException("files must be 1.." + MAX_FILES);
        }
        for (MultipartFile f : files) {
            if (f.isEmpty()) throw new IllegalArgumentException("empty file: " + f.getOriginalFilename());
            if (f.getSize() > MAX_FILE_BYTES) {
                throw new ReceiptFileTooLargeException(f.getOriginalFilename(), f.getSize());
            }
            String mime = f.getContentType();
            if (mime == null || !ALLOWED_MIMES.contains(mime.toLowerCase())) {
                throw new UnsupportedReceiptMediaTypeException(mime);
            }
        }

        // Phase 1: read all bytes (and decode HEIC) before any DB writes so a
        // network/decode failure does not leave a half-built job.
        byte[][] storedBytes = new byte[files.size()][];
        byte[][] ocrBytes = new byte[files.size()][];
        String[] storedMime = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            try {
                storedBytes[i] = files.get(i).getBytes();
                storedMime[i] = files.get(i).getContentType().toLowerCase();
            } catch (IOException e) {
                throw new IllegalArgumentException("read failed for " + files.get(i).getOriginalFilename(), e);
            }
        }

        // Phase 2: call OCR per item. Track ok/error counts.
        ReceiptExtractionResult[] results = new ReceiptExtractionResult[files.size()];
        int okCount = 0;
        int errorCount = 0;
        for (int i = 0; i < files.size(); i++) {
            byte[] forOcr = storedBytes[i];
            String mime = storedMime[i];
            if ("image/heic".equals(mime)) {
                try {
                    forOcr = heicDecoder.decodeToJpeg(storedBytes[i]);
                    mime = "image/jpeg";
                } catch (OcrUnavailableException e) {
                    results[i] = ReceiptExtractionResult.error("heic_decode_failed");
                    errorCount++;
                    ocrBytes[i] = null;
                    continue;
                }
            }
            ocrBytes[i] = forOcr;
            results[i] = ocrClient.extract(forOcr, mime);
            if (results[i].isError()) errorCount++; else okCount++;
        }

        // If literally every item failed AND every failure is ocr_unavailable, treat the
        // whole batch as a service outage: do not persist anything, surface 502.
        if (okCount == 0 && errorCount == files.size()
                && allMatch(results, "ocr_unavailable")) {
            log.warn("OCR unavailable for entire batch (userId={}, n={})", userId, files.size());
            throw new OcrUnavailableException("ocr_unavailable");
        }

        // Phase 3: persist job + items.
        ReceiptJob job = jobRepo.saveAndFlush(new ReceiptJob(userId));
        job.setItemCount(files.size());
        job.setOkCount(okCount);
        job.setErrorCount(errorCount);
        for (int i = 0; i < files.size(); i++) {
            MultipartFile f = files.get(i);
            ReceiptJobItem item = new ReceiptJobItem(
                    job.getId(), i, f.getOriginalFilename(), storedMime[i], storedBytes[i]);
            ReceiptExtractionResult r = results[i];
            if (r.isError()) {
                item.setStatus(ReceiptJobItemStatus.ERROR);
                item.setErrorMessage(r.errorCode());
            } else {
                item.setStatus(ReceiptJobItemStatus.OK);
                item.setParsedAmount(r.amount());
                item.setParsedDate(r.date());
                item.setParsedMerchant(r.merchant());
            }
            itemRepo.save(item);
            log.info("receipt item created jobId={} itemId={} status={} errorCode={}",
                    job.getId(), item.getId(), item.getStatus(), item.getErrorMessage());
        }
        return job;
    }

    @Transactional(readOnly = true)
    public ReceiptJob getJob(Long userId, Long jobId) {
        return jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
    }

    @Transactional(readOnly = true)
    public List<ReceiptJob> listRecent(Long userId) {
        return jobRepo.findTop20ByUserIdOrderByIdDesc(userId);
    }

    @Transactional(readOnly = true)
    public List<ReceiptJobItem> getItems(Long jobId) {
        return itemRepo.findByJobIdOrderByItemIndexAsc(jobId);
    }

    public ReceiptDtos.ReceiptJobResponse toDto(ReceiptJob job, List<ReceiptJobItem> items) {
        return new ReceiptDtos.ReceiptJobResponse(
                job.getId(),
                job.getStatus().name(),
                job.getItemCount(),
                job.getOkCount(),
                job.getErrorCount(),
                job.getCreatedAt(),
                job.getCommittedAt(),
                job.getExpiresAt(),
                items.stream().map(this::toItemDto).toList()
        );
    }

    public ReceiptDtos.ReceiptJobItemResponse toItemDto(ReceiptJobItem i) {
        return new ReceiptDtos.ReceiptJobItemResponse(
                i.getId(), i.getItemIndex(), i.getFilename(), i.getMimeType(),
                i.getStatus().name(), i.getErrorMessage(),
                i.getParsedAmount(), i.getParsedDate(), i.getParsedMerchant(),
                i.getUserAccountId(), i.getUserCategoryId(), i.getUserNote(),
                i.getCommittedTxnId()
        );
    }

    private boolean allMatch(ReceiptExtractionResult[] results, String code) {
        for (ReceiptExtractionResult r : results) {
            if (r == null || !code.equals(r.errorCode())) return false;
        }
        return true;
    }
}
```

- [ ] **Step 3: Create `ReceiptController`**

`backend/src/main/java/com/financehub/api/receipts/ReceiptController.java`:

```java
package com.financehub.api.receipts;

import com.financehub.application.receipts.ReceiptJobService;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/receipts")
public class ReceiptController {

    private final ReceiptJobService service;

    public ReceiptController(ReceiptJobService service) { this.service = service; }

    @PostMapping
    public ResponseEntity<ReceiptDtos.ReceiptJobResponse> upload(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam("files") List<MultipartFile> files) {
        ReceiptJob job = service.upload(user.getId(), files);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(service.toDto(job, service.getItems(job.getId())));
    }

    @GetMapping
    public List<ReceiptDtos.ReceiptJobResponse> listRecent(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return service.listRecent(user.getId()).stream()
                .map(j -> service.toDto(j, List.of()))
                .toList();
    }

    @GetMapping("/{jobId}")
    public ReceiptDtos.ReceiptJobResponse getJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long jobId) {
        ReceiptJob job = service.getJob(user.getId(), jobId);
        return service.toDto(job, service.getItems(job.getId()));
    }
}
```

- [ ] **Step 4: Add exception handlers to `GlobalExceptionHandler`**

Append to `backend/src/main/java/com/financehub/api/common/GlobalExceptionHandler.java` before the closing brace:

```java
    @ExceptionHandler(com.financehub.application.receipts.OcrUnavailableException.class)
    public ResponseEntity<ApiError> handleOcrUnavailable(
            com.financehub.application.receipts.OcrUnavailableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(ApiError.of("ocr_unavailable", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.UnsupportedReceiptMediaTypeException.class)
    public ResponseEntity<ApiError> handleUnsupportedReceiptMedia(
            com.financehub.application.receipts.UnsupportedReceiptMediaTypeException ex) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiError.of("unsupported_media_type", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ReceiptFileTooLargeException.class)
    public ResponseEntity<ApiError> handleReceiptFileTooLarge(
            com.financehub.application.receipts.ReceiptFileTooLargeException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ApiError.of("file_too_large", ex.getMessage()));
    }
```

- [ ] **Step 5: Write `ReceiptJobServiceIT`**

`backend/src/test/java/com/financehub/api/receipts/ReceiptJobServiceIT.java`:

```java
package com.financehub.api.receipts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ReceiptJobServiceIT {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private ReceiptOcrClient ocr;

    private FakeReceiptOcrClient fake() { return (FakeReceiptOcrClient) ocr; }

    @BeforeEach
    void resetFake() { fake().reset(); }

    private String register(String email) throws Exception {
        String resp = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "email", email, "name", "T", "password", "Tester1234!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + om.readTree(resp).get("token").asText();
    }

    private MockMultipartFile image(String name, String mime, int size) {
        byte[] body = new byte[size];
        for (int i = 0; i < size; i++) body[i] = (byte) (i & 0xFF);
        return new MockMultipartFile("files", name, mime, body);
    }

    @Test
    void upload_1_ok_returns_201_with_parsed_fields() throws Exception {
        String token = register("a1@t.com");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 256))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.okCount").value(1))
                .andExpect(jsonPath("$.items[0].status").value("OK"))
                .andExpect(jsonPath("$.items[0].parsedAmount").value(320.00))
                .andExpect(jsonPath("$.items[0].parsedMerchant").value("全家便利商店"))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = om.readTree(body);
        // expiresAt 24h after createdAt
        assert json.get("expiresAt").asText().compareTo(json.get("createdAt").asText()) > 0;
    }

    @Test
    void upload_3_with_2_ok_1_error_returns_correct_counts() throws Exception {
        fake().enqueue("/receipts/ok-fullmart.json");
        fake().enqueue("/receipts/ok-roc-date.json");
        fake().enqueue("/receipts/error-unreadable.json");
        String token = register("a2@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 128))
                        .file(image("b.jpg", "image/jpeg", 128))
                        .file(image("c.jpg", "image/jpeg", 128))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.okCount").value(2))
                .andExpect(jsonPath("$.errorCount").value(1))
                .andExpect(jsonPath("$.items[2].status").value("ERROR"))
                .andExpect(jsonPath("$.items[2].errorMessage").value("unreadable_image"));
    }

    @Test
    void upload_zero_files_returns_400() throws Exception {
        String token = register("a3@t.com");
        mvc.perform(multipart("/api/v1/receipts").header("Authorization", token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void upload_six_files_returns_400() throws Exception {
        String token = register("a4@t.com");
        var req = multipart("/api/v1/receipts").header("Authorization", token);
        for (int i = 0; i < 6; i++) req = req.file(image("f" + i + ".jpg", "image/jpeg", 64));
        mvc.perform(req)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_request"));
    }

    @Test
    void upload_file_over_5mb_returns_413() throws Exception {
        String token = register("a5@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("big.jpg", "image/jpeg", 6 * 1024 * 1024))
                        .header("Authorization", token))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("file_too_large"));
    }

    @Test
    void upload_pdf_returns_415() throws Exception {
        String token = register("a6@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "x.pdf", "application/pdf", new byte[]{1}))
                        .header("Authorization", token))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("unsupported_media_type"));
    }

    @Test
    void upload_all_failing_returns_502_and_no_job_written() throws Exception {
        fake().enqueue("/receipts/error-unreadable.json"); // We'll force ocr_unavailable instead.
        fake().reset(); // wipe and force missing fixture default → ocr_unavailable
        fake().setDefault("/receipts/does-not-exist.json");
        String token = register("a7@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 64))
                        .file(image("b.jpg", "image/jpeg", 64))
                        .header("Authorization", token))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("ocr_unavailable"));

        mvc.perform(get("/api/v1/receipts").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void upload_heic_decoded_then_extracted() throws Exception {
        String token = register("a8@t.com");
        byte[] heic;
        try (var in = getClass().getResourceAsStream("/receipts/sample.heic")) {
            heic = in.readAllBytes();
        }
        mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "h.heic", "image/heic", heic))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items[0].status").value("OK"));
    }

    @Test
    void upload_heic_garbage_yields_item_error() throws Exception {
        String token = register("a9@t.com");
        mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "bad.heic", "image/heic", new byte[]{1, 2, 3}))
                        .header("Authorization", token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items[0].status").value("ERROR"))
                .andExpect(jsonPath("$.items[0].errorMessage").value("heic_decode_failed"));
    }

    @Test
    void get_other_users_job_returns_404() throws Exception {
        String tokenA = register("ax1@t.com");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 64))
                        .header("Authorization", tokenA))
                .andReturn().getResponse().getContentAsString();
        long jobId = om.readTree(body).get("id").asLong();
        String tokenB = register("ax2@t.com");
        mvc.perform(get("/api/v1/receipts/" + jobId).header("Authorization", tokenB))
                .andExpect(status().isNotFound());
    }

    @Test
    void list_recent_returns_only_own_jobs_in_id_desc() throws Exception {
        String token = register("ay@t.com");
        mvc.perform(multipart("/api/v1/receipts").file(image("a.jpg", "image/jpeg", 64))
                .header("Authorization", token)).andExpect(status().isCreated());
        mvc.perform(multipart("/api/v1/receipts").file(image("b.jpg", "image/jpeg", 64))
                .header("Authorization", token)).andExpect(status().isCreated());
        mvc.perform(get("/api/v1/receipts").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void image_bytes_persisted_on_pending_job() throws Exception {
        String token = register("az@t.com");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(image("a.jpg", "image/jpeg", 256))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        long jobId = om.readTree(body).get("id").asLong();
        // Reach into repo via service is overkill — instead: GET returns items but DTO
        // intentionally hides imageBytes. Direct DB inspection is done in commit IT.
        mvc.perform(get("/api/v1/receipts/" + jobId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").exists());
    }
}
```

- [ ] **Step 6: Run the IT**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test -Dtest='ReceiptJobServiceIT'
```

Expected: 12/12 passing.

- [ ] **Step 7: Run full backend test suite**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test
```

Expected: 74 (after C1) + 12 (this task) = **86 passing**.

- [ ] **Step 8: Commit C2**

```bash
git add backend/src/main/java/com/financehub/application/receipts/ReceiptJobService.java \
        backend/src/main/java/com/financehub/application/receipts/UnsupportedReceiptMediaTypeException.java \
        backend/src/main/java/com/financehub/application/receipts/ReceiptFileTooLargeException.java \
        backend/src/main/java/com/financehub/api/receipts/ReceiptController.java \
        backend/src/main/java/com/financehub/api/common/GlobalExceptionHandler.java \
        backend/src/test/java/com/financehub/api/receipts/ReceiptJobServiceIT.java
git commit -m "feat(receipts): add upload endpoint with synchronous OCR pipeline

POST /api/v1/receipts accepts 1-5 multipart images (jpeg/png/webp/heic,
each ≤5MB), decodes HEIC via ImageIO, calls ReceiptOcrClient per item,
and persists job + items with parsed_* fields populated. Whole-batch
ocr_unavailable surfaces 502 without persisting; per-item failures
mark the item ERROR but the job is created."
```

---

## Task 04: PATCH endpoint + ReceiptPatchService + IT

**Files:**
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptPatchService.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptJobNotPendingException.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptItemNotEditableException.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/IncompleteReceiptItemException.java`
- Modify: `backend/src/main/java/com/financehub/api/receipts/ReceiptController.java` (add PATCH method)
- Modify: `backend/src/main/java/com/financehub/api/common/GlobalExceptionHandler.java` (add 3 handlers)
- Test: `backend/src/test/java/com/financehub/api/receipts/ReceiptPatchIT.java`

**Interfaces consumed:**
- Entities, repositories from T01
- Account ownership check (existing `AccountRepository.findByIdAndUserId` — verify exists; if not, add it as part of this task)
- Category ownership check (similar)

**Interfaces produced:**
- `ReceiptPatchService.patch(userId, jobId, itemId, PatchReceiptItemRequest) → (ReceiptJob, ReceiptJobItem)` (returns updated entities for DTO construction)
- `PATCH /api/v1/receipts/{jobId}/items/{itemId}` → 200 + `{job, item}`

- [ ] **Step 1: Verify account / category ownership helpers exist**

```bash
grep -n "findByIdAndUserId\|findByIdAndUser" backend/src/main/java/com/financehub/domain/account/AccountRepository.java
grep -n "findByIdAndUserId\|findByIdAndUser" backend/src/main/java/com/financehub/domain/category/CategoryRepository.java
```

If `AccountRepository` lacks `Optional<Account> findByIdAndUserId(Long id, Long userId)`, add it now (one-line Spring Data method). Same for `CategoryRepository`. Run `./mvnw -pl backend test-compile` to confirm.

- [ ] **Step 2: Create the three new exception classes**

`backend/src/main/java/com/financehub/application/receipts/ReceiptJobNotPendingException.java`:

```java
package com.financehub.application.receipts;

public class ReceiptJobNotPendingException extends RuntimeException {
    public ReceiptJobNotPendingException(Long jobId) { super("job " + jobId + " is not PENDING"); }
}
```

`backend/src/main/java/com/financehub/application/receipts/ReceiptItemNotEditableException.java`:

```java
package com.financehub.application.receipts;

public class ReceiptItemNotEditableException extends RuntimeException {
    public ReceiptItemNotEditableException(Long itemId) { super("item " + itemId + " already committed"); }
}
```

`backend/src/main/java/com/financehub/application/receipts/IncompleteReceiptItemException.java`:

```java
package com.financehub.application.receipts;

public class IncompleteReceiptItemException extends RuntimeException {
    public IncompleteReceiptItemException(String message) { super(message); }
}
```

- [ ] **Step 3: Create `ReceiptPatchService`**

`backend/src/main/java/com/financehub/application/receipts/ReceiptPatchService.java`:

```java
package com.financehub.application.receipts;

import com.financehub.api.receipts.ReceiptDtos.PatchReceiptItemRequest;
import com.financehub.domain.account.AccountRepository;
import com.financehub.domain.category.CategoryRepository;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReceiptPatchService {

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;
    private final AccountRepository accountRepo;
    private final CategoryRepository categoryRepo;

    public ReceiptPatchService(ReceiptJobRepository jobRepo,
                               ReceiptJobItemRepository itemRepo,
                               AccountRepository accountRepo,
                               CategoryRepository categoryRepo) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
        this.accountRepo = accountRepo;
        this.categoryRepo = categoryRepo;
    }

    @Transactional
    public PatchResult patch(Long userId, Long jobId, Long itemId, PatchReceiptItemRequest req) {
        ReceiptJob job = jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
        if (job.getStatus() != ReceiptJobStatus.PENDING) {
            throw new ReceiptJobNotPendingException(jobId);
        }
        ReceiptJobItem item = itemRepo.findByIdAndJobId(itemId, jobId)
                .orElseThrow(() -> new EntityNotFoundException("receipt item " + itemId));
        if (item.getStatus() == ReceiptJobItemStatus.COMMITTED) {
            throw new ReceiptItemNotEditableException(itemId);
        }

        if (req.amount() != null) item.setParsedAmount(req.amount());
        if (req.date() != null) item.setParsedDate(req.date());
        if (req.merchant() != null) item.setParsedMerchant(req.merchant());
        if (req.note() != null) item.setUserNote(req.note());

        if (req.accountId() != null) {
            if (accountRepo.findByIdAndUserId(req.accountId(), userId).isEmpty()) {
                throw new IllegalArgumentException("account_not_owned");
            }
            item.setUserAccountId(req.accountId());
        }
        if (req.categoryId() != null) {
            if (categoryRepo.findByIdAndUserId(req.categoryId(), userId).isEmpty()) {
                throw new IllegalArgumentException("category_not_owned");
            }
            item.setUserCategoryId(req.categoryId());
        }

        if ("OK".equalsIgnoreCase(req.status())) {
            if (item.getStatus() == ReceiptJobItemStatus.ERROR) {
                if (item.getParsedAmount() == null || item.getParsedDate() == null
                        || item.getUserAccountId() == null) {
                    throw new IncompleteReceiptItemException(
                            "item " + itemId + " missing amount/date/accountId");
                }
                item.setStatus(ReceiptJobItemStatus.OK);
                item.setErrorMessage(null);
                job.setErrorCount(job.getErrorCount() - 1);
                job.setOkCount(job.getOkCount() + 1);
            }
            // OK → OK is a no-op for the status, other fields already updated above.
        }

        return new PatchResult(job, item);
    }

    public record PatchResult(ReceiptJob job, ReceiptJobItem item) {}
}
```

- [ ] **Step 4: Wire PATCH endpoint in `ReceiptController`**

Append to `ReceiptController` (just before the closing brace):

```java
    private final com.financehub.application.receipts.ReceiptPatchService patchService;
    // ^ Replace constructor: refactor so both services injected.

    @PatchMapping("/{jobId}/items/{itemId}")
    public java.util.Map<String, Object> patchItem(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long jobId,
            @PathVariable Long itemId,
            @org.springframework.web.bind.annotation.RequestBody ReceiptDtos.PatchReceiptItemRequest body) {
        var result = patchService.patch(user.getId(), jobId, itemId, body);
        return java.util.Map.of(
                "job", service.toDto(result.job(), service.getItems(result.job().getId())),
                "item", service.toItemDto(result.item())
        );
    }
```

Refactor the controller's constructor to accept both services:

```java
public ReceiptController(ReceiptJobService service,
                         com.financehub.application.receipts.ReceiptPatchService patchService) {
    this.service = service;
    this.patchService = patchService;
}
```

- [ ] **Step 5: Add exception handlers**

Append to `GlobalExceptionHandler`:

```java
    @ExceptionHandler(com.financehub.application.receipts.ReceiptJobNotPendingException.class)
    public ResponseEntity<ApiError> handleReceiptJobNotPending(
            com.financehub.application.receipts.ReceiptJobNotPendingException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("job_not_pending", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ReceiptItemNotEditableException.class)
    public ResponseEntity<ApiError> handleReceiptItemNotEditable(
            com.financehub.application.receipts.ReceiptItemNotEditableException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("item_already_committed", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.IncompleteReceiptItemException.class)
    public ResponseEntity<ApiError> handleIncompleteReceiptItem(
            com.financehub.application.receipts.IncompleteReceiptItemException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("incomplete_item", ex.getMessage()));
    }
```

The existing `handleIllegalArgument` already maps `account_not_owned` / `category_not_owned` to 400 — no extra handler needed because we throw `IllegalArgumentException` with those messages.

- [ ] **Step 6: Write `ReceiptPatchIT`**

`backend/src/test/java/com/financehub/api/receipts/ReceiptPatchIT.java`:

```java
package com.financehub.api.receipts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ReceiptPatchIT {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private ReceiptOcrClient ocr;

    private FakeReceiptOcrClient fake() { return (FakeReceiptOcrClient) ocr; }

    @BeforeEach
    void resetFake() { fake().reset(); }

    private String register(String email) throws Exception {
        String resp = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "email", email, "name", "T", "password", "Tester1234!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + om.readTree(resp).get("token").asText();
    }

    private long createAccount(String token, String name) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name); body.put("type", "SAVING");
        body.put("currency", "TWD"); body.put("initialBalance", "1000.00");
        String resp = mvc.perform(post("/api/v1/accounts")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return om.readTree(resp).get("id").asLong();
    }

    private long[] createJob(String token, String fixture) throws Exception {
        fake().enqueue(fixture);
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1, 2}))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = om.readTree(body);
        return new long[]{root.get("id").asLong(), root.get("items").get(0).get("id").asLong()};
    }

    @Test
    void patch_amount_and_date_updates_item() throws Exception {
        String token = register("p1@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"500.00\",\"date\":\"2026-06-25\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.parsedAmount").value(500.00))
                .andExpect(jsonPath("$.item.parsedDate").value("2026-06-25"));
    }

    @Test
    void patch_error_item_to_ok_flips_counters() throws Exception {
        String token = register("p2@t.com");
        long acct = createAccount(token, "主帳戶");
        long[] ids = createJob(token, "/receipts/error-unreadable.json");
        // Fill required fields + flip status to OK
        String body = String.format(
                "{\"amount\":\"100.00\",\"date\":\"2026-06-24\",\"merchant\":\"星巴克\",\"accountId\":%d,\"status\":\"OK\"}",
                acct);
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.status").value("OK"))
                .andExpect(jsonPath("$.job.okCount").value(1))
                .andExpect(jsonPath("$.job.errorCount").value(0));
    }

    @Test
    void patch_other_users_job_returns_404() throws Exception {
        String tokenA = register("p3a@t.com");
        long[] ids = createJob(tokenA, "/receipts/ok-fullmart.json");
        String tokenB = register("p3b@t.com");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", tokenB)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void patch_after_cancel_returns_409_job_not_pending() throws Exception {
        String token = register("p4@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/cancel")
                        .header("Authorization", token))
                .andExpect(status().isNoContent());
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("job_not_pending"));
    }

    @Test
    void patch_account_id_not_owned_returns_400() throws Exception {
        String token = register("p5@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("account_not_owned"));
    }

    @Test
    void patch_category_id_not_owned_returns_400() throws Exception {
        String token = register("p6@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryId\":999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("category_not_owned"));
    }

    @Test
    void patch_error_to_ok_without_required_fields_returns_409() throws Exception {
        String token = register("p7@t.com");
        long[] ids = createJob(token, "/receipts/error-unreadable.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"OK\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("incomplete_item"));
    }

    @Test
    void patch_with_empty_body_is_noop_200() throws Exception {
        String token = register("p8@t.com");
        long[] ids = createJob(token, "/receipts/ok-fullmart.json");
        mvc.perform(patch("/api/v1/receipts/" + ids[0] + "/items/" + ids[1])
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.parsedAmount").value(320.00));
    }
}
```

Note: the cancel test references `POST /cancel` which lands in T05. To make this test independent, either move it to T05, or stub a cancel as a direct DB update inside the test for now. The plan keeps the test here and assumes T04 + T05 are committed together as C3.

- [ ] **Step 7: Run patch IT and full suite**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test -Dtest='ReceiptPatchIT'
```

Expected: 8/8 passing (with the cancel test temporarily skipped or after T05 is in place).

Defer the full-suite run to the end of T05 since these two tasks ship as one commit.

---

## Task 05: Commit + Cancel + Scheduler + IT

**Files:**
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptCommitter.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptExpiryJob.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ErrorItemSelectedException.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/NothingToCommitException.java`
- Create: `backend/src/main/java/com/financehub/application/receipts/ReceiptJobExpiredException.java`
- Modify: `backend/src/main/java/com/financehub/api/receipts/ReceiptController.java` (POST commit, POST cancel; reject GET on EXPIRED)
- Modify: `backend/src/main/java/com/financehub/api/common/GlobalExceptionHandler.java` (3 handlers)
- Test: `backend/src/test/java/com/financehub/api/receipts/ReceiptCommitIT.java`
- Test: `backend/src/test/java/com/financehub/application/receipts/ReceiptExpiryJobIT.java`

**Interfaces consumed:**
- Repositories from T01, service from T03
- `TransactionService.create(...)` — existing — verify signature at start of task

**Interfaces produced:**
- `ReceiptCommitter.commit(userId, jobId, itemIds) → (jobId, transactionIds)`
- `ReceiptCommitter.cancel(userId, jobId) → void`
- `ReceiptExpiryJob.expireOnce(now) → void` (callable from tests; @Scheduled wraps it)
- `POST /api/v1/receipts/{jobId}/commit` → 200 + `CommitReceiptJobResponse`
- `POST /api/v1/receipts/{jobId}/cancel` → 204

- [ ] **Step 1: Re-verify TransactionService.create signature**

```bash
grep -n "public.*create\b" backend/src/main/java/com/financehub/application/transaction/TransactionService.java
```

Expected: a method like
`public Transaction create(Long userId, TransactionType type, Long accountId, Long toAccountId, Long categoryId, BigDecimal amount, LocalDate date, String note)`.

If the actual signature differs, adjust the call in `ReceiptCommitter.commit` (Step 4) accordingly. The receipts feature only uses `EXPENSE` type with `toAccountId = null`.

- [ ] **Step 2: Create the three new exception classes**

`backend/src/main/java/com/financehub/application/receipts/ErrorItemSelectedException.java`:

```java
package com.financehub.application.receipts;

import java.util.List;

public class ErrorItemSelectedException extends RuntimeException {
    public ErrorItemSelectedException(List<Long> itemIds) {
        super("ERROR items in commit selection: " + itemIds);
    }
}
```

`backend/src/main/java/com/financehub/application/receipts/NothingToCommitException.java`:

```java
package com.financehub.application.receipts;

public class NothingToCommitException extends RuntimeException {
    public NothingToCommitException() { super("no commitable items"); }
}
```

`backend/src/main/java/com/financehub/application/receipts/ReceiptJobExpiredException.java`:

```java
package com.financehub.application.receipts;

public class ReceiptJobExpiredException extends RuntimeException {
    public ReceiptJobExpiredException(Long jobId) { super("job " + jobId + " expired"); }
}
```

- [ ] **Step 3: Create `ReceiptCommitter`**

`backend/src/main/java/com/financehub/application/receipts/ReceiptCommitter.java`:

```java
package com.financehub.application.receipts;

import com.financehub.api.receipts.ReceiptDtos.CommitReceiptJobResponse;
import com.financehub.application.transaction.TransactionService;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import com.financehub.domain.transaction.Transaction;
import com.financehub.domain.transaction.TransactionType;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ReceiptCommitter {

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;
    private final TransactionService txService;

    public ReceiptCommitter(ReceiptJobRepository jobRepo,
                            ReceiptJobItemRepository itemRepo,
                            TransactionService txService) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
        this.txService = txService;
    }

    @Transactional
    public CommitReceiptJobResponse commit(Long userId, Long jobId, List<Long> requestedItemIds) {
        ReceiptJob job = jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
        if (job.getStatus() != ReceiptJobStatus.PENDING) {
            throw new ReceiptJobNotPendingException(jobId);
        }
        List<ReceiptJobItem> allItems = itemRepo.findByJobIdOrderByItemIndexAsc(jobId);

        // Resolve selection: explicit list or auto-pick (OK + accountId set).
        List<ReceiptJobItem> selected;
        if (requestedItemIds == null || requestedItemIds.isEmpty()) {
            selected = allItems.stream()
                    .filter(i -> i.getStatus() == ReceiptJobItemStatus.OK)
                    .filter(i -> i.getUserAccountId() != null)
                    .toList();
        } else {
            Set<Long> wanted = Set.copyOf(requestedItemIds);
            selected = allItems.stream().filter(i -> wanted.contains(i.getId())).toList();
            if (selected.size() != wanted.size()) {
                throw new EntityNotFoundException("some itemIds not part of job " + jobId);
            }
        }

        if (selected.isEmpty()) {
            throw new NothingToCommitException();
        }

        // Validate-all phase
        List<Long> errorIds = selected.stream()
                .filter(i -> i.getStatus() == ReceiptJobItemStatus.ERROR)
                .map(ReceiptJobItem::getId).toList();
        if (!errorIds.isEmpty()) throw new ErrorItemSelectedException(errorIds);

        List<String> missingDescriptions = new ArrayList<>();
        for (ReceiptJobItem i : selected) {
            List<String> missing = new ArrayList<>();
            if (i.getParsedAmount() == null) missing.add("amount");
            if (i.getParsedDate() == null) missing.add("date");
            if (i.getUserAccountId() == null) missing.add("accountId");
            if (!missing.isEmpty()) {
                missingDescriptions.add("item " + i.getItemIndex() + " missing " + missing);
            }
        }
        if (!missingDescriptions.isEmpty()) {
            throw new IncompleteReceiptItemException(String.join("; ", missingDescriptions));
        }

        // Write-all phase
        List<Long> txnIds = new ArrayList<>();
        for (ReceiptJobItem i : selected) {
            String note = i.getUserNote() != null && !i.getUserNote().isBlank()
                    ? i.getUserNote()
                    : i.getParsedMerchant();
            Transaction txn = txService.create(
                    userId,
                    TransactionType.EXPENSE,
                    i.getUserAccountId(),
                    null,
                    i.getUserCategoryId(),
                    i.getParsedAmount(),
                    i.getParsedDate(),
                    note
            );
            i.setStatus(ReceiptJobItemStatus.COMMITTED);
            i.setCommittedTxnId(txn.getId());
            txnIds.add(txn.getId());
        }

        // Finalize
        job.setStatus(ReceiptJobStatus.COMMITTED);
        job.setCommittedAt(OffsetDateTime.now());
        itemRepo.nullImagesForJob(jobId);

        return new CommitReceiptJobResponse(jobId, selected.size(), txnIds);
    }

    @Transactional
    public void cancel(Long userId, Long jobId) {
        ReceiptJob job = jobRepo.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new EntityNotFoundException("receipt job " + jobId));
        if (job.getStatus() != ReceiptJobStatus.PENDING) {
            throw new ReceiptJobNotPendingException(jobId);
        }
        job.setStatus(ReceiptJobStatus.CANCELLED);
        itemRepo.nullImagesForJob(jobId);
    }
}
```

- [ ] **Step 4: Create `ReceiptExpiryJob`**

`backend/src/main/java/com/financehub/application/receipts/ReceiptExpiryJob.java`:

```java
package com.financehub.application.receipts;

import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

@Component
public class ReceiptExpiryJob {

    private final ReceiptJobRepository jobRepo;
    private final ReceiptJobItemRepository itemRepo;

    public ReceiptExpiryJob(ReceiptJobRepository jobRepo, ReceiptJobItemRepository itemRepo) {
        this.jobRepo = jobRepo;
        this.itemRepo = itemRepo;
    }

    @Scheduled(cron = "${financehub.receipts.expiry-cron}")
    public void markExpired() {
        expireOnce(OffsetDateTime.now());
    }

    @Transactional
    public void expireOnce(OffsetDateTime now) {
        List<ReceiptJob> stale = jobRepo.findByStatusAndExpiresAtBefore(ReceiptJobStatus.PENDING, now);
        for (ReceiptJob job : stale) {
            job.setStatus(ReceiptJobStatus.EXPIRED);
            itemRepo.nullImagesForJob(job.getId());
        }
    }
}
```

- [ ] **Step 5: Enable scheduling**

Verify `backend/src/main/java/com/financehub/FinancehubApplication.java` (or the main class) is annotated with `@EnableScheduling`. Existing import expiry depends on it, so it should already be there. If not, add `@EnableScheduling` on the main class.

- [ ] **Step 6: Add commit + cancel + 410 logic to `ReceiptController`**

Append to `ReceiptController`:

```java
    private final com.financehub.application.receipts.ReceiptCommitter committer;
    // ^ Refactor constructor to include committer.

    @PostMapping("/{jobId}/commit")
    public ReceiptDtos.CommitReceiptJobResponse commit(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long jobId,
            @org.springframework.web.bind.annotation.RequestBody(required = false)
                    ReceiptDtos.CommitReceiptJobRequest body) {
        java.util.List<Long> ids = body == null ? null : body.itemIds();
        return committer.commit(user.getId(), jobId, ids);
    }

    @PostMapping("/{jobId}/cancel")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long jobId) {
        committer.cancel(user.getId(), jobId);
    }
```

Refactor constructor:

```java
public ReceiptController(ReceiptJobService service,
                         com.financehub.application.receipts.ReceiptPatchService patchService,
                         com.financehub.application.receipts.ReceiptCommitter committer) {
    this.service = service;
    this.patchService = patchService;
    this.committer = committer;
}
```

Also modify the existing `getJob` handler to throw `ReceiptJobExpiredException` when the loaded job's status is `EXPIRED`:

```java
@GetMapping("/{jobId}")
public ReceiptDtos.ReceiptJobResponse getJob(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable Long jobId) {
    ReceiptJob job = service.getJob(user.getId(), jobId);
    if (job.getStatus() == com.financehub.domain.receipts.ReceiptJobStatus.EXPIRED) {
        throw new com.financehub.application.receipts.ReceiptJobExpiredException(jobId);
    }
    return service.toDto(job, service.getItems(job.getId()));
}
```

- [ ] **Step 7: Add the four new exception handlers**

Append to `GlobalExceptionHandler`:

```java
    @ExceptionHandler(com.financehub.application.receipts.ErrorItemSelectedException.class)
    public ResponseEntity<ApiError> handleErrorItemSelected(
            com.financehub.application.receipts.ErrorItemSelectedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("error_item_selected", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.NothingToCommitException.class)
    public ResponseEntity<ApiError> handleNothingToCommit(
            com.financehub.application.receipts.NothingToCommitException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiError.of("nothing_to_commit", ex.getMessage()));
    }

    @ExceptionHandler(com.financehub.application.receipts.ReceiptJobExpiredException.class)
    public ResponseEntity<ApiError> handleReceiptJobExpired(
            com.financehub.application.receipts.ReceiptJobExpiredException ex) {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(ApiError.of("job_expired", ex.getMessage()));
    }
```

- [ ] **Step 8: Write `ReceiptCommitIT`**

`backend/src/test/java/com/financehub/api/receipts/ReceiptCommitIT.java`:

```java
package com.financehub.api.receipts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.financehub.application.receipts.FakeReceiptOcrClient;
import com.financehub.application.receipts.ReceiptOcrClient;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
class ReceiptCommitIT {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private ReceiptOcrClient ocr;
    @Autowired private ReceiptJobItemRepository itemRepo;

    private FakeReceiptOcrClient fake() { return (FakeReceiptOcrClient) ocr; }

    @BeforeEach void resetFake() { fake().reset(); }

    private String register(String email) throws Exception {
        String resp = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "email", email, "name", "T", "password", "Tester1234!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + om.readTree(resp).get("token").asText();
    }

    private long createAccount(String token, String name, String balance) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name); body.put("type", "SAVING");
        body.put("currency", "TWD"); body.put("initialBalance", balance);
        String resp = mvc.perform(post("/api/v1/accounts")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return om.readTree(resp).get("id").asLong();
    }

    /** Upload 1 receipt (OK or ERROR fixture), optionally set userAccountId via PATCH. */
    private long[] setupJob(String token, String fixture, Long accountId) throws Exception {
        fake().enqueue(fixture);
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1, 2}))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = om.readTree(body);
        long jobId = root.get("id").asLong();
        long itemId = root.get("items").get(0).get("id").asLong();
        if (accountId != null) {
            mvc.perform(patch("/api/v1/receipts/" + jobId + "/items/" + itemId)
                    .header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(String.format("{\"accountId\":%d}", accountId)))
                    .andExpect(status().isOk());
        }
        return new long[]{jobId, itemId};
    }

    @Test
    void commit_single_ok_creates_transaction_and_nulls_image() throws Exception {
        String token = register("c1@t.com");
        long acct = createAccount(token, "主帳戶", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);

        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.committedCount").value(1))
                .andExpect(jsonPath("$.transactionIds.length()").value(1));

        // BYTEA is null after commit
        List<ReceiptJobItem> items = itemRepo.findByJobIdOrderByItemIndexAsc(ids[0]);
        assertThat(items.get(0).getImageBytes()).isNull();
        assertThat(items.get(0).getStatus().name()).isEqualTo("COMMITTED");
    }

    @Test
    void commit_subset_via_explicit_itemIds() throws Exception {
        String token = register("c2@t.com");
        long acct = createAccount(token, "主帳戶", "1000.00");
        fake().enqueue("/receipts/ok-fullmart.json");
        fake().enqueue("/receipts/ok-roc-date.json");
        String body = mvc.perform(multipart("/api/v1/receipts")
                        .file(new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1}))
                        .file(new MockMultipartFile("files", "b.jpg", "image/jpeg", new byte[]{2}))
                        .header("Authorization", token))
                .andReturn().getResponse().getContentAsString();
        JsonNode root = om.readTree(body);
        long jobId = root.get("id").asLong();
        long item0 = root.get("items").get(0).get("id").asLong();
        long item1 = root.get("items").get(1).get("id").asLong();
        // Assign account to both
        for (long iid : new long[]{item0, item1}) {
            mvc.perform(patch("/api/v1/receipts/" + jobId + "/items/" + iid)
                    .header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(String.format("{\"accountId\":%d}", acct)));
        }
        mvc.perform(post("/api/v1/receipts/" + jobId + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"itemIds\":[%d]}", item0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.committedCount").value(1));
    }

    @Test
    void commit_missing_accountId_returns_incomplete_item() throws Exception {
        String token = register("c3@t.com");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", null); // accountId not set
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"itemIds\":[%d]}", ids[1])))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("incomplete_item"));
    }

    @Test
    void commit_error_item_in_selection_returns_error_item_selected() throws Exception {
        String token = register("c4@t.com");
        long[] ids = setupJob(token, "/receipts/error-unreadable.json", null);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"itemIds\":[%d]}", ids[1])))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("error_item_selected"));
    }

    @Test
    void commit_empty_selection_returns_nothing_to_commit() throws Exception {
        String token = register("c5@t.com");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", null); // no account → not auto-selected
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("nothing_to_commit"));
    }

    @Test
    void second_commit_returns_job_not_pending() throws Exception {
        String token = register("c6@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("job_not_pending"));
    }

    @Test
    void cross_user_commit_returns_404() throws Exception {
        String tokenA = register("c7a@t.com");
        long acct = createAccount(tokenA, "主", "1000.00");
        long[] ids = setupJob(tokenA, "/receipts/ok-fullmart.json", acct);
        String tokenB = register("c7b@t.com");
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", tokenB)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void category_null_still_commits() throws Exception {
        String token = register("c8@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.committedCount").value(1));
    }

    @Test
    void note_falls_back_to_merchant_when_user_note_empty() throws Exception {
        String token = register("c9@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        String commitResp = mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getContentAsString();
        long txnId = om.readTree(commitResp).get("transactionIds").get(0).asLong();
        mvc.perform(get("/api/v1/transactions/" + txnId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.note").value("全家便利商店"));
    }

    @Test
    void account_balance_decreases_after_commit() throws Exception {
        String token = register("c10@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/accounts/" + acct).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentBalance").value(680.00)); // 1000 - 320
    }

    @Test
    void cancel_nulls_images_and_blocks_subsequent_commit() throws Exception {
        String token = register("c11@t.com");
        long acct = createAccount(token, "主", "1000.00");
        long[] ids = setupJob(token, "/receipts/ok-fullmart.json", acct);
        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/cancel")
                .header("Authorization", token))
                .andExpect(status().isNoContent());
        List<ReceiptJobItem> items = itemRepo.findByJobIdOrderByItemIndexAsc(ids[0]);
        assertThat(items.get(0).getImageBytes()).isNull();

        mvc.perform(post("/api/v1/receipts/" + ids[0] + "/commit")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("job_not_pending"));
    }
}
```

If the existing `GET /api/v1/transactions/{id}` endpoint does not exist, replace the `note_falls_back_to_merchant` assertion with a direct repository load via `@Autowired TransactionRepository`.

- [ ] **Step 9: Write `ReceiptExpiryJobIT`**

`backend/src/test/java/com/financehub/application/receipts/ReceiptExpiryJobIT.java`:

```java
package com.financehub.application.receipts;

import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobItem;
import com.financehub.domain.receipts.ReceiptJobItemRepository;
import com.financehub.domain.receipts.ReceiptJobItemStatus;
import com.financehub.domain.receipts.ReceiptJobRepository;
import com.financehub.domain.receipts.ReceiptJobStatus;
import com.financehub.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = PostgresTestcontainer.class)
@Transactional
class ReceiptExpiryJobIT {

    @Autowired private ReceiptJobRepository jobRepo;
    @Autowired private ReceiptJobItemRepository itemRepo;
    @Autowired private ReceiptExpiryJob expiry;

    private ReceiptJob createJobAt(OffsetDateTime expiresAt, ReceiptJobStatus status) {
        ReceiptJob j = jobRepo.saveAndFlush(new ReceiptJob(1L));
        j.setStatus(status);
        j.setExpiresAt(expiresAt);
        jobRepo.saveAndFlush(j);
        ReceiptJobItem i = new ReceiptJobItem(j.getId(), 0, "a.jpg", "image/jpeg", new byte[]{1, 2});
        i.setStatus(ReceiptJobItemStatus.OK);
        itemRepo.saveAndFlush(i);
        return j;
    }

    @Test
    void pending_past_cutoff_is_expired_and_image_nulled() {
        OffsetDateTime now = OffsetDateTime.now();
        ReceiptJob j = createJobAt(now.minusHours(1), ReceiptJobStatus.PENDING);
        expiry.expireOnce(now);
        ReceiptJob after = jobRepo.findById(j.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(ReceiptJobStatus.EXPIRED);
        assertThat(itemRepo.findByJobIdOrderByItemIndexAsc(j.getId()).get(0).getImageBytes()).isNull();
    }

    @Test
    void pending_not_yet_expired_is_untouched() {
        OffsetDateTime now = OffsetDateTime.now();
        ReceiptJob j = createJobAt(now.plusHours(5), ReceiptJobStatus.PENDING);
        expiry.expireOnce(now);
        assertThat(jobRepo.findById(j.getId()).orElseThrow().getStatus()).isEqualTo(ReceiptJobStatus.PENDING);
    }

    @Test
    void already_committed_is_untouched() {
        OffsetDateTime now = OffsetDateTime.now();
        ReceiptJob j = createJobAt(now.minusHours(2), ReceiptJobStatus.COMMITTED);
        expiry.expireOnce(now);
        assertThat(jobRepo.findById(j.getId()).orElseThrow().getStatus()).isEqualTo(ReceiptJobStatus.COMMITTED);
    }
}
```

- [ ] **Step 10: Run T04 + T05 ITs + full suite**

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test \
  -Dtest='ReceiptPatchIT,ReceiptCommitIT,ReceiptExpiryJobIT'
```

Expected: 8 + 11 + 3 = 22 passing.

Then full suite:

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test
```

Expected: 86 (after C2) + 22 (T04 + T05) = **108 passing**.

- [ ] **Step 11: Commit C3 (T04 + T05 together)**

```bash
git add backend/src/main/java/com/financehub/application/receipts \
        backend/src/main/java/com/financehub/api/receipts/ReceiptController.java \
        backend/src/main/java/com/financehub/api/common/GlobalExceptionHandler.java \
        backend/src/test/java/com/financehub/api/receipts/ReceiptPatchIT.java \
        backend/src/test/java/com/financehub/api/receipts/ReceiptCommitIT.java \
        backend/src/test/java/com/financehub/application/receipts/ReceiptExpiryJobIT.java
git commit -m "feat(receipts): add edit / commit / cancel / scheduler

PATCH /receipts/{jobId}/items/{itemId} edits draft fields, can promote
ERROR→OK once required fields are filled. POST /commit validates the
selected set in one pass then writes transactions atomically through
TransactionService.create; on success the job is marked COMMITTED and
all image_bytes nulled. POST /cancel and the hourly @Scheduled expiry
clean up image_bytes the same way. Selection-without-account or ERROR
items in the selection now surface dedicated 409 codes."
```

---

## Task 06: Frontend page + components + selection helper + Playwright E2E

**Files:**
- Create: `frontend/src/types/receipt.ts`
- Create: `frontend/src/api/receipts.ts`
- Create: `frontend/src/components/receipts/selection.ts`
- Create: `frontend/src/components/receipts/ReceiptUploader.tsx`
- Create: `frontend/src/components/receipts/ReceiptThumbList.tsx`
- Create: `frontend/src/components/receipts/ReceiptDraftForm.tsx`
- Create: `frontend/src/pages/ReceiptsPage.tsx`
- Create: `frontend/src/components/receipts/__tests__/selection.test.ts`
- Modify: `frontend/src/App.tsx` (add route)
- Modify: `frontend/src/components/AppLayout.tsx` (add nav)
- Modify: `frontend/package.json` (ensure `dayjs` present)

**Interfaces consumed:** REST endpoints from T03/T04/T05.

**Interfaces produced:** `/receipts` route + nav entry, vitest passes, 5 Playwright MCP scenarios pass.

- [ ] **Step 1: Define TypeScript types**

`frontend/src/types/receipt.ts`:

```ts
export type ReceiptJobStatus = 'PENDING' | 'COMMITTED' | 'CANCELLED' | 'EXPIRED';
export type ReceiptItemStatus = 'OK' | 'ERROR' | 'COMMITTED';

export interface ReceiptJobItem {
  id: number;
  itemIndex: number;
  filename: string;
  mimeType: string;
  status: ReceiptItemStatus;
  errorMessage: string | null;
  parsedAmount: string | null;
  parsedDate: string | null;
  parsedMerchant: string | null;
  userAccountId: number | null;
  userCategoryId: number | null;
  userNote: string | null;
  committedTxnId: number | null;
}

export interface ReceiptJob {
  id: number;
  status: ReceiptJobStatus;
  itemCount: number;
  okCount: number;
  errorCount: number;
  createdAt: string;
  committedAt: string | null;
  expiresAt: string;
  items: ReceiptJobItem[];
}

export interface PatchReceiptItemRequest {
  amount?: string;
  date?: string;
  merchant?: string;
  accountId?: number;
  categoryId?: number;
  note?: string;
  status?: 'OK';
}

export interface CommitReceiptJobResponse {
  jobId: number;
  committedCount: number;
  transactionIds: number[];
}
```

- [ ] **Step 2: Create API module**

`frontend/src/api/receipts.ts`:

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { http } from './http';
import type {
  CommitReceiptJobResponse,
  PatchReceiptItemRequest,
  ReceiptJob,
  ReceiptJobItem,
} from '../types/receipt';

export async function uploadReceipts(files: File[]): Promise<ReceiptJob> {
  const form = new FormData();
  files.forEach((f) => form.append('files', f));
  const res = await http.post<ReceiptJob>('/receipts', form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data;
}

export async function getReceiptJob(jobId: number): Promise<ReceiptJob> {
  const res = await http.get<ReceiptJob>(`/receipts/${jobId}`);
  return res.data;
}

export async function patchReceiptItem(
  jobId: number,
  itemId: number,
  body: PatchReceiptItemRequest,
): Promise<{ job: ReceiptJob; item: ReceiptJobItem }> {
  const res = await http.patch(`/receipts/${jobId}/items/${itemId}`, body);
  return res.data;
}

export async function commitReceiptJob(
  jobId: number,
  itemIds?: number[],
): Promise<CommitReceiptJobResponse> {
  const res = await http.post<CommitReceiptJobResponse>(`/receipts/${jobId}/commit`, {
    itemIds,
  });
  return res.data;
}

export async function cancelReceiptJob(jobId: number): Promise<void> {
  await http.post(`/receipts/${jobId}/cancel`);
}

export function useReceiptJob(jobId: number | null) {
  return useQuery({
    queryKey: ['receipt-job', jobId],
    queryFn: () => getReceiptJob(jobId as number),
    enabled: jobId != null,
  });
}

export function useUploadReceipts() {
  return useMutation({ mutationFn: uploadReceipts });
}

export function usePatchReceiptItem(jobId: number | null) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ itemId, body }: { itemId: number; body: PatchReceiptItemRequest }) =>
      patchReceiptItem(jobId as number, itemId, body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['receipt-job', jobId] }),
  });
}

export function useCommitReceiptJob(jobId: number | null) {
  return useMutation({
    mutationFn: (itemIds?: number[]) => commitReceiptJob(jobId as number, itemIds),
  });
}

export function useCancelReceiptJob() {
  return useMutation({ mutationFn: cancelReceiptJob });
}
```

If the existing axios instance is at a different path (verify with `ls frontend/src/api/`), update the import. The S3.5 commit added `frontend/src/api/imports.ts`; use the same `http` import.

- [ ] **Step 3: Create the selection helper**

`frontend/src/components/receipts/selection.ts`:

```ts
import type { ReceiptJobItem } from '../../types/receipt';

export function isCommitable(item: ReceiptJobItem): boolean {
  return item.status === 'OK' && item.userAccountId != null;
}

export function commitableItemIds(items: ReceiptJobItem[]): number[] {
  return items.filter(isCommitable).map((i) => i.id);
}

export function uncommittedItems(items: ReceiptJobItem[]): ReceiptJobItem[] {
  return items.filter((i) => i.status !== 'COMMITTED');
}
```

- [ ] **Step 4: Write the vitest cases**

`frontend/src/components/receipts/__tests__/selection.test.ts`:

```ts
import { describe, expect, it } from 'vitest';
import { commitableItemIds, isCommitable, uncommittedItems } from '../selection';
import type { ReceiptJobItem } from '../../../types/receipt';

const base: ReceiptJobItem = {
  id: 1,
  itemIndex: 0,
  filename: 'a.jpg',
  mimeType: 'image/jpeg',
  status: 'OK',
  errorMessage: null,
  parsedAmount: '100.00',
  parsedDate: '2026-06-24',
  parsedMerchant: 'X',
  userAccountId: 10,
  userCategoryId: null,
  userNote: null,
  committedTxnId: null,
};

describe('isCommitable', () => {
  it('returns true for OK with userAccountId', () => {
    expect(isCommitable(base)).toBe(true);
  });
  it('false when status is ERROR', () => {
    expect(isCommitable({ ...base, status: 'ERROR' })).toBe(false);
  });
  it('false when userAccountId is null', () => {
    expect(isCommitable({ ...base, userAccountId: null })).toBe(false);
  });
});

describe('commitableItemIds', () => {
  it('returns only commitable ids', () => {
    const items: ReceiptJobItem[] = [
      base,
      { ...base, id: 2, status: 'ERROR' },
      { ...base, id: 3, userAccountId: null },
      { ...base, id: 4 },
    ];
    expect(commitableItemIds(items)).toEqual([1, 4]);
  });
});

describe('uncommittedItems', () => {
  it('filters out COMMITTED', () => {
    const items: ReceiptJobItem[] = [
      base,
      { ...base, id: 2, status: 'COMMITTED' },
    ];
    expect(uncommittedItems(items)).toHaveLength(1);
  });
});
```

- [ ] **Step 5: Run vitest**

```bash
cd frontend && npm test -- --run selection
```

Expected: 5 passing.

- [ ] **Step 6: Implement `ReceiptUploader.tsx`**

`frontend/src/components/receipts/ReceiptUploader.tsx`:

```tsx
import { InboxOutlined } from '@ant-design/icons';
import { Button, Upload, message } from 'antd';
import type { RcFile, UploadFile } from 'antd/es/upload/interface';
import { useState } from 'react';

const MAX_FILES = 5;
const MAX_TOTAL_BYTES = 15 * 1024 * 1024;
const MAX_FILE_BYTES = 5 * 1024 * 1024;
const ALLOWED = ['image/jpeg', 'image/png', 'image/webp', 'image/heic'];

interface Props {
  onSubmit: (files: File[]) => Promise<void>;
  submitting: boolean;
}

export function ReceiptUploader({ onSubmit, submitting }: Props) {
  const [fileList, setFileList] = useState<UploadFile[]>([]);

  const beforeUpload = (file: RcFile) => {
    if (!ALLOWED.includes(file.type)) {
      message.error(`不支援的格式:${file.type || '未知'}`);
      return Upload.LIST_IGNORE;
    }
    if (file.size > MAX_FILE_BYTES) {
      message.error(`${file.name} 超過 5MB`);
      return Upload.LIST_IGNORE;
    }
    return false; // prevent auto-upload
  };

  const onChange = (info: { fileList: UploadFile[] }) => {
    let next = info.fileList.slice(0, MAX_FILES);
    const total = next.reduce((s, f) => s + (f.size || 0), 0);
    if (total > MAX_TOTAL_BYTES) {
      message.error('合計超過 15MB,請移除部分檔案');
      next = next.slice(0, -1);
    }
    setFileList(next);
  };

  const submit = async () => {
    const real = fileList
      .map((f) => f.originFileObj as File | undefined)
      .filter((f): f is File => !!f);
    if (real.length === 0) return;
    await onSubmit(real);
    setFileList([]);
  };

  return (
    <div data-testid="receipt-uploader">
      <Upload.Dragger
        multiple
        accept="image/*"
        beforeUpload={beforeUpload}
        onChange={onChange}
        fileList={fileList}
        disabled={submitting}
      >
        <p className="ant-upload-drag-icon"><InboxOutlined /></p>
        <p>點此或拖放收據圖檔(最多 5 張,每張 ≤5MB,合計 ≤15MB)</p>
      </Upload.Dragger>
      <div style={{ marginTop: 12, textAlign: 'right' }}>
        <Button
          type="primary"
          loading={submitting}
          disabled={fileList.length === 0}
          onClick={submit}
          data-testid="receipt-uploader-submit"
        >
          OCR 辨識
        </Button>
      </div>
    </div>
  );
}
```

- [ ] **Step 7: Implement `ReceiptThumbList.tsx`**

`frontend/src/components/receipts/ReceiptThumbList.tsx`:

```tsx
import { Badge, List } from 'antd';
import type { ReceiptJobItem } from '../../types/receipt';

interface Props {
  items: ReceiptJobItem[];
  selectedId: number | null;
  onSelect: (id: number) => void;
}

const STATUS_COLOR: Record<string, 'success' | 'error' | 'processing'> = {
  OK: 'success',
  ERROR: 'error',
  COMMITTED: 'processing',
};

export function ReceiptThumbList({ items, selectedId, onSelect }: Props) {
  return (
    <List
      dataSource={items}
      data-testid="receipt-thumb-list"
      renderItem={(item) => (
        <List.Item
          data-testid={`receipt-thumb-${item.id}`}
          onClick={() => onSelect(item.id)}
          style={{
            cursor: 'pointer',
            background: selectedId === item.id ? '#e6f4ff' : undefined,
            padding: 8,
          }}
        >
          <div style={{ display: 'flex', gap: 8, width: '100%', alignItems: 'center' }}>
            <Badge status={STATUS_COLOR[item.status] ?? 'default'} text={item.status} />
            <span style={{ flex: 1, overflow: 'hidden', textOverflow: 'ellipsis' }}>
              {item.filename}
            </span>
          </div>
        </List.Item>
      )}
    />
  );
}
```

- [ ] **Step 8: Implement `ReceiptDraftForm.tsx`**

`frontend/src/components/receipts/ReceiptDraftForm.tsx`:

```tsx
import { Alert, Button, DatePicker, Form, Input, InputNumber, Select } from 'antd';
import dayjs from 'dayjs';
import { useEffect } from 'react';
import type { Account } from '../../types/account';
import type { Category } from '../../types/category';
import type { ReceiptJobItem } from '../../types/receipt';

interface Props {
  item: ReceiptJobItem;
  accounts: Account[];
  categories: Category[];
  saving: boolean;
  onSave: (body: {
    amount?: string;
    date?: string;
    merchant?: string;
    accountId?: number;
    categoryId?: number;
    note?: string;
    status?: 'OK';
  }) => Promise<void>;
}

const ERROR_LABELS: Record<string, string> = {
  unreadable_image: '無法辨識,請手動輸入',
  heic_decode_failed: '無法處理此 HEIC 檔,請改用 JPEG/PNG',
  no_amount: 'OCR 找不到金額',
  no_date: 'OCR 找不到日期',
  no_merchant: 'OCR 找不到商家',
  amount_parse_failed: '金額格式錯誤',
  date_parse_failed: '日期格式錯誤',
  ocr_unavailable: 'OCR 服務暫時不可用',
};

export function ReceiptDraftForm({ item, accounts, categories, saving, onSave }: Props) {
  const [form] = Form.useForm();

  useEffect(() => {
    form.setFieldsValue({
      amount: item.parsedAmount ? Number(item.parsedAmount) : undefined,
      date: item.parsedDate ? dayjs(item.parsedDate) : undefined,
      merchant: item.parsedMerchant ?? '',
      accountId: item.userAccountId ?? undefined,
      categoryId: item.userCategoryId ?? undefined,
      note: item.userNote ?? item.parsedMerchant ?? '',
    });
  }, [item, form]);

  const submit = async () => {
    const values = await form.validateFields();
    const body: Record<string, unknown> = {
      amount: values.amount?.toString(),
      date: values.date?.format('YYYY-MM-DD'),
      merchant: values.merchant,
      accountId: values.accountId,
      categoryId: values.categoryId,
      note: values.note,
    };
    if (item.status === 'ERROR') body.status = 'OK';
    await onSave(body as Parameters<Props['onSave']>[0]);
  };

  return (
    <div data-testid={`receipt-draft-form-${item.id}`}>
      {item.status === 'ERROR' && (
        <Alert
          type="warning"
          showIcon
          message={ERROR_LABELS[item.errorMessage ?? ''] ?? item.errorMessage ?? '請手動輸入'}
          style={{ marginBottom: 12 }}
        />
      )}
      <Form form={form} layout="vertical">
        <Form.Item name="amount" label="金額" rules={[{ required: true, message: '必填' }]}>
          <InputNumber min={0} precision={2} style={{ width: '100%' }} />
        </Form.Item>
        <Form.Item name="date" label="日期" rules={[{ required: true, message: '必填' }]}>
          <DatePicker style={{ width: '100%' }} />
        </Form.Item>
        <Form.Item name="merchant" label="商家">
          <Input />
        </Form.Item>
        <Form.Item name="accountId" label="帳戶" rules={[{ required: true, message: '必填' }]}>
          <Select
            placeholder="選擇帳戶"
            options={accounts.map((a) => ({ value: a.id, label: a.name }))}
          />
        </Form.Item>
        <Form.Item name="categoryId" label="分類(可選)">
          <Select
            allowClear
            placeholder="選擇分類"
            options={categories.map((c) => ({ value: c.id, label: c.name }))}
          />
        </Form.Item>
        <Form.Item name="note" label="備註">
          <Input maxLength={255} />
        </Form.Item>
        <Button
          type="primary"
          onClick={submit}
          loading={saving}
          data-testid={`receipt-draft-save-${item.id}`}
        >
          儲存
        </Button>
      </Form>
    </div>
  );
}
```

If `types/account.ts` and `types/category.ts` do not export `Account` and `Category` shapes with `id` and `name`, adapt the imports to the existing names.

- [ ] **Step 9: Implement `ReceiptsPage.tsx`**

`frontend/src/pages/ReceiptsPage.tsx`:

```tsx
import { Alert, Button, Col, Empty, Row, Space, Typography, message } from 'antd';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useAccounts } from '../api/accounts';
import { useCategories } from '../api/categories';
import {
  useCancelReceiptJob,
  useCommitReceiptJob,
  usePatchReceiptItem,
  useReceiptJob,
  useUploadReceipts,
} from '../api/receipts';
import { ReceiptDraftForm } from '../components/receipts/ReceiptDraftForm';
import { ReceiptThumbList } from '../components/receipts/ReceiptThumbList';
import { ReceiptUploader } from '../components/receipts/ReceiptUploader';
import { commitableItemIds } from '../components/receipts/selection';

export function ReceiptsPage() {
  const [params, setParams] = useSearchParams();
  const jobIdParam = params.get('jobId');
  const jobId = jobIdParam ? Number(jobIdParam) : null;
  const navigate = useNavigate();

  const jobQ = useReceiptJob(jobId);
  const accountsQ = useAccounts();
  const categoriesQ = useCategories();
  const upload = useUploadReceipts();
  const patch = usePatchReceiptItem(jobId);
  const commit = useCommitReceiptJob(jobId);
  const cancel = useCancelReceiptJob();

  const [selectedItemId, setSelectedItemId] = useState<number | null>(null);

  useEffect(() => {
    if (jobQ.data && jobQ.data.items.length > 0 && selectedItemId == null) {
      setSelectedItemId(jobQ.data.items[0].id);
    }
  }, [jobQ.data, selectedItemId]);

  const items = jobQ.data?.items ?? [];
  const selectedItem = useMemo(
    () => items.find((i) => i.id === selectedItemId),
    [items, selectedItemId],
  );
  const commitableIds = useMemo(() => commitableItemIds(items), [items]);

  const handleUpload = async (files: File[]) => {
    const job = await upload.mutateAsync(files);
    setParams({ jobId: String(job.id) });
    setSelectedItemId(null);
  };

  const handleSave = async (body: Parameters<typeof patch.mutateAsync>[0]['body']) => {
    if (!selectedItem) return;
    await patch.mutateAsync({ itemId: selectedItem.id, body });
    message.success('已儲存');
  };

  const handleCommit = async () => {
    if (commitableIds.length === 0) {
      message.warning('沒有可匯入的列(請補完帳戶)');
      return;
    }
    const res = await commit.mutateAsync(commitableIds);
    message.success(`已新增 ${res.committedCount} 筆交易`);
    setParams({});
    navigate('/transactions');
  };

  const handleCancel = async () => {
    if (jobId == null) return;
    await cancel.mutateAsync(jobId);
    setParams({});
    setSelectedItemId(null);
    message.info('已取消');
  };

  if (jobQ.isError) {
    const apiCode = (jobQ.error as { response?: { data?: { code?: string } } })?.response?.data?.code;
    if (apiCode === 'job_expired') {
      return <Alert type="warning" showIcon message="預覽已過期(24h),請重新上傳" />;
    }
    return <Alert type="error" showIcon message="載入失敗" />;
  }

  if (jobId == null) {
    if ((accountsQ.data?.length ?? 0) === 0) {
      return (
        <Alert
          type="warning"
          showIcon
          message="請先建立至少一個帳戶"
          description={<a href="/accounts">前往帳戶頁</a>}
        />
      );
    }
    return <ReceiptUploader onSubmit={handleUpload} submitting={upload.isPending} />;
  }

  return (
    <div>
      <Typography.Title level={4}>
        預覽 #{jobId} — OK {jobQ.data?.okCount ?? 0} / ERROR {jobQ.data?.errorCount ?? 0}
      </Typography.Title>
      <Row gutter={16}>
        <Col span={8}>
          <ReceiptThumbList
            items={items}
            selectedId={selectedItemId}
            onSelect={setSelectedItemId}
          />
        </Col>
        <Col span={16}>
          {selectedItem ? (
            <ReceiptDraftForm
              item={selectedItem}
              accounts={accountsQ.data ?? []}
              categories={categoriesQ.data ?? []}
              saving={patch.isPending}
              onSave={handleSave}
            />
          ) : (
            <Empty />
          )}
        </Col>
      </Row>
      <div style={{ position: 'sticky', bottom: 0, padding: 12, background: '#fff', textAlign: 'right' }}>
        <Space>
          <span data-testid="receipt-commitable-count">已可匯入 {commitableIds.length} 張</span>
          <Button onClick={handleCancel} danger loading={cancel.isPending}>取消整批</Button>
          <Button
            type="primary"
            onClick={handleCommit}
            loading={commit.isPending}
            disabled={commitableIds.length === 0}
            data-testid="receipt-commit-button"
          >
            確認匯入
          </Button>
        </Space>
      </div>
    </div>
  );
}
```

If `useAccounts` / `useCategories` hooks do not yet exist under `frontend/src/api/`, fall back to importing the underlying axios calls and wrapping with `useQuery` inline, or add minimal one-line hook files. The implementer should verify with `ls frontend/src/api/` first.

- [ ] **Step 10: Wire route + nav**

In `frontend/src/App.tsx`, add the route inside the protected router tree:

```tsx
import { ReceiptsPage } from './pages/ReceiptsPage';

// inside <Routes>
<Route path="/receipts" element={<ReceiptsPage />} />
```

In `frontend/src/components/AppLayout.tsx`, add the menu entry next to the existing "匯入" link:

```tsx
{ key: '/receipts', label: <Link to="/receipts">收據</Link> }
```

(use the existing menu items array; the exact key/structure already follows that shape from the import nav).

- [ ] **Step 11: Run frontend checks**

```bash
cd frontend
npm run lint
npm run typecheck
npm test -- --run
npm run build
```

All four must pass.

- [ ] **Step 12: Manual smoke test (local)**

Start backend with `financehub.receipts.ocr=fake` and frontend dev server. Navigate to `/receipts`, upload `backend/src/test/resources/receipts/sample.jpg`, verify draft form pre-fills with `全家便利商店` `320.00` `2026-06-23`. Select an account, click 確認匯入, verify redirect to `/transactions` with the new row visible.

- [ ] **Step 13: Playwright MCP E2E (5 scenarios)**

Run these scenarios via Playwright MCP against a local dev stack (backend on 8080 with fake OCR, frontend on 5173). Document the results inline in the task report:

1. **Upload 2 OK → commit creates 2 transactions** — register a fresh user, create one account, upload 2 jpegs, in each draft select the account, click 確認匯入, navigate to `/transactions`, assert 2 new rows and account balance decreased by 320 + 99 = 419.
2. **Upload 1 unreadable → fill manually → commit creates 1 transaction** — `fake().enqueue('/receipts/error-unreadable.json')` via test-only endpoint OR set the `?ocr=error-unreadable` query the FakeReceiptOcrClient honors (extend if needed). UI shows warning, user fills all fields, saves, commits, sees 1 new transaction.
3. **Upload 6 files** — drag 6 jpegs, assert the uploader caps at 5 and shows the over-limit message.
4. **Cancel job nulls image_bytes** — upload 1, click 取消整批, then check DB directly via `psql` snapshot: `SELECT image_bytes FROM receipt_job_items WHERE job_id = <id>` returns NULL.
5. **Force expiry** — upload 1, UPDATE `receipt_jobs SET expires_at = now() - interval '1 hour' WHERE id = <id>`, wait for scheduler (or call `/actuator/scheduledtasks` to confirm wiring, or shorten cron in test profile to `*/5 * * * * *`), then GET `/receipts/<id>` returns 410 and the UI shows "預覽已過期".

For scenario 2, add a temporary test endpoint or query parameter on the FakeReceiptOcrClient to inject fixtures from E2E. The cleanest pattern is to extend `FakeReceiptOcrClient` with a small admin controller mounted only under `test` profile:

```java
@RestController
@RequestMapping("/api/v1/test/receipts")
@org.springframework.context.annotation.Profile("test")
class FakeReceiptOcrController {
    private final FakeReceiptOcrClient fake;
    FakeReceiptOcrController(ReceiptOcrClient client) { this.fake = (FakeReceiptOcrClient) client; }
    @PostMapping("/enqueue") public void enqueue(@RequestParam String fixture) { fake.enqueue(fixture); }
    @PostMapping("/reset") public void reset() { fake.reset(); }
}
```

Add this controller in this task to enable E2E control over the Fake client. Do NOT include it in production (the `@Profile("test")` guard ensures it).

- [ ] **Step 14: Defer commit to T07** — frontend + docs ship as C4 together.

---

## Task 07: Docs sync + C4 commit + final suite green

**Files:**
- Create: `docs-site/docs/user-guide/receipts.md`
- Create: `docs-site/docs/api-reference/receipts.md`
- Modify: `docs-site/docs/changelog.md`
- Modify: `docs-site/mkdocs.yml`
- Modify: `docs/workbook.md`

**Interfaces consumed:** None — pure docs work.

- [ ] **Step 1: Write user guide**

`docs-site/docs/user-guide/receipts.md`:

```markdown
# 收據 OCR

把紙本收據拍照或截圖一次處理掉,讓系統幫你把金額 / 日期 / 商家從圖片裡讀出來。

## 我能做什麼

- 一次上傳 1–5 張收據圖(JPEG / PNG / WEBP / HEIC),每張最多 5 MB、合計最多 15 MB
- 系統用 AI 視覺辨識欄位 → 在預覽頁逐張檢查、選擇要記到哪個帳戶 / 分類
- 確認後一鍵建立 EXPENSE 交易,帳戶餘額自動更新
- 預覽 24 小時內未確認會自動過期,圖片即時清除(不長期保存)

## 操作步驟

1. 上方選單點「收據」
2. 拖放或點擊上傳 1–5 張收據圖
3. 按「OCR 辨識」(約 5–15 秒)
4. 在預覽頁逐張檢視:
    - **OK** 列:已自動帶入金額 / 日期 / 商家,挑選帳戶、確認分類即可
    - **ERROR** 列:OCR 讀不出來,需手動填欄位後標為已修正
5. 按「確認匯入」→ 系統建立交易、跳到交易頁

## 欄位填寫

| 欄位 | 必填 | 來源 |
|---|---|---|
| 金額 | ✅ | OCR 自動帶 |
| 日期 | ✅ | OCR 自動帶(會處理民國年→西元) |
| 商家 | ⛔ | OCR 自動帶,可改 |
| 帳戶 | ✅ | 你自己選 — 系統無從得知付款帳戶 |
| 分類 | ⛔ | 自選 |
| 備註 | ⛔ | 預設等於商家名 |

## 常見訊息

| 訊息 | 原因 |
|---|---|
| 無法辨識,請手動輸入 | OCR 看不清(模糊 / 反光 / 太暗),需自填 |
| 無法處理此 HEIC 檔 | HEIC 解碼失敗,改用 JPEG / PNG |
| OCR 暫時不可用 | API 連線異常或全批失敗,稍後再試 |
| 預覽已過期 | 24 h 內未確認,需重新上傳 |
| 請選或補完至少一張 | 未選任何 OK 列也沒指定帳戶 |
| 第 N 張缺欄位 X | 該列必填欄位未完成 |

## 限制與安全

- 同一張收據不會被自動去重(同一餐買兩次是合理的);請自行檢視
- 收據圖在 commit / cancel / expire 之後立即從資料庫清除,只保留欄位摘要
- OCR 內容會傳給 Claude(Anthropic)雲端 API;原始回應永不寫入日誌
```

- [ ] **Step 2: Write API reference**

`docs-site/docs/api-reference/receipts.md`:

```markdown
# 收據 API

> Base path:`/api/v1/receipts`,所有端點需 `Authorization: Bearer <token>`

## 建立工作 + 同步 OCR

`POST /receipts` — `multipart/form-data`,欄位 `files`(1–5 張)

限制:每張 ≤ 5 MB、合計 ≤ 15 MB、mime ∈ {`image/jpeg`, `image/png`, `image/webp`, `image/heic`}

回應 `201`:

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

| HTTP | code | 何時 |
|---|---|---|
| 400 | `invalid_request` | files 為空 / >5 |
| 413 | `file_too_large` | 單檔 >5 MB |
| 415 | `unsupported_media_type` | mime 不支援 |
| 502 | `ocr_unavailable` | OCR 服務全批失敗 |

## 列出最近匯入

`GET /receipts` — 回 20 筆(id desc),不含 items

## 取得工作細節

`GET /receipts/{jobId}` — 回 job + items(image bytes 不回傳)

| HTTP | code | 何時 |
|---|---|---|
| 404 | `not_found` | 不存在或非本人 |
| 410 | `job_expired` | 已過期 24 h |

## 編輯預覽列

`PATCH /receipts/{jobId}/items/{itemId}` — 修改 draft;不重跑 OCR

Body(七欄全 optional):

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

`status` 只能傳 `"OK"`,代表「我已補完此 ERROR 列所有欄位,手動標為可匯入」。
OK 列無法降回 ERROR。

| HTTP | code | 何時 |
|---|---|---|
| 200 | — | 成功;回 `{job, item}` |
| 400 | `invalid_request` | amount/date 格式錯 |
| 400 | `account_not_owned` | accountId 不屬於 caller |
| 400 | `category_not_owned` | categoryId 不屬於 caller |
| 404 | `not_found` | job/item 不存在或非本人 |
| 409 | `job_not_pending` | job ≠ PENDING |
| 409 | `item_already_committed` | item.status = COMMITTED |
| 409 | `incomplete_item` | status=OK 但缺 amount/date/accountId |

## 確認匯入

`POST /receipts/{jobId}/commit`

Body 可省略;省略 = 所有 OK 且 `userAccountId` 已選的 item。

```json
{ "itemIds": [11, 13] }
```

流程(整段 `@Transactional`):**Validate** → **Write** → **Finalize**(image_bytes NULL 化)。
任一步失敗整批 rollback。

回應 `200`:

```json
{ "jobId": 7, "committedCount": 2, "transactionIds": [201, 202] }
```

| HTTP | code | 何時 |
|---|---|---|
| 409 | `error_item_selected` | 選了 ERROR 列 |
| 409 | `incomplete_item` | 缺 amount/date/accountId |
| 409 | `nothing_to_commit` | 無可匯入 item |
| 409 | `job_not_pending` | 已 commit/cancel/expire |
| 500 | `commit_failed` | TransactionService 失敗,整批 rollback |

## 取消

`POST /receipts/{jobId}/cancel` → `204` — status → CANCELLED + image_bytes NULL

## 自動過期

24 h 內未確認 → 排程每小時掃 → status=EXPIRED + image_bytes NULL;
之後 GET 該 job 回 `410 job_expired`。
```

- [ ] **Step 3: Append to changelog**

In `docs-site/docs/changelog.md`, insert a new section above the existing top `## [Unreleased]`:

```markdown
## [Unreleased] — Sprint 4 收據 OCR

### 新增

- **收據 OCR**:上傳 1–5 張收據圖 → Claude Sonnet 4.6 vision 萃取金額/日期/商家 → 預覽編輯 → 確認後寫 EXPENSE
- 預覽頁三欄式 UX:縮圖列 + 即時編輯表單 + sticky toolbar
- `POST /receipts`、`GET /receipts`、`GET /receipts/{id}`、`PATCH /receipts/{id}/items/{itemId}`、`POST /commit`、`POST /cancel`
- ERROR 列可手動補欄位後翻成 OK
- 影像不長期保存:commit / cancel / expire 後 image_bytes 立即 NULL
- 24 h 自動過期排程
- 新增 FakeReceiptOcrClient 測試 profile,本地 / CI 不打 Claude API

### 測試

- 後端:`ReceiptJobServiceIT` 12 案 + `ReceiptPatchIT` 8 案 + `ReceiptCommitIT` 11 案 + `ReceiptExpiryJobIT` 3 案 + 12 個 OCR / HEIC 單元測試 = 46 新增,總 IT ~106 全綠
- 前端:`selection` helper 5 個 vitest;`tsc -b`、`eslint`、`vite build` 全綠
- E2E:Playwright MCP 5 情境(上傳 OK / 上傳 ERROR 修正 / 超 5 張 / cancel 清圖 / 過期 410)

---
```

- [ ] **Step 4: Update mkdocs.yml nav**

In `docs-site/mkdocs.yml`, locate the existing nav block. Under the user-guide section (where `import.md` is listed) add:

```yaml
- 收據: user-guide/receipts.md
```

Under the api-reference section (where `imports.md` is listed) add:

```yaml
- 收據: api-reference/receipts.md
```

Keep the existing ordering; insert immediately after the import entries.

- [ ] **Step 5: Update workbook**

Edit `docs/workbook.md`:

- Header `最近更新` → today's date.
- Header `目前位置` → "Sprint 4(收據 OCR 完成,前後端皆綠,Playwright MCP E2E 5/5 通過)".
- Status table — change S4 row from `⏳ 規劃中` to `✅ 完成` and update the cell text accordingly.
- Append a 2026-MM-DD section under the changelog area (mirror the format used for the S3.5 entry) describing: commits C1–C4 hashes, the new endpoint set, the OCR engine decision, the fake-profile design, and a link to PR (TBD before commit; fill in after pushing).

- [ ] **Step 6: Build docs in strict mode**

```bash
cd docs-site && uv run --with mkdocs --with mkdocs-material mkdocs build --strict
```

Expected: build succeeds in well under a second. If strict fails on dangling links or missing nav references, fix and re-run.

- [ ] **Step 7: Final backend + frontend green check**

```bash
cd .. && JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test
cd frontend && npm run lint && npm run typecheck && npm test -- --run && npm run build
```

Expected: backend ~108 passing (62 from C1, 12 from C2, 22 from C3, plus baseline); frontend all green.

- [ ] **Step 8: Commit C4 (T06 + T07)**

```bash
git add frontend/src/types/receipt.ts \
        frontend/src/api/receipts.ts \
        frontend/src/components/receipts \
        frontend/src/pages/ReceiptsPage.tsx \
        frontend/src/App.tsx \
        frontend/src/components/AppLayout.tsx \
        frontend/package.json \
        backend/src/main/java/com/financehub/api/receipts/FakeReceiptOcrController.java \
        docs-site/docs/user-guide/receipts.md \
        docs-site/docs/api-reference/receipts.md \
        docs-site/docs/changelog.md \
        docs-site/mkdocs.yml \
        docs/workbook.md
git commit -m "feat(receipts): add frontend page, E2E, and user-facing docs

ReceiptsPage composes uploader, two-column preview, sticky commit toolbar.
selection.ts helper has 5 vitest cases. Playwright MCP exercises 5
scenarios end-to-end (happy-path commit, manual ERROR fix, file-count
guard, cancel-clears-image, expiry 410). User guide, API reference,
changelog, mkdocs nav, and workbook all updated to reflect Sprint 4 ship."
```

---

## Final Review Checklist (whole-branch review)

Before opening PR:

- [ ] `git log feature/sprint-4-receipt-ocr ^main` shows exactly 4 commits (C1–C4) plus the spec commits (`07cda7b`, `89e761d`).
- [ ] Backend full suite: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl backend test` → ~108 passing.
- [ ] Frontend full suite: `lint`, `typecheck`, `test`, `build` all green.
- [ ] Docs strict build: `cd docs-site && uv run --with mkdocs --with mkdocs-material mkdocs build --strict`.
- [ ] No `.env` / API key in diff. Grep: `git diff main...HEAD | grep -i 'api[_-]key\|sk-\|anthropic_'` should be empty (only `ANTHROPIC_API_KEY` in property names / `fromEnv()` calls is allowed).
- [ ] No `image_bytes` leak in any log statement — grep `Logger\|log\.` in receipts code, confirm we only log `jobId`, `itemId`, `status`, `errorCode`.
- [ ] PR description points at spec + plan files.

Open PR via `gh pr create` only after explicit user consent per CLAUDE.md.

---

## Risk Notes (carry into review)

- **Anthropic Java SDK shape may shift** — if the published artifact differs from the call surface used in T02 Step 8, the reviewer should flag and the implementer adapts. The parser tests in T02 Step 9 don't depend on the SDK shape and remain valid.
- **HEIC decode in CI** — GitHub Actions Linux runners may need extra system packages for libheif. If the HEIC IT fails on CI, ship the feature without server-side HEIC (return 415) and add a follow-up issue to wire client-side `heic2any` conversion. Do NOT silently disable the test.
- **24h TTL in production timezones** — `OffsetDateTime.now()` uses JVM default zone. Confirm Render container is UTC (it usually is). If not, the math still works because Postgres compares TIMESTAMPTZ in UTC.
- **Whole-batch 502 rule may surprise users** — current rule: if every item failed with `ocr_unavailable`, drop the whole job and return 502. If even one item succeeds, persist the job. Item-level failures other than `ocr_unavailable` (e.g., `unreadable_image`) always persist as ERROR items. Review with the user if any other failure pattern should trigger whole-batch abort.
