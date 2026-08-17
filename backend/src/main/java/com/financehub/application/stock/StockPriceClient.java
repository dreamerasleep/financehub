package com.financehub.application.stock;

import java.math.BigDecimal;

public interface StockPriceClient {
    /** Returns the current USD price for the given symbol.
     *  @throws StockPriceFetchException on any retrieval or parse error */
    BigDecimal fetchPrice(String symbol);

    String sourceName();
}
