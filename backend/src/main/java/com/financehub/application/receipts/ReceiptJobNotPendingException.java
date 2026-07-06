package com.financehub.application.receipts;

public class ReceiptJobNotPendingException extends RuntimeException {
    public ReceiptJobNotPendingException(Long jobId) {
        super("job " + jobId + " is not PENDING");
    }
}
