-- b447: a parent asks for a place for a child at a school. No account, no Form Four index number, no NECTA or NACTVET step: the parent
-- gives the child's details, the class, the previous school (for a transfer) and their own contacts, with the birth certificate and,
-- for a transfer, the transfer letter and the latest school report. The school offers a place (with an assessment date if it holds
-- one), puts the child on the waiting list or declines, by SMS; an offered child is enrolled as a pupil of the class, and the parent
-- becomes the pupil's guardian for the family portal.

-- whether the school takes requests now, for which school year, until when, and what it tells parents
CREATE TABLE school_enrolment_settings (
    tenant_id          BIGINT        PRIMARY KEY REFERENCES tenants (id),
    open               BOOLEAN       NOT NULL DEFAULT FALSE,
    academic_year_id   BIGINT        REFERENCES academic_years (id),
    closes_on          DATE,
    note               VARCHAR(1000),
    updated_by_name    VARCHAR(150)  NOT NULL,
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE enrolment_requests (
    id                 BIGSERIAL     PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    reference_no       VARCHAR(30)   NOT NULL,
    first_name         VARCHAR(60)   NOT NULL,
    middle_name        VARCHAR(60),
    surname            VARCHAR(60)   NOT NULL,
    sex                CHAR(1)       NOT NULL CHECK (sex IN ('M', 'F')),
    date_of_birth      DATE          NOT NULL,
    programme_id       BIGINT        NOT NULL REFERENCES programmes (id),
    academic_year_id   BIGINT        REFERENCES academic_years (id),
    previous_school    VARCHAR(200),
    previous_centre_no VARCHAR(20),
    previous_class     VARCHAR(60),
    needs              VARCHAR(500),
    parent_name        VARCHAR(150)  NOT NULL,
    parent_relation    VARCHAR(30)   NOT NULL,
    parent_phone       VARCHAR(20)   NOT NULL,
    parent_email       VARCHAR(150),
    parent_occupation  VARCHAR(100),
    region             VARCHAR(60),
    district           VARCHAR(80),
    street             VARCHAR(120),
    other_contact_name VARCHAR(150),
    other_contact_phone VARCHAR(20),
    message            VARCHAR(1000),
    status             VARCHAR(12)   NOT NULL DEFAULT 'SUBMITTED'
                       CHECK (status IN ('SUBMITTED', 'OFFERED', 'WAITLISTED', 'DECLINED', 'WITHDRAWN', 'ENROLLED')),
    assessment_at      TIMESTAMPTZ,
    decision_note      VARCHAR(500),
    decided_by_name    VARCHAR(150),
    decided_at         TIMESTAMPTZ,
    student_id         BIGINT        REFERENCES students (id),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_enrolment_requests_ref UNIQUE (tenant_id, reference_no)
);
CREATE INDEX ix_enrolment_requests_status ON enrolment_requests (tenant_id, status, created_at);
CREATE INDEX ix_enrolment_requests_phone ON enrolment_requests (tenant_id, parent_phone);

CREATE TABLE enrolment_request_documents (
    id                 BIGSERIAL     PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    request_id         BIGINT        NOT NULL REFERENCES enrolment_requests (id),
    kind               VARCHAR(20)   NOT NULL CHECK (kind IN ('BIRTH_CERTIFICATE', 'TRANSFER_LETTER', 'SCHOOL_REPORT', 'PHOTO', 'OTHER')),
    file_name          VARCHAR(200)  NOT NULL,
    content_type       VARCHAR(100)  NOT NULL,
    size_bytes         INTEGER       NOT NULL,
    data               BYTEA         NOT NULL,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_enrolment_request_documents ON enrolment_request_documents (tenant_id, request_id);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['school_enrolment_settings', 'enrolment_requests', 'enrolment_request_documents']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;
