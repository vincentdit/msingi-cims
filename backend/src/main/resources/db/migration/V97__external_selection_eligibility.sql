-- b107: applicants selected by another body can have their eligibility checked before going to NACTVET. At sign-off of an import
-- (when the uploader asked for it), CIMS reads their results from NECTA and their earlier awards from NACTVET and tests them against
-- the programme's entry requirements; only eligible ones are sent to NACTVET for verification. Those not eligible keep the reasons,
-- and the admissions office corrects their qualifications and checks again.

ALTER TABLE import_batches ADD COLUMN check_eligibility BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE applications
    ADD COLUMN eligibility_check      VARCHAR(12) CHECK (eligibility_check IN ('PENDING', 'ELIGIBLE', 'NOT_ELIGIBLE')),
    ADD COLUMN eligibility_reasons    VARCHAR(2000),
    ADD COLUMN eligibility_checked_at TIMESTAMPTZ,
    ADD COLUMN eligibility_checked_by VARCHAR(150);
CREATE INDEX ix_applications_eligibility_check ON applications (tenant_id, window_id, eligibility_check) WHERE eligibility_check IS NOT NULL;
