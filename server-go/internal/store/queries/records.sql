-- Security audit, the revocation journal and idempotency receipts (service/Core.kt audit, idempotent; Rights.kt journal).

-- name: InsertAudit :exec
INSERT INTO audit_events (at, request_id, action, actor_ref, target_type, target_ref, result) VALUES ($1, $2, $3, $4, $5, $6, $7);

-- name: InsertJournal :exec
INSERT INTO revocation_journal (kind, user_id, subject_id, detail, epoch, at) VALUES ($1, $2, $3, $4, $5, $6);

-- name: InsertReceipt :execrows
INSERT INTO action_receipts (user_id, idem_key, request_hash, created_at) VALUES ($1, $2, $3, $4) ON CONFLICT DO NOTHING;

-- name: ReceiptOf :one
SELECT * FROM action_receipts WHERE user_id = $1 AND idem_key = $2;

-- name: CompleteReceipt :exec
UPDATE action_receipts SET response_status = $3, response_body = $4 WHERE user_id = $1 AND idem_key = $2;
