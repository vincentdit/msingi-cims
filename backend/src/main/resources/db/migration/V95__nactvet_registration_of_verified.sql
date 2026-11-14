-- b104: registering at NACTVET the approved and eligible applicants of the college's verification results that NACTVET has not
-- registered yet, by their SVID (api/registerstudent, as NOAS), after their particulars are complete and sent (api/updatebiodata).
-- Whether an applicant is already registered is read from NACTVET itself: the college's enrolment list for the year and intake
-- gives each registered student's NACTVET registration number.

-- the background jobs of the verification page: reading the verification results (FEEDBACK), checking who NACTVET has registered
-- (ENROLMENT), and registering (REGISTER)
ALTER TABLE nactvet_verified_pulls
    ADD COLUMN kind               VARCHAR(10) NOT NULL DEFAULT 'FEEDBACK' CHECK (kind IN ('FEEDBACK', 'ENROLMENT', 'REGISTER')),
    ADD COLUMN institutions_seen  JSONB,             -- the institution ids NACTVET's rows carried, with how many: to see a wrong link
    ADD COLUMN archive_key        VARCHAR(300);      -- what was sent and answered, in the object store (MinIO)
DROP INDEX uq_nactvet_verified_pulls_live;
CREATE UNIQUE INDEX uq_nactvet_verified_pulls_live ON nactvet_verified_pulls (tenant_id, kind, academic_year, intake)
    WHERE status IN ('QUEUED', 'RUNNING');

ALTER TABLE nactvet_verified_applicants
    ADD COLUMN nactvet_reg_no   VARCHAR(40),           -- NACTVET's registration number, from its enrolment list
    ADD COLUMN reg_state        VARCHAR(12) NOT NULL DEFAULT 'NOT_SENT'
                                CHECK (reg_state IN ('NOT_SENT', 'SENT', 'REGISTERED', 'FAILED')),
    ADD COLUMN reg_answer       VARCHAR(1000),
    ADD COLUMN reg_sent_at      TIMESTAMPTZ,
    ADD COLUMN reg_job_id       BIGINT REFERENCES nactvet_verified_pulls (id) ON DELETE SET NULL,
    ADD COLUMN registered_at    TIMESTAMPTZ;
CREATE INDEX ix_nactvet_verified_reg ON nactvet_verified_applicants (tenant_id, academic_year, intake, reg_state) WHERE outcome = 'VERIFIED';

-- The particulars NACTVET needs to register an applicant (as NOAS checks them), given by the admissions office or by the applicant or
-- student in their portal. What is empty here is taken from the student, then the applicant record.
CREATE TABLE nactvet_verified_biodata (
    verified_id              BIGINT       PRIMARY KEY REFERENCES nactvet_verified_applicants (id) ON DELETE CASCADE,
    tenant_id                BIGINT       NOT NULL REFERENCES tenants (id),
    date_of_birth            DATE,
    impairment               VARCHAR(60),
    gender                   VARCHAR(10),
    email                    VARCHAR(120),
    mobile                   VARCHAR(20),
    nationality              VARCHAR(60),
    next_of_kin_name         VARCHAR(150),
    next_of_kin_address      VARCHAR(200),
    next_of_kin_email        VARCHAR(120),
    next_of_kin_phone        VARCHAR(20),
    next_of_kin_relationship VARCHAR(40),
    next_of_kin_region       VARCHAR(60),
    given_by                 VARCHAR(10)  NOT NULL CHECK (given_by IN ('OFFICE', 'APPLICANT', 'STUDENT')),
    given_by_name            VARCHAR(150) NOT NULL,
    updated_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at                  TIMESTAMPTZ,            -- sent to NACTVET with updatebiodata
    sent_answer              VARCHAR(1000),
    asked_at                 TIMESTAMPTZ             -- the applicant or student was asked by SMS to complete them
);
ALTER TABLE nactvet_verified_biodata ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_verified_biodata FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_verified_biodata USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- The object store's stand-in when MinIO is not configured (development, tests): the same keys, kept in the database.
CREATE TABLE stored_objects (
    object_key    VARCHAR(300) PRIMARY KEY,
    content_type  VARCHAR(100) NOT NULL,
    data          BYTEA        NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
