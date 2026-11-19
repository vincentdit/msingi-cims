-- b120: teacher qualifications NECTA examines - Grade IIIA (GATCE), the Grade A special course (GATSCEE), the Diploma in Secondary
-- Education (DSEE) and the Diploma in Teacher Education (DTE) - read from NECTA like Form Four and Form Six. Their division is a word
-- (Distinction, Credit, Pass) and their points a decimal (3.8), kept in gpa.

ALTER TABLE applicant_qualifications ALTER COLUMN type TYPE VARCHAR(10);
ALTER TABLE applicant_qualifications DROP CONSTRAINT applicant_qualifications_type_check;
ALTER TABLE applicant_qualifications ADD CONSTRAINT applicant_qualifications_type_check
    CHECK (type IN ('CSEE', 'ACSEE', 'NTA', 'NVA', 'OTHER', 'GATCE', 'GATSCEE', 'DSEE', 'DTE'));
ALTER TABLE applicant_qualifications ALTER COLUMN division TYPE VARCHAR(20);
