-- b430: Msingi's platform staff get one of four roles, so not everyone can do everything in the console:
--   ADMINISTRATOR  everything, including platform users, the audit trail and bank and gateway credentials
--   SUPPORT        institutions, college groups, the NACTVET catalogue and standards, helpdesk, SMS and e-mail, integration health
--   FINANCE        billing, invoices, payments, collections and usage; reads institutions
--   VIEWER         the overview and the executive dashboard, read only
-- Every existing account stays an ADMINISTRATOR, so nothing changes for them. Each person also chooses whether they receive the
-- weekly executive briefing and the operational alerts (07:20 integration report, SMS balance); both stay on, as before.
ALTER TABLE platform_users
    ADD COLUMN platform_role     VARCHAR(20) NOT NULL DEFAULT 'ADMINISTRATOR'
        CHECK (platform_role IN ('ADMINISTRATOR', 'SUPPORT', 'FINANCE', 'VIEWER')),
    ADD COLUMN receives_briefing BOOLEAN     NOT NULL DEFAULT TRUE,
    ADD COLUMN receives_alerts   BOOLEAN     NOT NULL DEFAULT TRUE;

CREATE INDEX ix_platform_audit_actor ON platform_audit_logs (actor_id, occurred_at DESC);
