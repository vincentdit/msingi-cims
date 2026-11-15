-- Module marks at NACTVET checked against CIMS's for a whole class (b108): a background job asks NACTVET's ca-components and
-- se-results for every student of a programme in a semester, keeps the answers in nactvet_student_marks, and the page compares
-- them with CIMS's module results. The job keeps the last student it finished, so it carries on after a restart.

CREATE TABLE nactvet_marks_checks (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    semester_id       BIGINT        NOT NULL REFERENCES semesters (id),
    programme_id      BIGINT        NOT NULL REFERENCES programmes (id),
    intake            VARCHAR(6)    NOT NULL CHECK (intake IN ('SEPT', 'MARCH')),
    status            VARCHAR(10)   NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'STOPPED')),
    students          INTEGER       NOT NULL DEFAULT 0,
    asked             INTEGER       NOT NULL DEFAULT 0,
    failed            INTEGER       NOT NULL DEFAULT 0,
    last_student_id   BIGINT        NOT NULL DEFAULT 0,
    message           VARCHAR(1000),
    requested_by_name VARCHAR(150)  NOT NULL,
    requested_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    started_at        TIMESTAMPTZ,
    heartbeat_at      TIMESTAMPTZ,
    finished_at       TIMESTAMPTZ
);
CREATE INDEX ix_nactvet_marks_checks ON nactvet_marks_checks (tenant_id, semester_id, programme_id, id DESC);
CREATE UNIQUE INDEX uq_nactvet_marks_checks_live ON nactvet_marks_checks (tenant_id, semester_id, programme_id)
    WHERE status IN ('QUEUED', 'RUNNING');
ALTER TABLE nactvet_marks_checks ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_marks_checks FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_marks_checks USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

-- When NACTVET was last asked about a student's marks for a semester, and what it said when it had nothing or could not answer
CREATE TABLE nactvet_marks_asked (
    tenant_id    BIGINT        NOT NULL REFERENCES tenants (id),
    semester_id  BIGINT        NOT NULL REFERENCES semesters (id),
    student_id   BIGINT        NOT NULL REFERENCES students (id),
    asked_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    failed       BOOLEAN       NOT NULL DEFAULT FALSE,
    message      VARCHAR(500),
    PRIMARY KEY (semester_id, student_id)
);
CREATE INDEX ix_nactvet_marks_asked ON nactvet_marks_asked (tenant_id, semester_id);
ALTER TABLE nactvet_marks_asked ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_marks_asked FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_marks_asked USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
