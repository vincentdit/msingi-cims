-- b178: while NACTVET verifies a selected applicant, the applicant may accept the place provisionally and pay the first-year fees.
-- When NACTVET verifies, the offer counts as accepted at once (the admission letter follows); when NACTVET queries or does not
-- verify, the applicant is flagged for the admissions office and Registry to decide. Payments stay as they are.
ALTER TABLE applications ADD COLUMN provisionally_accepted_at TIMESTAMPTZ;
CREATE INDEX applications_provisional ON applications (provisionally_accepted_at) WHERE provisionally_accepted_at IS NOT NULL;
