-- Additive migration. Only the console runtime can see device grants.
BEGIN;
CREATE TABLE IF NOT EXISTS control.device (
 id text PRIMARY KEY CHECK (id ~ '^[0-9a-f]{64}$'),
 name text NOT NULL CHECK (length(name) BETWEEN 1 AND 48),
 public_key bytea NOT NULL UNIQUE CHECK (octet_length(public_key) = 91),
 created_at timestamptz NOT NULL DEFAULT now(),
 last_used_at timestamptz,
 revoked_at timestamptz,
 CHECK (id = encode(sha256(public_key), 'hex'))
);
REVOKE ALL ON control.device FROM PUBLIC, campus;
GRANT SELECT, INSERT(id,name,public_key), UPDATE(last_used_at,revoked_at) ON control.device TO gdmu_console;
CREATE INDEX IF NOT EXISTS control_audit_recent ON control.audit (occurred DESC);
COMMIT;
