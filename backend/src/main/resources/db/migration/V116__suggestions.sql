-- b155: suggestions for improvement. Staff, students and families (parents, guardians, sponsors) send suggestions to the
-- college's management, who answer them; the college's executives send suggestions to Msingi Technologies, answered in the
-- platform console. A sender may ask not to be named to management.
CREATE SEQUENCE suggestion_seq;

CREATE TABLE suggestions (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    ref_no             VARCHAR(20)   NOT NULL UNIQUE,
    audience           VARCHAR(10)   NOT NULL CHECK (audience IN ('MANAGEMENT', 'MSINGI')),
    from_kind          VARCHAR(8)    NOT NULL CHECK (from_kind IN ('STAFF', 'STUDENT', 'FAMILY')),
    from_user_id       BIGINT        REFERENCES user_accounts (id),
    from_phone         VARCHAR(20),
    from_name          VARCHAR(150)  NOT NULL,
    anonymous          BOOLEAN       NOT NULL DEFAULT FALSE,
    category           VARCHAR(12)   NOT NULL CHECK (category IN ('ACADEMIC', 'FACILITIES', 'SERVICES', 'FEES', 'WELFARE', 'ICT', 'GOVERNANCE',
                                                                  'SYSTEM', 'FEATURE', 'TRAINING', 'SUPPORT', 'OTHER')),
    subject            VARCHAR(200)  NOT NULL,
    body               VARCHAR(4000) NOT NULL,
    status             VARCHAR(10)   NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'IN_REVIEW', 'ANSWERED', 'CLOSED')),
    response           VARCHAR(4000),
    responded_by_name  VARCHAR(150),
    responded_at       TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_suggestions_inbox ON suggestions (tenant_id, audience, status, created_at);
CREATE INDEX ix_suggestions_sender ON suggestions (tenant_id, from_user_id);
CREATE INDEX ix_suggestions_msingi ON suggestions (audience, status, created_at);

ALTER TABLE suggestions ENABLE ROW LEVEL SECURITY;
ALTER TABLE suggestions FORCE ROW LEVEL SECURITY;
-- the platform console (no institution) reads the suggestions sent to Msingi across institutions
CREATE POLICY platform_or_tenant ON suggestions USING (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant())
    WITH CHECK (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant());
