-- b91: a NACTVET verification batch can be withdrawn while NACTVET has answered for none of its applicants, e.g. to send them
-- again by the other method (file instead of API, or API instead of file). The applicants go back to Ready to submit; the batch
-- and its lines stay as history, marked WITHDRAWN.

ALTER TABLE nactvet_submissions DROP CONSTRAINT nactvet_submissions_status_check;
ALTER TABLE nactvet_submissions ADD CONSTRAINT nactvet_submissions_status_check CHECK (status IN ('SUBMITTED', 'COMPLETED', 'WITHDRAWN'));
ALTER TABLE nactvet_submissions
    ADD COLUMN withdrawn_at      TIMESTAMPTZ,
    ADD COLUMN withdrawn_by_name VARCHAR(200),
    ADD COLUMN withdraw_reason   VARCHAR(300);

ALTER TABLE nactvet_submission_items DROP CONSTRAINT nactvet_submission_items_outcome_check;
ALTER TABLE nactvet_submission_items ADD CONSTRAINT nactvet_submission_items_outcome_check
    CHECK (outcome IN ('PENDING', 'VERIFIED', 'QUERIED', 'REJECTED', 'WITHDRAWN'));
