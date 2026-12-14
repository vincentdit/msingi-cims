-- b349: what CIMS told a person by SMS or email (event messages), kept for the portal's bell: the applicant sees the messages sent to
-- their phone, in English and Kiswahili, and how many are unread. Kept whether or not the college sends event SMS.
CREATE TABLE portal_notices (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    phone            VARCHAR(20)   NOT NULL,          -- normalised (255…)
    code             VARCHAR(60)   NOT NULL,          -- the message template
    body_en          VARCHAR(1000) NOT NULL,
    body_sw          VARCHAR(1000) NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_portal_notices_phone ON portal_notices (tenant_id, phone, created_at DESC);

ALTER TABLE portal_notices ENABLE ROW LEVEL SECURITY;
ALTER TABLE portal_notices FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON portal_notices USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- the applicant's bell: messages after this are unread
ALTER TABLE applicants ADD COLUMN notices_read_at TIMESTAMPTZ;
