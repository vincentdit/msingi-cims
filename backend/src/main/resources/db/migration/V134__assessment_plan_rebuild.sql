-- b213: the assessment plan rebuilt cleanly (Examination Guidelines for Health Training Institutions 2020; NACTVET Form 2).
--  * The semester-wide assessment schemes (b203) and the per-component Almanac link go.
--  * Each component has its NACTVET item code (WR I, WR II, Assgm I, PR I ...), its type and the week it is planned for.
--  * A module's plan is drafted by its lecturer and approved by the Head of Department before marks are entered.
--  * Plans can be kept as department templates.
--  * Plans and marks of modules still at marks entry are cleared (pilot data): every module starts with a fresh plan.
DROP TABLE IF EXISTS assessment_scheme_items;
DROP TABLE IF EXISTS assessment_schemes;

ALTER TABLE assessment_components DROP COLUMN IF EXISTS calendar_event_id;
ALTER TABLE assessment_components DROP CONSTRAINT IF EXISTS assessment_components_kind_check;
ALTER TABLE assessment_components ADD CONSTRAINT assessment_components_kind_check
    CHECK (kind IN ('THEORY', 'ORAL', 'PRACTICAL', 'CLINICAL', 'ASSIGNMENT', 'PROJECT', 'FIELD_WORK', 'LOGBOOK'));
ALTER TABLE assessment_components ADD COLUMN code VARCHAR(20);
ALTER TABLE assessment_components ADD COLUMN planned_week SMALLINT CHECK (planned_week BETWEEN 1 AND 30);

ALTER TABLE module_offerings ADD COLUMN plan_status VARCHAR(12) NOT NULL DEFAULT 'DRAFT'
    CHECK (plan_status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'RETURNED'));
ALTER TABLE module_offerings ADD COLUMN plan_submitted_by_name VARCHAR(200);
ALTER TABLE module_offerings ADD COLUMN plan_submitted_at TIMESTAMPTZ;
ALTER TABLE module_offerings ADD COLUMN plan_decided_by_name VARCHAR(200);
ALTER TABLE module_offerings ADD COLUMN plan_decided_at TIMESTAMPTZ;
ALTER TABLE module_offerings ADD COLUMN plan_note VARCHAR(500);
-- modules already past marks entry keep their plans, which count as approved
UPDATE module_offerings SET plan_status = 'APPROVED' WHERE status <> 'DRAFT';

CREATE TABLE assessment_plan_templates (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    department_id    BIGINT        REFERENCES departments (id),
    name             VARCHAR(120)  NOT NULL,
    items            JSONB         NOT NULL,   -- [{category, kind, code, name, share (% of CA or SE), plannedWeek}]
    created_by_name  VARCHAR(200),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_assessment_plan_templates ON assessment_plan_templates (tenant_id, coalesce(department_id, 0), lower(name));

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['assessment_plan_templates']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;

-- Clear the plans and marks of modules still at marks entry, college by college (row-level security applies to this role). Their
-- scores go with the components (ON DELETE CASCADE); each lecturer draws a new plan (Load from curriculum) for the HoD to approve.
DO $$
DECLARE t BIGINT;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t::text, true);
        DELETE FROM assessment_components c USING module_offerings o WHERE o.id = c.offering_id AND o.status = 'DRAFT';
        UPDATE module_offerings SET plan_status = 'DRAFT', plan_note = NULL WHERE status = 'DRAFT';
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
