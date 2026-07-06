package com.financehub.application.receipts;

import java.util.List;

public class ErrorItemSelectedException extends RuntimeException {
    public ErrorItemSelectedException(List<Long> itemIds) {
        super("ERROR items in commit selection: " + itemIds);
    }
}
