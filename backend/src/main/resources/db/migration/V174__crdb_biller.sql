-- b348: CRDB Bank as a biller collection. Payers pay at a CRDB branch, CRDB Wakala (agent), SimBanking or internet banking, choosing the
-- college (or Msingi) as the biller and typing the CIMS payment reference. CRDB first asks CIMS to confirm the reference (verify: payer
-- name and amount due), then tells CIMS of the payment (payment), and can ask what became of a transaction (status). CRDB calls the
-- college's own address with a secret path part and proves each call with a key (HMAC-SHA256 signature of the body, or the key itself
-- in a header); CIMS signs its answers with the same key. Each CRDB transaction is taken once.
CREATE TABLE crdb_billers (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL UNIQUE REFERENCES tenants (id),
    active             BOOLEAN       NOT NULL DEFAULT FALSE,
    biller_code        VARCHAR(40),                -- CRDB's code for the college as a biller
    biller_name        VARCHAR(120),               -- the name payers choose at CRDB
    account_number     VARCHAR(30),                -- the college's CRDB collection account
    token_enc          TEXT          NOT NULL,     -- the secret part of the college's CRDB address
    key_enc            TEXT          NOT NULL,     -- the key CRDB signs with (and CIMS signs its answers with)
    allowed_ips        VARCHAR(500),               -- CRDB's addresses, comma separated; empty: any address
    last_call_at       TIMESTAMPTZ,
    updated_by_name    VARCHAR(150),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE crdb_transactions (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    transaction_id     VARCHAR(80)   NOT NULL,
    reference          VARCHAR(30),
    amount             NUMERIC(14,2) NOT NULL,
    currency           VARCHAR(5),
    paid_at            TIMESTAMPTZ,
    channel            VARCHAR(40),                -- BRANCH, AGENT, SIMBANKING, INTERNET, ... as CRDB says
    payer_name         VARCHAR(150),
    payer_phone        VARCHAR(20),
    status             VARCHAR(20)   NOT NULL CHECK (status IN ('RECORDED', 'UNKNOWN_REFERENCE', 'INVALID_BILL', 'SET_ASIDE')),
    payment_id         BIGINT        REFERENCES payments (id),
    receipt_no         VARCHAR(60),
    note               VARCHAR(300),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_crdb_transactions UNIQUE (tenant_id, transaction_id)
);
CREATE INDEX ix_crdb_transactions_status ON crdb_transactions (tenant_id, status, created_at DESC);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['crdb_billers', 'crdb_transactions']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;

-- Msingi's own CRDB biller: institutions pay Msingi invoices (licences, usage, SMS bundles) with the invoice's payment reference.
CREATE TABLE msingi_crdb_biller (
    id                 SMALLINT      PRIMARY KEY CHECK (id = 1),
    active             BOOLEAN       NOT NULL DEFAULT FALSE,
    biller_code        VARCHAR(40),
    biller_name        VARCHAR(120),
    account_number     VARCHAR(30),
    token_enc          TEXT,
    key_enc            TEXT,
    allowed_ips        VARCHAR(500),
    last_call_at       TIMESTAMPTZ,
    updated_by_name    VARCHAR(150),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
INSERT INTO msingi_crdb_biller (id) VALUES (1);

CREATE TABLE msingi_crdb_transactions (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_id     VARCHAR(80)   NOT NULL UNIQUE,
    reference          VARCHAR(30),
    amount             NUMERIC(14,2) NOT NULL,
    currency           VARCHAR(5),
    paid_at            TIMESTAMPTZ,
    channel            VARCHAR(40),
    payer_name         VARCHAR(150),
    payer_phone        VARCHAR(20),
    status             VARCHAR(20)   NOT NULL CHECK (status IN ('RECORDED', 'UNKNOWN_REFERENCE', 'INVALID_BILL', 'SET_ASIDE')),
    receipt_no         VARCHAR(60),
    note               VARCHAR(300),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_msingi_crdb_transactions_status ON msingi_crdb_transactions (status, created_at DESC);

ALTER TABLE integration_calls DROP CONSTRAINT integration_calls_system_check;
ALTER TABLE integration_calls ADD CONSTRAINT integration_calls_system_check
    CHECK (system IN ('NECTA', 'NACTVET', 'NACTVET_AWARDS', 'NACTVET_CATALOGUE', 'NACTVET_CURRICULUM', 'NACTVET_MARKS', 'NACTVET_ENROLMENT',
                      'NACTVET_STUDENTS', 'NACTVET_SUBMISSION', 'GEPG', 'COLLECTION', 'SMS', 'HESLB', 'NIDA', 'MUSE', 'TAMISEMI', 'NHIF', 'NMB', 'CRDB'));
