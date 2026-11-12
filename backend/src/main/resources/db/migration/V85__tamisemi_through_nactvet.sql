-- b84: TAMISEMI selections live through NACTVET (api-tamisemi-service/received, as NOAS reads them). NACTVET answers the national list
-- for a year page by page; a reading keeps the college's own students, matched to CIMS programmes by NACTVET programme ID.

CREATE TABLE tamisemi_scans (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    year             SMALLINT      NOT NULL,
    status           VARCHAR(8)    NOT NULL CHECK (status IN ('RUNNING', 'DONE', 'FAILED', 'STOPPED')),
    institution_ref  VARCHAR(80)   NOT NULL,          -- the college's NACTVET institution id
    page_number      INT           NOT NULL DEFAULT 0,
    total_pages      INT,
    total_records    BIGINT,
    read             INT           NOT NULL DEFAULT 0,
    ours             INT           NOT NULL DEFAULT 0,
    ready            INT           NOT NULL DEFAULT 0, -- with a programme in CIMS
    message          VARCHAR(1000),
    import_batch_id  BIGINT        REFERENCES import_batches (id),
    started_by_name  VARCHAR(150)  NOT NULL,
    started_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    finished_at      TIMESTAMPTZ
);

-- The college's selected students in a reading
CREATE TABLE tamisemi_lines (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL REFERENCES tenants (id),
    scan_id          BIGINT        NOT NULL REFERENCES tamisemi_scans (id),
    outcome          VARCHAR(12)   NOT NULL CHECK (outcome IN ('READY', 'NO_PROGRAMME')),
    index_number     VARCHAR(40)   NOT NULL,
    full_name        VARCHAR(200),
    first_name       VARCHAR(60),
    middle_name      VARCHAR(60),
    surname          VARCHAR(60),
    sex              VARCHAR(10),
    date_of_birth    VARCHAR(20),
    phone            VARCHAR(30),
    email            VARCHAR(150),
    region           VARCHAR(100),
    district         VARCHAR(100),
    nactvet_programme_id VARCHAR(80),
    programme_name   VARCHAR(250),
    programme_code   VARCHAR(30)
);
CREATE INDEX ix_tamisemi_lines ON tamisemi_lines (scan_id, outcome);

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['tamisemi_scans', 'tamisemi_lines']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant())', t);
    END LOOP;
END $$;
