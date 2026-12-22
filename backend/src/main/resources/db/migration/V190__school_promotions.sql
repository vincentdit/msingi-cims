-- b452: a school's year-end promotion: each pupil moves up a class (Standard I to Standard II …), stays in the class (repeats) or leaves
-- the school having finished its top class (Standard VII, Form IV, Form VI). One row per pupil and school year, so running the
-- promotion again for the same year moves no one twice.
CREATE TABLE school_promotions (
    id                 BIGSERIAL     PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL REFERENCES tenants (id),
    from_year_id       BIGINT        NOT NULL REFERENCES academic_years (id),
    to_year_id         BIGINT        REFERENCES academic_years (id),
    student_id         BIGINT        NOT NULL REFERENCES students (id),
    from_programme_id  BIGINT        NOT NULL REFERENCES programmes (id),
    to_programme_id    BIGINT        REFERENCES programmes (id),
    outcome            VARCHAR(10)   NOT NULL CHECK (outcome IN ('PROMOTED', 'REPEATED', 'LEFT')),
    done_by_name       VARCHAR(150)  NOT NULL,
    done_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_school_promotions UNIQUE (tenant_id, from_year_id, student_id)
);
CREATE INDEX ix_school_promotions_student ON school_promotions (tenant_id, student_id);

ALTER TABLE school_promotions ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_promotions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON school_promotions USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
