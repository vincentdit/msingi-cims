-- b376 (security assessment H-2): Msingi platform accounts sign in with an authenticator app as well as a password. The
-- secrets are encrypted with cims.security.data-key (AES-256-GCM) like the institution staff's; recovery codes are stored as
-- hashes. An account without an authenticator sets one up at its next sign-in before it can use the console.
ALTER TABLE platform_users
    ADD COLUMN mfa_secret         TEXT,
    ADD COLUMN mfa_pending_secret TEXT,
    ADD COLUMN mfa_enabled_at     TIMESTAMPTZ,
    ADD COLUMN mfa_recovery_codes TEXT;
