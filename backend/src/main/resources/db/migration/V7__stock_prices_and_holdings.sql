CREATE TABLE stock_prices (
    symbol     VARCHAR(16)    PRIMARY KEY,
    price_usd  NUMERIC(20, 8) NOT NULL,
    fetched_at TIMESTAMPTZ    NOT NULL,
    source     VARCHAR(16)    NOT NULL,
    CONSTRAINT chk_stock_prices_symbol CHECK (symbol ~ '^[A-Z0-9.]{1,16}$'),
    CONSTRAINT chk_stock_prices_price_positive CHECK (price_usd > 0)
);

CREATE TABLE holdings (
    id         BIGSERIAL      PRIMARY KEY,
    account_id BIGINT         NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    symbol     VARCHAR(16)    NOT NULL,
    quantity   NUMERIC(20, 8) NOT NULL,
    created_at TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_holdings_quantity_positive CHECK (quantity > 0),
    CONSTRAINT uq_holdings_account_symbol UNIQUE (account_id, symbol)
);

CREATE INDEX idx_holdings_account_id ON holdings(account_id);

COMMENT ON TABLE stock_prices IS 'Latest USD prices for tracked symbols. Upserted daily via Alpha Vantage.';
COMMENT ON TABLE holdings IS 'User equity positions: one row per account+symbol pair.';
