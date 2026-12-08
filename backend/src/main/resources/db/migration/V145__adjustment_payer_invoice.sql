-- b247: an approved waiver, discount, scholarship, refund, write-off or payment transfer is first invoiced, for its whole amount, to the
-- payer chosen with the request (a sponsor or another payer, never the student); once paid, it is applied to the student's account.
-- Switched on for the colleges already using CIMS (their settings rows get true); a new college starts with it off until the Bursar turns it on.
ALTER TABLE finance_settings ADD COLUMN payer_invoice_required BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE finance_settings ALTER COLUMN payer_invoice_required SET DEFAULT FALSE;
