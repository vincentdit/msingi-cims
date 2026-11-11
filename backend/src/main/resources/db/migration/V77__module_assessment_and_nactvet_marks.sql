-- A module's own assessment rules from NACTVET's curriculum, and students' CA and SE marks as NACTVET holds them.

ALTER TABLE modules
    ADD COLUMN ca_weight            NUMERIC(5,2),
    ADD COLUMN se_weight            NUMERIC(5,2),
    ADD COLUMN ca_pass_mark         NUMERIC(5,2),
    ADD COLUMN se_pass_mark         NUMERIC(5,2),
    ADD COLUMN se_written_weight    NUMERIC(5,2),
    ADD COLUMN se_practical_weight  NUMERIC(5,2),
    ADD CONSTRAINT ck_modules_weights CHECK ((ca_weight IS NULL AND se_weight IS NULL)
        OR (ca_weight >= 0 AND se_weight >= 0 AND ca_weight + se_weight = 100)),
    ADD CONSTRAINT ck_modules_pass_marks CHECK ((ca_pass_mark IS NULL OR (ca_pass_mark >= 0 AND ca_pass_mark <= coalesce(ca_weight, 100)))
        AND (se_pass_mark IS NULL OR (se_pass_mark >= 0 AND se_pass_mark <= coalesce(se_weight, 100)))),
    ADD CONSTRAINT ck_modules_exam_split CHECK ((se_written_weight IS NULL AND se_practical_weight IS NULL)
        OR (se_written_weight >= 0 AND se_practical_weight >= 0 AND se_written_weight + se_practical_weight = se_weight));

-- One student's module marks for a semester as NACTVET has them (ca-components and se-results)
CREATE TABLE nactvet_student_marks (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       BIGINT         NOT NULL REFERENCES tenants (id),
    student_id      BIGINT         NOT NULL REFERENCES students (id),
    semester_id     BIGINT         NOT NULL REFERENCES semesters (id),
    module_code     VARCHAR(20)    NOT NULL,
    module_name     VARCHAR(200),
    level           VARCHAR(8)     NOT NULL,
    ca_total        NUMERIC(6,2),                 -- out of the module's CA weight (e.g. 26.5 of 40)
    ca_components   JSONB,                        -- NACTVET's items with marks, e.g. {"WRI": 8.55, "AssgmI": 4.25}
    ca_attendance   NUMERIC(5,2),                 -- CWA
    ca_status       VARCHAR(20),
    se_total        NUMERIC(6,2),                 -- out of the module's SE weight (e.g. 37.8 of 60)
    se_written      NUMERIC(6,2),                 -- WR, per cent
    se_practical    NUMERIC(6,2),                 -- PR, per cent
    se_status       VARCHAR(20),
    exam_number     VARCHAR(60),
    ca_fetched_at   TIMESTAMPTZ,
    se_fetched_at   TIMESTAMPTZ,
    applied_at      TIMESTAMPTZ,
    applied_by_name VARCHAR(150),
    CONSTRAINT uq_nactvet_student_marks UNIQUE (student_id, semester_id, module_code)
);
CREATE INDEX ix_nactvet_student_marks ON nactvet_student_marks (tenant_id, semester_id);
ALTER TABLE nactvet_student_marks ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_student_marks FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_student_marks USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

ALTER TABLE integration_calls DROP CONSTRAINT integration_calls_system_check;
ALTER TABLE integration_calls ADD CONSTRAINT integration_calls_system_check
    CHECK (system IN ('NECTA', 'NACTVET', 'NACTVET_AWARDS', 'NACTVET_CATALOGUE', 'NACTVET_CURRICULUM', 'NACTVET_MARKS', 'NACTVET_SUBMISSION', 'GEPG',
                      'COLLECTION', 'SMS', 'HESLB', 'NIDA', 'MUSE', 'TAMISEMI', 'NHIF'));
