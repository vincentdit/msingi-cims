-- b328: V168 took the year out of intake names, but row-level security applies to the migration role and V168 did not set a
-- college, so it changed nothing ("September 2026" stayed). Done again here under each college's own tenant.
-- An intake (September, March) comes back every year; its year is the academic year the student joined in.
-- A name is left as it is when the college already has another intake with the plain name.
DO $$
DECLARE t BIGINT;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t::text, true);
        WITH cleaned AS (
            SELECT id,
                   btrim(regexp_replace(regexp_replace(name, '\(?\m(19|20)[0-9]{2}(\s*[/-]\s*[0-9]{2,4})?\M\)?', ' ', 'g'), '\s+', ' ', 'g'), ' ,-/·') AS clean
            FROM intakes
        )
        UPDATE intakes i SET name = c.clean, updated_at = now()
        FROM cleaned c
        WHERE i.id = c.id AND c.clean <> '' AND c.clean <> i.name
          AND NOT EXISTS (SELECT 1 FROM intakes o WHERE o.id <> i.id AND lower(o.name) = lower(c.clean));
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
