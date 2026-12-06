-- b228: payments made outside CIMS (before it, or at a bank or office it does not hear from) brought in by Data import: several per student,
-- each with its reference and method, approved by the Bursar and then the Internal Auditor, and set against what the student owes.
ALTER TABLE import_batches DROP CONSTRAINT import_batches_kind_check;
ALTER TABLE import_batches ADD CONSTRAINT import_batches_kind_check
    CHECK (kind IN ('STUDENTS', 'RESULTS', 'BALANCES', 'SELECTIONS', 'DETAILS', 'GRADUATES', 'PAYMENTS'));
