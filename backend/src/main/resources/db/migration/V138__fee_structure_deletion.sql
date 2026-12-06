-- b220: a fee structure entered wrongly can be deleted. A draft is deleted by the Bursar's office directly; an approved (or superseded)
-- one is deleted only through the same approval it went through: requested with a reason, then approved by a Bursar who did not ask.
ALTER TABLE fee_structures ADD COLUMN deletion_requested_by BIGINT;
ALTER TABLE fee_structures ADD COLUMN deletion_requested_by_name VARCHAR(200);
ALTER TABLE fee_structures ADD COLUMN deletion_requested_at TIMESTAMPTZ;
ALTER TABLE fee_structures ADD COLUMN deletion_reason VARCHAR(300);
