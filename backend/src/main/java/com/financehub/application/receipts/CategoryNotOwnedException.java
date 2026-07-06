package com.financehub.application.receipts;

public class CategoryNotOwnedException extends RuntimeException {
    public CategoryNotOwnedException(Long categoryId) {
        super("category " + categoryId + " not owned by caller");
    }
}
