-- Run as the database owner with ON_ERROR_STOP. Password supplied through process environment.
\getenv pw GDMU_CONSOLE_PG
BEGIN;
SELECT format('CREATE ROLE gdmu_console LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT CONNECTION LIMIT 6', :'pw')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='gdmu_console') \gexec
GRANT CONNECT ON DATABASE campus TO gdmu_console;
-- Production migration. The public binary must use the read-only startup check first.
ALTER TABLE public.campus_releases OWNER TO gdmu_owner;
ALTER TABLE public.campus_release_events OWNER TO gdmu_owner;
REVOKE CREATE ON SCHEMA public FROM campus;
REVOKE ALL ON public.campus_releases,public.campus_release_events FROM campus;
GRANT SELECT ON public.campus_releases TO campus;
CREATE SCHEMA IF NOT EXISTS control AUTHORIZATION gdmu_owner;
REVOKE ALL ON SCHEMA control FROM PUBLIC, campus;
CREATE TABLE IF NOT EXISTS control.operator (
 singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
 password_hash bytea NOT NULL,
 otp_cipher bytea NOT NULL,
 last_step bigint NOT NULL,
 enrolled_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS control.audit (
 id bigserial PRIMARY KEY, occurred timestamptz NOT NULL DEFAULT now(),
 action text NOT NULL, subject text NOT NULL DEFAULT '', actor text NOT NULL DEFAULT 'admin'
);
REVOKE ALL ON ALL TABLES IN SCHEMA control FROM PUBLIC, campus;
GRANT USAGE ON SCHEMA control,public TO gdmu_console;
GRANT SELECT, INSERT, UPDATE(last_step,password_hash) ON control.operator TO gdmu_console;
GRANT SELECT, INSERT ON control.audit TO gdmu_console;
GRANT USAGE ON SEQUENCE control.audit_id_seq TO gdmu_console;
GRANT SELECT ON public.campus_v1_catalog TO gdmu_console;
GRANT SELECT, INSERT(app,channel,code,version,notes,sha,signer,apk), UPDATE(state,changed)
 ON public.campus_releases TO gdmu_console;
GRANT SELECT, INSERT(release_id,action) ON public.campus_release_events TO gdmu_console;
GRANT USAGE ON SEQUENCE public.campus_releases_id_seq,public.campus_release_events_id_seq TO gdmu_console;
ALTER ROLE gdmu_console SET search_path TO pg_catalog, public;
ALTER ROLE gdmu_console SET statement_timeout TO '15s';
ALTER ROLE gdmu_console SET idle_in_transaction_session_timeout TO '30s';
COMMIT;
