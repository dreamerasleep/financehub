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
