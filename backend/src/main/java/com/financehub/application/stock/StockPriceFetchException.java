package com.financehub.application.stock;

public class StockPriceFetchException extends RuntimeException {
    public StockPriceFetchException(String msg) { super(msg); }
    public StockPriceFetchException(String msg, Throwable cause) { super(msg, cause); }
}
