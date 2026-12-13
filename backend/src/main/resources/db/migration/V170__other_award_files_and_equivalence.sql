-- b335: an award not under NTA (another certificate, diploma or degree) comes with a clear scan of its certificate and of its transcript.
-- The Admissions Office reads them to record the award: the NTA (or NVA) level it stands for, NACTVET's award code for it (e.g. TC0017),
-- and its modules with their grades and grade points, from which CIMS works out the GPA. The award then counts for eligibility as that
-- level; until it is checked, the applicant may choose programmes provisionally.
CREATE TABLE qualification_files (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL REFERENCES tenants (id),
    qualification_id  BIGINT       NOT NULL REFERENCES applicant_qualifications (id) ON DELETE CASCADE,
    kind              VARCHAR(20)  NOT NULL CHECK (kind IN ('CERTIFICATE', 'TRANSCRIPT')),
    file_name         VARCHAR(200) NOT NULL,
    content_type      VARCHAR(60)  NOT NULL,
    data              BYTEA        NOT NULL,
    size_bytes        INT          NOT NULL,
    sha256            VARCHAR(64)  NOT NULL,
    uploaded_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_qualification_files UNIQUE (qualification_id, kind)
);
ALTER TABLE qualification_files ENABLE ROW LEVEL SECURITY;
ALTER TABLE qualification_files FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON qualification_files USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());

ALTER TABLE applicant_qualifications
    ADD COLUMN equivalent_family VARCHAR(3),
    ADD COLUMN equivalent_level  SMALLINT,
    ADD COLUMN award_code        VARCHAR(20),
    ADD COLUMN has_certificate   BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN has_transcript    BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE qualification_subjects ADD COLUMN points NUMERIC(4, 2);
