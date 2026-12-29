-- b483: a platform user may hold more than one role (for example Support and Finance). platform_role stays the main one (the widest:
-- Administrator, then Support, Finance, Viewer); extra_roles lists the others, comma-separated. An administrator needs no other role.
ALTER TABLE platform_users
    ADD COLUMN extra_roles VARCHAR(60) NOT NULL DEFAULT ''
        CHECK (extra_roles ~ '^((SUPPORT|FINANCE|VIEWER)(,(SUPPORT|FINANCE|VIEWER))*)?$');
