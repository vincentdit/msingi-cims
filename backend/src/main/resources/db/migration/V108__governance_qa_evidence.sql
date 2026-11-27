-- b134: NACTVET Standards for TVET (2025), the rest of the gaps: governance records (Std 1), the quality assurance committee's
-- workspace (section 1.2.7; Std 1 Part III), evidence the self-assessment reads (assets, library, employers, gender desk, results
-- upload time, Award Verification Numbers, tracer follow-ups), module hours by type (Std 3 Part I) and the vocational centre
-- category (Std 6).

-- ------------------------------------------------------------------ Std 1: governance

-- the Governing Board: three-year terms, renewable once
CREATE TABLE board_members (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    full_name         VARCHAR(150)  NOT NULL,
    role              VARCHAR(9)    NOT NULL DEFAULT 'MEMBER' CHECK (role IN ('CHAIR', 'MEMBER', 'SECRETARY')),
    representing      VARCHAR(12)   CHECK (representing IN ('OWNER', 'GOVERNMENT', 'PARENTS', 'OCCUPATIONS', 'INDUSTRY', 'STAFF', 'STUDENTS', 'OTHER')),
    expertise         VARCHAR(13)   CHECK (expertise IN ('PROGRAMMES', 'MANAGEMENT', 'FINANCE', 'LEGAL', 'OTHER')),
    phone             VARCHAR(20),
    email             VARCHAR(150),
    appointed_on      DATE          NOT NULL,
    term_no           SMALLINT      NOT NULL DEFAULT 1 CHECK (term_no BETWEEN 1 AND 9),
    term_ends_on      DATE          NOT NULL,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    note              VARCHAR(500),
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK (term_ends_on > appointed_on)
);
ALTER TABLE board_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE board_members FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON board_members USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- the committees Std 1 Part II asks for (and any others)
CREATE TABLE governance_committees (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    kind              VARCHAR(21)   NOT NULL CHECK (kind IN ('ACADEMIC', 'QUALITY_ASSURANCE', 'FINANCE_PLANNING', 'AUDIT', 'HUMAN_RESOURCES',
                                                             'STUDENT_WELFARE', 'INDUSTRIAL_ATTACHMENT', 'OTHER')),
    name              VARCHAR(150)  NOT NULL,
    purpose           VARCHAR(500),
    established_on    DATE,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    file_name         VARCHAR(200),                          -- terms of reference
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_governance_committee_kind ON governance_committees (tenant_id, kind) WHERE kind <> 'OTHER' AND active;
ALTER TABLE governance_committees ENABLE ROW LEVEL SECURITY;
ALTER TABLE governance_committees FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON governance_committees USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE committee_members (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    committee_id      BIGINT        NOT NULL REFERENCES governance_committees (id) ON DELETE CASCADE,
    full_name         VARCHAR(150)  NOT NULL,
    role              VARCHAR(9)    NOT NULL DEFAULT 'MEMBER' CHECK (role IN ('CHAIR', 'MEMBER', 'SECRETARY')),
    principal         BOOLEAN       NOT NULL DEFAULT FALSE,  -- the Principal (who chairs the QA committee)
    position          VARCHAR(150),
    from_on           DATE,
    to_on             DATE,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_committee_members ON committee_members (tenant_id, committee_id);
ALTER TABLE committee_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE committee_members FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON committee_members USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- meetings of the Board (committee_id empty) or of a committee, with the minutes
CREATE TABLE governance_meetings (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    committee_id      BIGINT        REFERENCES governance_committees (id) ON DELETE CASCADE,
    held_on           DATE          NOT NULL,
    kind              VARCHAR(13)   NOT NULL DEFAULT 'ORDINARY' CHECK (kind IN ('ORDINARY', 'EXTRAORDINARY')),
    agenda            VARCHAR(1000),
    resolutions       VARCHAR(2000),
    minute_ref        VARCHAR(60),
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_governance_meetings ON governance_meetings (tenant_id, held_on);
ALTER TABLE governance_meetings ENABLE ROW LEVEL SECURITY;
ALTER TABLE governance_meetings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON governance_meetings USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- approved documents: strategic plan, organisational structure, M&E framework, policies, budget, audited accounts
CREATE TABLE governance_documents (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    kind              VARCHAR(17)   NOT NULL CHECK (kind IN ('STRATEGIC_PLAN', 'ORGANOGRAM', 'ME_FRAMEWORK', 'QA_POLICY', 'HR_POLICY', 'SCHEME_OF_SERVICE',
                                                             'BUDGET', 'AUDITED_ACCOUNTS', 'OTHER')),
    title             VARCHAR(200)  NOT NULL,
    approved_on       DATE          NOT NULL,
    approved_by       VARCHAR(150),                          -- e.g. the Governing Board, minute 12/2025
    review_due_on     DATE,
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_governance_documents ON governance_documents (tenant_id, kind, approved_on);
ALTER TABLE governance_documents ENABLE ROW LEVEL SECURITY;
ALTER TABLE governance_documents FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON governance_documents USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- ------------------------------------------------------------------ the quality assurance committee's workspace

-- the annual internal quality assurance work plan
CREATE TABLE qa_work_plan_items (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    plan_year         SMALLINT      NOT NULL CHECK (plan_year BETWEEN 2000 AND 2100),
    activity          VARCHAR(300)  NOT NULL,
    responsible       VARCHAR(150),
    due_on            DATE,
    status            VARCHAR(7)    NOT NULL DEFAULT 'PLANNED' CHECK (status IN ('PLANNED', 'DONE', 'DROPPED')),
    done_on           DATE,
    note              VARCHAR(500),
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_qa_work_plan ON qa_work_plan_items (tenant_id, plan_year);
ALTER TABLE qa_work_plan_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE qa_work_plan_items FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON qa_work_plan_items USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- internal quality audits and the corrective and preventive actions they lead to
CREATE TABLE qa_audits (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    audited_on        DATE          NOT NULL,
    scope             VARCHAR(300)  NOT NULL,                -- what was audited (an office, a department, a process)
    lead_auditor      VARCHAR(150),
    findings          VARCHAR(3000),
    status            VARCHAR(6)    NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED')),
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE qa_audits ENABLE ROW LEVEL SECURITY;
ALTER TABLE qa_audits FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON qa_audits USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE qa_audit_actions (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    audit_id          BIGINT        NOT NULL REFERENCES qa_audits (id) ON DELETE CASCADE,
    finding           VARCHAR(500)  NOT NULL,
    kind              VARCHAR(10)   NOT NULL DEFAULT 'CORRECTIVE' CHECK (kind IN ('CORRECTIVE', 'PREVENTIVE')),
    action            VARCHAR(500)  NOT NULL,
    responsible       VARCHAR(150),
    due_on            DATE,
    status            VARCHAR(4)    NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'DONE')),
    done_on           DATE,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_qa_audit_actions ON qa_audit_actions (tenant_id, audit_id);
ALTER TABLE qa_audit_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE qa_audit_actions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON qa_audit_actions USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- ------------------------------------------------------------------ evidence

-- Std 5: maintenance schedules and insurance in the digital inventory
ALTER TABLE assets ADD COLUMN maintenance_every_months SMALLINT CHECK (maintenance_every_months IS NULL OR maintenance_every_months BETWEEN 1 AND 120);
ALTER TABLE assets ADD COLUMN next_maintenance_on DATE;
ALTER TABLE assets ADD COLUMN insured BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE assets ADD COLUMN insurance_ref VARCHAR(80);
ALTER TABLE assets ADD COLUMN insurance_expires_on DATE;
ALTER TABLE asset_events DROP CONSTRAINT asset_events_kind_check;
ALTER TABLE asset_events ADD CONSTRAINT asset_events_kind_check
    CHECK (kind IN ('ADDED', 'MOVED', 'CONDITION', 'STATUS', 'VERIFIED', 'DISPOSED', 'MAINTAINED', 'INSURED'));

-- Std 5 Part VI: the share of library resources that is digital (60 %)
ALTER TABLE library_items ADD COLUMN digital BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE library_items ADD COLUMN url VARCHAR(500);

-- Std 4 Part III: a gender desk among the help desk's categories
ALTER TABLE helpdesk_categories ADD COLUMN gender_related BOOLEAN NOT NULL DEFAULT FALSE;

-- Std 3: the Award Verification Number NACTVET gives each graduate
ALTER TABLE graduands ADD COLUMN nactvet_avn VARCHAR(40);

-- Std 3 Part II: tracer follow-ups at six months, one year and three years after graduation
ALTER TABLE tracer_surveys ADD COLUMN follow_up VARCHAR(11) CHECK (follow_up IN ('SIX_MONTHS', 'ONE_YEAR', 'THREE_YEARS'));

-- section 1.2.7: feedback from employers (placement organisations and others) on trainees and graduates
CREATE TABLE employer_feedback (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    organisation_id   BIGINT        REFERENCES placement_organisations (id) ON DELETE SET NULL,
    employer_name     VARCHAR(200)  NOT NULL,
    programme_id      BIGINT        REFERENCES programmes (id) ON DELETE SET NULL,
    received_on       DATE          NOT NULL,
    channel           VARCHAR(9)    NOT NULL DEFAULT 'MEETING' CHECK (channel IN ('MEETING', 'SURVEY', 'LETTER', 'IPT_VISIT', 'OTHER')),
    rating            SMALLINT      CHECK (rating BETWEEN 1 AND 5),
    comments          VARCHAR(3000),
    action_taken      VARCHAR(1000),
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE employer_feedback ENABLE ROW LEVEL SECURITY;
ALTER TABLE employer_feedback FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON employer_feedback USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- ------------------------------------------------------------------ Std 3 Part I: hours by type

ALTER TABLE modules ADD COLUMN theory_hours SMALLINT CHECK (theory_hours IS NULL OR theory_hours >= 0);
ALTER TABLE modules ADD COLUMN practical_hours SMALLINT CHECK (practical_hours IS NULL OR practical_hours >= 0);
ALTER TABLE modules ADD COLUMN soft_skills BOOLEAN NOT NULL DEFAULT FALSE;   -- communication, critical thinking, entrepreneurship ...
-- programmes for the hospitality industry need 40 % soft skills instead of 20 %
ALTER TABLE programme_capacity ADD COLUMN hospitality BOOLEAN NOT NULL DEFAULT FALSE;

-- ------------------------------------------------------------------ the further figures the standards give

ALTER TABLE standards_settings ADD COLUMN practical_min_pct SMALLINT NOT NULL DEFAULT 75 CHECK (practical_min_pct BETWEEN 0 AND 100);
ALTER TABLE standards_settings ADD COLUMN soft_skills_min_pct SMALLINT NOT NULL DEFAULT 20 CHECK (soft_skills_min_pct BETWEEN 0 AND 100);
ALTER TABLE standards_settings ADD COLUMN hospitality_soft_skills_pct SMALLINT NOT NULL DEFAULT 40 CHECK (hospitality_soft_skills_pct BETWEEN 0 AND 100);
ALTER TABLE standards_settings ADD COLUMN digital_library_pct SMALLINT NOT NULL DEFAULT 60 CHECK (digital_library_pct BETWEEN 0 AND 100);
ALTER TABLE standards_settings ADD COLUMN results_upload_days SMALLINT NOT NULL DEFAULT 30 CHECK (results_upload_days > 0);
ALTER TABLE standards_settings ADD COLUMN board_min_meetings SMALLINT NOT NULL DEFAULT 2 CHECK (board_min_meetings > 0);
ALTER TABLE standards_settings ADD COLUMN board_term_years SMALLINT NOT NULL DEFAULT 3 CHECK (board_term_years > 0);
ALTER TABLE standards_settings ADD COLUMN board_max_terms SMALLINT NOT NULL DEFAULT 2 CHECK (board_max_terms > 0);
ALTER TABLE standards_settings ADD COLUMN strategic_plan_years SMALLINT NOT NULL DEFAULT 5 CHECK (strategic_plan_years > 0);
ALTER TABLE standards_settings ADD COLUMN me_framework_years SMALLINT NOT NULL DEFAULT 3 CHECK (me_framework_years > 0);
-- Std 6: a vocational centre's category, and whether it trains for one sector (fewer occupations needed) or several
ALTER TABLE standards_settings ADD COLUMN vtc_category CHAR(1) CHECK (vtc_category IN ('A', 'B', 'C', 'D'));
ALTER TABLE standards_settings ADD COLUMN vtc_sector_specific BOOLEAN NOT NULL DEFAULT FALSE;
