package com.financehub.application.receipts;

public class IncompleteReceiptItemException extends RuntimeException {
    public IncompleteReceiptItemException(String message) {
        super(message);
    }
}
