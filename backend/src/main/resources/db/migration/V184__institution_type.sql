-- ===========================================================================================================================
-- V184 (b438): an institution is a COLLEGE (as every institution so far) or a SCHOOL. A school (pre-primary and primary, first
-- Cavendish English Medium School, Songea) uses CIMS for fees only: its pupils are younger than any college student, so the
-- checks on a date of birth start from 2 years old instead of 10. Every existing institution stays a COLLEGE.
-- Msingi sets a school once, from the console's database:  UPDATE tenants SET institution_type = 'SCHOOL' WHERE code = '<code>';
-- ===========================================================================================================================
ALTER TABLE tenants
    ADD COLUMN institution_type VARCHAR(10) NOT NULL DEFAULT 'COLLEGE'
        CHECK (institution_type IN ('COLLEGE', 'SCHOOL'));
