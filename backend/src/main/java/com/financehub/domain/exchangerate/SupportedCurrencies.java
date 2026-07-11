package com.financehub.domain.exchangerate;

import java.util.Set;

public final class SupportedCurrencies {
    public static final String HOME = "TWD";
    public static final Set<String> ALL = Set.of("USD", "JPY", "HKD", "EUR", "CNY", "GBP");

    private SupportedCurrencies() {}
}
