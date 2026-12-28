-- Occurrence actions (Actions.kt), own history and a group's day (Alarms.kt history, groupOccurrences).

-- name: OccurrenceByID :one
SELECT * FROM occurrences WHERE id = $1;

-- Actions.kt materialize: insertIgnore.
-- name: InsertOccurrence :exec
INSERT INTO occurrences (id, alarm_id, schedule_version, planned_at, local_date, expires_at, created_at)
VALUES ($1, $2, $3, $4, $5, $6, $7) ON CONFLICT DO NOTHING;

-- Actions.kt lockMember: the state and gate rows of (occurrence, member) exist before they are locked.
-- name: InsertMemberStateIfAbsent :exec
INSERT INTO member_states (occurrence_id, user_id, own_kind, own_snooze_count, revision, membership_epoch)
VALUES ($1, $2, 'NONE', 0, 0, $3) ON CONFLICT DO NOTHING;

-- name: InsertGateIfAbsent :exec
INSERT INTO member_action_gates (occurrence_id, user_id, action_revision, snooze_count, remote_snooze_count)
VALUES ($1, $2, 0, 0, 0) ON CONFLICT DO NOTHING;

-- name: GateOf :many
SELECT * FROM member_action_gates WHERE occurrence_id = $1 AND user_id = $2;

-- name: GateOfForUpdate :many
SELECT * FROM member_action_gates WHERE occurrence_id = $1 AND user_id = $2 FOR UPDATE;

-- name: CooldownsOf :many
SELECT * FROM remote_snooze_cooldowns WHERE occurrence_id = $1 AND user_id = $2;

-- name: MemberStateOf :many
SELECT * FROM member_states WHERE occurrence_id = $1 AND user_id = $2;

-- name: MemberStateOfForUpdate :many
SELECT * FROM member_states WHERE occurrence_id = $1 AND user_id = $2 FOR UPDATE;

-- Actions.kt writeOwn (the membership epoch stays as the row has it).
-- name: UpdateOwnState :exec
UPDATE member_states SET own_kind = $3, own_snooze_until = $4, own_snooze_count = $5, revision = $6, action_at = $7,
    last_action_id = $8, received_at = $9
WHERE occurrence_id = $1 AND user_id = $2;

-- Actions.kt writeGate: applied only if nobody changed the gate since it was read under lock and the caps still hold.
-- name: WriteGate :execrows
UPDATE member_action_gates SET action_revision = sqlc.arg(action_revision), snooze_count = sqlc.arg(snooze_count),
    remote_snooze_count = sqlc.arg(remote_snooze_count)
WHERE occurrence_id = sqlc.arg(occurrence_id) AND user_id = sqlc.arg(user_id) AND action_revision = sqlc.arg(before_revision)
  AND snooze_count <= sqlc.arg(max_snooze_count) AND remote_snooze_count <= sqlc.arg(max_remote_snooze_count);

-- name: UpsertCooldown :exec
INSERT INTO remote_snooze_cooldowns (occurrence_id, user_id, actor_id, last_at) VALUES ($1, $2, $3, $4)
ON CONFLICT (occurrence_id, user_id, actor_id) DO UPDATE SET last_at = EXCLUDED.last_at;

-- Actions.kt ringingEvidence: the freshest execution report of the member's devices for the occurrence.
-- name: LatestExecution :many
SELECT status, reported_at, ringing_cycle_id FROM device_executions WHERE occurrence_id = $1 AND user_id = $2
ORDER BY reported_at DESC LIMIT 1;

-- Actions.kt ExecutionEvidence.exists.
-- name: HasExecution :one
SELECT EXISTS (SELECT 1 FROM device_executions WHERE occurrence_id = $1 AND user_id = $2);

-- name: OptedInParticipationsOfAlarm :many
SELECT * FROM participations WHERE alarm_id = $1 AND opted_in = true;

-- Actions.kt fanOut: insertIgnore of one effect.
-- name: InsertEffectIfAbsent :execrows
INSERT INTO remote_effects (id, origin_action_id, actor_id, visible_actor_id, target_user_id, occurrence_id, alarm_id, type,
    target_consent_epoch, target_action_revision, membership_epoch, snooze_until, snooze_count, remote_snooze_count,
    ringing_cycle_id, expires_at, effect_revision, status, created_at, updated_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, 1, 'PENDING', $17, $17)
ON CONFLICT DO NOTHING;

-- Alarms.kt history: occurrences the user's own state rows record, planned after since.
-- name: StatedOccurrencesSince :many
SELECT o.id FROM member_states m INNER JOIN occurrences o ON m.occurrence_id = o.id
WHERE m.occurrence_id = o.id AND m.user_id = $1 AND o.planned_at > $2;

-- name: EffectOccurrencesSince :many
SELECT occurrence_id FROM remote_effects WHERE target_user_id = $1 AND created_at > $2;

-- name: OccurrencesByIDs :many
SELECT * FROM occurrences WHERE id = ANY(sqlc.arg(ids)::uuid[]);

-- name: AlarmRowsByIDs :many
SELECT * FROM alarms WHERE id = ANY(sqlc.arg(ids)::uuid[]);

-- Alarms.kt memberView: the group effects applied to the member, each at its first applying device, in applied order.
-- name: AppliedEffectsOf :many
SELECT e.id, e.type, e.snooze_until, e.snooze_count, e.remote_snooze_count, e.visible_actor_id,
    min(a.applied_at)::timestamptz AS applied_at
FROM remote_effects e JOIN effect_applications a ON a.effect_id = e.id AND a.result = 'APPLIED'
WHERE e.occurrence_id = $1 AND e.target_user_id = $2 GROUP BY e.id ORDER BY applied_at, e.id;

-- Alarms.kt senderNames (G13).
-- name: SenderNames :many
SELECT m.group_id, m.user_id, u.display_name FROM memberships m JOIN users u ON u.id = m.user_id
WHERE m.group_id = ANY(sqlc.arg(group_ids)::uuid[]) AND m.user_id = ANY(sqlc.arg(user_ids)::uuid[]) AND m.removed_at IS NULL
  AND m.share_response AND u.deletion_status = 'ACTIVE' AND u.display_name IS NOT NULL
  AND EXISTS (SELECT 1 FROM memberships v WHERE v.group_id = m.group_id AND v.user_id = sqlc.arg(viewer) AND v.removed_at IS NULL);

-- Alarms.kt groupOccurrences: the group's alarms, alive or deleted after the day's start.
-- name: GroupAlarmsSince :many
SELECT * FROM alarms WHERE group_id = $1 AND (deleted_at IS NULL OR deleted_at > $2);
