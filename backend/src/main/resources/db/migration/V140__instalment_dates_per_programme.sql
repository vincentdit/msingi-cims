-- b226: instalment due dates per programme. A programme with dates of its own for the academic year follows them; every other
-- programme follows the college's dates (programme_id null).
ALTER TABLE instalment_due_dates ADD COLUMN programme_id BIGINT REFERENCES programmes (id);
ALTER TABLE instalment_due_dates DROP CONSTRAINT uq_instalment_due_dates;
CREATE UNIQUE INDEX uq_instalment_due_dates_college ON instalment_due_dates (academic_year_id, instalment) WHERE programme_id IS NULL;
CREATE UNIQUE INDEX uq_instalment_due_dates_programme ON instalment_due_dates (academic_year_id, programme_id, instalment) WHERE programme_id IS NOT NULL;
