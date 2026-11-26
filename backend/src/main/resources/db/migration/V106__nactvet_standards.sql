-- b132: NACTVET Standards for TVET in Tanzania (2025), phases 1 and 2: admission capacity per programme (Appendix 3), the trainer
-- compliance register (Std 2), ratio checks, external examiners (Std 3 Part III), attachment MoUs, places and insurance (Std 3 Part II),
-- hostel priority for students under 20 (Std 4 Part III (g)) and the NACTVET quality assurance fee (section 1.2.13).

-- The figures the standards give, kept per institution so they can follow NACTVET's answers without a new release.
CREATE TABLE standards_settings (
    tenant_id                 BIGINT        PRIMARY KEY REFERENCES tenants (id),
    practical_ratio           SMALLINT      NOT NULL DEFAULT 20 CHECK (practical_ratio > 0),   -- trainees per trainer, programmes with practicals
    other_ratio               SMALLINT      NOT NULL DEFAULT 45 CHECK (other_ratio > 0),       -- trainees per trainer, other programmes
    technician_practical_ratio SMALLINT     NOT NULL DEFAULT 10 CHECK (technician_practical_ratio > 0),
    technician_other_ratio    SMALLINT      NOT NULL DEFAULT 20 CHECK (technician_other_ratio > 0),
    -- Appendix 3's trainer term: TIMES = trainers x trainees per trainer (a ratio); DIVIDED = trainers / ratio as the worked example reads
    trainer_rule              VARCHAR(7)    NOT NULL DEFAULT 'TIMES' CHECK (trainer_rule IN ('TIMES', 'DIVIDED')),
    licence_years             SMALLINT      NOT NULL DEFAULT 3,
    licence_alert_days        SMALLINT      NOT NULL DEFAULT 90,
    cpd_days_required         SMALLINT      NOT NULL DEFAULT 90,    -- continuous training: at least 3 months ...
    cpd_window_years          SMALLINT      NOT NULL DEFAULT 2,     -- ... within 2 years
    attachment_days_required  SMALLINT      NOT NULL DEFAULT 30,    -- industrial attachment: a month a year
    industry_months_required  SMALLINT      NOT NULL DEFAULT 12,
    mou_min_years             SMALLINT      NOT NULL DEFAULT 5,
    examiner_term_years       SMALLINT      NOT NULL DEFAULT 3,
    examiner_max_terms        SMALLINT      NOT NULL DEFAULT 2,
    qa_fee_per_trainee        NUMERIC(12,2),                        -- as set by NACTVET; empty until known
    updated_by_name           VARCHAR(150),
    updated_at                TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE standards_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE standards_settings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON standards_settings USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- Appendix 3: C = min(I / S, T / R, M / Ms, P); I, S, M and Ms are entered, T, R and P come from CIMS unless given here
CREATE TABLE programme_capacity (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id             BIGINT        NOT NULL REFERENCES tenants (id),
    programme_id          BIGINT        NOT NULL REFERENCES programmes (id) ON DELETE CASCADE,
    practical             BOOLEAN       NOT NULL DEFAULT TRUE,
    seats                 INTEGER       CHECK (seats IS NULL OR seats >= 0),                         -- I
    space_per_student     NUMERIC(8,2)  CHECK (space_per_student IS NULL OR space_per_student > 0),  -- S
    equipment             INTEGER       CHECK (equipment IS NULL OR equipment >= 0),                 -- M
    equipment_per_student NUMERIC(8,2)  CHECK (equipment_per_student IS NULL OR equipment_per_student > 0), -- Ms
    trainers              INTEGER       CHECK (trainers IS NULL OR trainers >= 0),                   -- T when given
    placements            INTEGER       CHECK (placements IS NULL OR placements >= 0),               -- P when given
    note                  VARCHAR(500),
    updated_by_name       VARCHAR(150),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_programme_capacity UNIQUE (tenant_id, programme_id)
);
ALTER TABLE programme_capacity ENABLE ROW LEVEL SECURITY;
ALTER TABLE programme_capacity FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON programme_capacity USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- Std 2: the trainer's NACTVET licence and industry experience
ALTER TABLE staff_members ADD COLUMN nactvet_licence_no VARCHAR(40);
ALTER TABLE staff_members ADD COLUMN licence_expires_on DATE;
ALTER TABLE staff_members ADD COLUMN industry_experience_months SMALLINT CHECK (industry_experience_months IS NULL OR industry_experience_months >= 0);

-- Std 2: continuous training (CPD) and industrial attachment of trainers
CREATE TABLE staff_development (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    staff_id         BIGINT        NOT NULL REFERENCES staff_members (id) ON DELETE CASCADE,
    kind             VARCHAR(10)   NOT NULL CHECK (kind IN ('TRAINING', 'ATTACHMENT')),
    title            VARCHAR(200)  NOT NULL,
    provider         VARCHAR(200),
    starts_on        DATE          NOT NULL,
    ends_on          DATE          NOT NULL,
    days             SMALLINT      NOT NULL CHECK (days > 0),
    created_by_name  VARCHAR(150),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK (ends_on >= starts_on)
);
CREATE INDEX ix_staff_development ON staff_development (tenant_id, staff_id, ends_on);
ALTER TABLE staff_development ENABLE ROW LEVEL SECURITY;
ALTER TABLE staff_development FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON staff_development USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- Std 3 Part III (c): external examiners, approved by NACTVET, 3-year terms, at most two
CREATE TABLE external_examiners (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    full_name         VARCHAR(200)  NOT NULL,
    institution       VARCHAR(200)  NOT NULL,
    specialisation    VARCHAR(200),
    phone             VARCHAR(20),
    email             VARCHAR(120),
    department_id     BIGINT        REFERENCES departments (id),
    programmes        VARCHAR(500),                       -- the programmes examined, as the appointment names them
    nactvet_approval  VARCHAR(100),                       -- NACTVET's approval reference
    approved_on       DATE,
    term_no           SMALLINT      NOT NULL DEFAULT 1 CHECK (term_no BETWEEN 1 AND 9),
    term_starts_on    DATE          NOT NULL,
    term_ends_on      DATE          NOT NULL,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK (term_ends_on > term_starts_on)
);
ALTER TABLE external_examiners ENABLE ROW LEVEL SECURITY;
ALTER TABLE external_examiners FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON external_examiners USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE external_examiner_reports (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    examiner_id      BIGINT        NOT NULL REFERENCES external_examiners (id) ON DELETE CASCADE,
    academic_year    VARCHAR(9)    NOT NULL,
    received_on      DATE          NOT NULL,
    sent_to_nactvet_on DATE,
    note             VARCHAR(1000),
    file_name        VARCHAR(200),
    content_type     VARCHAR(100),
    data             BYTEA,
    created_by_name  VARCHAR(150),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_external_examiner_reports UNIQUE (examiner_id, academic_year)
);
ALTER TABLE external_examiner_reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE external_examiner_reports FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON external_examiner_reports USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- Std 3 Part II: the MoU with each placement organisation, and the student's workplace compensation insurance
ALTER TABLE placement_organisations ADD COLUMN mou_signed_on DATE;
ALTER TABLE placement_organisations ADD COLUMN mou_expires_on DATE;
ALTER TABLE ipt_placements ADD COLUMN insured BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE ipt_placements ADD COLUMN insurance_ref VARCHAR(60);

-- Std 4 Part III (g): accommodation goes first to students under 20
ALTER TABLE hostel_windows ADD COLUMN under20_first BOOLEAN NOT NULL DEFAULT TRUE;
