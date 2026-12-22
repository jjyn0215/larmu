-- Accounts (service/Accounts.kt). Each statement is the Kotlin server's, column for column.

-- name: UserBySubjectForUpdate :one
SELECT * FROM users WHERE auth_subject = $1 FOR UPDATE;

-- name: UserByID :one
SELECT * FROM users WHERE id = $1;

-- name: UserByIDForUpdate :one
SELECT * FROM users WHERE id = $1 FOR UPDATE;

-- name: InsertUser :exec
INSERT INTO users (id, auth_subject, email, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                   age16_confirmed_at, age_policy_version, terms_version, privacy_version, account_epoch, event_seq, event_floor,
                   profile_revision, deletion_status, created_at, updated_at)
VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, 1, 0, 0, 1, 'ACTIVE', $13, $13);

-- name: UpdateUserOnEnroll :exec
UPDATE users SET terms_version = $2, privacy_version = $3, age16_confirmed_at = $4, age_policy_version = $5, email = $6,
                 updated_at = $7
WHERE id = $1;

-- name: SetAccountEpoch :exec
UPDATE users SET account_epoch = $2, updated_at = $3 WHERE id = $1;

-- name: UserPlan :one
SELECT plan FROM users WHERE id = $1;

-- name: UserEventSeq :one
SELECT event_seq FROM users WHERE id = $1;

-- Events.kt emit: the per-user log position, serialized by the users row lock.
-- name: NextEventSeq :one
UPDATE users SET event_seq = event_seq + 1 WHERE id = $1 AND deletion_status = 'ACTIVE' RETURNING event_seq;

-- PATCH /account/preferences: a member left out (NULL) keeps the stored value, as the Kotlin statement sets only the given ones.
-- name: UpdatePreferences :exec
UPDATE users SET ui_language = COALESCE(sqlc.narg(ui_language), ui_language),
                 format_locale = COALESCE(sqlc.narg(format_locale), format_locale),
                 display_zone_id = COALESCE(sqlc.narg(display_zone_id), display_zone_id),
                 hour_cycle = COALESCE(sqlc.narg(hour_cycle), hour_cycle),
                 profile_revision = sqlc.arg(profile_revision), updated_at = sqlc.arg(updated_at)
WHERE id = sqlc.arg(id);

-- name: UpdateDisplayName :exec
UPDATE users SET display_name = $2, profile_revision = $3, updated_at = $4 WHERE id = $1;
