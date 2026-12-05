-- b203: assessment items (CAT 1, CAT 2, Assignment 1, ... and the examination papers) with their own pass mark and their marks entry
-- window taken from an Almanac entry; and assessment schemes: the items the Examinations Office sets once for a semester, for the whole
-- college or for a department, which modules not yet marked take as their plan.
ALTER TABLE assessment_components
    ADD COLUMN pass_mark         NUMERIC(7,2) CHECK (pass_mark IS NULL OR pass_mark >= 0),
    ADD COLUMN calendar_event_id BIGINT REFERENCES calendar_events (id) ON DELETE SET NULL;
COMMENT ON COLUMN assessment_components.pass_mark IS 'b203: the least mark (out of max_score) a student should get on this item; below it is flagged.';
COMMENT ON COLUMN assessment_components.calendar_event_id IS 'b203: the Almanac entry whose dates are this item''s marks entry window.';

CREATE TABLE assessment_schemes (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    semester_id      BIGINT        NOT NULL REFERENCES semesters (id),
    department_id    BIGINT        REFERENCES departments (id),
    updated_by_name  VARCHAR(200),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_assessment_schemes ON assessment_schemes (tenant_id, semester_id, coalesce(department_id, 0));

CREATE TABLE assessment_scheme_items (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    scheme_id         BIGINT        NOT NULL REFERENCES assessment_schemes (id) ON DELETE CASCADE,
    name              VARCHAR(80)   NOT NULL,
    category          VARCHAR(2)    NOT NULL CHECK (category IN ('CA', 'SE')),
    weight            NUMERIC(5,2)  NOT NULL CHECK (weight > 0 AND weight <= 100),
    max_score         NUMERIC(7,2)  NOT NULL CHECK (max_score > 0),
    pass_mark         NUMERIC(7,2)  CHECK (pass_mark IS NULL OR (pass_mark >= 0 AND pass_mark <= max_score)),
    calendar_event_id BIGINT        REFERENCES calendar_events (id) ON DELETE SET NULL,
    sort_order        SMALLINT      NOT NULL DEFAULT 0
);
CREATE INDEX ix_assessment_scheme_items ON assessment_scheme_items (scheme_id, sort_order);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['assessment_schemes', 'assessment_scheme_items']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;
