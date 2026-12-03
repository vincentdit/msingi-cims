-- b148: the weekly briefing to the institution's Principal(s): the key figures against targets and what needs attention, by email
-- (with the board report attached) and a short SMS.
CREATE TABLE executive_briefing_settings (
    tenant_id         BIGINT        PRIMARY KEY REFERENCES tenants (id),
    enabled           BOOLEAN       NOT NULL DEFAULT TRUE,
    day_of_week       SMALLINT      NOT NULL DEFAULT 1 CHECK (day_of_week BETWEEN 1 AND 7),   -- 1 Monday .. 7 Sunday
    send_hour         SMALLINT      NOT NULL DEFAULT 7 CHECK (send_hour BETWEEN 5 AND 20),
    sms               BOOLEAN       NOT NULL DEFAULT TRUE,
    include_management BOOLEAN      NOT NULL DEFAULT FALSE,
    last_sent_at      TIMESTAMPTZ,
    last_status       VARCHAR(300),
    updated_by_name   VARCHAR(150),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
ALTER TABLE executive_briefing_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE executive_briefing_settings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON executive_briefing_settings USING (tenant_id = cims_current_tenant()) WITH CHECK (tenant_id = cims_current_tenant());
