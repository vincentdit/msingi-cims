-- b232: examination numbers, given when the Examinations Office generates the semester's eligibility lists. A student eligible for at least
-- one module of the semester gets one; it is kept once given (a later run neither changes nor reuses it).
CREATE TABLE exam_numbers (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL REFERENCES tenants (id),
    semester_id BIGINT       NOT NULL REFERENCES semesters (id),
    student_id  BIGINT       NOT NULL REFERENCES students (id),
    seq         INT          NOT NULL,
    exam_no     VARCHAR(60)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_exam_numbers_student UNIQUE (tenant_id, semester_id, student_id),
    CONSTRAINT uq_exam_numbers_no UNIQUE (tenant_id, semester_id, exam_no)
);
CREATE INDEX ix_exam_numbers_student ON exam_numbers (student_id);

DO $$ DECLARE t TEXT; BEGIN FOREACH t IN ARRAY ARRAY['exam_numbers'] LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
END LOOP; END $$;
