package com.financehub.application.receipts;

public class UnsupportedReceiptMediaTypeException extends RuntimeException {
    public UnsupportedReceiptMediaTypeException(String mime) {
        super("Unsupported mime: " + mime);
    }
}
