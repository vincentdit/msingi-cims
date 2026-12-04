-- b171: the platform executive page (Msingi's management): Msingi's own targets for a calendar year, one per key figure.
-- Platform table: no row-level security (no institution's own data).
CREATE TABLE platform_targets (
    year         SMALLINT      NOT NULL CHECK (year BETWEEN 2024 AND 2100),
    kpi          VARCHAR(30)   NOT NULL,
    target       NUMERIC(16,2) NOT NULL CHECK (target >= 0),
    note         VARCHAR(300),
    set_by_name  VARCHAR(150),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (year, kpi)
);
