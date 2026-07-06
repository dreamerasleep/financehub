package com.financehub.application.receipts;

public class ReceiptJobExpiredException extends RuntimeException {
    public ReceiptJobExpiredException(Long jobId) {
        super("job " + jobId + " expired");
    }
}
