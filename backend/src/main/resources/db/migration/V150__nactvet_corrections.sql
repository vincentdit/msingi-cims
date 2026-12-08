-- b267: corrections sent to NACTVET (api-out-service/error-correction) for applicants NACTVET did not verify or found not eligible:
-- the particulars corrected in CIMS go again, in the upload's form, under the payment reference they were first paid with.
-- One row per correction sent, with NACTVET's answer.
CREATE TABLE nactvet_corrections (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    application_id    BIGINT        NOT NULL REFERENCES applications (id),
    programme_id      VARCHAR(80),
    payment_reference VARCHAR(40),
    reason_before     VARCHAR(1000),
    note              VARCHAR(500),
    ok                BOOLEAN       NOT NULL,
    answer            VARCHAR(1000),
    sent_by_name      VARCHAR(150)  NOT NULL,
    sent_at           TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_nactvet_corrections ON nactvet_corrections (tenant_id, application_id, sent_at DESC);
ALTER TABLE nactvet_corrections ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_corrections FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_corrections USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
