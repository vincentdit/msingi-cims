-- b186: built-in remark suggestions. Remarks, reasons and notes staff save are remembered per institution and per field, and the ones
-- used most are offered as suggestions next time (with suggestions worked out from the record and a few common ones). Nothing leaves
-- the server. A suggestion a user removes is hidden for the institution until someone types it again.
CREATE TABLE remark_phrases (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     BIGINT        NOT NULL REFERENCES tenants (id),
    field_key     VARCHAR(100)  NOT NULL,
    text          VARCHAR(500)  NOT NULL,
    uses          INT           NOT NULL DEFAULT 1,
    hidden        BOOLEAN       NOT NULL DEFAULT FALSE,
    last_used_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_remark_phrases_text ON remark_phrases (tenant_id, field_key, lower(text));
CREATE INDEX ix_remark_phrases_field ON remark_phrases (tenant_id, field_key, uses DESC);
ALTER TABLE remark_phrases ENABLE ROW LEVEL SECURITY;
ALTER TABLE remark_phrases FORCE ROW LEVEL SECURITY;
CREATE POLICY platform_or_tenant ON remark_phrases USING (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant())
    WITH CHECK (cims_current_tenant() IS NULL OR tenant_id = cims_current_tenant());
