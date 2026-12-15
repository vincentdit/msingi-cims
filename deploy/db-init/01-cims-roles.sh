#!/bin/sh
# Runs once, when the database volume is first created (as the postgres superuser).
# The application role must NOT be a superuser and must NOT have BYPASSRLS: PostgreSQL never applies row-level security
# to such roles, which would switch off tenant isolation between institutions (NFR-SEC-05). CIMS refuses to start otherwise.
set -eu
psql -v ON_ERROR_STOP=1 --username postgres <<SQL
CREATE ROLE cims LOGIN PASSWORD '${CIMS_DB_PASSWORD}' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE DATABASE cims OWNER cims;
SQL
# b377 (security assessment M-4): the backend works as cims_app, which owns nothing and so can never switch row-level security
# or the audit triggers off; cims (the owner) is used by Flyway alone. Flyway gives cims_app its rights after each migration run.
if [ -n "${CIMS_DB_APP_PASSWORD:-}" ]; then
  psql -v ON_ERROR_STOP=1 --username postgres <<SQL
CREATE ROLE cims_app LOGIN PASSWORD '${CIMS_DB_APP_PASSWORD}' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
SQL
fi
