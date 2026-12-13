-- =====================================================================
-- CIMS V165 (b321): the column layout of the files a college sends to
-- NACTVET (the results file of a result sheet, the NVA award list), set
-- by the college so a new NACTVET template needs no new release. No row
-- = CIMS's own layout. Isolated per institution by RLS.
-- =====================================================================

CREATE TABLE export_layouts (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    kind             VARCHAR(30)   NOT NULL CHECK (kind IN ('NACTVET_RESULTS', 'NVA_AWARD')),
    columns          JSONB         NOT NULL,
    heading_block    BOOLEAN       NOT NULL DEFAULT TRUE,
    sheet_name       VARCHAR(31),
    updated_by_name  VARCHAR(150)  NOT NULL,
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_export_layouts UNIQUE (tenant_id, kind)
);

ALTER TABLE export_layouts ENABLE ROW LEVEL SECURITY;
ALTER TABLE export_layouts FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON export_layouts
    USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
