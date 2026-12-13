-- b341: when the Admissions Office starts checking another award of a submitted application (opens its certificate or transcript), the
-- applicant can no longer change it, replace its scans or remove it; if the office does not accept it, it can be corrected again.
ALTER TABLE applicant_qualifications ADD COLUMN check_started_at TIMESTAMPTZ;
