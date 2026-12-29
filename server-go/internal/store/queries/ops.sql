-- Maintenance commands (Application.kt runCommand): unseal-receipts (Core.kt unsealReceipts), reapply-revocations
-- (Rights.kt reapply) and start-sync-generation (Sync.kt startSyncGeneration). Each statement is the Kotlin server's.

-- name: SealedReceiptsForUpdate :many
SELECT user_id, idem_key, response_body FROM action_receipts WHERE response_body LIKE @pattern::text FOR UPDATE;

-- name: MaxSyncGeneration :one
SELECT COALESCE(max(GREATEST(event_seq, event_floor) >> 40), 0)::bigint FROM users;

-- name: RaiseSyncLogs :exec
UPDATE users SET event_seq = GREATEST(event_seq, @base::bigint), event_floor = GREATEST(event_floor, @base::bigint);

-- name: ReapplyAccountDeletedSessions :exec
UPDATE sessions SET revoked_at = COALESCE(revoked_at, @now::timestamptz), revoked_reason = @reason::text WHERE user_id = @user_id;

-- name: ReapplyAccountDeletedDevices :exec
UPDATE devices SET revoked_at = @now::timestamptz, alarm_enabled = false, ringer_enabled_at = NULL, push_token_cipher = NULL,
                   push_token_hash = NULL, session_epoch = session_epoch + 1
WHERE user_id = @user_id AND revoked_at IS NULL;

-- name: ReapplyMarkDeletionPending :exec
UPDATE users SET deletion_status = 'PENDING', deletion_requested_at = @now::timestamptz, account_epoch = @account_epoch WHERE id = @id;

-- name: CountDeletionJobsOfUser :one
SELECT count(*) FROM deletion_jobs WHERE user_id = $1;

-- name: InsertReappliedDeletionJob :exec
INSERT INTO deletion_jobs (id, user_id, auth_subject, status, status_token_hash, requested_at, steps, attempts)
VALUES ($1, $2, $3, 'PENDING', $4, $5, 'REAPPLIED', 0);

-- name: ReapplyAccountEpoch :execrows
UPDATE users SET account_epoch = @epoch WHERE id = @id AND account_epoch < @epoch;

-- name: ReapplyRemoteSignOut :execrows
UPDATE sessions SET revoked_at = @now::timestamptz, revoked_reason = @reason::text
WHERE user_id = @user_id AND revoked_at IS NULL AND account_epoch < @epoch;

-- name: DeviceSessionEpochForUpdate :one
SELECT session_epoch FROM devices WHERE id = $1 AND user_id = $2 FOR UPDATE;

-- name: ReapplyDeviceEpoch :exec
UPDATE devices SET session_epoch = @epoch, ringer_enabled_at = NULL WHERE id = @id;

-- name: ReapplyDeviceSessions :exec
UPDATE sessions SET revoked_at = @now::timestamptz, revoked_reason = @reason::text
WHERE device_id = @device_id AND revoked_at IS NULL AND session_epoch < @epoch;

-- name: ReapplyDeviceRemoved :exec
UPDATE devices SET revoked_at = COALESCE(revoked_at, @now::timestamptz), alarm_enabled = false, ringer_enabled_at = NULL,
                   push_token_cipher = NULL, push_token_hash = NULL
WHERE id = @id;

-- name: InsertEndedMembership :exec
INSERT INTO memberships (group_id, user_id, role, membership_epoch, share_response, share_revision, successor_consent, joined_at, removed_at)
VALUES (@group_id, @user_id, 'MEMBER', @epoch, false, 0, false, @now::timestamptz, @now::timestamptz);

-- name: ReapplyMembershipEnded :exec
UPDATE memberships SET membership_epoch = GREATEST(membership_epoch, @epoch::bigint), removed_at = COALESCE(removed_at, @now::timestamptz),
                       share_response = false
WHERE group_id = @group_id AND user_id = @user_id;

-- name: ReapplySharingOff :execrows
UPDATE memberships SET share_response = false, share_revision = GREATEST(share_revision, @epoch::bigint)
WHERE group_id = @group_id AND user_id = @user_id AND share_revision < @epoch;

-- name: ExpireOutboxAfterRestore :exec
UPDATE delivery_outbox SET status = 'dead', error_code = 'EXPIRED_AFTER_RESTORE'
WHERE status IN ('pending', 'retry', 'leased') AND expires_at <= @now::timestamptz;

-- name: ExpireEffectsAfterRestore :exec
UPDATE remote_effects SET status = 'EXPIRED', updated_at = @now::timestamptz WHERE status = 'PENDING' AND expires_at <= @now::timestamptz;
