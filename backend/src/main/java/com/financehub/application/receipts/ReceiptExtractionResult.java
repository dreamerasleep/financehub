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
