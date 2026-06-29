-- FinanceHub V5: receipt_jobs staging tables for receipt OCR uploads.

CREATE TABLE receipt_jobs (
    id            BIGSERIAL PRIMARY KEY,
    user_id       BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status        VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                  CHECK (status IN ('PENDING','COMMITTED','CANCELLED','EXPIRED')),
    item_count    INT NOT NULL DEFAULT 0,
    ok_count      INT NOT NULL DEFAULT 0,
    error_count   INT NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    committed_at  TIMESTAMPTZ,
    expires_at    TIMESTAMPTZ NOT NULL DEFAULT now() + INTERVAL '24 hours'
);
CREATE INDEX idx_receipt_jobs_user_id    ON receipt_jobs(user_id);
CREATE INDEX idx_receipt_jobs_status_exp ON receipt_jobs(status, expires_at);

CREATE TABLE receipt_job_items (
    id                 BIGSERIAL PRIMARY KEY,
    job_id             BIGINT NOT NULL REFERENCES receipt_jobs(id) ON DELETE CASCADE,
    item_index         INT NOT NULL,
    filename           VARCHAR(255) NOT NULL,
    mime_type          VARCHAR(50)  NOT NULL,
    image_bytes        BYTEA,
    status             VARCHAR(15) NOT NULL
                       CHECK (status IN ('OK','ERROR','COMMITTED')),
    error_message      VARCHAR(500),
    parsed_amount      NUMERIC(18,2),
    parsed_date        DATE,
    parsed_merchant    VARCHAR(255),
    user_account_id    BIGINT REFERENCES accounts(id)   ON DELETE SET NULL,
    user_category_id   BIGINT REFERENCES categories(id) ON DELETE SET NULL,
    user_note          VARCHAR(255),
    committed_txn_id   BIGINT REFERENCES transactions(id) ON DELETE SET NULL,
    UNIQUE (job_id, item_index)
);
CREATE INDEX idx_receipt_job_items_job_id ON receipt_job_items(job_id);
