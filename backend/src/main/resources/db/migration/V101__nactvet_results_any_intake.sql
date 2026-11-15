-- b113: results can be read from NACTVET for every intake of an entry year at once (each student is asked about with their own intake)
ALTER TABLE nactvet_result_pulls ALTER COLUMN intake_id DROP NOT NULL;
