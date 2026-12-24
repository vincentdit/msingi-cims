-- b477: a school's class teachers (one per class and school year) and the daily class register (the morning roll call), which a
-- primary school keeps instead of a college's attendance per lesson. The term report's attendance comes from the register.
CREATE TABLE school_class_teachers (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    class_id          BIGINT        NOT NULL REFERENCES programmes (id),
    academic_year_id  BIGINT        NOT NULL REFERENCES academic_years (id),
    user_id           BIGINT        NOT NULL REFERENCES user_accounts (id),
    assigned_by_name  VARCHAR(150)  NOT NULL,
    assigned_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_school_class_teacher UNIQUE (tenant_id, class_id, academic_year_id)
);
ALTER TABLE school_class_teachers ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_class_teachers FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON school_class_teachers USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE school_register_days (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      BIGINT        NOT NULL REFERENCES tenants (id),
    class_id       BIGINT        NOT NULL REFERENCES programmes (id),
    day            DATE          NOT NULL,
    taken_by_name  VARCHAR(150)  NOT NULL,
    taken_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_school_register_day UNIQUE (tenant_id, class_id, day)
);
ALTER TABLE school_register_days ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_register_days FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON school_register_days USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

CREATE TABLE school_register_marks (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT        NOT NULL REFERENCES tenants (id),
    day_id      BIGINT        NOT NULL REFERENCES school_register_days (id) ON DELETE CASCADE,
    student_id  BIGINT        NOT NULL REFERENCES students (id),
    status      VARCHAR(10)   NOT NULL CHECK (status IN ('PRESENT', 'ABSENT', 'LATE', 'EXCUSED')),
    note        VARCHAR(200),
    parent_told BOOLEAN       NOT NULL DEFAULT false,
    CONSTRAINT uq_school_register_mark UNIQUE (tenant_id, day_id, student_id)
);
CREATE INDEX ix_school_register_marks_student ON school_register_marks (tenant_id, student_id);
ALTER TABLE school_register_marks ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_register_marks FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON school_register_marks USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
