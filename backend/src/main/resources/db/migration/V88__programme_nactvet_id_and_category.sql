-- b94: each programme keeps NACTVET's programme ID in full and NACTVET's programme category, as NACTVET's catalogue
-- (api-out-service/institutionprogrammeall) gives them: programme_id, category_name, category_code. Before, a programme imported
-- from the catalogue kept only the first 30 characters of the ID (nactvet_code), and the category only in its description.

ALTER TABLE nactvet_programmes ALTER COLUMN nactvet_programme_id TYPE VARCHAR(64);

ALTER TABLE programmes
    ADD COLUMN nactvet_category_name VARCHAR(150),
    ADD COLUMN nactvet_category_code VARCHAR(30);

-- Fill them from the catalogue for every college linked to its NACTVET institution: by the ID given, else by the shortened one.
DO $$
DECLARE
    t RECORD;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t.id::text, true);
        UPDATE programmes p SET nactvet_programme_id = m.pid, nactvet_category_name = m.cat_name, nactvet_category_code = m.cat_code
        FROM (SELECT p2.id, np.nactvet_programme_id AS pid, np.category_name AS cat_name, np.category_code AS cat_code,
                     count(*) OVER (PARTITION BY p2.id) AS n
              FROM programmes p2
              JOIN nactvet_institutions ni ON ni.tenant_id = p2.tenant_id
              JOIN nactvet_programmes np ON np.institution_id = ni.id AND np.nactvet_programme_id IS NOT NULL
              WHERE np.nactvet_programme_id = nullif(p2.nactvet_programme_id, '')
                 OR (nullif(p2.nactvet_programme_id, '') IS NULL AND (np.nactvet_programme_id = p2.nactvet_code
                     OR (length(coalesce(p2.nactvet_code, '')) >= 8 AND np.nactvet_programme_id LIKE p2.nactvet_code || '%')))) m
        WHERE m.id = p.id AND m.n = 1;
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
