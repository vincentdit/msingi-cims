-- b139: the evidence for the last checklist items CIMS could not measure: staff appraisal (3.9), applied research, innovation and
-- links with industry and the community (7.4), income beyond trainees' fees (8.2), the NACTVET quality assurance fee paid (8.3),
-- teaching rooms, workshops and laboratories (2.3), ICT, safety and accessibility checks (2.5), and the information trainees find
-- online (6.5).

-- ------------------------------------------------------------------ 3.9 staff appraised every year
CREATE TABLE staff_appraisals (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    staff_member_id   BIGINT        NOT NULL REFERENCES staff_members (id) ON DELETE CASCADE,
    appraisal_year    SMALLINT      NOT NULL CHECK (appraisal_year BETWEEN 2000 AND 2100),
    appraiser         VARCHAR(150),
    objectives        VARCHAR(3000),
    achievements      VARCHAR(3000),
    rating            VARCHAR(11)   CHECK (rating IN ('OUTSTANDING', 'VERY_GOOD', 'GOOD', 'FAIR', 'POOR')),
    training_needs    VARCHAR(1000),
    status            VARCHAR(11)   NOT NULL DEFAULT 'PLANNED' CHECK (status IN ('PLANNED', 'IN_PROGRESS', 'DONE')),
    appraised_on      DATE,
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_staff_appraisal UNIQUE (tenant_id, staff_member_id, appraisal_year)
);

-- ------------------------------------------------------------------ 7.4 research, innovation, consultancy and community service
CREATE TABLE research_projects (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    title             VARCHAR(300)  NOT NULL,
    kind              VARCHAR(17)   NOT NULL DEFAULT 'APPLIED_RESEARCH'
                                    CHECK (kind IN ('APPLIED_RESEARCH', 'INNOVATION', 'CONSULTANCY', 'COMMUNITY_SERVICE')),
    lead              VARCHAR(150),
    partners          VARCHAR(500),
    started_on        DATE          NOT NULL,
    ends_on           DATE,
    status            VARCHAR(9)    NOT NULL DEFAULT 'ONGOING' CHECK (status IN ('PLANNED', 'ONGOING', 'COMPLETED', 'DROPPED')),
    funding_source    VARCHAR(200),
    budget            NUMERIC(14,2) CHECK (budget >= 0),
    outputs           VARCHAR(3000),
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- links with industry and the community beyond the placement organisations' MoUs (7.1)
CREATE TABLE industry_links (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    partner           VARCHAR(200)  NOT NULL,
    sector            VARCHAR(10)   NOT NULL DEFAULT 'INDUSTRY' CHECK (sector IN ('INDUSTRY', 'COMMUNITY', 'GOVERNMENT', 'ACADEMIA', 'NGO', 'OTHER')),
    kind              VARCHAR(13)   NOT NULL DEFAULT 'MOU'
                                    CHECK (kind IN ('MOU', 'COLLABORATION', 'ADVISORY', 'SPONSORSHIP', 'EXCHANGE', 'OTHER')),
    purpose           VARCHAR(1000),
    signed_on         DATE          NOT NULL,
    ends_on           DATE,
    contact           VARCHAR(200),
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- ------------------------------------------------------------------ 8.2 income beyond trainees' fees; 8.3 the QA fee paid
CREATE TABLE other_income (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    received_on       DATE          NOT NULL,
    source            VARCHAR(15)   NOT NULL DEFAULT 'CONSULTANCY'
                                    CHECK (source IN ('CONSULTANCY', 'PRODUCTION_UNIT', 'SHORT_COURSES', 'GRANT', 'DONATION', 'RENTAL', 'GOVERNMENT', 'OTHER')),
    description       VARCHAR(300)  NOT NULL,
    amount            NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    reference         VARCHAR(60),
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_other_income_day ON other_income (tenant_id, received_on);

CREATE TABLE qa_fee_payments (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    academic_year_id  BIGINT        NOT NULL REFERENCES academic_years (id),
    paid_on           DATE          NOT NULL,
    amount            NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    trainees          INTEGER       CHECK (trainees >= 0),
    reference         VARCHAR(60),
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- ------------------------------------------------------------------ 2.3 rooms, workshops and laboratories; 2.5 checks
-- what the standards ask of a teaching venue beyond its capacity (teaching_venues): floor area, equipment, condition, access
CREATE TABLE facility_details (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    venue_id          BIGINT        NOT NULL REFERENCES teaching_venues (id) ON DELETE CASCADE,
    area_sqm          NUMERIC(14,2) CHECK (area_sqm > 0),
    equipped          VARCHAR(6)    NOT NULL DEFAULT 'FULLY' CHECK (equipped IN ('FULLY', 'PARTLY', 'NOT')),
    equipment         VARCHAR(2000),
    condition         VARCHAR(4)    NOT NULL DEFAULT 'GOOD' CHECK (condition IN ('GOOD', 'FAIR', 'POOR')),
    accessible        BOOLEAN       NOT NULL DEFAULT FALSE,
    inspected_on      DATE,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_facility_details UNIQUE (tenant_id, venue_id)
);

CREATE TABLE facility_checks (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    kind              VARCHAR(13)   NOT NULL CHECK (kind IN ('FIRE_SAFETY', 'FIRST_AID', 'ACCESSIBILITY', 'ICT_INTERNET', 'ELECTRICAL', 'SANITATION', 'OTHER')),
    checked_on        DATE          NOT NULL,
    checked_by        VARCHAR(150),
    outcome           VARCHAR(6)    NOT NULL DEFAULT 'PASSED' CHECK (outcome IN ('PASSED', 'ISSUES', 'FAILED')),
    findings          VARCHAR(2000),
    next_due_on       DATE,
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- ------------------------------------------------------------------ 6.5 information for trainees, online
-- documents the college publishes on its public site and in the student portal (prospectus, handbook, by-laws, policies)
CREATE TABLE trainee_documents (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    kind              VARCHAR(16)   NOT NULL CHECK (kind IN ('PROSPECTUS', 'HANDBOOK', 'BYLAWS', 'EXAM_REGULATIONS', 'FEES_GUIDE', 'POLICY', 'OTHER')),
    title             VARCHAR(200)  NOT NULL,
    issued_on         DATE,
    published         BOOLEAN       NOT NULL DEFAULT FALSE,
    file_name         VARCHAR(200),
    content_type      VARCHAR(100),
    data              BYTEA,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['staff_appraisals', 'research_projects', 'industry_links', 'other_income', 'qa_fee_payments', 'facility_details',
                             'facility_checks', 'trainee_documents']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;

-- the share of trainees' information online (Std 4 Part II: 95 %) and, when the college sets it, the floor area a trainee needs
ALTER TABLE standards_settings ADD COLUMN online_info_pct SMALLINT NOT NULL DEFAULT 95 CHECK (online_info_pct BETWEEN 0 AND 100);
ALTER TABLE standards_settings ADD COLUMN min_area_per_trainee NUMERIC(5,2) CHECK (min_area_per_trainee > 0);
