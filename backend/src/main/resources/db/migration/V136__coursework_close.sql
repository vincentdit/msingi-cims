-- b215: marks are recorded in two stages. Coursework (CA) is closed first (every student has every CA mark, or ABS); only then can the
-- semester examination (SE) marks go in, and only for students whose coursework meets the minimum (college / department rules).
ALTER TABLE module_offerings ADD COLUMN ca_closed_at TIMESTAMPTZ;
ALTER TABLE module_offerings ADD COLUMN ca_closed_by_name VARCHAR(200);
-- a result's reason can now name why the student was not cleared, e.g. "Not cleared for the semester examination: Practical coursework
-- average 42% is below 50%": longer than the 80 characters kept so far.
ALTER TABLE module_results ALTER COLUMN fail_reason TYPE VARCHAR(500);
