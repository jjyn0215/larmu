-- M10 Q1 (docs/m10-linux-plan.md 5.1, user decisions U12~U16 2026-12-01): QR sign-in of a PC from a signed-in Android phone.
-- A pairing lives 2 minutes and is used once; Housekeeping marks it EXPIRED after that and deletes the row 24 hours after it was
-- made. Bearer secrets are kept only as keyed hashes (like invite codes): the QR token (HMAC, looked up) and the PC's poll secret
-- (SHA-256, compared). The requester's address is kept only as keyed references (exact address, and network: IPv4 address or
-- IPv6 /64); the network one keys the per-requester limits and is compared with the approving phone's. No foreign keys to
-- users: account deletion purges its rows itself.
CREATE TABLE device_pairings (
    id UUID PRIMARY KEY,
    qr_token_hash TEXT NOT NULL UNIQUE,
    poll_secret_hash TEXT NOT NULL,
    code TEXT NOT NULL CHECK (code ~ '^[0-9]{2}$'),
    -- The three codes the phone chooses from (the right one among them), fixed at creation: every preview shows the same three.
    code_choices TEXT NOT NULL CHECK (code_choices ~ '^[0-9]{2},[0-9]{2},[0-9]{2}$'),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'SCANNED', 'APPROVED', 'REJECTED', 'CONSUMED', 'EXPIRED')),
    platform TEXT NOT NULL CHECK (platform IN ('DESKTOP')),
    installation_id TEXT NOT NULL,
    display_name TEXT,
    os_version TEXT,
    app_version TEXT,
    -- The validated sign-in fields of the PC (shared PairingCreate as JSON), used by the completing device login.
    registration TEXT NOT NULL,
    requester_ip_ref TEXT NOT NULL,
    requester_net_ref TEXT NOT NULL,
    -- The phone account that scanned first; only it may approve or reject. Set at the first preview.
    approver_user_id UUID,
    approver_device_id UUID,
    approver_session_id UUID,
    alarm_enabled BOOLEAN,
    -- The device row the completion signed in (audit trail until the row is deleted).
    device_id UUID,
    closed_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    scanned_at TIMESTAMPTZ,
    approved_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,
    CHECK (expires_at > created_at AND expires_at <= created_at + INTERVAL '10 minutes'),
    CHECK (status = 'PENDING' OR approver_user_id IS NOT NULL OR status IN ('REJECTED', 'EXPIRED')),
    CHECK (status NOT IN ('APPROVED', 'CONSUMED') OR (approver_session_id IS NOT NULL AND alarm_enabled IS NOT NULL))
);
CREATE INDEX device_pairings_requester ON device_pairings(requester_net_ref, expires_at);
CREATE INDEX device_pairings_created ON device_pairings(created_at);
CREATE INDEX device_pairings_open ON device_pairings(expires_at) WHERE status IN ('PENDING', 'SCANNED', 'APPROVED');
CREATE INDEX device_pairings_approver ON device_pairings(approver_user_id) WHERE approver_user_id IS NOT NULL;

-- U14: a DESKTOP session renews itself (POST /sessions/refresh): the old token ends at once and points to its successor. A retry
-- whose answer was lost replays that answer for this very session and Idempotency-Key only (SHA-256 of the key), within 2 minutes:
-- the answer is kept sealed on the old row (AES-GCM, bound to the row and key) and Housekeeping clears it after the window — never
-- in action_receipts, which keep 30 days.
ALTER TABLE sessions ADD COLUMN rotated_to UUID;
ALTER TABLE sessions ADD COLUMN rotated_key_hash TEXT;
ALTER TABLE sessions ADD COLUMN rotated_grant BYTEA;
CREATE INDEX sessions_rotated_grant ON sessions(revoked_at) WHERE rotated_grant IS NOT NULL;
