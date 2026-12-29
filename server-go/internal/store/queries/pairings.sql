-- QR sign-in (service/Pairings.kt): device_pairings rows and what their transitions read.

-- One network at a time, so concurrent requests cannot both pass the open-pairings count (Pairings.kt open).
-- name: LockPairingNetwork :exec
SELECT pg_advisory_xact_lock(hashtext($1::text));

-- name: CountOpenPairings :one
SELECT count(*) FROM device_pairings
WHERE requester_net_ref = $1 AND status IN ('PENDING', 'SCANNED', 'APPROVED') AND expires_at > $2;

-- name: InsertPairing :exec
INSERT INTO device_pairings (id, qr_token_hash, poll_secret_hash, code, code_choices, status, platform, installation_id,
                             display_name, os_version, app_version, registration, requester_ip_ref, requester_net_ref,
                             created_at, expires_at)
VALUES ($1, $2, $3, $4, $5, 'PENDING', $6, $7, $8, $9, $10, $11, $12, $13, $14, $15);

-- name: PairingByID :one
SELECT * FROM device_pairings WHERE id = $1;

-- name: PairingByIDForUpdate :one
SELECT * FROM device_pairings WHERE id = $1 FOR UPDATE;

-- name: PairingByTokenHashForUpdate :one
SELECT * FROM device_pairings WHERE qr_token_hash = $1 FOR UPDATE;

-- name: ScanPairing :execrows
UPDATE device_pairings SET status = 'SCANNED', approver_user_id = $2, approver_device_id = $3, scanned_at = $4
WHERE id = $1 AND status = 'PENDING';

-- name: ApprovePairing :execrows
UPDATE device_pairings SET status = 'APPROVED', approver_device_id = $2, approver_session_id = $3, alarm_enabled = $4,
                           approved_at = $5
WHERE id = $1 AND status = 'SCANNED';

-- name: ClosePairing :execrows
UPDATE device_pairings SET status = 'REJECTED', closed_reason = $3, closed_at = $4
WHERE id = $1 AND status = $2;

-- name: ConsumePairing :execrows
UPDATE device_pairings SET status = 'CONSUMED', device_id = $2, closed_at = $3
WHERE id = $1 AND status = 'APPROVED';

-- The approval stands only while the phone session that gave it does (not signed out, removed or account-wide ended).
-- name: ApproverSessionLive :one
SELECT EXISTS (
    SELECT 1 FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
    WHERE s.id = $1 AND s.user_id = $2 AND s.revoked_at IS NULL AND s.expires_at > $3 AND d.revoked_at IS NULL
      AND d.session_epoch = s.session_epoch AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE'
)::bool AS live;

-- name: DeviceByInstallation :many
SELECT * FROM devices WHERE user_id = $1 AND installation_id = $2;
