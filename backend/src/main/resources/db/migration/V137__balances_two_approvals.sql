-- b218: an opening balances file is approved by the Bursar, then given final approval by the Internal Auditor; only then is it applied
-- (invoices raised, credits recorded). APPROVED is the Bursar's approval, waiting for the Internal Auditor.
ALTER TABLE import_batches DROP CONSTRAINT import_batches_status_check;
ALTER TABLE import_batches ADD CONSTRAINT import_batches_status_check CHECK (status IN ('VALIDATED', 'APPROVED', 'APPLIED', 'DISCARDED'));
ALTER TABLE import_batches ADD COLUMN approved_by_id BIGINT;
ALTER TABLE import_batches ADD COLUMN approved_by_name VARCHAR(200);
ALTER TABLE import_batches ADD COLUMN approved_at TIMESTAMPTZ;
ALTER TABLE import_batches ADD COLUMN approval_note VARCHAR(500);
