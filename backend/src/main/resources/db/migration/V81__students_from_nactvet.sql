-- Students NACTVET lists for the institution but CIMS does not have yet can be brought into CIMS from a NACTVET number scan.
-- NACTVET gives no phone number, so a student's phone becomes optional (messages skip students without one).
ALTER TABLE students ALTER COLUMN phone DROP NOT NULL;

-- What NACTVET gave for a student CIMS did not find, so the student can be brought in
ALTER TABLE nactvet_number_lines
    ADD COLUMN first_name            VARCHAR(60),
    ADD COLUMN middle_name           VARCHAR(60),
    ADD COLUMN surname               VARCHAR(60),
    ADD COLUMN sex                   VARCHAR(1),
    ADD COLUMN date_of_birth         DATE,
    ADD COLUMN nactvet_programme_id  VARCHAR(64);
ALTER TABLE nactvet_number_scans ADD COLUMN import_batch_id BIGINT REFERENCES import_batches (id);
