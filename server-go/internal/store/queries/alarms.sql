-- Alarms, versions, participation, bindings and imports (service/Alarms.kt, Core.kt loadAlarm·saveParticipation, ApplyStatus.kt).

-- name: AlarmByID :one
SELECT * FROM alarms WHERE id = $1;

-- name: AlarmByIDForUpdate :one
SELECT * FROM alarms WHERE id = $1 FOR UPDATE;

-- name: VersionsOfAlarms :many
SELECT * FROM alarm_versions WHERE alarm_id = ANY(sqlc.arg(alarm_ids)::uuid[]);

-- name: InsertAlarm :exec
INSERT INTO alarms (id, scope, owner_user_id, group_id, title, revision, schedule_version, effective_at, created_by, updated_by,
                    created_at, updated_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $9, $10, $10);

-- name: InsertAlarmVersion :exec
INSERT INTO alarm_versions (alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, end_date, enabled)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9);

-- name: UpdateAlarmDefinition :exec
UPDATE alarms SET title = $2, revision = $3, schedule_version = $4, effective_at = $5, updated_at = $6, updated_by = $7
WHERE id = $1;

-- name: MarkAlarmDeleted :exec
UPDATE alarms SET revision = $2, deleted_at = $3, updated_at = $3, updated_by = $4 WHERE id = $1;

-- name: CountPersonalAlarms :one
SELECT count(*) FROM alarms WHERE owner_user_id = $1 AND deleted_at IS NULL;

-- name: CountGroupAlarms :one
SELECT count(*) FROM alarms WHERE group_id = $1 AND deleted_at IS NULL;

-- Personal alarms and alarms of the given groups, alive, after the cursor (Alarms.kt list; PostgreSQL orders UUIDs bytewise).
-- name: ReadableAlarms :many
SELECT * FROM alarms
WHERE (owner_user_id = sqlc.arg(user_id) OR group_id = ANY(sqlc.arg(group_ids)::uuid[])) AND deleted_at IS NULL
  AND (sqlc.narg(after)::uuid IS NULL OR id > sqlc.narg(after)::uuid);

-- D5: the current name of each alarm's latest writer while that account is active (and, for a group alarm, still a member).
-- name: EditorNames :many
SELECT a.id, u.display_name FROM alarms a JOIN users u ON u.id = a.updated_by
WHERE a.id = ANY(sqlc.arg(alarm_ids)::uuid[]) AND u.deletion_status = 'ACTIVE' AND u.display_name IS NOT NULL
  AND (a.group_id IS NULL OR EXISTS (SELECT 1 FROM memberships m
       WHERE m.group_id = a.group_id AND m.user_id = a.updated_by AND m.removed_at IS NULL));

-- name: ParticipationOf :one
SELECT * FROM participations WHERE alarm_id = $1 AND user_id = $2;

-- name: ParticipationOfForUpdate :one
SELECT * FROM participations WHERE alarm_id = $1 AND user_id = $2 FOR UPDATE;

-- name: ParticipationsOfUser :many
SELECT * FROM participations WHERE user_id = $1 AND alarm_id = ANY(sqlc.arg(alarm_ids)::uuid[]);

-- name: CountParticipation :one
SELECT count(*) FROM participations WHERE alarm_id = $1 AND user_id = $2;

-- consent_changed_at is written only when the remote consent changed (Core.kt saveParticipation).
-- name: InsertParticipation :exec
INSERT INTO participations (alarm_id, user_id, opted_in, revision, membership_epoch, snooze_minutes, dismiss_scope, snooze_scope,
                            allow_remote_dismiss, allow_remote_snooze, dismiss_consent_epoch, snooze_consent_epoch, opted_in_at,
                            sound, updated_at, consent_changed_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15,
        CASE WHEN sqlc.arg(consent_changed)::boolean THEN $15::timestamptz END);

-- name: UpdateParticipation :exec
UPDATE participations SET opted_in = $3, revision = $4, membership_epoch = $5, snooze_minutes = $6, dismiss_scope = $7,
                          snooze_scope = $8, allow_remote_dismiss = $9, allow_remote_snooze = $10, dismiss_consent_epoch = $11,
                          snooze_consent_epoch = $12, opted_in_at = $13, sound = $14, updated_at = $15,
                          consent_changed_at = CASE WHEN sqlc.arg(consent_changed)::boolean THEN $15 ELSE consent_changed_at END
WHERE alarm_id = $1 AND user_id = $2;

-- name: ActiveMembership :one
SELECT * FROM memberships WHERE group_id = $1 AND user_id = $2 AND removed_at IS NULL;

-- name: ActiveMembershipsOfUser :many
SELECT * FROM memberships WHERE user_id = $1 AND removed_at IS NULL;

-- name: ActiveMembers :many
SELECT * FROM memberships WHERE group_id = $1 AND removed_at IS NULL;

-- name: GroupOwner :many
SELECT user_id FROM memberships WHERE group_id = $1 AND role = 'OWNER' AND removed_at IS NULL;

-- name: GroupByID :one
SELECT * FROM groups WHERE id = $1;

-- name: GroupByIDForUpdate :one
SELECT * FROM groups WHERE id = $1 FOR UPDATE;

-- name: BindingForUpdate :one
SELECT * FROM device_alarm_bindings WHERE device_id = $1 AND alarm_id = $2 FOR UPDATE;

-- name: InsertBinding :exec
INSERT INTO device_alarm_bindings (device_id, alarm_id, enabled, revision, updated_at) VALUES ($1, $2, $3, 1, $4);

-- name: UpdateBinding :exec
UPDATE device_alarm_bindings SET enabled = $3, revision = $4, updated_at = $5 WHERE device_id = $1 AND alarm_id = $2;

-- name: BindingsOf :many
SELECT * FROM device_alarm_bindings
WHERE device_id = ANY(sqlc.arg(device_ids)::uuid[]) AND alarm_id = ANY(sqlc.arg(alarm_ids)::uuid[]);

-- name: ImportedAlarm :one
SELECT alarm_id FROM imports WHERE user_id = $1 AND import_id = $2 AND local_alarm_id = $3;

-- name: InsertImport :exec
INSERT INTO imports (user_id, import_id, local_alarm_id, alarm_id, created_at) VALUES ($1, $2, $3, $4, $5);

-- name: AlarmAcks :many
SELECT device_id, alarm_id, session_epoch, status, revision, applied_revision, at FROM device_alarm_acks
WHERE device_id = ANY(sqlc.arg(device_ids)::uuid[]) AND alarm_id = ANY(sqlc.arg(alarm_ids)::uuid[]);

-- name: LatestDefinitionEvents :many
SELECT DISTINCT ON (aggregate_id) aggregate_id, event_id, aggregate_revision FROM sync_events
WHERE user_id = $1 AND type IN ('ALARM_UPSERT', 'ALARM_DELETE') AND aggregate_id = ANY(sqlc.arg(alarm_ids)::uuid[])
ORDER BY aggregate_id, event_seq DESC;

-- name: DefinitionDeliveries :many
SELECT event_id, device_id, session_epoch, status, COALESCE(sent_at, created_at)::timestamptz AS at FROM delivery_outbox
WHERE event_id = ANY(sqlc.arg(event_ids)::uuid[]) AND device_id = ANY(sqlc.arg(device_ids)::uuid[]);

-- Own states of still-open occurrences of an alarm (Events.kt openOwnStates); the gate's remote snooze count is read per row.
-- name: OpenOwnStates :many
SELECT m.* FROM member_states m INNER JOIN occurrences o ON m.occurrence_id = o.id
WHERE m.occurrence_id = o.id AND o.alarm_id = $1 AND m.user_id = $2 AND o.expires_at > $3;

-- name: GateRemoteSnoozeCount :many
SELECT remote_snooze_count FROM member_action_gates WHERE occurrence_id = $1 AND user_id = $2;

-- Effects to the user that are still valid (Events.kt validEffects).
-- name: ValidEffects :many
SELECT * FROM remote_effects
WHERE alarm_id = $1 AND target_user_id = $2 AND status IN ('PENDING', 'APPLIED') AND expires_at > $3;

-- name: RevokePendingEffects :many
UPDATE remote_effects SET status = 'REVOKED', updated_at = $1, effect_revision = effect_revision + 1
WHERE alarm_id = $2 AND target_user_id = $3 AND status = 'PENDING' AND type = ANY(sqlc.arg(types)::text[])
RETURNING id, occurrence_id;

-- name: EffectRevisionSum :one
SELECT COALESCE(SUM(effect_revision), 0)::bigint FROM remote_effects WHERE occurrence_id = $1 AND target_user_id = $2;

-- Opted-in participations of a user (Alarms.kt participatingAlarms).
-- name: OptedInParticipationsOfUser :many
SELECT * FROM participations WHERE user_id = $1 AND opted_in = true;

-- name: AliveAlarmsByIDs :many
SELECT * FROM alarms WHERE id = ANY(sqlc.arg(alarm_ids)::uuid[]) AND deleted_at IS NULL;

-- Non-durable hint that a group's shared member status changed (Events.kt notifyGroup); the shard is the Java UUID hash & 63.
-- name: NotifyGroup :exec
SELECT pg_notify('alarm_group', sqlc.arg(shard)::text);

-- Input of the server-computed schedules (Plans.kt viewerAlarms): personal alarms and those of the given groups, alive or,
-- with deleted_after, deleted after it.
-- name: ViewerAlarms :many
SELECT * FROM alarms
WHERE (owner_user_id = sqlc.arg(user_id) OR group_id = ANY(sqlc.arg(group_ids)::uuid[]))
  AND (deleted_at IS NULL OR deleted_at > sqlc.narg(deleted_after)::timestamptz);

-- name: OptedInParticipationsOfAlarms :many
SELECT * FROM participations WHERE user_id = $1 AND alarm_id = ANY(sqlc.arg(alarm_ids)::uuid[]) AND opted_in = true;

-- name: MemberStatesOf :many
SELECT * FROM member_states WHERE user_id = $1 AND occurrence_id = ANY(sqlc.arg(occurrence_ids)::uuid[]);

-- Occurrences the user's own state records (a device's dismiss or snooze, not the NONE rows of a fan-out).
-- name: RecordedOccurrences :many
SELECT occurrence_id FROM member_states
WHERE user_id = $1 AND occurrence_id = ANY(sqlc.arg(occurrence_ids)::uuid[]) AND own_kind <> 'NONE';

-- name: GatesOf :many
SELECT * FROM member_action_gates WHERE user_id = $1 AND occurrence_id = ANY(sqlc.arg(occurrence_ids)::uuid[]);

-- Group commands to the user the server holds valid now (Alarms.kt remoteStops, before the consent and epoch filter).
-- name: HeldEffects :many
SELECT * FROM remote_effects
WHERE target_user_id = $1 AND occurrence_id = ANY(sqlc.arg(occurrence_ids)::uuid[]) AND status IN ('PENDING', 'APPLIED')
  AND expires_at > sqlc.arg(now)::timestamptz;
