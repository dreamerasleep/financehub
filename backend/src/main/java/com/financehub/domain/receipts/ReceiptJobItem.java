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
