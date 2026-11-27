-- b137: NACTVET's verification feedback (verifiedresultsall) asked for one institution: the institution_id a pull sent, so a pull
-- that stopped resumes with the same pages (empty: the whole country's pages, as before).
ALTER TABLE nactvet_verified_pulls ADD COLUMN institution_id VARCHAR(40);
