-- b102: a student's NACTVET registration number is fixed once NACTVET has confirmed it: the student is registered at NACTVET, or the
-- number came from NACTVET's own list of the institution's enrolled students. NACTVET knows the student by that number, so it can no
-- longer be changed in CIMS. A number typed in or imported and not yet confirmed can still be corrected.

ALTER TABLE students ADD COLUMN nactvet_reg_no_confirmed_at TIMESTAMPTZ;

DO $$
DECLARE
    t RECORD;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t.id::text, true);
        UPDATE students s SET nactvet_reg_no_confirmed_at = now()
        WHERE s.nactvet_reg_no IS NOT NULL
          AND (s.nactvet_reg_status = 'REGISTERED'
               OR EXISTS (SELECT 1 FROM nactvet_number_lines l
                          WHERE l.student_id = s.id AND upper(l.nactvet_reg_no) = upper(s.nactvet_reg_no)));
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
