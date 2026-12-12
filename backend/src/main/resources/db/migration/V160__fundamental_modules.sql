-- b302: a curriculum module (and a student's registration for it) can be FUNDAMENTAL as well as CORE or ELECTIVE.
-- FUNDAMENTAL is compulsory and assessed like CORE. Schema change only: no tenant rows are updated (RLS does not apply).
DO $$
DECLARE r record;
BEGIN
    FOR r IN SELECT conrelid::regclass::text AS tbl, conname FROM pg_constraint
             WHERE contype = 'c' AND conrelid IN ('curriculum_modules'::regclass, 'module_registrations'::regclass)
               AND pg_get_constraintdef(oid) LIKE '%category%' LOOP
        EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', r.tbl, r.conname);
    END LOOP;
END $$;
ALTER TABLE curriculum_modules ALTER COLUMN category TYPE VARCHAR(12);
ALTER TABLE module_registrations ALTER COLUMN category TYPE VARCHAR(12);
ALTER TABLE curriculum_modules ADD CONSTRAINT ck_curriculum_modules_category CHECK (category IN ('CORE', 'FUNDAMENTAL', 'ELECTIVE'));
ALTER TABLE module_registrations ADD CONSTRAINT ck_module_registrations_category CHECK (category IN ('CORE', 'FUNDAMENTAL', 'ELECTIVE'));
