-- b274: whether CIMS refreshes the college's NACTVET lists every night by itself (verification results for the years and intakes it
-- is working on, and NACTVET's registrations of those sent for registration). On by default; a college without settings counts as on.
ALTER TABLE integration_settings ADD COLUMN nactvet_nightly_pull BOOLEAN NOT NULL DEFAULT TRUE;
