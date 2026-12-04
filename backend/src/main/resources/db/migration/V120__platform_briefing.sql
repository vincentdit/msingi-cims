-- b172: the weekly briefing to Msingi's management: the platform executive page's key figures against targets and what needs
-- attention, by email (with the executive report as PDF attached) and a short SMS. One row. Platform table: no row-level security.
CREATE TABLE platform_briefing_settings (
    id                SMALLINT      PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    enabled           BOOLEAN       NOT NULL DEFAULT TRUE,
    day_of_week       SMALLINT      NOT NULL DEFAULT 1 CHECK (day_of_week BETWEEN 1 AND 7),   -- 1 Monday .. 7 Sunday
    send_hour         SMALLINT      NOT NULL DEFAULT 7 CHECK (send_hour BETWEEN 5 AND 20),
    sms               BOOLEAN       NOT NULL DEFAULT TRUE,
    extra_emails      VARCHAR(500),
    last_sent_at      TIMESTAMPTZ,
    last_status       VARCHAR(300),
    updated_by_name   VARCHAR(150),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
