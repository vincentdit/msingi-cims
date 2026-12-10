-- b286: the academic year NACTVET registered an approved applicant under, from its enrolment list (e.g. 2026/2027). An applicant on
-- the 2025 September list registered under 2026/2027 is shown as such, not as a plain "registered".
ALTER TABLE nactvet_verified_applicants ADD COLUMN nactvet_reg_year VARCHAR(9);
