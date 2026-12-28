-- Groups, memberships, invites (service/Groups.kt, Core.kt membership helpers). Statements without ORDER BY return rows in
-- the database's order, as the Kotlin server's Exposed queries do.

-- name: MembershipOf :one
SELECT * FROM memberships WHERE group_id = $1 AND user_id = $2;

-- name: MembershipOfForUpdate :one
SELECT * FROM memberships WHERE group_id = $1 AND user_id = $2 FOR UPDATE;

-- name: CountActiveGroupsOfUser :one
SELECT count(*) FROM memberships WHERE user_id = $1 AND removed_at IS NULL;

-- name: InsertGroup :exec
INSERT INTO groups (id, name, color, revision, created_at, updated_at) VALUES ($1, $2, $3, 1, $4, $4);

-- name: InsertMembership :exec
INSERT INTO memberships (group_id, user_id, role, membership_epoch, share_response, share_revision, successor_consent, joined_at)
VALUES ($1, $2, $3, 1, false, 0, false, $4);

-- Rejoin (Groups.kt accept): a new epoch, sharing OFF one revision up, no inherited role or succession consent.
-- name: RejoinMembership :exec
UPDATE memberships SET role = 'MEMBER', membership_epoch = $3, share_response = false, share_revision = $4,
                       successor_consent = false, joined_at = $5, removed_at = NULL
WHERE group_id = $1 AND user_id = $2;

-- name: UserDisplayNames :many
SELECT id, display_name FROM users WHERE id = ANY(sqlc.arg(ids)::uuid[]);

-- name: UserNameAndStatus :one
SELECT display_name, deletion_status FROM users WHERE id = $1;

-- name: UpdateGroup :exec
UPDATE groups SET name = $2, revision = $3, updated_at = $4, color = COALESCE(sqlc.narg(color)::smallint, color) WHERE id = $1;

-- name: SetGroupRevision :exec
UPDATE groups SET revision = $2, updated_at = $3 WHERE id = $1;

-- name: SetOwnerChange :exec
UPDATE groups SET owner_changed_at = $2, owner_change_reason = $3, previous_owner_id = $4 WHERE id = $1;

-- name: ArchiveGroup :exec
UPDATE groups SET archived_at = $2, updated_at = $2 WHERE id = $1;

-- name: RevokeGroupInvites :exec
UPDATE invites SET revoked_at = $2 WHERE group_id = $1 AND revoked_at IS NULL;

-- name: SetMemberRole :exec
UPDATE memberships SET role = $3 WHERE group_id = $1 AND user_id = $2;

-- name: SetSuccessorConsent :exec
UPDATE memberships SET successor_consent = $3 WHERE group_id = $1 AND user_id = $2;

-- name: SetSharing :exec
UPDATE memberships SET share_response = $3, share_revision = $4 WHERE group_id = $1 AND user_id = $2;

-- Ends a membership period (Groups.kt endMembership): an Owner leaves as a Member.
-- name: EndMembership :exec
UPDATE memberships SET removed_at = $3, membership_epoch = $4, share_response = false, share_revision = $5, successor_consent = false,
                       role = CASE WHEN role = 'OWNER' THEN 'MEMBER' ELSE role END
WHERE group_id = $1 AND user_id = $2;

-- name: AliveAlarmsOfGroup :many
SELECT * FROM alarms WHERE group_id = $1 AND deleted_at IS NULL;

-- name: AlarmsOfGroup :many
SELECT * FROM alarms WHERE group_id = $1;

-- name: InsertInvite :exec
INSERT INTO invites (id, group_id, code_hmac, creator_id, created_at, expires_at, max_uses, used_count)
VALUES ($1, $2, $3, $4, $5, $6, $7, 0);

-- name: InviteByIDForUpdate :one
SELECT * FROM invites WHERE id = $1 FOR UPDATE;

-- name: InviteByCode :one
SELECT * FROM invites WHERE code_hmac = $1;

-- name: RevokeInvite :exec
UPDATE invites SET revoked_at = $2 WHERE id = $1;

-- Invites created within the longest TTL, newest first, at most 100 (Groups.kt listInvites).
-- name: RecentInvites :many
SELECT * FROM invites WHERE group_id = $1 AND created_at > $2 ORDER BY created_at DESC LIMIT 100;

-- name: ConsumeInvite :execrows
UPDATE invites SET used_count = used_count + 1 WHERE id = $1 AND used_count < max_uses AND revoked_at IS NULL AND expires_at > $2;

-- The other current members as automatic succession sees them (Groups.kt successorFor).
-- name: SuccessionCandidates :many
SELECT m.user_id, m.role, m.joined_at, (u.deletion_status <> 'ACTIVE')::boolean AS leaving,
       (s.last_seen IS NOT NULL)::boolean AS seen, COALESCE(s.last_seen, 'epoch')::timestamptz AS last_seen
FROM memberships m JOIN users u ON u.id = m.user_id
     CROSS JOIN LATERAL (SELECT max(d.last_seen_at) AS last_seen FROM devices d WHERE d.user_id = m.user_id) s
WHERE m.group_id = $1 AND m.removed_at IS NULL AND m.user_id <> $2;

-- name: DeleteAlarmsOfGroup :exec
DELETE FROM alarms WHERE group_id = $1;

-- name: DeleteInvitesOfGroup :exec
DELETE FROM invites WHERE group_id = $1;

-- name: DeleteMembershipsOfGroup :exec
DELETE FROM memberships WHERE group_id = $1;

-- name: DeleteGroup :exec
DELETE FROM groups WHERE id = $1;
