-- Devices (service/Accounts.kt loginDevice, loginWeb, revokeDevice, assignPushToken).

-- name: DeviceByID :one
SELECT * FROM devices WHERE id = $1;

-- name: DeviceOfUserForUpdate :one
SELECT * FROM devices WHERE id = $1 AND user_id = $2 FOR UPDATE;

-- name: DeviceByInstallationForUpdate :one
SELECT * FROM devices WHERE user_id = $1 AND installation_id = $2 FOR UPDATE;

-- name: LiveDeviceByInstallKeyForUpdate :one
SELECT * FROM devices WHERE user_id = $1 AND platform = $2 AND install_key_hash = $3 AND revoked_at IS NULL FOR UPDATE;

-- name: CountAlarmDevices :one
SELECT count(*) FROM devices
WHERE user_id = $1 AND alarm_enabled = true AND revoked_at IS NULL
  AND (sqlc.narg(except_device)::uuid IS NULL OR id <> sqlc.narg(except_device)::uuid);

-- One live row per install key and platform (V11): the key leaves the account's other rows of that platform first.
-- name: ClearInstallKeyElsewhere :exec
UPDATE devices SET install_key_hash = NULL
WHERE user_id = $1 AND platform = $2 AND install_key_hash = $3 AND id <> $4;

-- name: InsertNativeDevice :exec
INSERT INTO devices (id, user_id, installation_id, platform, alarm_enabled, capabilities, engine_version, plan_algorithm_version,
                     tzdb_version, schema_version, app_version, os_version, session_epoch, display_name, last_seen_at, created_at,
                     updated_at, install_key_hash)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $15, $15, $16);

-- A re-login without a name keeps the stored one; installation_id and install_key_hash change only when given.
-- name: UpdateDeviceOnLogin :exec
UPDATE devices SET alarm_enabled = $2, capabilities = $3, engine_version = $4, plan_algorithm_version = $5, tzdb_version = $6,
                   schema_version = $7, app_version = $8, os_version = $9, session_epoch = $10,
                   display_name = COALESCE(sqlc.narg(display_name), display_name),
                   installation_id = COALESCE(sqlc.narg(installation_id), installation_id),
                   install_key_hash = COALESCE(sqlc.narg(install_key_hash), install_key_hash),
                   revoked_at = NULL, last_seen_at = $11, updated_at = $11
WHERE id = $1;

-- One FCM token routes to one row: another row holding it loses it (its push_environment stays, as in the Kotlin server).
-- name: ClearPushTokenElsewhere :exec
UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL WHERE push_token_hash = $1 AND id <> $2;

-- name: SetPushToken :exec
UPDATE devices SET push_token_cipher = $2, push_token_hash = $3, push_environment = $4 WHERE id = $1;

-- name: ClearPushToken :exec
UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL, push_environment = NULL WHERE id = $1;

-- Browsers whose sessions expired or ended are retired so WEB rows do not pile up (loginWeb, review M-3).
-- name: RetireEndedWebDevices :exec
-- (Columns qualified for sqlc; the Kotlin statement leaves them bare, which PostgreSQL reads the same.)
UPDATE devices SET revoked_at = $2, ringer_enabled_at = NULL, updated_at = $2
WHERE devices.user_id = $1 AND devices.platform = 'WEB' AND devices.revoked_at IS NULL AND NOT EXISTS
      (SELECT 1 FROM sessions s WHERE s.device_id = devices.id AND s.revoked_at IS NULL AND s.expires_at > $2);

-- name: InsertWebDevice :exec
INSERT INTO devices (id, user_id, installation_id, platform, alarm_enabled, capabilities, session_epoch, last_seen_at, created_at,
                     updated_at, display_name)
VALUES ($1, $2, $3, 'WEB', false, '[]', 1, $4, $4, $4, $5);

-- The account's other live browsers, latest sign-in first (replaceOldWebSessions).
-- name: OtherLiveWebDevices :many
SELECT d.id, d.display_name, d.last_seen_at, (d.ringer_enabled_at IS NOT NULL)::boolean AS ringing, max(s.created_at)::timestamptz AS signed_in
FROM devices d JOIN sessions s ON s.device_id = d.id
WHERE d.user_id = $1 AND d.platform = 'WEB' AND d.revoked_at IS NULL AND d.id <> $2 AND s.revoked_at IS NULL AND s.expires_at > $3
GROUP BY d.id ORDER BY signed_in DESC, d.id;

-- name: UpdateDeviceOnRevoke :exec
UPDATE devices SET session_epoch = $2, updated_at = $3, ringer_enabled_at = NULL,
                   revoked_at = CASE WHEN sqlc.arg(remove)::boolean THEN $3 ELSE revoked_at END,
                   alarm_enabled = CASE WHEN sqlc.arg(remove)::boolean THEN false ELSE alarm_enabled END
WHERE id = $1;

-- The Kotlin server reads these without an order (revokeSessions ALL); so does this one.
-- name: LiveDeviceIDsOfUser :many
SELECT id FROM devices WHERE user_id = $1 AND revoked_at IS NULL;

-- name: TouchDevice :exec
UPDATE devices SET last_seen_at = $2 WHERE id = $1;

-- PATCH /devices/{id}, POST /devices/{id}/resync (updateDevice, resync).
-- name: LiveDeviceOfUserForUpdate :one
SELECT * FROM devices WHERE id = $1 AND user_id = $2 AND revoked_at IS NULL FOR UPDATE;

-- PUT /devices/{id}/ringer (setRinger): the row by id alone, as there (the caller checked it is one of the user's live devices).
-- name: LiveDeviceForUpdate :one
SELECT * FROM devices WHERE id = $1 AND revoked_at IS NULL FOR UPDATE;

-- Accounts.kt liveDevices: the user's devices not revoked, without an order, as there; browsers are kept by liveWebDeviceIDs.
-- name: UnrevokedDevicesOfUser :many
SELECT * FROM devices WHERE user_id = $1 AND revoked_at IS NULL;

-- name: LiveWebDeviceIDsOfUser :many
SELECT DISTINCT s.device_id FROM sessions s JOIN devices d ON d.id = s.device_id
WHERE d.user_id = $1 AND d.platform = 'WEB' AND s.revoked_at IS NULL AND s.expires_at > $2;

-- PATCH /devices/{id}: a member left out (NULL) keeps the stored value; the Kotlin statement sets only the given columns.
-- name: UpdateDeviceFields :exec
UPDATE devices SET alarm_enabled = COALESCE(sqlc.narg(alarm_enabled), alarm_enabled),
                   capabilities = COALESCE(sqlc.narg(capabilities), capabilities),
                   engine_version = COALESCE(sqlc.narg(engine_version), engine_version),
                   plan_algorithm_version = COALESCE(sqlc.narg(plan_algorithm_version), plan_algorithm_version),
                   tzdb_version = COALESCE(sqlc.narg(tzdb_version), tzdb_version),
                   schema_version = COALESCE(sqlc.narg(schema_version), schema_version),
                   app_version = COALESCE(sqlc.narg(app_version), app_version),
                   os_version = COALESCE(sqlc.narg(os_version), os_version),
                   display_name = COALESCE(sqlc.narg(display_name), display_name),
                   updated_at = sqlc.arg(updated_at)
WHERE id = sqlc.arg(id);

-- name: SetRinger :exec
UPDATE devices SET ringer_enabled_at = $2, updated_at = $3 WHERE id = $1;
