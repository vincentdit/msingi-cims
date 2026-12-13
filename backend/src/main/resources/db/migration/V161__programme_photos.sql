-- =====================================================================
-- CIMS V161 (b310): a photo for each programme, shown on its public page
-- and shared links instead of the built-in illustration. Stored in the
-- database (travels with backups), isolated per institution by RLS.
-- =====================================================================

CREATE TABLE programme_photos (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL REFERENCES tenants (id),
    programme_id      BIGINT        NOT NULL REFERENCES programmes (id) ON DELETE CASCADE,
    content_type      VARCHAR(40)   NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp')),
    data              BYTEA         NOT NULL,
    size_bytes        INTEGER       NOT NULL,
    width             INTEGER,
    height            INTEGER,
    caption           VARCHAR(150),
    uploaded_by_name  VARCHAR(150)  NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version           BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_programme_photos UNIQUE (tenant_id, programme_id)
);

ALTER TABLE programme_photos ENABLE ROW LEVEL SECURITY;
ALTER TABLE programme_photos FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON programme_photos
    USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
