package com.financehub.application.receipts;

public class AccountNotOwnedException extends RuntimeException {
    public AccountNotOwnedException(Long accountId) {
        super("account " + accountId + " not owned by caller");
    }
}
