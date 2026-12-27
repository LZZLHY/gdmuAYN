-- Apply as gdmu_owner after schedule.sql. Active means present in the directory.
-- Activation is per room meter, not per phone. There is no student identity here.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout='3s';
ALTER TABLE utility.rooms ADD COLUMN IF NOT EXISTS activated_at timestamptz;
ALTER TABLE utility.sync ADD COLUMN IF NOT EXISTS renewed_at timestamptz,
 ADD COLUMN IF NOT EXISTS expires_at timestamptz,
 ADD COLUMN IF NOT EXISTS renew_retry_at timestamptz;
CREATE INDEX IF NOT EXISTS utility_activated_due ON utility.rooms(next_at,id)
 WHERE active AND activated_at IS NOT NULL;

-- Also guard the migration window and accidental restarts of a rolling collector.
CREATE OR REPLACE FUNCTION utility.park_dormant() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF NEW.activated_at IS NULL THEN NEW.next_at := 'infinity'::timestamptz; END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION utility.park_dormant() FROM PUBLIC;
CREATE OR REPLACE TRIGGER utility_park_dormant
 BEFORE INSERT OR UPDATE OF next_at,activated_at ON utility.rooms
 FOR EACH ROW EXECUTE FUNCTION utility.park_dormant();
UPDATE utility.rooms SET next_at='infinity'
 WHERE activated_at IS NULL AND isfinite(next_at);

-- A single conditional UPDATE is the activation gate. Only the first caller
-- schedules a read. A retry, a second resident or a refresh cannot move it.
CREATE OR REPLACE FUNCTION utility.activate_meter(m bigint) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
 ts timestamptz := clock_timestamp();
 slot timestamptz := date_bin('30 minutes',ts,timestamptz '2000-01-01 00:00+00');
 phase integer := floor(extract(epoch FROM (ts-slot))*900000)::integer;
BEGIN
 UPDATE utility.rooms SET activated_at=ts, phase_us=phase, failures=0,
  next_at=CASE WHEN sampled_at>=slot THEN slot+interval '30 min'+phase*interval '1 microsecond'
               ELSE ts END
 WHERE id=m AND active AND activated_at IS NULL AND utility.residential(name);
 IF FOUND THEN
  -- Concurrent first binds can join an open round. Keep its target at
  -- least as large as the activated set, without changing previous rounds.
  PERFORM pg_advisory_xact_lock(784320188);
  INSERT INTO utility.schedule_windows AS w(slot,expected)
   SELECT slot,count(*) FROM utility.rooms WHERE active AND activated_at IS NOT NULL AND utility.residential(name)
   ON CONFLICT ON CONSTRAINT schedule_windows_pkey DO UPDATE SET expected=greatest(w.expected,excluded.expected);
 END IF;
END $$;

CREATE OR REPLACE FUNCTION utility.bind_room(r bigint) RETURNS jsonb
LANGUAGE plpgsql VOLATILE SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 PERFORM utility.activate_meter(r);
 RETURN (SELECT jsonb_build_object('binding',binding,'label',concat_ws(' · ',campus,building,name,project))
  FROM utility.rooms WHERE id=r AND active AND activated_at IS NOT NULL AND utility.residential(name));
END $$;

-- Earlier app versions store the opaque UUID locally. Having a directory
-- entry or an old sample alone must never opt a meter in.
CREATE OR REPLACE FUNCTION utility.read_room(k uuid) RETURNS jsonb
LANGUAGE plpgsql VOLATILE SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE m bigint; response jsonb;
BEGIN
 SELECT id INTO m FROM utility.rooms WHERE binding=k AND active AND utility.residential(name) AND activated_at IS NULL;
 IF FOUND THEN PERFORM utility.activate_meter(m); END IF;
 response := utility.room_history(k,0);
 IF response IS NULL THEN RETURN NULL; END IF;
 RETURN response || (SELECT jsonb_build_object('pending',sampled_at IS NULL OR
    sampled_at < date_bin('30 minutes',activated_at,timestamptz '2000-01-01 00:00+00'),
    'activatedAt',floor(extract(epoch FROM activated_at))::bigint)
   FROM utility.rooms WHERE binding=k AND active AND activated_at IS NOT NULL);
END $$;
REVOKE ALL ON FUNCTION utility.activate_meter(bigint),utility.bind_room(bigint),utility.read_room(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION utility.bind_room(bigint),utility.read_room(uuid) TO campus;
COMMIT;
