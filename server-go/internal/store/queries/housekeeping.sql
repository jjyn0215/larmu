-- Housekeeping (G6 3, Housekeeping.kt runOnce): retention, the revocation journal's export, the legacy receipt seal, the
-- pairings' expiry. The statements are Kotlin's, batch limits included (the subqueries' aliases only satisfy sqlc's parser).

-- name: HousekeepExpireEffects :execrows
UPDATE remote_effects SET status = 'EXPIRED', updated_at = $1 WHERE status = 'PENDING' AND expires_at <= $1;

-- name: HousekeepReceipts :execrows
DELETE FROM action_receipts WHERE ctid IN (SELECT r.ctid FROM action_receipts r WHERE r.created_at < $1 LIMIT 5000);

-- name: HousekeepEvents :execrows
WITH del AS (
    DELETE FROM sync_events WHERE (user_id, event_seq) IN
        (SELECT e.user_id, e.event_seq FROM sync_events e WHERE e.created_at < $1 ORDER BY e.created_at, e.event_seq LIMIT 5000)
    RETURNING user_id, event_seq)
UPDATE users u SET event_floor = GREATEST(u.event_floor, d.mx)
FROM (SELECT user_id, max(event_seq) AS mx FROM del GROUP BY user_id) d WHERE u.id = d.user_id;

-- name: HousekeepOutbox :execrows
DELETE FROM delivery_outbox WHERE ctid IN (SELECT o.ctid FROM delivery_outbox o WHERE o.status IN ('sent','dead') AND o.created_at < $1 LIMIT 5000);

-- name: HousekeepOccurrences :execrows
DELETE FROM occurrences WHERE ctid IN (SELECT o.ctid FROM occurrences o WHERE o.expires_at < $1 LIMIT 2000);

-- name: HousekeepAudit :execrows
DELETE FROM audit_events WHERE ctid IN (SELECT a.ctid FROM audit_events a WHERE a.at < $1 LIMIT 5000);

-- name: HousekeepRefreshAnswers :execrows
UPDATE sessions SET rotated_grant = NULL WHERE rotated_grant IS NOT NULL AND revoked_at < $1;

-- name: HousekeepJournal :execrows
DELETE FROM revocation_journal WHERE exported_at IS NOT NULL AND at < $1;

-- name: HousekeepDeliveryAcks :execrows
DELETE FROM delivery_acks WHERE ctid IN (SELECT a.ctid FROM delivery_acks a WHERE a.received_at < $1 LIMIT 5000);

-- name: HousekeepImports :execrows
DELETE FROM imports WHERE ctid IN (SELECT i.ctid FROM imports i WHERE i.created_at < $1 LIMIT 5000);

-- name: HousekeepExportJobs :execrows
DELETE FROM export_jobs WHERE status IN ('EXPIRED', 'FAILED') AND requested_at < $1;

-- name: HousekeepDeletionJobs :execrows
DELETE FROM deletion_jobs WHERE status = 'COMPLETED' AND completed_at < $1;

-- name: HousekeepInactiveDevices :execrows
UPDATE devices SET alarm_enabled = false, push_token_cipher = NULL, push_token_hash = NULL, updated_at = $1
WHERE revoked_at IS NULL AND alarm_enabled AND last_seen_at < $2;

-- name: HousekeepWebRingers :execrows
UPDATE devices SET ringer_enabled_at = NULL, updated_at = $1 WHERE ringer_enabled_at IS NOT NULL AND NOT EXISTS
    (SELECT 1 FROM sessions s WHERE s.device_id = devices.id AND s.revoked_at IS NULL AND s.expires_at > $1);

-- name: HousekeepRevokedTokens :execrows
UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL WHERE revoked_at < $1 AND push_token_hash IS NOT NULL;

-- name: EndedBrowsers :many
-- A browser row ended when its last session did (revoked or expired), else at its revocation, else at its creation.
SELECT d.id FROM devices d WHERE d.platform = 'WEB'
    AND COALESCE((SELECT max(LEAST(s.revoked_at, s.expires_at)) FROM sessions s WHERE s.device_id = d.id), d.revoked_at, d.created_at) < $1
LIMIT 1000;

-- name: DeleteSessionsOfDevices :exec
DELETE FROM sessions WHERE device_id = ANY(@ids::uuid[]);

-- name: DeleteDevicesByID :execrows
DELETE FROM devices WHERE id = ANY(@ids::uuid[]);

-- name: UnexportedJournalForUpdate :many
SELECT * FROM revocation_journal WHERE exported_at IS NULL ORDER BY seq LIMIT $1 FOR UPDATE;

-- name: MarkJournalExported :exec
UPDATE revocation_journal SET exported_at = $2 WHERE seq = $1;

-- name: LegacyReceiptsForUpdate :many
SELECT user_id, idem_key, response_body FROM action_receipts WHERE response_body ~ @pattern::text LIMIT @max FOR UPDATE SKIP LOCKED;

-- name: SetReceiptBody :exec
UPDATE action_receipts SET response_body = $3 WHERE user_id = $1 AND idem_key = $2;

-- name: DuePairingsForUpdate :many
SELECT id, status, approver_user_id FROM device_pairings WHERE status IN ('PENDING', 'SCANNED', 'APPROVED') AND expires_at <= $1
ORDER BY expires_at LIMIT $2 FOR UPDATE SKIP LOCKED;

-- name: ExpirePairing :exec
UPDATE device_pairings SET status = 'EXPIRED', closed_reason = $2, closed_at = $3 WHERE id = $1 AND status = $2;

-- name: DeleteOldPairings :execrows
DELETE FROM device_pairings WHERE ctid IN (SELECT p.ctid FROM device_pairings p WHERE p.created_at < $1 LIMIT 5000);
