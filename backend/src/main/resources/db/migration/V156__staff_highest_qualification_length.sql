-- b293: highest_qualification was VARCHAR(12), too short for two of its own allowed values (ADVANCED_DIPLOMA, POSTGRADUATE_DIPLOMA),
-- so a staff record with either could not be saved from the form or by import. Widened to the length of the longest value.
ALTER TABLE staff_members ALTER COLUMN highest_qualification TYPE VARCHAR(20);
