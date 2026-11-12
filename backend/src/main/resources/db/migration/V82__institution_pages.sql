-- Parts of CIMS (staff menu items) Msingi has turned off for an institution, and why. A part with no row is on.
CREATE TABLE institution_pages_off (
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    page              VARCHAR(40)   NOT NULL,
    reason            VARCHAR(20)   NOT NULL CHECK (reason IN ('NOT_SUBSCRIBED', 'NOT_PAID', 'NOT_READY', 'NOT_USED', 'COLLEGE_ASKED', 'OTHER')),
    note              VARCHAR(300),
    turned_off_by     VARCHAR(150)  NOT NULL,
    turned_off_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, page)
);
ALTER TABLE institution_pages_off ENABLE ROW LEVEL SECURITY;
ALTER TABLE institution_pages_off FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON institution_pages_off USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
