-- b199: examination eligibility can differ by department (e.g. Health and Allied Sciences asks for more attendance than the others).
-- A department without a row here follows the college's rules in exam_settings.
CREATE TABLE exam_eligibility_rules (
    id                              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id                       BIGINT        NOT NULL REFERENCES tenants (id),
    department_id                   BIGINT        NOT NULL REFERENCES departments (id),
    min_attendance_percent          NUMERIC(5,2)  NOT NULL CHECK (min_attendance_percent BETWEEN 0 AND 100),
    attendance_alert_after_sessions SMALLINT      NOT NULL CHECK (attendance_alert_after_sessions BETWEEN 1 AND 50),
    requires_ca                     BOOLEAN       NOT NULL,
    requires_clearance              BOOLEAN       NOT NULL,
    updated_by_name                 VARCHAR(200),
    updated_at                      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_exam_eligibility_rules UNIQUE (tenant_id, department_id)
);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['exam_eligibility_rules']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;
