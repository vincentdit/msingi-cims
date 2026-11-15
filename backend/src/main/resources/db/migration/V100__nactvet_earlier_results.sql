-- b112: results of students CIMS has no results for (those brought in from NACTVET or an older system) read from NACTVET: module
-- coursework and examination marks (ca-components, se-results) and the semester GPAs (resultdetails), kept as earlier results.

ALTER TABLE legacy_semester_results ALTER COLUMN batch_id DROP NOT NULL;
ALTER TABLE legacy_semester_results
    ADD COLUMN source      VARCHAR(8)  NOT NULL DEFAULT 'IMPORT' CHECK (source IN ('IMPORT', 'NACTVET')),
    ADD COLUMN nta_level   VARCHAR(6),
    ADD COLUMN fetched_at  TIMESTAMPTZ,
    ADD CONSTRAINT ck_legacy_semester_results_source CHECK (source = 'NACTVET' OR batch_id IS NOT NULL);

-- NACTVET gives no credits (CIMS takes them from its own module of the same code when it has one), and no grade until SE is in
ALTER TABLE legacy_module_results ALTER COLUMN credits DROP NOT NULL;
ALTER TABLE legacy_module_results ALTER COLUMN grade DROP NOT NULL;
ALTER TABLE legacy_module_results
    ADD COLUMN ca            NUMERIC(5,2),
    ADD COLUMN se            NUMERIC(5,2),
    ADD COLUMN se_confirmed  BOOLEAN;

CREATE TABLE nactvet_result_pulls (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    entry_year_id     BIGINT        NOT NULL REFERENCES academic_years (id),
    intake_id         BIGINT        NOT NULL REFERENCES intakes (id),
    programme_id      BIGINT        REFERENCES programmes (id),            -- null: every programme
    status            VARCHAR(10)   NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'STOPPED')),
    students          INTEGER       NOT NULL DEFAULT 0,
    asked             INTEGER       NOT NULL DEFAULT 0,
    found             INTEGER       NOT NULL DEFAULT 0,                    -- students NACTVET had results for
    failed            INTEGER       NOT NULL DEFAULT 0,
    semesters         INTEGER       NOT NULL DEFAULT 0,                    -- semesters of results kept
    last_student_id   BIGINT        NOT NULL DEFAULT 0,
    message           VARCHAR(1000),
    requested_by_name VARCHAR(150)  NOT NULL,
    requested_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    started_at        TIMESTAMPTZ,
    heartbeat_at      TIMESTAMPTZ,
    finished_at       TIMESTAMPTZ
);
CREATE INDEX ix_nactvet_result_pulls ON nactvet_result_pulls (tenant_id, id DESC);
CREATE UNIQUE INDEX uq_nactvet_result_pulls_live ON nactvet_result_pulls (tenant_id) WHERE status IN ('QUEUED', 'RUNNING');
ALTER TABLE nactvet_result_pulls ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_result_pulls FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_result_pulls USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
