-- Bank-posted movements. The sorting key is the movement identity within an account, so
-- ReplacingMergeTree collapses redelivered events; readers use FINAL.
CREATE TABLE IF NOT EXISTS account_operations
(
    client_id           UUID,
    account_id          UUID,
    booking_date        Date,
    occurred_at         DateTime64(6, 'UTC'),
    bank_operation_id   String,
    operation_id        UUID,
    event_id            UUID,
    direction           Enum8('INCOMING' = 1, 'OUTGOING' = 2),
    amount_minor        Int64,
    currency            LowCardinality(String),
    value_date          Nullable(Date),
    counterparty_iban   String,
    counterparty_name   String,
    counterparty_tax_id String,
    purpose             String CODEC(ZSTD(3)),
    document_number     String,
    payment_id          Nullable(UUID),
    recorded_at         DateTime64(6, 'UTC'),
    received_at         DateTime64(6, 'UTC')
)
ENGINE = ReplacingMergeTree(received_at)
PARTITION BY toYYYYMM(booking_date)
ORDER BY (client_id, account_id, booking_date, bank_operation_id)
${ttl_operations}
SETTINGS index_granularity = 8192, ttl_only_drop_parts = 1;

-- Bank day closes. A later closed_at for the same account and day replaces the earlier close.
CREATE TABLE IF NOT EXISTS account_day_balances
(
    client_id             UUID,
    account_id            UUID,
    balance_date          Date,
    currency              LowCardinality(String),
    opening_balance_minor Int64,
    closing_balance_minor Int64,
    debit_turnover_minor  Int64,
    credit_turnover_minor Int64,
    closed_at             DateTime64(6, 'UTC'),
    event_id              UUID,
    received_at           DateTime64(6, 'UTC')
)
ENGINE = ReplacingMergeTree(closed_at)
PARTITION BY toYYYYMM(balance_date)
ORDER BY (client_id, account_id, balance_date)
${ttl_balances}
SETTINGS index_granularity = 8192, ttl_only_drop_parts = 1
