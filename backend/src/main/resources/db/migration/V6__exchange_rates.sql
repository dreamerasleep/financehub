CREATE TABLE exchange_rates (
    currency    VARCHAR(3)      PRIMARY KEY,
    rate_to_twd NUMERIC(20, 8)  NOT NULL,
    fetched_at  TIMESTAMPTZ     NOT NULL,
    source      VARCHAR(16)     NOT NULL,

    CONSTRAINT chk_exchange_rates_currency_iso4217
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_exchange_rates_rate_positive
        CHECK (rate_to_twd > 0)
);

COMMENT ON TABLE exchange_rates IS
    'Latest FX rates against TWD. One row per non-TWD currency. Upserted daily.';
COMMENT ON COLUMN exchange_rates.rate_to_twd IS
    'Multiplier: amount_in_twd = amount_in_currency * rate_to_twd.';
COMMENT ON COLUMN exchange_rates.source IS
    'Provenance tag: CBC | FAKE.';
