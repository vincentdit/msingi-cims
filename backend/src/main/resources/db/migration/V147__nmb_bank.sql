-- b253: NMB Bank. Payers pay into the college's NMB account (branch, NMB Wakala, NMB Mkononi, any bank or mobile money through TIPS)
-- quoting the CIMS payment reference; CIMS reads the account's credits from NMB's Open Banking API (OBP) every few minutes and
-- whenever NMB nudges it, records the ones that carry a reference, and lists the rest for the bursary to match to students.
CREATE TABLE nmb_accounts (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL UNIQUE REFERENCES tenants (id),
    active             BOOLEAN       NOT NULL DEFAULT FALSE,
    base_url           VARCHAR(200)  NOT NULL,
    api_version        VARCHAR(20)   NOT NULL DEFAULT 'v4.0.0',
    bank_id            VARCHAR(80),
    account_id         VARCHAR(80),
    view_id            VARCHAR(40)   NOT NULL DEFAULT 'owner',
    username           VARCHAR(120),
    secrets_enc        TEXT,                       -- password and consumer key (JSON), encrypted with the data key
    notify_token_enc   TEXT,                       -- the secret part of the address NMB can call when money arrives
    read_from          TIMESTAMPTZ,                -- credits are read from here on (a day of overlap each time)
    last_fetch_at      TIMESTAMPTZ,
    last_fetch_ok      BOOLEAN,
    last_fetch_note    VARCHAR(300),
    last_test_at       TIMESTAMPTZ,
    last_test_ok       BOOLEAN,
    last_test_note     VARCHAR(300),
    updated_by_name    VARCHAR(150),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE nmb_transactions (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    transaction_id     VARCHAR(120)  NOT NULL,
    posted_at          TIMESTAMPTZ,
    amount             NUMERIC(14,2) NOT NULL,
    currency           VARCHAR(5),
    description        VARCHAR(500),
    counterparty       VARCHAR(200),
    reference          VARCHAR(20),                -- the CIMS payment reference found in the description
    status             VARCHAR(12)   NOT NULL CHECK (status IN ('RECORDED', 'NO_REFERENCE', 'NOT_FOUND', 'SENT', 'SET_ASIDE')),
    payment_id         BIGINT        REFERENCES payments (id),
    import_batch_id    BIGINT,
    note               VARCHAR(300),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_nmb_transactions UNIQUE (tenant_id, transaction_id)
);
CREATE INDEX ix_nmb_transactions_status ON nmb_transactions (tenant_id, status, posted_at DESC);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['nmb_accounts', 'nmb_transactions']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;

ALTER TABLE integration_calls DROP CONSTRAINT integration_calls_system_check;
ALTER TABLE integration_calls ADD CONSTRAINT integration_calls_system_check
    CHECK (system IN ('NECTA', 'NACTVET', 'NACTVET_AWARDS', 'NACTVET_CATALOGUE', 'NACTVET_CURRICULUM', 'NACTVET_MARKS', 'NACTVET_ENROLMENT',
                      'NACTVET_STUDENTS', 'NACTVET_SUBMISSION', 'GEPG', 'COLLECTION', 'SMS', 'HESLB', 'NIDA', 'MUSE', 'TAMISEMI', 'NHIF', 'NMB'));
