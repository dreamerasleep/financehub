package com.financehub.application.receipts;

public class ReceiptFileTooLargeException extends RuntimeException {
    public ReceiptFileTooLargeException(String filename, long sizeBytes) {
        super(filename + " is " + sizeBytes + " bytes (max 5MB)");
    }
}
