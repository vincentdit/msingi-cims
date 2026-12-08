-- b254: Msingi's own NMB Bank account, read through NMB's Open Banking API as a college's is (b253): a credit quoting a Msingi invoice's
-- payment reference is recorded against the invoice and delivers what was paid for; the others are listed in the console.
CREATE TABLE msingi_nmb_account (
    id                 SMALLINT      PRIMARY KEY CHECK (id = 1),
    active             BOOLEAN       NOT NULL DEFAULT FALSE,
    base_url           VARCHAR(200)  NOT NULL DEFAULT 'https://obp-api-sandbox.nmbbank.co.tz',
    api_version        VARCHAR(20)   NOT NULL DEFAULT 'v4.0.0',
    bank_id            VARCHAR(80),
    account_id         VARCHAR(80),
    view_id            VARCHAR(40)   NOT NULL DEFAULT 'owner',
    username           VARCHAR(120),
    secrets_enc        TEXT,
    notify_token_enc   TEXT,
    read_from          TIMESTAMPTZ,
    last_fetch_at      TIMESTAMPTZ,
    last_fetch_ok      BOOLEAN,
    last_fetch_note    VARCHAR(300),
    last_test_at       TIMESTAMPTZ,
    last_test_ok       BOOLEAN,
    last_test_note     VARCHAR(300),
    updated_by_name    VARCHAR(150),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
INSERT INTO msingi_nmb_account (id) VALUES (1);

CREATE TABLE msingi_nmb_transactions (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_id     VARCHAR(120)  NOT NULL UNIQUE,
    posted_at          TIMESTAMPTZ,
    amount             NUMERIC(14,2) NOT NULL,
    currency           VARCHAR(5),
    description        VARCHAR(500),
    counterparty       VARCHAR(200),
    reference          VARCHAR(20),
    status             VARCHAR(18)   NOT NULL CHECK (status IN ('RECORDED', 'NO_REFERENCE', 'UNKNOWN_REFERENCE', 'SET_ASIDE')),
    receipt_no         VARCHAR(60),
    note               VARCHAR(300),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_msingi_nmb_transactions_status ON msingi_nmb_transactions (status, posted_at DESC);
