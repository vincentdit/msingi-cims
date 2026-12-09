-- b272: an institution's own mail server (SMTP). Switched on, its e-mails go out through it, from its own address; otherwise (none, or
-- switched off) through Msingi's server, the default. The password is encrypted with the data key and never sent back to a screen.
CREATE TABLE institution_mail_accounts (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL UNIQUE REFERENCES tenants (id),
    host               VARCHAR(200)  NOT NULL,
    port               INT           NOT NULL CHECK (port BETWEEN 1 AND 65535),
    security           VARCHAR(8)    NOT NULL CHECK (security IN ('STARTTLS', 'SSL', 'NONE')),
    username           VARCHAR(200),
    password_enc       TEXT,
    from_address       VARCHAR(200)  NOT NULL,
    from_name          VARCHAR(150),
    active             BOOLEAN       NOT NULL DEFAULT FALSE,
    last_test_at       TIMESTAMPTZ,
    last_test_ok       BOOLEAN,
    last_test_error    VARCHAR(400),
    updated_by_name    VARCHAR(150)  NOT NULL,
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE institution_mail_accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE institution_mail_accounts FORCE ROW LEVEL SECURITY;
CREATE POLICY platform_or_tenant ON institution_mail_accounts USING (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant())
    WITH CHECK (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant());
