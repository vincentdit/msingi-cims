-- b413: Sage One (Sage Business Cloud Accounting, South African edition) reached through its API 2.0.0, for colleges such as STIMAT
-- that keep their books there. The college connects with a Sage One user (the password kept encrypted) and a company; each account
-- the Sage mapping names is linked to an account or bank account in that company; each export can then be sent to Sage One document by
-- document. What every document became in Sage One is kept, so a document is never sent twice.

CREATE TABLE sage_one_settings (
    tenant_id          BIGINT        PRIMARY KEY REFERENCES tenants (id),
    username           VARCHAR(150)  NOT NULL,
    password_enc       TEXT          NOT NULL,
    company_id         BIGINT,
    company_name       VARCHAR(200),
    tax_type_id        BIGINT,
    tax_type_name      VARCHAR(100),
    updated_by_name    VARCHAR(150)  NOT NULL,
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- an account code in the Sage mapping (a fee item's, an adjustment's or a way money comes in) and the Sage One account it posts to;
-- kind ACCOUNT: a general-ledger account for invoice and credit-note lines; BANK: a Sage One bank account for receipts
CREATE TABLE sage_one_links (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    kind               VARCHAR(10)   NOT NULL CHECK (kind IN ('ACCOUNT', 'BANK')),
    account            VARCHAR(30)   NOT NULL,
    sage_id            BIGINT        NOT NULL,
    sage_name          VARCHAR(200)  NOT NULL,
    CONSTRAINT uq_sage_one_links UNIQUE (tenant_id, kind, account)
);

ALTER TABLE sage_customers ADD COLUMN sage_one_id BIGINT;

-- each document of an export as sent: SENT (Sage One gave it an id), FAILED (Sage One refused it: safe to send again), UNSURE (no
-- answer came: look in Sage One before sending again), MANUAL (a kind Sage One's API cannot take: entered by hand)
CREATE TABLE sage_one_posts (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    export_id          BIGINT        NOT NULL REFERENCES sage_exports (id),
    doc_index          INTEGER       NOT NULL,
    doc_type           VARCHAR(20)   NOT NULL,
    reference          VARCHAR(60),
    customer_code      VARCHAR(30),
    amount             NUMERIC(16,2) NOT NULL,
    sage_type          VARCHAR(20),
    sage_id            BIGINT,
    status             VARCHAR(8)    NOT NULL CHECK (status IN ('SENT', 'FAILED', 'UNSURE', 'MANUAL')),
    message            VARCHAR(500),
    sent_by_name       VARCHAR(150)  NOT NULL,
    sent_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_sage_one_posts UNIQUE (tenant_id, export_id, doc_index)
);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['sage_one_settings', 'sage_one_links', 'sage_one_posts']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;

