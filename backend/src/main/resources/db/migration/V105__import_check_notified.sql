-- b131: the person who uploaded a selections file is told once the eligibility check of its applicants has finished.
-- Files there before b131 count as told (filled by the default, which is then dropped so new files start untold).
ALTER TABLE import_batches ADD COLUMN check_notified_at TIMESTAMPTZ DEFAULT now();
ALTER TABLE import_batches ALTER COLUMN check_notified_at DROP DEFAULT;
