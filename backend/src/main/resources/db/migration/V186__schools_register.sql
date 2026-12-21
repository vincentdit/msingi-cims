-- b440: the national schools register on the Msingi platform.
--
-- Every school Msingi knows of, from NECTA's lists (the centre numbers of the schools that sit PSLE and CSEE) and from other lists
-- Msingi loads (PO-RALG's registered schools, BEST). Keyed on the NECTA centre number where there is one (PS0101049, S0101); a school
-- without one (pre-primary only, or not yet examining) is entered by hand. Only school names and places are kept: never candidates
-- or results. A school that becomes a Msingi customer is linked to its institution, which is a SCHOOL (tenants.institution_type, V184).
CREATE TABLE schools (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    centre_number    VARCHAR(12),
    name             VARCHAR(200)  NOT NULL,
    level            VARCHAR(12)   NOT NULL CHECK (level IN ('PRE_PRIMARY', 'PRIMARY', 'SECONDARY', 'ADVANCED')),
    ownership        VARCHAR(16)   CHECK (ownership IN ('GOVERNMENT', 'NON_GOVERNMENT')),
    registration_no  VARCHAR(40),
    region           VARCHAR(60),
    district         VARCHAR(80),
    ward             VARCHAR(80),
    source           VARCHAR(40)   NOT NULL,
    source_year      INT,
    first_seen_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_seen_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    tenant_id        BIGINT        REFERENCES tenants (id),
    notes            VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_schools_centre ON schools (upper(centre_number)) WHERE centre_number IS NOT NULL;
CREATE UNIQUE INDEX ux_schools_tenant ON schools (tenant_id) WHERE tenant_id IS NOT NULL;
CREATE INDEX ix_schools_name ON schools (lower(name));
CREATE INDEX ix_schools_place ON schools (region, district);
