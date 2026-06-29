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
