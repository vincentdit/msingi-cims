-- b133: NACTVET Standards for TVET (2025), phase 3: the institution's self-assessment against NACTVET's 8 audit criteria
-- (section 1.2.11), scored against the 75 % threshold, with action plans for any criterion below it (due within one month).

CREATE TABLE standards_assessments (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    title             VARCHAR(150)  NOT NULL,
    status            VARCHAR(6)    NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED')),
    created_by_name   VARCHAR(150)  NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    refreshed_at      TIMESTAMPTZ,
    closed_by_name    VARCHAR(150),
    closed_at         TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_standards_assessment_open ON standards_assessments (tenant_id) WHERE status = 'OPEN';
ALTER TABLE standards_assessments ENABLE ROW LEVEL SECURITY;
ALTER TABLE standards_assessments FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON standards_assessments USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE standards_assessment_items (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    assessment_id     BIGINT        NOT NULL REFERENCES standards_assessments (id) ON DELETE CASCADE,
    criterion         SMALLINT      NOT NULL CHECK (criterion BETWEEN 1 AND 8),
    code              VARCHAR(12)   NOT NULL,
    statement         VARCHAR(500)  NOT NULL,
    reference         VARCHAR(100),                          -- where in the standards
    auto_key          VARCHAR(40),                           -- measured by CIMS when set
    state             VARCHAR(8)    CHECK (state IN ('MET', 'PARTLY', 'NOT_MET', 'NA')),
    detail            VARCHAR(500),                          -- what CIMS measured, or the evidence in words
    responsible       VARCHAR(150),
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    updated_by_name   VARCHAR(150),
    updated_at        TIMESTAMPTZ,
    CONSTRAINT uq_standards_assessment_items UNIQUE (assessment_id, code)
);
ALTER TABLE standards_assessment_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE standards_assessment_items FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON standards_assessment_items USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE standards_actions (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    assessment_id     BIGINT        NOT NULL REFERENCES standards_assessments (id) ON DELETE CASCADE,
    criterion         SMALLINT      NOT NULL CHECK (criterion BETWEEN 1 AND 8),
    item_code         VARCHAR(12),
    action            VARCHAR(500)  NOT NULL,
    owner             VARCHAR(150)  NOT NULL,
    due_on            DATE          NOT NULL,
    status            VARCHAR(6)    NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'DONE')),
    done_on           DATE,
    note              VARCHAR(1000),
    created_by_name   VARCHAR(150)  NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE standards_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE standards_actions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON standards_actions USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- b133: reminders before a trainer licence, an MoU or an external examiner's term ends are sent once per date
CREATE TABLE standards_reminders (
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    subject           VARCHAR(40)   NOT NULL,               -- LICENCE:<staff id>, MOU:<organisation id>, EXAMINER:<examiner id>
    due_on            DATE          NOT NULL,               -- the expiry the reminder was about
    sent_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, subject, due_on)
);
ALTER TABLE standards_reminders ENABLE ROW LEVEL SECURITY;
ALTER TABLE standards_reminders FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON standards_reminders USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
