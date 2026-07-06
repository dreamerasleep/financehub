package com.financehub.application.receipts;

public class NothingToCommitException extends RuntimeException {
    public NothingToCommitException() {
        super("no commitable items");
    }
}
