-- =====================================================================
-- CIMS V162 (b311): whether a programme is on HESLB's list of diploma
-- programmes eligible for student loans, and its priority cluster
-- (1 = cluster one, first priority; 2 = cluster two). Empty = not on the list.
-- Set by the college; shown on the programme's public page and adverts.
-- =====================================================================
ALTER TABLE programmes ADD COLUMN heslb_cluster SMALLINT CHECK (heslb_cluster IN (1, 2));
