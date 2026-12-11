-- b289: a student who goes on to the next NTA level (NTA4 -> NTA5 -> NTA6) gets a new record in the new level's programme, as
-- the college numbers them; NACTVET's number (one per person) moves to the new record and the earlier record keeps it as history.
ALTER TABLE students ADD COLUMN continued_from_student_id BIGINT REFERENCES students (id);
ALTER TABLE students ADD COLUMN earlier_nactvet_reg_no VARCHAR(40);
CREATE INDEX ix_students_continued_from ON students (continued_from_student_id) WHERE continued_from_student_id IS NOT NULL;

ALTER TABLE nactvet_number_lines DROP CONSTRAINT IF EXISTS nactvet_number_lines_outcome_check;
ALTER TABLE nactvet_number_lines ADD CONSTRAINT nactvet_number_lines_outcome_check
    CHECK (outcome IN ('FILLED', 'SUGGESTED', 'DIFFERENT', 'TAKEN', 'NOT_IN_CIMS', 'NEW_LEVEL'));
