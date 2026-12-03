-- b156: groups of colleges with one owner. Msingi sets up a group in the platform console and puts its colleges in it; a staff
-- member with the Group executive role in any of those colleges sees all of them side by side (key figures, targets, what needs
-- attention). A college belongs to one group at most. Platform tables: no row-level security (no institution's own data).
CREATE TABLE institution_groups (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name              VARCHAR(150)  NOT NULL UNIQUE,
    created_by_name   VARCHAR(150),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE institution_group_members (
    group_id          BIGINT        NOT NULL REFERENCES institution_groups (id) ON DELETE CASCADE,
    tenant_id         BIGINT        NOT NULL UNIQUE REFERENCES tenants (id),
    added_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (group_id, tenant_id)
);
