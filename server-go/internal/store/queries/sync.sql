-- REST sync (service/Sync.kt page·snapshot) and the device reports of POST /sync/acks (service/Actions.kt acks,
-- ApplyStatus.kt recordAlarmAck).

-- name: UserEventFloor :one
SELECT event_floor FROM users WHERE id = $1;

-- The user's log after the cursor, one more than the page (Sync.kt page: limit + 1).
-- name: SyncEventsAfter :many
SELECT * FROM sync_events WHERE user_id = $1 AND event_seq > $2 ORDER BY event_seq ASC LIMIT $3;

-- name: EffectStatuses :many
SELECT id, status FROM remote_effects WHERE id = ANY(sqlc.arg(ids)::uuid[]);

-- The alarms a snapshot holds: the user's personal ones and their groups', not deleted. No order, as there (loadAlarms).
-- name: SnapshotAlarms :many
SELECT * FROM alarms
WHERE (owner_user_id = sqlc.arg(user_id) OR group_id = ANY(sqlc.arg(group_ids)::uuid[])) AND deleted_at IS NULL;

-- The same alarms deleted after since (the snapshot's tombstones). No order, as there.
-- name: TombstoneAlarms :many
SELECT * FROM alarms
WHERE (owner_user_id = sqlc.arg(user_id) OR group_id = ANY(sqlc.arg(group_ids)::uuid[])) AND deleted_at > sqlc.arg(since);

-- name: BindingsOfDevice :many
SELECT * FROM device_alarm_bindings WHERE device_id = $1;

-- name: SyncEventOfUser :one
SELECT * FROM sync_events WHERE event_id = $1 AND user_id = $2;

-- A device's ACK of one event: the first one is kept, a later one replaces it unless it said APPLIED (Actions.kt acks).
-- name: UpsertDeliveryAck :exec
INSERT INTO delivery_acks (event_id, device_id, status, applied_revision, reason, received_at)
VALUES ($1, $2, $3, $4, $5, $6)
ON CONFLICT (event_id, device_id) DO UPDATE SET status = EXCLUDED.status, applied_revision = EXCLUDED.applied_revision,
    reason = EXCLUDED.reason, received_at = EXCLUDED.received_at
WHERE delivery_acks.status <> 'APPLIED';

-- name: InsertEffectApplication :exec
INSERT INTO effect_applications (effect_id, device_id, consent_epoch, result, applied_at) VALUES ($1, $2, $3, $4, $5)
ON CONFLICT DO NOTHING;

-- name: MarkEffectApplied :execrows
UPDATE remote_effects SET status = 'APPLIED', updated_at = $2 WHERE id = $1 AND status = 'PENDING';

-- ApplyStatus.kt recordAlarmAck: a newer session's report replaces the row; within a session the status follows the
-- highest revision reported and the revisions only grow; an older session's report changes nothing.
-- name: RecordAlarmAck :exec
INSERT INTO device_alarm_acks (device_id, alarm_id, session_epoch, status, revision, applied_revision, at)
VALUES ($1, $2, $3, $4, $5, $6, $7)
ON CONFLICT (device_id, alarm_id) DO UPDATE SET
    status = CASE WHEN device_alarm_acks.session_epoch < EXCLUDED.session_epoch OR EXCLUDED.revision >= device_alarm_acks.revision
                  THEN EXCLUDED.status ELSE device_alarm_acks.status END,
    revision = CASE WHEN device_alarm_acks.session_epoch < EXCLUDED.session_epoch THEN EXCLUDED.revision
                    ELSE GREATEST(device_alarm_acks.revision, EXCLUDED.revision) END,
    applied_revision = CASE WHEN device_alarm_acks.session_epoch < EXCLUDED.session_epoch THEN EXCLUDED.applied_revision
                            ELSE GREATEST(device_alarm_acks.applied_revision, EXCLUDED.applied_revision) END,
    session_epoch = EXCLUDED.session_epoch,
    at = EXCLUDED.at
WHERE device_alarm_acks.session_epoch <= EXCLUDED.session_epoch;

-- Actions.kt recordExecution: one row per device and occurrence, replaced only by a higher executionSeq.
-- name: UpsertExecution :exec
INSERT INTO device_executions (device_id, occurrence_id, user_id, status, started_at, stopped_at, reason, applied_revision,
                               execution_seq, ringing_cycle_id, reported_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
ON CONFLICT (device_id, occurrence_id) DO UPDATE SET status = EXCLUDED.status, started_at = EXCLUDED.started_at,
    stopped_at = EXCLUDED.stopped_at, reason = EXCLUDED.reason, applied_revision = EXCLUDED.applied_revision,
    execution_seq = EXCLUDED.execution_seq, ringing_cycle_id = EXCLUDED.ringing_cycle_id, reported_at = EXCLUDED.reported_at
WHERE device_executions.execution_seq < EXCLUDED.execution_seq;

-- Sync.kt userShard: the SSE shard of a user, the NOTIFY trigger's hashtext(user_id::text) & 63.
-- name: UserShard :one
SELECT (hashtext($1::text) & 63)::int AS shard;

-- Sync.kt groupsOf: the groups the user is a member of now (the stream follows their shards).
-- name: GroupsOfUser :many
SELECT group_id FROM memberships WHERE user_id = $1 AND removed_at IS NULL;

-- Sync.kt sessionStillValid: the stream's session still valid (epochs, revocation, deletion), re-checked on every wake.
-- name: StreamSessionValid :many
SELECT 1::int AS valid FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
WHERE s.id = $1 AND s.revoked_at IS NULL AND s.expires_at > $2 AND d.revoked_at IS NULL AND d.session_epoch = s.session_epoch
  AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE';

-- Sync.kt revokedReason: the reason kept on this revoked session, if any.
-- name: StreamRevokedReason :many
SELECT revoked_reason::text AS reason FROM sessions WHERE id = $1 AND revoked_reason IS NOT NULL;

-- Sync.kt rotated: this session's token was traded for a new one (/sessions/refresh), not ended.
-- name: StreamRotated :many
SELECT 1::int AS rotated FROM sessions WHERE id = $1 AND rotated_to IS NOT NULL;
