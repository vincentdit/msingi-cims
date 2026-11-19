-- b124: what a reading of results from NACTVET did not find, per student: the semesters NACTVET had no records for, or a student it could
-- not be asked about, so the registry sees who has gaps in their earlier results.

CREATE TABLE nactvet_result_gaps (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL REFERENCES tenants (id),
    pull_id        BIGINT       NOT NULL REFERENCES nactvet_result_pulls (id) ON DELETE CASCADE,
    student_id     BIGINT       NOT NULL REFERENCES students (id) ON DELETE CASCADE,
    academic_year  VARCHAR(9),                  -- null: the student as a whole
    year_of_study  SMALLINT,
    nta_level      VARCHAR(6),
    semester       SMALLINT     CHECK (semester IS NULL OR semester IN (1, 2)),
    reason         VARCHAR(12)  NOT NULL CHECK (reason IN ('NO_RECORDS', 'UNREACHABLE', 'FAILED')),
    detail         VARCHAR(300)
);
CREATE INDEX ix_nactvet_result_gaps ON nactvet_result_gaps (pull_id, student_id);
ALTER TABLE nactvet_result_gaps ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_result_gaps FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_result_gaps USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
