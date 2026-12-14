-- b343: another award recorded by one officer (level, award code, grading scale, modules, GPA) is signed off by another before it counts:
-- status RECORDED until then. The grading scale is the award's own: 5 points (A 5, B+ 4, B 3, C 2, D 1, F 0) or 4 points (A 4 … F 0).
DO $$
DECLARE c TEXT;
BEGIN
    FOR c IN SELECT conname FROM pg_constraint WHERE conrelid = 'applicant_qualifications'::regclass AND contype = 'c'
             AND pg_get_constraintdef(oid) LIKE '%check_status%' LOOP
        EXECUTE format('ALTER TABLE applicant_qualifications DROP CONSTRAINT %I', c);
    END LOOP;
END $$;
ALTER TABLE applicant_qualifications
    ADD CONSTRAINT ck_applicant_qualifications_check_status CHECK (check_status IN ('PENDING', 'RECORDED', 'VERIFIED', 'REJECTED')),
    ADD COLUMN grading_scale      SMALLINT CHECK (grading_scale IN (4, 5)),
    ADD COLUMN recorded_by_id     BIGINT,
    ADD COLUMN recorded_by_name   VARCHAR(150),
    ADD COLUMN recorded_at        TIMESTAMPTZ,
    ADD COLUMN signed_off_by_name VARCHAR(150),
    ADD COLUMN signed_off_at      TIMESTAMPTZ;
