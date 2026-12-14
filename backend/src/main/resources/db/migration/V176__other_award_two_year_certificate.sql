-- b353: another award's level separates a one-year certificate (NTA Level 4) from a two-year certificate (NTA Level 5).
ALTER TABLE applicant_qualifications DROP CONSTRAINT IF EXISTS applicant_qualifications_other_level_check;
ALTER TABLE applicant_qualifications ADD CONSTRAINT applicant_qualifications_other_level_check
    CHECK (other_level IS NULL OR other_level IN ('CERTIFICATE', 'CERTIFICATE_2_YEARS', 'DIPLOMA', 'ADVANCED_DIPLOMA', 'DEGREE', 'MASTERS', 'OTHER'));
