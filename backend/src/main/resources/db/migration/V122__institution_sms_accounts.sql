-- b174: an institution that has its own account with an SMS provider (NextSMS or Beem) sends its messages through it: set by its
-- Institution Admin on the Messages page, secrets encrypted with the data key and never shown again. Without one (or switched off)
-- its messages go through Msingi's account, paid from the SMS bundles bought from Msingi, as before.
-- Messages sent through the institution's own account cost Msingi nothing: they use no bundle and no credit.
CREATE TABLE institution_sms_accounts (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL UNIQUE REFERENCES tenants (id),
    provider           VARCHAR(10)   NOT NULL CHECK (provider IN ('NEXTSMS', 'BEEM')),
    environment        VARCHAR(10)   NOT NULL DEFAULT 'LIVE' CHECK (environment IN ('SANDBOX', 'LIVE')),
    active             BOOLEAN       NOT NULL DEFAULT FALSE,
    settings           TEXT,                          -- the provider's non-secret fields (JSON)
    secrets_enc        TEXT,                          -- the provider's secret fields (JSON), encrypted with the data key
    base_url           VARCHAR(200),
    report_url         VARCHAR(200),
    sender_id          VARCHAR(11)   NOT NULL,        -- the sender name registered on the institution's own account
    notify_token_enc   TEXT,                          -- the secret part of the delivery-report address, encrypted
    notify_token_hash  VARCHAR(64)   UNIQUE,          -- its SHA-256, to find the institution when the provider posts a report
    last_test_at       TIMESTAMPTZ,
    last_test_ok       BOOLEAN,
    last_test_note     VARCHAR(300),
    updated_by_name    VARCHAR(150),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE institution_sms_accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE institution_sms_accounts FORCE ROW LEVEL SECURITY;
CREATE POLICY platform_or_tenant ON institution_sms_accounts USING (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant())
    WITH CHECK (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant());

-- which account a message went through (false: Msingi's)
ALTER TABLE messages ADD COLUMN own_account BOOLEAN NOT NULL DEFAULT FALSE;
