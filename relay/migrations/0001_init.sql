CREATE TABLE families (
  id TEXT PRIMARY KEY,
  created_at INTEGER NOT NULL
);

CREATE TABLE devices (
  id TEXT PRIMARY KEY,
  family_id TEXT NOT NULL REFERENCES families(id),
  name TEXT NOT NULL,
  sign_key TEXT NOT NULL,
  enc_key TEXT NOT NULL,
  push_token TEXT,
  status TEXT NOT NULL CHECK (status IN ('pending', 'active', 'removed')),
  invited_by TEXT,
  endorsement TEXT,
  roster TEXT,
  roster_signature TEXT,
  created_at INTEGER NOT NULL,
  seen_at INTEGER NOT NULL
);
CREATE INDEX devices_family ON devices(family_id, status);

CREATE TABLE invites (
  token_hash TEXT PRIMARY KEY,
  family_id TEXT NOT NULL,
  created_by TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE TABLE messages (
  id TEXT PRIMARY KEY,
  family_id TEXT NOT NULL,
  from_device TEXT NOT NULL,
  to_device TEXT NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('otp', 'note')),
  ciphertext TEXT NOT NULL,
  signature TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE INDEX messages_to ON messages(to_device, created_at);
CREATE INDEX messages_expiry ON messages(expires_at);

CREATE TABLE nonces (
  device_id TEXT NOT NULL,
  nonce TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  PRIMARY KEY (device_id, nonce)
);
