-- b464: a student NACTVET lists in an earlier year at a lower NTA level, when CIMS already has them at the later level:
-- brought in as the completed level before that record
ALTER TABLE nactvet_number_lines DROP CONSTRAINT IF EXISTS nactvet_number_lines_outcome_check;
ALTER TABLE nactvet_number_lines ALTER COLUMN outcome TYPE VARCHAR(16);
ALTER TABLE nactvet_number_lines ADD CONSTRAINT nactvet_number_lines_outcome_check
    CHECK (outcome IN ('FILLED', 'SUGGESTED', 'DIFFERENT', 'TAKEN', 'NOT_IN_CIMS', 'NEW_LEVEL', 'EARLIER_LEVEL'));
