#!/bin/bash
# Runs once, when the database volume is first created (official postgres image, /docker-entrypoint-initdb.d).
# Creates the two accounts MyChart uses, neither of them a superuser:
#   MYCHART_DB_OWNER_USER  owns the schema and runs migrations (Liquibase) at startup
#   MYCHART_DB_APP_USER    what the running app uses: read and write rows, nothing else
# The app account cannot change tables, drop the triggers that make the audit and payment logs append-only, or
# create objects. For an existing database, see deploy/db-separate-roles.sql and docs/RUNBOOK.md.
set -euo pipefail
: "${MYCHART_DB_OWNER_USER:?}" "${MYCHART_DB_OWNER_PASSWORD:?}" "${MYCHART_DB_APP_USER:?}" "${MYCHART_DB_APP_PASSWORD:?}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  -v owner="$MYCHART_DB_OWNER_USER" -v owner_password="$MYCHART_DB_OWNER_PASSWORD" \
  -v app="$MYCHART_DB_APP_USER" -v app_password="$MYCHART_DB_APP_PASSWORD" -v db="$POSTGRES_DB" <<'SQL'
CREATE ROLE :"owner" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'owner_password';
CREATE ROLE :"app" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
ALTER DATABASE :"db" OWNER TO :"owner";
ALTER SCHEMA public OWNER TO :"owner";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO :"app";
GRANT USAGE ON SCHEMA public TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO :"app";
SQL
echo "MyChart database accounts created: owner $MYCHART_DB_OWNER_USER, app $MYCHART_DB_APP_USER"
