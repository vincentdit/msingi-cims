-- b320: a curriculum's own credits for a module, when NACTVET gives this programme different credits from the module catalogue
-- (a cross-cutting module such as GST05101 can carry 8 credits in one programme and 10 in another). NULL = the catalogue's credits.
ALTER TABLE curriculum_modules ADD COLUMN credits NUMERIC(4,1) CHECK (credits IS NULL OR (credits > 0 AND credits <= 60));
