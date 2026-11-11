-- The student's registration number at NACTVET (e.g. NS0387/0024/2021), kept apart from the institution's own registration number.
-- Given by the Registrar, brought in from a file, or recorded when NACTVET answers a registration batch. Used in every call to NACTVET.
ALTER TABLE students ADD COLUMN nactvet_reg_no VARCHAR(40);
CREATE UNIQUE INDEX uq_students_nactvet_reg_no ON students (tenant_id, upper(nactvet_reg_no)) WHERE nactvet_reg_no IS NOT NULL;

-- Updating details of students already in CIMS from a file (NACTVET numbers, Form Four index numbers, next of kin …)
ALTER TABLE import_batches DROP CONSTRAINT import_batches_kind_check;
ALTER TABLE import_batches ADD CONSTRAINT import_batches_kind_check CHECK (kind IN ('STUDENTS', 'RESULTS', 'BALANCES', 'SELECTIONS', 'DETAILS'));
