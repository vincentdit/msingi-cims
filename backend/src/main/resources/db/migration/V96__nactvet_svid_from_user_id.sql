-- b105: NACTVET's verification results carry no student_verification_id field: each row's user_id is the id NACTVET verified the
-- applicant under, which NOAS sends as student_verification_id when registering. Rows already pulled take it.
DO $$
DECLARE
    t RECORD;
BEGIN
    FOR t IN SELECT id FROM tenants LOOP
        PERFORM set_config('app.tenant_id', t.id::text, true);
        UPDATE nactvet_verified_applicants SET verification_id = left(user_id, 80)
        WHERE verification_id IS NULL AND user_id IS NOT NULL AND user_id <> '';
    END LOOP;
    PERFORM set_config('app.tenant_id', '', true);
END $$;
