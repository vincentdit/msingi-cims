-- b145: each institution's own NACTVET upload key (api/upload takes the institution's key in the heading's "authorization"; the
-- shared key reads verification results but is refused for uploads). Encrypted with the data key; never sent back to a screen.
CREATE TABLE nactvet_upload_keys (
    tenant_id         BIGINT        PRIMARY KEY REFERENCES tenants (id),
    key_encrypted     VARCHAR(600)  NOT NULL,
    last4             VARCHAR(4)    NOT NULL,
    set_by_name       VARCHAR(150),
    set_at            TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE nactvet_upload_keys ENABLE ROW LEVEL SECURITY;
ALTER TABLE nactvet_upload_keys FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON nactvet_upload_keys USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
