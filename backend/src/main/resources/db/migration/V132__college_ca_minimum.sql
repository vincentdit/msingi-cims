-- b208: the coursework average before the semester examination (HTI Examination Guidelines 4.3.2 e and f) applies to every programme
-- of the college: at least 50% in the theory component, and in the practical component where the module has one. Null switches it
-- off. A department's own rule with no value of its own follows the college's.
ALTER TABLE exam_settings ADD COLUMN ca_min_percent NUMERIC(5,2) DEFAULT 50 CHECK (ca_min_percent BETWEEN 0 AND 100);
UPDATE exam_settings SET ca_min_percent = 50 WHERE ca_min_percent IS NULL;
