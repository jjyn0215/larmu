-- Sessions (service/Accounts.kt newSession, authenticate, refused, refreshSession, reauth, revokeDevice).

-- name: InsertSession :exec
INSERT INTO sessions (id, user_id, device_id, kind, token_hash, session_epoch, account_epoch, created_at, last_used_at, reauth_at,
                      expires_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $8, $9, $10);

-- name: AuthenticateSession :many
SELECT s.id AS session_id, s.user_id, s.device_id, s.kind, s.session_epoch, s.account_epoch, s.reauth_at, s.last_used_at,
       d.platform, d.alarm_enabled
FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
WHERE s.token_hash = $1 AND s.revoked_at IS NULL AND s.expires_at > $2 AND d.revoked_at IS NULL
  AND d.session_epoch = s.session_epoch AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE';

-- name: RevokedReasonOf :many
SELECT revoked_reason FROM sessions WHERE token_hash = $1 AND kind = $2 AND revoked_reason IS NOT NULL;

-- name: TouchSession :exec
UPDATE sessions SET last_used_at = $2 WHERE id = $1;

-- name: RevokeLiveSessionsOfDevice :exec
UPDATE sessions SET revoked_at = $2, revoked_reason = COALESCE(sqlc.narg(reason), revoked_reason)
WHERE device_id = $1 AND revoked_at IS NULL;

-- name: RefreshRowForUpdate :many
SELECT s.id, s.user_id, s.device_id, s.session_epoch, s.account_epoch, s.reauth_at, s.revoked_at, s.expires_at, s.rotated_to,
       s.rotated_key_hash, s.rotated_grant, d.platform
FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
WHERE s.token_hash = $1 AND s.kind = 'NATIVE' AND d.revoked_at IS NULL AND d.session_epoch = s.session_epoch
  AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE'
FOR UPDATE OF s;

-- name: RotateSession :exec
UPDATE sessions SET revoked_at = $2, rotated_to = $3, rotated_key_hash = $4, rotated_grant = $5 WHERE id = $1;

-- name: SessionIsLive :many
SELECT 1::int AS live FROM sessions WHERE id = $1 AND revoked_at IS NULL AND expires_at > $2;

-- name: SetSessionReauth :exec
UPDATE sessions SET reauth_at = $2 WHERE id = $1;
