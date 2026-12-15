-- b377 (security assessment M-4): the backend signs in as cims_app, which may read and change data but owns nothing, so it can
-- never switch row-level security or the audit triggers off. Flyway runs as the owner (cims) and, after every migration run,
-- gives cims_app its rights on every table and sequence, including the ones the run just made. Nothing happens on a database
-- without cims_app (a developer's machine, or a server before b377.sh created it).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'cims_app') THEN
        EXECUTE 'GRANT USAGE ON SCHEMA public TO cims_app';
        EXECUTE 'GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO cims_app';
        EXECUTE 'GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO cims_app';
        EXECUTE 'GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO cims_app';
        -- Flyway's own history table is the owner's business only
        EXECUTE 'REVOKE ALL ON TABLE flyway_schema_history FROM cims_app';
    END IF;
END
$$;
