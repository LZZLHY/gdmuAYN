-- As gdmu_owner, after console/access.sql. Supply a separate collector password.
\set ON_ERROR_STOP on
\getenv password GDMU_UTILITY_PG
BEGIN;
SELECT format('CREATE ROLE gdmu_utility LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT CONNECTION LIMIT 4', :'password')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='gdmu_utility') \gexec
GRANT CONNECT ON DATABASE campus TO gdmu_utility;
ALTER ROLE gdmu_utility SET statement_timeout TO '30s';
ALTER ROLE gdmu_utility SET idle_in_transaction_session_timeout TO '30s';
CREATE SCHEMA IF NOT EXISTS utility AUTHORIZATION gdmu_owner;
REVOKE ALL ON SCHEMA utility FROM PUBLIC;
GRANT USAGE ON SCHEMA utility TO campus, gdmu_console, gdmu_utility;

CREATE TABLE IF NOT EXISTS utility.rooms (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 campus_id bigint NOT NULL, campus text NOT NULL,
 building_id bigint NOT NULL, building text NOT NULL, project text NOT NULL,
 room_id bigint NOT NULL, name text NOT NULL,
 binding uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 active boolean NOT NULL DEFAULT true,
 next_at timestamptz NOT NULL, failures int NOT NULL DEFAULT 0,
 sampled_at timestamptz, power numeric(15,6), water numeric(15,6),
 UNIQUE (building_id,room_id,campus_id,campus,building,name)
);
CREATE INDEX IF NOT EXISTS utility_due ON utility.rooms(next_at,id) WHERE active;
CREATE INDEX IF NOT EXISTS utility_buildings ON utility.rooms(building_id,name) WHERE active;
CREATE TABLE IF NOT EXISTS utility.points (
 room bigint NOT NULL REFERENCES utility.rooms(id),
 at timestamptz NOT NULL,
 power numeric(15,6), water numeric(15,6),
 dp numeric(16,6), dw numeric(16,6),
 outcome text NOT NULL DEFAULT 'ok' CHECK(outcome IN ('ok','limited','authorization','invalid','unavailable')),
 CHECK ((outcome='ok' AND power IS NOT NULL AND water IS NOT NULL) OR
        (outcome<>'ok' AND power IS NULL AND water IS NULL AND dp IS NULL AND dw IS NULL)),
 PRIMARY KEY(room,at)
) PARTITION BY RANGE(at);
CREATE INDEX IF NOT EXISTS utility_ledger ON utility.points(at DESC,room DESC);
CREATE TABLE IF NOT EXISTS utility.rounds (
 slot timestamptz PRIMARY KEY, samples int NOT NULL, compared int NOT NULL,
 power numeric NOT NULL, water numeric NOT NULL, dp numeric NOT NULL, dw numeric NOT NULL
);
CREATE TABLE IF NOT EXISTS utility.sync (
 singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
 catalog_at timestamptz, retry_catalog timestamptz, heartbeat timestamptz,
 hold_until timestamptz, reason text NOT NULL DEFAULT '',
 interval_ms int NOT NULL DEFAULT 0, workers int NOT NULL DEFAULT 0
);
ALTER TABLE utility.sync ADD COLUMN IF NOT EXISTS requests bigint NOT NULL DEFAULT 0,
 ADD COLUMN IF NOT EXISTS failed bigint NOT NULL DEFAULT 0,
 ADD COLUMN IF NOT EXISTS limited bigint NOT NULL DEFAULT 0,
 ADD COLUMN IF NOT EXISTS mean_ms bigint NOT NULL DEFAULT 0;
INSERT INTO utility.sync DEFAULT VALUES ON CONFLICT DO NOTHING;
REVOKE ALL ON utility.rooms,utility.points,utility.rounds,utility.sync FROM PUBLIC, campus, gdmu_console, gdmu_utility;
GRANT SELECT,INSERT,UPDATE ON utility.rooms,utility.rounds TO gdmu_utility;
GRANT SELECT,INSERT ON utility.points TO gdmu_utility;
GRANT SELECT,UPDATE ON utility.sync TO gdmu_utility;
GRANT SELECT ON utility.rooms,utility.points,utility.rounds,utility.sync TO gdmu_console;

-- Only the owner can perform DDL. The worker can ask for a bounded calendar
-- window, with no caller-controlled identifiers, dates, or destructive actions.
CREATE OR REPLACE FUNCTION utility.prepare_months() RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog SET timezone='Asia/Shanghai' AS $$
DECLARE start_at timestamptz; part text;
BEGIN
 PERFORM pg_advisory_xact_lock(784320187);
 FOR i IN -1..2 LOOP
  start_at := date_trunc('month',now()) + make_interval(months => i);
  part := 'points_' || to_char(start_at,'YYYYMM');
  IF to_regclass('utility.' || part) IS NULL THEN
   EXECUTE format('CREATE TABLE utility.%I PARTITION OF utility.points FOR VALUES FROM (%L) TO (%L)',
                  part,start_at,start_at+interval '1 month');
  END IF;
 END LOOP;
END $$;
SELECT utility.prepare_months();

CREATE OR REPLACE FUNCTION utility.residential(n text) RETURNS boolean
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$ SELECT n !~ '总表|大厅|梯间|走廊|公共表' $$;
GRANT EXECUTE ON FUNCTION utility.residential(text) TO gdmu_console,gdmu_utility;

-- The public role has no direct table access. Directory responses never include
-- readings. A binding is a room locator, not proof that the caller lives there.
CREATE OR REPLACE FUNCTION utility.directory(b bigint) RETURNS jsonb
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT CASE WHEN b=0 THEN
  (SELECT jsonb_agg(jsonb_build_object('campus',campus,'id',building_id::text,'name',building,'project',project)
    ORDER BY campus,building,building_id) FROM
    (SELECT DISTINCT campus,building_id,building,project FROM utility.rooms WHERE active AND utility.residential(name)) buildings)
 ELSE
  (SELECT jsonb_agg(jsonb_build_object('id',id::text,'name',name) ORDER BY length(name),name,id)
    FROM utility.rooms WHERE active AND utility.residential(name) AND building_id=b)
 END
$$;
CREATE OR REPLACE FUNCTION utility.bind_room(r bigint) RETURNS jsonb
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('binding',binding,'label',concat_ws(' · ',campus,building,name,project))
 FROM utility.rooms WHERE id=r AND active AND utility.residential(name)
$$;
CREATE OR REPLACE FUNCTION utility.room_history(k uuid, days int) RETURNS jsonb
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('label',concat_ws(' · ',campus,building,name,project),'project',project,
  'serverTime',floor(extract(epoch from now()))::bigint,
  'history',COALESCE((SELECT jsonb_agg(jsonb_build_object(
   'at',floor(extract(epoch from t.at))::bigint,
   'power',trim_scale(t.power)::text,'water',trim_scale(t.water)::text) ORDER BY t.at DESC)
   FROM (SELECT at,power,water FROM utility.points WHERE room=r.id AND outcome='ok'
         AND (days=0 OR at>=now()-interval '1 day'*days) ORDER BY at DESC LIMIT CASE WHEN days=0 THEN 48 ELSE 48*days END) t),'[]'::jsonb))
 FROM utility.rooms r WHERE r.binding=k AND active AND utility.residential(r.name) AND days IN (0,7,30)
$$;
CREATE OR REPLACE FUNCTION utility.read_room(k uuid) RETURNS jsonb
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT utility.room_history(k,0)
$$;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA utility FROM PUBLIC;
GRANT EXECUTE ON FUNCTION utility.prepare_months() TO gdmu_utility;
GRANT EXECUTE ON FUNCTION utility.directory(bigint),utility.bind_room(bigint),utility.read_room(uuid),utility.room_history(uuid,int) TO campus;
COMMIT;
