-- b222: students who came in by Data import were dated admitted on the day the file was signed off; date them from when their
-- entry academic year began (as the import now does), so reports narrowed to dates count them in the right year. Row-level security
-- applies to the migration role, so each college is updated under its own tenant.
DO $$
DECLARE t BIGINT;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t::text, true);
        UPDATE students s
           SET admitted_at = (y.start_date::timestamp AT TIME ZONE 'Africa/Dar_es_Salaam'),
               updated_at  = now()
          FROM academic_years y
         WHERE y.id = s.entry_academic_year_id
           AND s.import_batch_id IS NOT NULL
           AND (y.start_date::timestamp AT TIME ZONE 'Africa/Dar_es_Salaam') < s.admitted_at;
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;

-- b222: a registration number still never changes (BRU-06), with one exception: a student brought in from NACTVET who was given
-- NACTVET's registration number as their college number receives the college number in the CIMS format once, by Registry's
-- "Give college numbers" (which sets cims.college_numbers for its own transaction). NACTVET's number stays their NACTVET number.
CREATE OR REPLACE FUNCTION cims_students_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'students are never deleted; record a status change instead';
    END IF;
    IF NEW.registration_no IS DISTINCT FROM OLD.registration_no
       AND NOT (coalesce(current_setting('cims.college_numbers', true), '') = 'on'
                AND OLD.nactvet_reg_no IS NOT NULL AND upper(OLD.registration_no) = upper(OLD.nactvet_reg_no)
                AND upper(NEW.registration_no) <> upper(OLD.nactvet_reg_no)) THEN
        RAISE EXCEPTION 'a registration number never changes';
    END IF;
    RETURN NEW;
END $$;
