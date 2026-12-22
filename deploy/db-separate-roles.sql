-- One-time change for a database created before MyChart used separate accounts (when the app connected as the
-- superuser). Run as the superuser, with the app stopped:
--   docker compose stop app
--   docker compose exec -T db psql -U <superuser> -d mychart \
--     -v owner=mychart_owner -v owner_password='…' -v app=mychart_app -v app_password='…' < db-separate-roles.sql
-- Then set MYCHART_DB_OWNER_* and MYCHART_DB_APP_* in .env (see .env.example) and start the app.
\set ON_ERROR_STOP on
BEGIN;
CREATE ROLE :"owner" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'owner_password';
CREATE ROLE :"app" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
ALTER DATABASE mychart OWNER TO :"owner";
ALTER SCHEMA public OWNER TO :"owner";

-- Everything MyChart created (tables, sequences, functions such as the append-only triggers) moves to the owner.
SELECT format('ALTER TABLE public.%I OWNER TO %I', tablename, :'owner') FROM pg_tables WHERE schemaname = 'public' \gexec
SELECT format('ALTER SEQUENCE public.%I OWNER TO %I', sequencename, :'owner') FROM pg_sequences WHERE schemaname = 'public' \gexec
SELECT format('ALTER FUNCTION public.%I(%s) OWNER TO %I', p.proname, pg_get_function_identity_arguments(p.oid), :'owner')
  FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'public' \gexec

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON DATABASE mychart FROM PUBLIC;
GRANT CONNECT ON DATABASE mychart TO :"app";
GRANT USAGE ON SCHEMA public TO :"app";
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO :"app";
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO :"app";
-- Liquibase's own bookkeeping is the owner's alone.
REVOKE ALL ON databasechangelog, databasechangeloglock FROM :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO :"app";
COMMIT;
