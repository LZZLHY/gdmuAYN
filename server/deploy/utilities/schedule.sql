-- Apply as gdmu_owner after access.sql. No changes to historical readings.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '3s';
ALTER TABLE utility.rooms ADD COLUMN IF NOT EXISTS phase_us integer
 CHECK (phase_us >= 0 AND phase_us < 1620000000);
ALTER TABLE utility.points ADD COLUMN IF NOT EXISTS planned_at timestamptz,
 ADD COLUMN IF NOT EXISTS requested_at timestamptz;

-- One denominator per natural half hour, captured when the worker first sees it.
-- The sample timestamp remains authoritative. Old binaries can continue to write.
CREATE TABLE IF NOT EXISTS utility.schedule_windows (
 slot timestamptz PRIMARY KEY,
 opened_at timestamptz NOT NULL DEFAULT now(),
 expected integer NOT NULL CHECK (expected>0)
);
REVOKE ALL ON utility.schedule_windows FROM PUBLIC,campus,gdmu_console,gdmu_utility;
GRANT SELECT,INSERT ON utility.schedule_windows TO gdmu_utility;
GRANT SELECT ON utility.schedule_windows TO gdmu_console;

-- Filter by slot when auditing. Each lookup reads just one range of the at index.
CREATE OR REPLACE VIEW utility.schedule_report AS
 SELECT w.slot,w.opened_at,w.expected,m.completed,m.attempts,m.errors,m.limited,
        m.after_27m,m.max_queue_ms,m.max_request_ms,m.last_ok
 FROM utility.schedule_windows w CROSS JOIN LATERAL (
   SELECT count(DISTINCT p.room) FILTER(WHERE p.outcome='ok') AS completed,
          count(*) AS attempts,count(*) FILTER(WHERE p.outcome<>'ok') AS errors,
          count(*) FILTER(WHERE p.outcome='limited') AS limited,
          count(*) FILTER(WHERE p.outcome='ok' AND p.at>=w.slot+interval '27 min') AS after_27m,
          round(extract(epoch FROM max(p.requested_at-p.planned_at))*1000)::bigint AS max_queue_ms,
          round(extract(epoch FROM max(p.at-p.requested_at))*1000)::bigint AS max_request_ms,
          max(p.at) FILTER(WHERE p.outcome='ok') AS last_ok
   FROM utility.points p
   WHERE p.at>=w.slot AND p.at<w.slot+interval '30 minutes'
 ) m;
REVOKE ALL ON utility.schedule_report FROM PUBLIC,campus;
GRANT SELECT ON utility.schedule_report TO gdmu_utility,gdmu_console;
COMMIT;
