-- b461: a school's term report (the class teacher's and Head Teacher's remarks and the pupil's conduct, per pupil and term) and the
-- school leaving certificate (one per pupil, numbered and verifiable), in place of a college's statement of results and award
-- certificate, which speak of modules, credits, GPA and awards.
CREATE TABLE school_report_remarks (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id             BIGINT        NOT NULL REFERENCES tenants (id),
    semester_id           BIGINT        NOT NULL REFERENCES semesters (id),
    student_id            BIGINT        NOT NULL REFERENCES students (id),
    conduct               VARCHAR(20)   CHECK (conduct IN ('EXCELLENT', 'VERY_GOOD', 'GOOD', 'FAIR', 'POOR')),
    class_teacher_remark  VARCHAR(400),
    head_remark           VARCHAR(400),
    updated_by_name       VARCHAR(150)  NOT NULL,
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_school_report_remarks UNIQUE (tenant_id, semester_id, student_id)
);
ALTER TABLE school_report_remarks ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_report_remarks FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON school_report_remarks USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE school_leaving_certificates (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    student_id         BIGINT        NOT NULL REFERENCES students (id),
    certificate_no     VARCHAR(40)   NOT NULL,
    verification_code  VARCHAR(19)   NOT NULL,
    last_class         VARCHAR(200)  NOT NULL,
    joined_on          DATE,
    left_on            DATE          NOT NULL,
    reason             VARCHAR(12)   NOT NULL CHECK (reason IN ('COMPLETED', 'TRANSFER', 'WITHDRAWN')),
    conduct            VARCHAR(20)   NOT NULL CHECK (conduct IN ('EXCELLENT', 'VERY_GOOD', 'GOOD', 'FAIR', 'POOR')),
    remarks            VARCHAR(400),
    status             VARCHAR(8)    NOT NULL DEFAULT 'VALID' CHECK (status IN ('VALID', 'REVOKED')),
    revoked_reason     VARCHAR(300),
    signatory_id       BIGINT,
    issued_by_name     VARCHAR(150)  NOT NULL,
    issued_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_school_leaving_certificates_no UNIQUE (tenant_id, certificate_no),
    CONSTRAINT uq_school_leaving_certificates_code UNIQUE (verification_code)
);
-- one valid certificate per pupil; a revoked one can be replaced
CREATE UNIQUE INDEX uq_school_leaving_valid ON school_leaving_certificates (tenant_id, student_id) WHERE status = 'VALID';
ALTER TABLE school_leaving_certificates ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_leaving_certificates FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON school_leaving_certificates USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
