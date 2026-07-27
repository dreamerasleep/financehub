package com.financehub.application.exchangerate;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CbcCsvParserTest {

    private static byte[] big5(String s) {
        return s.getBytes(Charset.forName("Big5"));
    }

    private static final String HEADER =
            "幣別,現金匯率-本行買入,現金匯率-本行賣出,即期匯率-本行買入,即期匯率-本行賣出";

    @Test
    void parses_six_target_currencies() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,30.75,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n" +
                "GBP,37.50,39.00,38.60,38.80\n";
        Map<String, BigDecimal> out = CbcCsvParser.parse(big5(csv));
        assertThat(out).hasSize(6);
        assertThat(out.get("USD")).isEqualByComparingTo("30.75");
        assertThat(out.get("JPY")).isEqualByComparingTo("0.21");
        assertThat(out.get("EUR")).isEqualByComparingTo("33.20");
    }

    @Test
    void ignores_non_target_currencies() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,30.75,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n" +
                "GBP,37.50,39.00,38.60,38.80\n" +
                "AUD,20.10,20.90,20.50,20.60\n" +
                "SGD,22.10,22.90,22.50,22.60\n";
        Map<String, BigDecimal> out = CbcCsvParser.parse(big5(csv));
        assertThat(out).hasSize(6).containsOnlyKeys("USD","JPY","HKD","EUR","CNY","GBP");
    }

    @Test
    void throws_when_target_currency_missing() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,30.75,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n";
        assertThatThrownBy(() -> CbcCsvParser.parse(big5(csv)))
                .isInstanceOf(ExchangeRateFetchException.class)
                .hasMessageContaining("GBP");
    }

    @Test
    void throws_when_rate_is_dash() {
        String csv = HEADER + "\n" +
                "USD,30.35,31.05,-,30.85\n" +
                "JPY,0.20,0.22,0.21,0.219\n" +
                "HKD,3.80,4.00,3.90,3.95\n" +
                "EUR,32.50,33.50,33.20,33.30\n" +
                "CNY,4.10,4.40,4.30,4.35\n" +
                "GBP,37.50,39.00,38.60,38.80\n";
        assertThatThrownBy(() -> CbcCsvParser.parse(big5(csv)))
                .isInstanceOf(ExchangeRateFetchException.class)
                .hasMessageContaining("USD");
    }

    @Test
    void throws_when_header_missing_target_column() {
        String badHeader = "幣別,現金匯率-本行買入,現金匯率-本行賣出";
        String csv = badHeader + "\n" +
                "USD,30.35,31.05\n";
        assertThatThrownBy(() -> CbcCsvParser.parse(big5(csv)))
                .isInstanceOf(ExchangeRateFetchException.class)
                .hasMessageContaining("即期匯率-本行買入");
    }

    @Test
    void throws_when_empty_body() {
        assertThatThrownBy(() -> CbcCsvParser.parse(new byte[0]))
                .isInstanceOf(ExchangeRateFetchException.class);
    }
}
