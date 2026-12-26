-- The production API has only read access to releases, and no DDL privileges.
-- A fresh local database still creates the schema under its own application role.
DO $campus_schema$
BEGIN
IF NOT has_schema_privilege(current_schema(), 'CREATE') THEN
    PERFORM payload FROM campus_v1_catalog WHERE false;
    PERFORM id FROM campus_releases WHERE false;
    IF to_regclass('one_live_build') IS NULL OR to_regclass('campus_release_events') IS NULL THEN
        RAISE EXCEPTION 'release schema is not ready';
    END IF;
    RETURN;
END IF;

CREATE TABLE IF NOT EXISTS campus_v1_catalog (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    fetched_at timestamptz NOT NULL,
    payload jsonb NOT NULL CHECK (
        jsonb_typeof(payload) = 'object'
        AND payload ?& ARRAY['calendars','notices','version','syncedAt']
        AND jsonb_array_length(payload->'calendars') > 0
        AND jsonb_array_length(payload->'notices') > 0
    )
);

CREATE TABLE IF NOT EXISTS campus_releases (
    id bigserial PRIMARY KEY,
    app text NOT NULL CHECK (app IN ('cn.gdmuayn.campus', 'cn.gdmuayn.campus.debug')),
    channel text NOT NULL CHECK (channel IN ('stable','beta')),
    code bigint NOT NULL CHECK (code>0),
    version text NOT NULL,
    notes text NOT NULL CHECK(length(notes) BETWEEN 1 AND 4000),
    sha text NOT NULL CHECK (sha ~ '^[0-9a-f]{64}$'),
    signer text NOT NULL,
    apk bytea NOT NULL CHECK(octet_length(apk) BETWEEN 1 AND 83886080),
    state text NOT NULL DEFAULT 'draft' CHECK (state IN ('draft','live','retired')),
    created timestamptz NOT NULL DEFAULT now(),
    changed timestamptz NOT NULL DEFAULT now(),
    UNIQUE(app,channel,code)
);
CREATE UNIQUE INDEX IF NOT EXISTS one_live_build ON campus_releases(app,channel) WHERE state='live';
CREATE TABLE IF NOT EXISTS campus_release_events (
    id bigserial PRIMARY KEY, release_id bigint NOT NULL REFERENCES campus_releases(id),
    action text NOT NULL, happened timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS campus_feedback (
 id text PRIMARY KEY CHECK(id ~ '^[a-f0-9]{24}$'),
 kind text NOT NULL CHECK(kind IN ('issue','idea')),
 message text NOT NULL CHECK(length(message) BETWEEN 1 AND 2000),
 contact text NOT NULL DEFAULT '' CHECK(length(contact)<=100),
 version text NOT NULL CHECK(length(version) BETWEEN 1 AND 48),
 created timestamptz NOT NULL DEFAULT now(),
 changed timestamptz NOT NULL DEFAULT now(),
 state text NOT NULL DEFAULT 'new' CHECK(state IN ('new','working','done','archived')),
 note text NOT NULL DEFAULT '' CHECK(length(note)<=1000),
 revision integer NOT NULL DEFAULT 1,
 bytes integer NOT NULL CHECK(bytes BETWEEN 0 AND 120000000)
);
CREATE INDEX IF NOT EXISTS feedback_recent ON campus_feedback(created DESC,id);
CREATE TABLE IF NOT EXISTS campus_feedback_files (
 ticket text NOT NULL REFERENCES campus_feedback(id) ON DELETE CASCADE,
 slot smallint NOT NULL CHECK(slot BETWEEN 0 AND 6),
 media text NOT NULL CHECK(media IN ('image/png','image/jpeg','video/mp4')),
 bytes integer NOT NULL CHECK(bytes>0 AND bytes<=CASE WHEN media='video/mp4' THEN 100000000 ELSE 12000000 END),
 PRIMARY KEY(ticket,slot)
);
CREATE TABLE IF NOT EXISTS campus_feedback_chunks (
 ticket text NOT NULL, slot smallint NOT NULL, part smallint NOT NULL CHECK(part BETWEEN 0 AND 99),
 payload bytea NOT NULL CHECK(octet_length(payload) BETWEEN 1 AND 1000000),
 PRIMARY KEY(ticket,slot,part),
 FOREIGN KEY(ticket,slot) REFERENCES campus_feedback_files(ticket,slot) ON DELETE CASCADE
);
END $campus_schema$;
