-- b246: who is invoiced the request fee (b245): the student (the default, left empty), a sponsor or a customer such as a parent.
-- The request is still the student's: the waiver, refund or transfer is on the student's account.
ALTER TABLE finance_adjustments
    ADD COLUMN fee_payer_type  VARCHAR(10) CHECK (fee_payer_type IN ('STUDENT', 'SPONSOR', 'CUSTOMER')),
    ADD COLUMN fee_payer_id    BIGINT,
    ADD CONSTRAINT ck_finance_adjustments_fee_payer CHECK (fee_payer_type IS NULL OR fee_payer_type = 'STUDENT' OR fee_payer_id IS NOT NULL);
