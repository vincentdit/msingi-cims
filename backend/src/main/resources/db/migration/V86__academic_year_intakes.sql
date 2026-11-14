-- b90: an academic year is set together with its intakes. Each year lists the intakes it takes and the date each one starts
-- (e.g. 2026/2027: September from 1 Sep 2026, March from 1 Mar 2027). Admission windows of a year choose among its intakes.

CREATE TABLE academic_year_intakes (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT      NOT NULL REFERENCES tenants (id),
    academic_year_id BIGINT      NOT NULL REFERENCES academic_years (id),
    intake_id        BIGINT      NOT NULL REFERENCES intakes (id),
    start_date       DATE        NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_academic_year_intakes UNIQUE (academic_year_id, intake_id)
);
CREATE INDEX ix_academic_year_intakes ON academic_year_intakes (tenant_id, academic_year_id);

ALTER TABLE academic_year_intakes ENABLE ROW LEVEL SECURITY;
ALTER TABLE academic_year_intakes FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON academic_year_intakes USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- Existing years take the intakes in use, or any intake a window or student of that year already has, from the first
-- day of the intake's month that falls within the year.
DO $$
DECLARE
    t RECORD;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t.id::text, true);
        INSERT INTO academic_year_intakes (tenant_id, academic_year_id, intake_id, start_date)
        SELECT y.tenant_id, y.id, i.id,
               GREATEST(y.start_date, (SELECT min(m)::date FROM generate_series(date_trunc('month', y.start_date), y.end_date, interval '1 month') m
                                        WHERE extract(month FROM m) = i.start_month))
        FROM academic_years y
        JOIN intakes i ON i.tenant_id = y.tenant_id
        WHERE (i.active
               OR EXISTS (SELECT 1 FROM admission_windows w WHERE w.academic_year_id = y.id AND w.intake_id = i.id)
               OR EXISTS (SELECT 1 FROM students s WHERE s.entry_academic_year_id = y.id AND s.intake_id = i.id))
          AND EXISTS (SELECT 1 FROM generate_series(date_trunc('month', y.start_date), y.end_date, interval '1 month') m
                      WHERE extract(month FROM m) = i.start_month)
        ON CONFLICT (academic_year_id, intake_id) DO NOTHING;
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
