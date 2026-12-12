-- b296: V158 marked the NACTVET-board departments (SAT, BTP, HAS ...) as placeholders, but row-level security applies to the
-- migration role and V158 did not set a college, so it changed nothing. Done again here under each college's own tenant.
-- A board department is one whose code is a NACTVET board code (from the catalogue, or SAT/BTP/HAS), or whose name is a board's
-- name (with or without its code in brackets), or the General Studies department made for programmes without a board.
-- A placeholder that already holds no programme is switched off.
DO $$
DECLARE t BIGINT;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t::text, true);
        UPDATE departments d SET placeholder = TRUE, updated_at = now()
        WHERE NOT d.placeholder
          AND (upper(d.code) IN (SELECT DISTINCT upper(regexp_replace(board_code, '[^A-Za-z0-9]', '', 'g')) FROM nactvet_programmes WHERE board_code IS NOT NULL)
               OR upper(d.code) IN ('SAT', 'BTP', 'HAS')
               OR lower(regexp_replace(d.name, '\s*\([A-Za-z]+\)\s*$', '')) IN (
                    SELECT DISTINCT lower(regexp_replace(board_name, '\s*\([A-Za-z]+\)\s*$', '')) FROM nactvet_programmes WHERE board_name IS NOT NULL)
               OR (upper(d.code) = 'GEN' AND d.name = 'General Studies'));
        UPDATE departments d SET active = FALSE, updated_at = now()
        WHERE d.placeholder AND d.active AND NOT EXISTS (SELECT 1 FROM programmes p WHERE p.department_id = d.id);
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
