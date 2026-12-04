-- b175: a reading of results from NACTVET asks, by default, only for the semesters CIMS does not have yet (only_missing); semesters
-- already in CIMS (its own results, a Data import's or an earlier reading's) are left as they are and counted in skipped.
ALTER TABLE nactvet_result_pulls ADD COLUMN only_missing BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE nactvet_result_pulls ADD COLUMN skipped INTEGER NOT NULL DEFAULT 0;
