-- b103: each college pulls its own applicants' verification results from NACTVET (api-out-service/verifiedresultsall, as NOAS
-- does), for any of the last years and intakes, with the student verification id (SVID) NACTVET gives each verified applicant.
-- NACTVET answers with the whole country page by page; the college keeps only rows of its own NACTVET institution. The rows are
-- matched to CIMS applicants, applications and students, so the verified and eligible ones not yet registered at NACTVET can be
-- registered next.

-- One pull = one application year and intake, read page by page in the background; it can be stopped and resumed where it stopped.
CREATE TABLE nactvet_verified_pulls (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    academic_year     VARCHAR(9)    NOT NULL,                 -- the calendar year the intake starts in, as NACTVET asks: 2025
    intake            VARCHAR(10)   NOT NULL CHECK (intake IN ('SEPT', 'MARCH')),
    intake_sent       VARCHAR(12),                            -- what NACTVET answered to (SEPT, or SEPTEMBER when SEPT gave nothing)
    status            VARCHAR(10)   NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'STOPPED')),
    page_size         INTEGER       NOT NULL,
    next_page         INTEGER       NOT NULL DEFAULT 1,
    total_pages       INTEGER,
    total_records     BIGINT,
    read_count        INTEGER       NOT NULL DEFAULT 0,       -- rows read from NACTVET (the whole country)
    ours_count        INTEGER       NOT NULL DEFAULT 0,       -- rows of this college
    created_count     INTEGER       NOT NULL DEFAULT 0,
    changed_count     INTEGER       NOT NULL DEFAULT 0,
    matched_count     INTEGER,
    message           VARCHAR(1000),
    requested_by_name VARCHAR(150)  NOT NULL,
    requested_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    started_at        TIMESTAMPTZ,
    heartbeat_at      TIMESTAMPTZ,
    finished_at       TIMESTAMPTZ
);
CREATE INDEX ix_nactvet_verified_pulls ON nactvet_verified_pulls (tenant_id, requested_at DESC);
-- one live pull per year and intake per college
CREATE UNIQUE INDEX uq_nactvet_verified_pulls_live ON nactvet_verified_pulls (tenant_id, academic_year, intake)
    WHERE status IN ('QUEUED', 'RUNNING');
ALTER TABLE nactvet_verified_pulls ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_verified_pulls FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_verified_pulls USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- The college's applicants as NACTVET's verification lists them: one row per applicant, programme, year and intake.
CREATE TABLE nactvet_verified_applicants (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id            BIGINT        NOT NULL REFERENCES tenants (id),
    academic_year        VARCHAR(9)    NOT NULL,
    intake               VARCHAR(10)   NOT NULL,
    index_key            VARCHAR(60)   NOT NULL,              -- user_id (Form Four index number) in letters and digits only
    nactvet_programme_id VARCHAR(64)   NOT NULL DEFAULT '',
    user_id              VARCHAR(60),
    verification_id      VARCHAR(80),                         -- the SVID
    first_name           VARCHAR(80),
    middle_name          VARCHAR(80),
    surname              VARCHAR(80),
    sex                  VARCHAR(10),
    date_of_birth        DATE,
    disability           VARCHAR(100),
    institution_ref      VARCHAR(80),
    verification_status  VARCHAR(80),
    eligibility          VARCHAR(80),
    multiple_selection   VARCHAR(40),
    remarks              VARCHAR(1000),
    outcome              VARCHAR(10)   NOT NULL CHECK (outcome IN ('VERIFIED', 'QUERIED', 'REJECTED', 'PENDING')),
    programme_id         BIGINT        REFERENCES programmes (id),
    applicant_id         BIGINT        REFERENCES applicants (id),
    application_id       BIGINT        REFERENCES applications (id),
    student_id           BIGINT        REFERENCES students (id),
    pull_id              BIGINT        REFERENCES nactvet_verified_pulls (id) ON DELETE SET NULL,
    first_seen_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_seen_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    changed_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_nactvet_verified_applicants UNIQUE (tenant_id, academic_year, intake, index_key, nactvet_programme_id)
);
CREATE INDEX ix_nactvet_verified_outcome ON nactvet_verified_applicants (tenant_id, academic_year, intake, outcome);
CREATE INDEX ix_nactvet_verified_applicant ON nactvet_verified_applicants (applicant_id) WHERE applicant_id IS NOT NULL;
CREATE INDEX ix_nactvet_verified_student ON nactvet_verified_applicants (student_id) WHERE student_id IS NOT NULL;
CREATE INDEX ix_nactvet_verified_svid ON nactvet_verified_applicants (tenant_id, upper(verification_id));
ALTER TABLE nactvet_verified_applicants ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_verified_applicants FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_verified_applicants USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- matching NACTVET's index numbers to the college's applicants in letters and digits only (S0101/0001 2020 = S010100012020)
CREATE INDEX ix_applicants_index_key ON applicants (tenant_id, upper(regexp_replace(necta_index_number, '[^A-Za-z0-9]', '', 'g')))
    WHERE necta_index_number IS NOT NULL;
