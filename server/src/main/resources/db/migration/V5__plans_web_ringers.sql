-- S1-d (사용자 결정 2026-10-23, docs/s1-verification.md 14절): usage limits by plan, the web ringing browser registration, and
-- why a session ended. Only new columns with a constant default or NULL (no table rewrite on PostgreSQL 11+) and CHECKs that
-- every existing row passes (users get 'FREE', the new device/session columns are NULL). No existing row changes meaning:
-- devices above the new free limit stay active (FR-004 자동 축출 없음); the limit applies to new activations only.

-- Plan of the account. The limits of each plan are in code (server service/Entitlements.kt); everyone is FREE until billing.
ALTER TABLE users ADD COLUMN plan TEXT NOT NULL DEFAULT 'FREE' CHECK (plan IN ('FREE', 'PAID'));

-- “이 브라우저에서 울리기”: since when this browser row rings (NULL = not registered). Only a WEB row that is not revoked may
-- hold it, so every revocation clears it in the same UPDATE; a row whose session ended or expired no longer counts (the server
-- counts rows with a live session only) and Housekeeping clears it.
ALTER TABLE devices ADD COLUMN ringer_enabled_at TIMESTAMPTZ;
ALTER TABLE devices ADD CONSTRAINT devices_ringer_live_web CHECK (ringer_enabled_at IS NULL OR (platform = 'WEB' AND revoked_at IS NULL));

-- Why a session was revoked, where the client must be told (401 SESSION_REVOKED + reason): a newer web sign-in took the
-- plan's last web session slot. NULL for every other revocation (logout, revoke all, device removal), which stay 401
-- UNAUTHENTICATED.
ALTER TABLE sessions ADD COLUMN revoked_reason TEXT CHECK (revoked_reason IN ('REPLACED_BY_NEW_WEB_SESSION'));
ALTER TABLE sessions ADD CONSTRAINT sessions_reason_revoked CHECK (revoked_reason IS NULL OR revoked_at IS NOT NULL);
