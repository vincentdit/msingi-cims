-- =====================================================================
-- CIMS V166 (b322): year-end progression. Once a year's results are
-- confirmed, each student moves to the next year of study (passed or
-- carrying modules over), stays to repeat it, or has finished; Registry
-- runs it, and semester registration does it for a student it was not
-- run for. One row per student and academic year. RLS per institution.
-- =====================================================================

CREATE TABLE year_progressions (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    student_id        BIGINT        NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    academic_year_id  BIGINT        NOT NULL REFERENCES academic_years (id),
    from_year         SMALLINT      NOT NULL,
    to_year           SMALLINT      NOT NULL,
    outcome           VARCHAR(12)   NOT NULL CHECK (outcome IN ('MOVED', 'REPEATS', 'COMPLETED')),
    carried_modules   SMALLINT      NOT NULL DEFAULT 0,
    automatic         BOOLEAN       NOT NULL DEFAULT FALSE,
    decided_by_name   VARCHAR(150)  NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_year_progressions UNIQUE (tenant_id, student_id, academic_year_id)
);
CREATE INDEX ix_year_progressions_student ON year_progressions (tenant_id, student_id);

ALTER TABLE year_progressions ENABLE ROW LEVEL SECURITY;
ALTER TABLE year_progressions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON year_progressions
    USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
