-- b147: the executives module - the yearly targets the Principal sets from the strategic plan, tracked against CIMS's figures.
CREATE TABLE executive_targets (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    academic_year_id  BIGINT        NOT NULL REFERENCES academic_years (id) ON DELETE CASCADE,
    kpi               VARCHAR(20)   NOT NULL CHECK (kpi IN ('APPLICANTS', 'NEW_STUDENTS', 'STUDENTS', 'INTAKE_RATE', 'FEMALE_SHARE',
                                                            'COLLECTION_RATE', 'OUTSTANDING', 'OTHER_INCOME', 'PASS_RATE', 'STANDARDS_MET',
                                                            'STAFF_ATTENDANCE')),
    target            NUMERIC(16,2) NOT NULL CHECK (target >= 0),
    note              VARCHAR(300),
    set_by_name       VARCHAR(150),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_executive_target UNIQUE (tenant_id, academic_year_id, kpi)
);
ALTER TABLE executive_targets ENABLE ROW LEVEL SECURITY;
ALTER TABLE executive_targets FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON executive_targets USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
