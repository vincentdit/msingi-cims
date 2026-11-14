-- b97: one programme per name in a college (names compared without case and outer spaces). The index is made only when no
-- college has two programmes of the same name yet; CIMS refuses a second one either way. Each college is checked as itself
-- (programmes are row-level secured).
DO $$
DECLARE
    t RECORD;
    dup BOOLEAN := false;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t.id::text, true);
        IF EXISTS (SELECT 1 FROM programmes GROUP BY lower(btrim(name)) HAVING count(*) > 1) THEN
            dup := true;
            RAISE NOTICE 'Institution % has programmes with the same name', t.id;
        END IF;
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
    IF NOT dup THEN
        CREATE UNIQUE INDEX uq_programmes_name ON programmes (tenant_id, lower(btrim(name)));
    END IF;
END $$;
