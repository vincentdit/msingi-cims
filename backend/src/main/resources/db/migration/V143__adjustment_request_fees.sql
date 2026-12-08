-- b245: a fee for a waiver, discount, scholarship, refund, write-off or payment transfer request, set per kind by the Bursar (0 = none).
-- Once a request is approved, the student is invoiced the fee; the request is applied when the fee is paid.
ALTER TABLE finance_settings
    ADD COLUMN fee_waiver       NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (fee_waiver >= 0),
    ADD COLUMN fee_discount     NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (fee_discount >= 0),
    ADD COLUMN fee_scholarship  NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (fee_scholarship >= 0),
    ADD COLUMN fee_refund       NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (fee_refund >= 0),
    ADD COLUMN fee_write_off    NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (fee_write_off >= 0),
    ADD COLUMN fee_transfer     NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (fee_transfer >= 0);

ALTER TABLE finance_adjustments
    ADD COLUMN fee             NUMERIC(14,2),
    ADD COLUMN fee_invoice_id  BIGINT REFERENCES invoices (id),
    ADD COLUMN apply_error     VARCHAR(500);

ALTER TABLE finance_adjustments DROP CONSTRAINT finance_adjustments_status_check;
ALTER TABLE finance_adjustments ADD CONSTRAINT finance_adjustments_status_check
    CHECK (status IN ('PENDING', 'ENDORSED', 'FEE_DUE', 'APPROVED', 'REJECTED', 'PAID'));

CREATE INDEX ix_finance_adjustments_fee_invoice ON finance_adjustments (fee_invoice_id) WHERE fee_invoice_id IS NOT NULL;
