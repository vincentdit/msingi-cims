-- NACTVET student services as NOAS uses them: registerstudent, updatebiodata, changestatus, nextlevel and resultdetails.

ALTER TABLE integration_calls DROP CONSTRAINT integration_calls_system_check;
ALTER TABLE integration_calls ADD CONSTRAINT integration_calls_system_check
    CHECK (system IN ('NECTA', 'NACTVET', 'NACTVET_AWARDS', 'NACTVET_CATALOGUE', 'NACTVET_CURRICULUM', 'NACTVET_MARKS', 'NACTVET_ENROLMENT',
                      'NACTVET_STUDENTS', 'NACTVET_SUBMISSION', 'GEPG', 'COLLECTION', 'SMS', 'HESLB', 'NIDA', 'MUSE', 'TAMISEMI', 'NHIF'));

-- The institution's user account at NACTVET, sent as upload_user / user_account
ALTER TABLE integration_settings ADD COLUMN nactvet_user_account VARCHAR(60);

-- Changes NACTVET must hear about, sent by the Registrar from NACTVET returns: a status change (NACTVET's codes 0-9), a student starting
-- the next NTA level, or the student's particulars
CREATE TABLE nactvet_student_updates (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    student_id       BIGINT        NOT NULL REFERENCES students (id),
    kind             VARCHAR(12)   NOT NULL CHECK (kind IN ('STATUS', 'NEXT_LEVEL', 'BIODATA')),
    nactvet_status   SMALLINT      CHECK (nactvet_status BETWEEN 0 AND 9),
    detail           VARCHAR(200),                 -- e.g. "Discontinued", "NTA5 in 2026/2027"
    state            VARCHAR(10)   NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'SENT', 'FAILED', 'CANCELLED')),
    answer           VARCHAR(1000),
    created_by_name  VARCHAR(150)  NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    sent_by_name     VARCHAR(150),
    sent_at          TIMESTAMPTZ
);
CREATE INDEX ix_nactvet_student_updates ON nactvet_student_updates (tenant_id, state, kind);
ALTER TABLE nactvet_student_updates ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_student_updates FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_student_updates USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- Comparing students' GPAs in CIMS with NACTVET's (resultdetails), read in the background
CREATE TABLE nactvet_gpa_checks (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    academic_year_id BIGINT        NOT NULL REFERENCES academic_years (id),
    academic_year    VARCHAR(20)   NOT NULL,
    status           VARCHAR(10)   NOT NULL CHECK (status IN ('RUNNING', 'DONE', 'FAILED', 'STOPPED')),
    students         INTEGER       NOT NULL DEFAULT 0,
    checked          INTEGER       NOT NULL DEFAULT 0,
    same             INTEGER       NOT NULL DEFAULT 0,
    different        INTEGER       NOT NULL DEFAULT 0,
    missing          INTEGER       NOT NULL DEFAULT 0,
    message          VARCHAR(1000),
    started_by_name  VARCHAR(150)  NOT NULL,
    started_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    finished_at      TIMESTAMPTZ
);
ALTER TABLE nactvet_gpa_checks ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_gpa_checks FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_gpa_checks USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE nactvet_gpa_lines (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    check_id         BIGINT        NOT NULL REFERENCES nactvet_gpa_checks (id) ON DELETE CASCADE,
    student_id       BIGINT        NOT NULL REFERENCES students (id),
    outcome          VARCHAR(10)   NOT NULL CHECK (outcome IN ('SAME', 'DIFFERENT', 'MISSING', 'FAILED')),
    cims_sem1        NUMERIC(4,2),
    cims_sem2        NUMERIC(4,2),
    nactvet_sem1     VARCHAR(10),
    nactvet_sem2     VARCHAR(10),
    nactvet_overall  VARCHAR(10),
    nactvet_class    VARCHAR(60),
    nactvet_status   VARCHAR(40),
    level            VARCHAR(10),
    reason           VARCHAR(300)
);
CREATE INDEX ix_nactvet_gpa_lines ON nactvet_gpa_lines (check_id);
ALTER TABLE nactvet_gpa_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_gpa_lines FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_gpa_lines USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
