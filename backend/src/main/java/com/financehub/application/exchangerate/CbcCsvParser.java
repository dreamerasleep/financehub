package com.financehub.application.exchangerate;

import com.financehub.domain.exchangerate.SupportedCurrencies;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class CbcCsvParser {

    private static final String RATE_COLUMN = "即期匯率-本行買入";
    private static final Pattern CURRENCY_TOKEN = Pattern.compile("([A-Z]{3})");

    private CbcCsvParser() {}

    public static Map<String, BigDecimal> parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw new ExchangeRateFetchException("empty CBC CSV body");
        }
        String text = new String(body, Charset.forName("Big5"));
        try (CSVParser parser = CSVParser.parse(new StringReader(text),
                CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build())) {
            Map<String, Integer> headers = parser.getHeaderMap();
            Integer rateIdx = headers.get(RATE_COLUMN);
            if (rateIdx == null) {
                throw new ExchangeRateFetchException("CBC CSV missing header column: " + RATE_COLUMN);
            }
            Map<String, BigDecimal> out = new HashMap<>();
            for (CSVRecord row : parser) {
                if (row.size() == 0) continue;
                String currencyCell = row.get(0);
                String iso = extractIsoCode(currencyCell);
                if (iso == null || !SupportedCurrencies.ALL.contains(iso)) continue;
                String rateStr = row.get(rateIdx).trim();
                if ("-".equals(rateStr) || rateStr.isEmpty()) {
                    throw new ExchangeRateFetchException("rate missing for " + iso);
                }
                try {
                    out.put(iso, new BigDecimal(rateStr));
                } catch (NumberFormatException e) {
                    throw new ExchangeRateFetchException("unparseable rate for " + iso + ": " + rateStr, e);
                }
            }
            for (String required : SupportedCurrencies.ALL) {
                if (!out.containsKey(required)) {
                    throw new ExchangeRateFetchException("target currency missing from CBC CSV: " + required);
                }
            }
            return out;
        } catch (IOException e) {
            throw new ExchangeRateFetchException("CBC CSV parse IO error", e);
        }
    }

    private static String extractIsoCode(String cell) {
        if (cell == null) return null;
        var m = CURRENCY_TOKEN.matcher(cell);
        return m.find() ? m.group(1) : cell.trim();
    }
}
