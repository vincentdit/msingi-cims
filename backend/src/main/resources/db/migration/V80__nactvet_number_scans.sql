-- Finding students' NACTVET registration numbers in NACTVET's enrolled students (enrolledall) runs on the server: NACTVET's list holds
-- every enrolled student in the country, so a scan reads it page by page in the background and keeps only this institution's students.
CREATE TABLE nactvet_number_scans (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id           BIGINT        NOT NULL REFERENCES tenants (id),
    academic_year       VARCHAR(20)   NOT NULL,
    intake              VARCHAR(10)   NOT NULL,
    status              VARCHAR(10)   NOT NULL CHECK (status IN ('RUNNING', 'DONE', 'FAILED', 'STOPPED')),
    institution_ref     VARCHAR(80),                  -- NACTVET's id of this institution, sent to NACTVET and matched on each row
    filtered_by_nactvet BOOLEAN,                      -- true when NACTVET answered with this institution's students only
    page_number         INTEGER       NOT NULL DEFAULT 0,
    total_pages         INTEGER,
    total_records       BIGINT,
    read_count          INTEGER       NOT NULL DEFAULT 0,
    ours_count          INTEGER       NOT NULL DEFAULT 0,
    filled              INTEGER       NOT NULL DEFAULT 0,
    same                INTEGER       NOT NULL DEFAULT 0,
    message             VARCHAR(1000),
    started_by_name     VARCHAR(150)  NOT NULL,
    started_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    finished_at         TIMESTAMPTZ
);
CREATE INDEX ix_nactvet_number_scans ON nactvet_number_scans (tenant_id, started_at DESC);
ALTER TABLE nactvet_number_scans ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_number_scans FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_number_scans USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- What a scan found for each of this institution's students on NACTVET's list
CREATE TABLE nactvet_number_lines (
    id                      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id               BIGINT        NOT NULL REFERENCES tenants (id),
    scan_id                 BIGINT        NOT NULL REFERENCES nactvet_number_scans (id) ON DELETE CASCADE,
    outcome                 VARCHAR(12)   NOT NULL CHECK (outcome IN ('FILLED', 'SUGGESTED', 'DIFFERENT', 'TAKEN', 'NOT_IN_CIMS')),
    nactvet_reg_no          VARCHAR(40)   NOT NULL,
    nactvet_name            VARCHAR(200),
    programme               VARCHAR(200),
    level                   VARCHAR(10),
    student_id              BIGINT        REFERENCES students (id),
    current_nactvet_reg_no  VARCHAR(40),
    reason                  VARCHAR(300)
);
CREATE INDEX ix_nactvet_number_lines ON nactvet_number_lines (scan_id);
ALTER TABLE nactvet_number_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_number_lines FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_number_lines USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
