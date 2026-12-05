-- b211: every mark is entered out of 100 and weighted by the system (e.g. 75 x 30% of CA x 40% = 9). Components without marks yet, in
-- modules not yet submitted, go back to out of 100 with a minimum pass of 50%; a component that has marks keeps the scale they were
-- given on. Row-level security applies to the migration role, so each college is updated under its own tenant.
DO $$
DECLARE t BIGINT;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t::text, true);
        UPDATE assessment_components c SET max_score = 100, pass_mark = 50
        WHERE NOT EXISTS (SELECT 1 FROM assessment_scores s WHERE s.component_id = c.id)
          AND EXISTS (SELECT 1 FROM module_offerings o WHERE o.id = c.offering_id AND o.status = 'DRAFT');
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
