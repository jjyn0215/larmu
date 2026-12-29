-- Rights (G6 2, Rights.kt): the export and deletion jobs, the account's records for the export, the purge.

-- name: AlarmsOwnedBy :many
SELECT * FROM alarms WHERE owner_user_id = $1;

-- name: LiveAlarmsOwnedBy :many
SELECT * FROM alarms WHERE owner_user_id = $1 AND deleted_at IS NULL;

-- name: AllParticipationsOfUser :many
SELECT * FROM participations WHERE user_id = $1;

-- name: EffectsTargetingUser :many
SELECT * FROM remote_effects WHERE target_user_id = $1;

-- name: CountPendingExports :one
SELECT count(*) FROM export_jobs WHERE user_id = $1 AND status = 'PENDING';

-- name: InsertExportJob :exec
INSERT INTO export_jobs (id, user_id, status, requested_at) VALUES ($1, $2, 'PENDING', $3);

-- name: ExportJobOfUser :one
SELECT * FROM export_jobs WHERE id = $1 AND user_id = $2;

-- name: PendingExportsForUpdate :many
SELECT * FROM export_jobs WHERE status = 'PENDING' ORDER BY requested_at LIMIT $1 FOR UPDATE;

-- name: FailExport :exec
UPDATE export_jobs SET status = 'FAILED' WHERE id = $1;

-- name: ReadyExport :exec
UPDATE export_jobs SET status = 'READY', ready_at = $2, expires_at = $3, result = $4 WHERE id = $1;

-- name: ExpireExports :exec
UPDATE export_jobs SET status = 'EXPIRED', result = NULL WHERE status = 'READY' AND expires_at < $1;

-- name: MarkDeletionPending :exec
UPDATE users SET deletion_status = 'PENDING', deletion_requested_at = $2, account_epoch = $3, updated_at = $2 WHERE id = $1;

-- name: InsertDeletionJob :exec
INSERT INTO deletion_jobs (id, user_id, auth_subject, status, status_token_hash, requested_at, steps, attempts)
VALUES ($1, $2, $3, 'PENDING', $4, $5, 'REVOKED', 0);

-- name: DeletionJobByID :one
SELECT * FROM deletion_jobs WHERE id = $1;

-- name: PendingDeletionJobs :many
SELECT * FROM deletion_jobs WHERE status = 'PENDING' ORDER BY requested_at LIMIT $1;

-- name: HasQueuedDeliveries :one
SELECT EXISTS (SELECT 1 FROM delivery_outbox WHERE user_id = $1 AND status IN ('pending', 'leased', 'retry')) AS queued;

-- name: SetDeletionSteps :exec
UPDATE deletion_jobs SET steps = $2 WHERE id = $1;

-- name: CompleteDeletionJob :exec
UPDATE deletion_jobs SET status = 'COMPLETED', completed_at = $2, auth_subject = NULL, steps = 'REVOKED,SERVER_DATA_DELETED,AUTH_ACCOUNT_DELETED'
WHERE id = $1;

-- name: FailDeletionAttempt :exec
UPDATE deletion_jobs SET attempts = attempts + 1, last_error = 'AUTH_PROVIDER' WHERE id = $1;

-- The purge (Rights.kt purgeUser), in its order: the user's own rows go, group data loses the user's authorship.

-- name: PurgeDeviceExecutions :exec
DELETE FROM device_executions WHERE user_id = $1;

-- name: PurgeDeliveryOutbox :exec
DELETE FROM delivery_outbox WHERE user_id = $1;

-- name: PurgeSyncEvents :exec
DELETE FROM sync_events WHERE user_id = $1;

-- name: PurgeActionReceipts :exec
DELETE FROM action_receipts WHERE user_id = $1;

-- name: PurgeImports :exec
DELETE FROM imports WHERE user_id = $1;

-- name: PurgeExportJobs :exec
DELETE FROM export_jobs WHERE user_id = $1;

-- name: PurgeApprovedPairings :exec
DELETE FROM device_pairings WHERE approver_user_id = $1;

-- name: PurgeSessions :exec
DELETE FROM sessions WHERE user_id = $1;

-- name: PurgeDevices :exec
DELETE FROM devices WHERE user_id = $1;

-- name: PurgeSnoozeCooldowns :exec
DELETE FROM remote_snooze_cooldowns WHERE user_id = $1 OR actor_id = $1;

-- name: PurgeActionGates :exec
DELETE FROM member_action_gates WHERE user_id = $1;

-- name: PurgeMemberStates :exec
DELETE FROM member_states WHERE user_id = $1;

-- name: PurgeEffectsTargeting :exec
DELETE FROM remote_effects WHERE target_user_id = $1;

-- name: ForgetEffectActor :exec
UPDATE remote_effects SET actor_id = NULL, visible_actor_id = NULL WHERE actor_id = $1 OR visible_actor_id = $1;

-- name: PurgeParticipations :exec
DELETE FROM participations WHERE user_id = $1;

-- name: PurgeOwnedAlarms :exec
DELETE FROM alarms WHERE owner_user_id = $1;

-- name: ForgetAlarmCreator :exec
UPDATE alarms SET created_by = NULL WHERE created_by = $1;

-- name: ForgetAlarmUpdater :exec
UPDATE alarms SET updated_by = NULL WHERE updated_by = $1;

-- name: ForgetPreviousOwner :exec
UPDATE groups SET previous_owner_id = NULL WHERE previous_owner_id = $1;

-- name: ForgetInviteCreator :exec
UPDATE invites SET creator_id = NULL WHERE creator_id = $1;

-- name: PurgeMemberships :exec
DELETE FROM memberships WHERE user_id = $1;

-- name: ForgetUser :exec
UPDATE users SET auth_subject = NULL, email = NULL, display_name = NULL, age16_confirmed_at = NULL, age_policy_version = NULL,
    deletion_status = 'DELETED', updated_at = $2
WHERE id = $1;
