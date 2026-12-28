-- The delivery worker (worker/Worker.kt DeliveryWorker, PRD 6.2): claim with a lease, re-authorize, finish under the lease.

-- Short claim transaction: SKIP LOCKED and a lease that commits before any network I/O; a lapsed lease is taken over.
-- name: ClaimOutbox :many
WITH due AS (
    SELECT id FROM delivery_outbox
    WHERE (status IN ('pending', 'retry') AND next_attempt_at <= sqlc.arg(now)::timestamptz)
       OR (status = 'leased' AND lease_until < sqlc.arg(now)::timestamptz)
    ORDER BY CASE priority WHEN 'HIGH' THEN 0 ELSE 1 END, next_attempt_at, id
    LIMIT sqlc.arg(batch)::int FOR UPDATE SKIP LOCKED)
UPDATE delivery_outbox o SET status = 'leased', lease_owner = sqlc.arg(owner)::text, lease_until = sqlc.arg(lease_until)::timestamptz,
    attempt = o.attempt + 1
FROM due WHERE o.id = due.id
RETURNING o.id, o.event_id, o.user_id, o.event_seq, o.device_id, o.effect_id, o.priority, o.session_epoch, o.attempt, o.expires_at;

-- Completion only by the current lease owner.
-- name: FinishOutbox :execrows
UPDATE delivery_outbox SET status = sqlc.arg(status)::text, error_code = sqlc.narg(error_code)::text,
    sent_at = CASE WHEN sqlc.arg(status)::text = 'sent' THEN sqlc.arg(now)::timestamptz ELSE sent_at END,
    payload_bytes = COALESCE(sqlc.narg(payload_bytes)::int, payload_bytes), downgraded = sqlc.arg(downgraded)::boolean,
    lease_owner = NULL, lease_until = NULL
WHERE id = sqlc.arg(id) AND lease_owner = sqlc.arg(owner)::text AND status = 'leased';

-- name: RetryOutbox :exec
UPDATE delivery_outbox SET status = 'retry', next_attempt_at = sqlc.arg(next_attempt_at)::timestamptz, error_code = sqlc.arg(error_code)::text,
    lease_owner = NULL, lease_until = NULL
WHERE id = sqlc.arg(id) AND lease_owner = sqlc.arg(owner)::text AND status = 'leased';

-- Clears the address only while the row still holds it: never a newer one.
-- name: ClearDeviceToken :exec
UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL WHERE id = $1 AND push_token_hash = $2;

-- ... and only under the session epoch it was read with.
-- name: ClearDeviceTokenAtEpoch :exec
UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL WHERE id = $1 AND push_token_hash = $2 AND session_epoch = $3;

-- name: SyncEventAt :one
SELECT * FROM sync_events WHERE user_id = $1 AND event_seq = $2;

-- A live session of the installation at that session epoch (signed in again since a revocation).
-- name: LiveSessionAtEpoch :one
SELECT EXISTS (SELECT 1 FROM sessions WHERE device_id = $1 AND session_epoch = $2 AND revoked_at IS NULL
               AND expires_at > sqlc.arg(now)::timestamptz) AS live;

-- name: ActiveSessionAtEpochs :one
SELECT EXISTS (SELECT 1 FROM sessions WHERE device_id = $1 AND session_epoch = $2 AND account_epoch = $3 AND revoked_at IS NULL
               AND expires_at > sqlc.arg(now)::timestamptz) AS active;

-- name: RemoteEffectByID :one
SELECT * FROM remote_effects WHERE id = $1;
