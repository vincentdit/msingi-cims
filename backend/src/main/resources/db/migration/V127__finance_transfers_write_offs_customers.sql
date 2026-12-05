-- b196: finance hygiene.
--  * A payment paid to the wrong invoice (a sibling's control number, the wrong bill) is moved to the right one through the same
--    approval as waivers and refunds (kind TRANSFER: the payment and the invoice it goes to).
--  * Debts of students who have left (discontinued, withdrawn, deceased, completed) can be written off with approval (WRITE_OFF).
--  * Caution money is offered back as a refund when a student's clearance is complete (origin CLEARANCE).
--  * One-off charges can be raised for people who are not students or applicants: external customers (payer type CUSTOMER).
--  * The payment status UNMATCHED was never used: unmatched money is handled in reconciliation.

ALTER TABLE finance_adjustments DROP CONSTRAINT finance_adjustments_kind_check;
ALTER TABLE finance_adjustments ADD CONSTRAINT finance_adjustments_kind_check
    CHECK (kind IN ('WAIVER', 'REFUND', 'DISCOUNT', 'SCHOLARSHIP', 'WRITE_OFF', 'TRANSFER'));
ALTER TABLE finance_adjustments DROP CONSTRAINT finance_adjustments_origin_check;
ALTER TABLE finance_adjustments ADD CONSTRAINT finance_adjustments_origin_check
    CHECK (origin IN ('STATUS_CHANGE', 'HOSTEL_CHANGE', 'HOSTEL_CHECKOUT', 'HOSTEL_CANCEL', 'CLEARANCE'));
ALTER TABLE finance_adjustments
    ADD COLUMN payment_id        BIGINT REFERENCES payments (id),
    ADD COLUMN target_invoice_id BIGINT REFERENCES invoices (id),
    ADD CONSTRAINT ck_finance_adjustments_transfer CHECK (kind <> 'TRANSFER' OR (payment_id IS NOT NULL AND target_invoice_id IS NOT NULL));
COMMENT ON COLUMN finance_adjustments.payment_id IS 'Transfer: the payment moved.';
COMMENT ON COLUMN finance_adjustments.target_invoice_id IS 'Transfer: the invoice the payment is moved to.';

ALTER TABLE invoices DROP CONSTRAINT invoices_payer_type_check;
ALTER TABLE invoices ADD CONSTRAINT invoices_payer_type_check CHECK (payer_type IN ('APPLICANT', 'STUDENT', 'SPONSOR', 'CUSTOMER'));

UPDATE payments SET status = 'RECEIVED' WHERE status = 'UNMATCHED';
ALTER TABLE payments DROP CONSTRAINT payments_status_check;
ALTER TABLE payments ADD CONSTRAINT payments_status_check CHECK (status IN ('RECEIVED', 'ALLOCATED', 'REVERSED'));

CREATE TABLE customers (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT        NOT NULL REFERENCES tenants (id),
    name        VARCHAR(200)  NOT NULL,
    phone       VARCHAR(20),
    email       VARCHAR(150),
    tin         VARCHAR(20),
    address     VARCHAR(300),
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_customers_name ON customers (tenant_id, lower(name));

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['customers']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;
