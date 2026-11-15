-- b115: the parts of a module's marks NACTVET gives, kept with results read from NACTVET: the coursework items (WRI, AssgmI, PR …),
-- and the written and practical papers of the semester examination in per cent.
ALTER TABLE legacy_module_results
    ADD COLUMN ca_items   JSONB,
    ADD COLUMN written    NUMERIC(5,2),
    ADD COLUMN practical  NUMERIC(5,2);
