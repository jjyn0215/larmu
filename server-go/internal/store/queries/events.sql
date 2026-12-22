-- The durable per-user log and its FCM rows (service/Events.kt emit, enqueue) and the commit-time wake-ups.

-- name: InsertSyncEvent :exec
INSERT INTO sync_events (user_id, event_seq, event_id, type, channel, aggregate_id, aggregate_revision, group_id, membership_epoch,
                         closes_membership, occurrence_id, effect_id, origin_action_id, source, target_consent_epoch, issued_at,
                         effective_at, expires_at, payload, created_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18, $19, $16);

-- The recipient's Android alarm devices with a token; ringing: a fresh RINGING report for the occurrence. No order, as there.
-- name: PushDevicesOfUser :many
SELECT d.id, d.session_epoch,
       EXISTS (SELECT 1 FROM device_executions e WHERE e.device_id = d.id AND e.occurrence_id = sqlc.narg(occurrence_id)::uuid
               AND e.status = 'RINGING' AND e.reported_at >= sqlc.arg(ringing_since)::timestamptz) AS ringing
FROM devices d
WHERE d.user_id = sqlc.arg(user_id) AND d.platform = 'ANDROID' AND d.alarm_enabled AND d.revoked_at IS NULL
  AND d.push_token_hash IS NOT NULL AND d.session_epoch > 0;

-- name: InsertOutbox :exec
INSERT INTO delivery_outbox (event_id, user_id, event_seq, device_id, effect_id, priority, session_epoch, status, attempt,
                             next_attempt_at, expires_at, downgraded, created_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, 'pending', 0, $8, $9, false, $8);

-- name: DevicePushTokenHash :many
SELECT push_token_hash FROM devices WHERE id = $1;

-- name: NotifySync :exec
SELECT pg_notify('alarm_sync', (hashtext(sqlc.arg(user_id)::text) & 63)::text);

-- name: NotifyUserDevices :exec
SELECT pg_notify('alarm_user', (hashtext(sqlc.arg(user_id)::text) & 63)::text);
