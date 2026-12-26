-- Only the operator service can use browser grants. The user secret is never stored.
BEGIN;
CREATE TABLE IF NOT EXISTS control.browser_grant (
  id text PRIMARY KEY CHECK(id ~ '^[0-9a-f]{64}$'),
  validator text NOT NULL CHECK(validator ~ '^[0-9a-f]{64}$'),
  label text NOT NULL CHECK(length(label) BETWEEN 1 AND 64),
  created_at timestamptz NOT NULL,
  renewed_at timestamptz NOT NULL,
  expires_at timestamptz NOT NULL,
  revoked_at timestamptz,
  CHECK(expires_at>created_at AND expires_at<=created_at+interval '168 hours')
);
CREATE TABLE IF NOT EXISTS control.spent_browser_token (
  grant_id text NOT NULL REFERENCES control.browser_grant(id) ON DELETE CASCADE,
  validator text NOT NULL CHECK(validator ~ '^[0-9a-f]{64}$'),
  used_at timestamptz NOT NULL,
  PRIMARY KEY(grant_id,validator)
);
REVOKE ALL ON control.browser_grant,control.spent_browser_token FROM PUBLIC,campus;
GRANT SELECT,INSERT,UPDATE(validator,renewed_at,revoked_at),DELETE ON control.browser_grant TO gdmu_console;
GRANT SELECT,INSERT ON control.spent_browser_token TO gdmu_console;
COMMIT;
