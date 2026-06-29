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
