-- b386: Sage accounting (Sage 300, Sage Pastel / Evolution, Sage Business Cloud Accounting). The bursary maps CIMS's fee items, the
-- ways money comes in and the kinds of adjustment to accounts in its Sage chart of accounts, then exports what is new or changed
-- since the last export: a balanced journal for each day, the students and other payers as Sage customers, and every document
-- (invoice, credit note, receipt, refund) per customer. What each export sent is kept, so the next one sends only the difference:
-- nothing goes to Sage twice, and a later change (a cancelled invoice, a payment moved to another student) goes as a correction.

CREATE TABLE sage_settings (
    tenant_id          BIGINT        PRIMARY KEY REFERENCES tenants (id),
    product            VARCHAR(10)   NOT NULL DEFAULT 'PASTEL' CHECK (product IN ('PASTEL', 'SAGE300', 'SBCA')),
    start_date         DATE          NOT NULL,
    fy_start_month     SMALLINT      NOT NULL DEFAULT 1 CHECK (fy_start_month BETWEEN 1 AND 12),
    debtors_account    VARCHAR(30)   NOT NULL,
    revenue_account    VARCHAR(30),
    code_mode          VARCHAR(10)   NOT NULL DEFAULT 'GENERATED' CHECK (code_mode IN ('GENERATED', 'REG_NO')),
    code_digits        SMALLINT      NOT NULL DEFAULT 5 CHECK (code_digits BETWEEN 3 AND 8),
    customer_group     VARCHAR(20),
    updated_by_name    VARCHAR(150)  NOT NULL,
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- kind FEE: a fee item's code -> revenue account; BANK: GEPG, COLLECTION, BANK or REFUND -> bank account;
-- ADJUSTMENT: WAIVER, DISCOUNT, SCHOLARSHIP or WRITE_OFF -> expense account
CREATE TABLE sage_accounts (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    kind               VARCHAR(12)   NOT NULL CHECK (kind IN ('FEE', 'BANK', 'ADJUSTMENT')),
    item               VARCHAR(60)   NOT NULL,
    account            VARCHAR(30)   NOT NULL,
    CONSTRAINT uq_sage_accounts UNIQUE (tenant_id, kind, item)
);

-- a payer's customer code in Sage, given at the first export that includes them and never changed
CREATE TABLE sage_customers (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    payer_type         VARCHAR(12)   NOT NULL,
    payer_id           BIGINT        NOT NULL,
    code               VARCHAR(30)   NOT NULL,
    name               VARCHAR(200)  NOT NULL,
    export_id          BIGINT,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_sage_customers UNIQUE (tenant_id, payer_type, payer_id),
    CONSTRAINT uq_sage_customer_codes UNIQUE (tenant_id, code)
);

CREATE TABLE sage_exports (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    export_no          VARCHAR(30)   NOT NULL,
    product            VARCHAR(10)   NOT NULL,
    up_to              DATE          NOT NULL,
    documents          JSONB         NOT NULL,
    document_count     INTEGER       NOT NULL,
    new_customers      INTEGER       NOT NULL,
    billed             NUMERIC(16,2) NOT NULL,
    received           NUMERIC(16,2) NOT NULL,
    exported_by_name   VARCHAR(150)  NOT NULL,
    exported_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_sage_exports UNIQUE (tenant_id, export_no)
);
CREATE INDEX ix_sage_exports ON sage_exports (tenant_id, up_to);

-- what each export sent, per source document, payer and account: the next export sends the difference from the sum
CREATE TABLE sage_sent (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    export_id          BIGINT        NOT NULL REFERENCES sage_exports (id),
    kind               VARCHAR(12)   NOT NULL CHECK (kind IN ('INVOICE', 'RECEIPT', 'ADJUSTMENT', 'REFUND')),
    source_id          BIGINT        NOT NULL,
    payer_type         VARCHAR(12)   NOT NULL,
    payer_id           BIGINT        NOT NULL,
    account            VARCHAR(30)   NOT NULL,
    amount             NUMERIC(16,2) NOT NULL
);
CREATE INDEX ix_sage_sent ON sage_sent (tenant_id, kind, source_id);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['sage_settings', 'sage_accounts', 'sage_customers', 'sage_exports', 'sage_sent']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;
