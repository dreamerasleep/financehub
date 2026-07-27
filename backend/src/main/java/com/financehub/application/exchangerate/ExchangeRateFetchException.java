package com.financehub.application.exchangerate;

public class ExchangeRateFetchException extends RuntimeException {
    public ExchangeRateFetchException(String message) { super(message); }
    public ExchangeRateFetchException(String message, Throwable cause) { super(message, cause); }
}
