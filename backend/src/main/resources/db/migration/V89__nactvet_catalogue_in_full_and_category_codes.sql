-- b95: NACTVET's catalogue (api-out-service/institutionprogrammeall) is kept in full: each row as NACTVET sent it (raw), with
-- the CSEE/ACSEE subject requirements and the NTA routes (programme_dip_name, programme_dip_code, minimum_GPA, priority,
-- exam_type) as lists. A programme's code is now NACTVET's category code (e.g. BT0229, TC0064, OD0064) instead of "N" and the
-- start of its NACTVET programme ID.

ALTER TABLE nactvet_programmes
    ADD COLUMN raw            JSONB,
    ADD COLUMN necta_subjects JSONB,
    ADD COLUMN nta_routes     JSONB;
COMMENT ON COLUMN nactvet_programmes.raw IS 'The catalogue row as NACTVET sent it (NACTVET spells programe_id, programe_code, specefic_*)';
COMMENT ON COLUMN nactvet_programmes.necta_subjects IS 'specefic_necta_requirement: subject_name, subject_code, minimum_points, exam_type';
COMMENT ON COLUMN nactvet_programmes.nta_routes IS 'specefic_nta_requirement: programme_dip_name, programme_dip_code, minimum_GPA, priority, exam_type';

-- Programmes imported with "N" and the start of their NACTVET ID take their NACTVET category code (V88 filled it), made unique
-- within the college with -2, -3...
DO $$
DECLARE
    t RECORD;
    p RECORD;
    base TEXT;
    candidate TEXT;
    n INT;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t.id::text, true);
        FOR p IN SELECT id, nactvet_category_code FROM programmes
                 WHERE nactvet_category_code IS NOT NULL AND btrim(nactvet_category_code) <> ''
                   AND nactvet_programme_id IS NOT NULL AND code = upper(left('N' || nactvet_programme_id, 26))
                 ORDER BY name, id LOOP
            base := left(upper(regexp_replace(p.nactvet_category_code, '[^A-Za-z0-9-]', '', 'g')), 26);
            IF length(base) < 2 THEN CONTINUE; END IF;
            candidate := base;
            n := 2;
            WHILE EXISTS (SELECT 1 FROM programmes WHERE code = candidate AND id <> p.id) LOOP
                candidate := base || '-' || n;
                n := n + 1;
            END LOOP;
            UPDATE programmes SET code = candidate WHERE id = p.id;
        END LOOP;
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
