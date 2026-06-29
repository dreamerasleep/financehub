package com.financehub.application.receipts;

public class ReceiptItemNotEditableException extends RuntimeException {
    public ReceiptItemNotEditableException(Long itemId) {
        super("item " + itemId + " already committed");
    }
}
