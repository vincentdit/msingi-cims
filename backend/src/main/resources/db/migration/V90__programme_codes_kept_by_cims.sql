-- b96: CIMS keeps its own programme codes; screens show NACTVET's category code instead, exactly as NACTVET gives it (it may
-- repeat or be missing, for NACTVET to correct). The programmes V89 recoded to their category code get their CIMS code back:
-- "N" and the start of their NACTVET programme ID.
DO $$
DECLARE
    t RECORD;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t.id::text, true);
        UPDATE programmes p SET code = upper(left('N' || p.nactvet_programme_id, 26))
        WHERE p.nactvet_programme_id IS NOT NULL AND nullif(btrim(p.nactvet_category_code), '') IS NOT NULL
          AND p.code ~ ('^' || upper(regexp_replace(p.nactvet_category_code, '[^A-Za-z0-9-]', '', 'g')) || '(-[0-9]+)?$')
          AND NOT EXISTS (SELECT 1 FROM programmes o WHERE o.code = upper(left('N' || p.nactvet_programme_id, 26)) AND o.id <> p.id);
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
