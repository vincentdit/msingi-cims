-- b292: what NACTVET's enrolment list last showed for a student: the academic year, intake, NTA level and programme it has them in,
-- and when CIMS read it (NACTVET numbers, and Check at NACTVET). Shown on the student's page with the results NACTVET has confirmed.
ALTER TABLE students ADD COLUMN nactvet_enrolled_year      VARCHAR(9);
ALTER TABLE students ADD COLUMN nactvet_enrolled_intake    VARCHAR(10);
ALTER TABLE students ADD COLUMN nactvet_enrolled_level     VARCHAR(10);
ALTER TABLE students ADD COLUMN nactvet_enrolled_programme VARCHAR(200);
ALTER TABLE students ADD COLUMN nactvet_enrolment_seen_at  TIMESTAMPTZ;
