-- S1-d5 (docs/s1-verification.md 14.11): every explicit end of a session keeps why, so its next request is 401 SESSION_REVOKED
-- + reason and a client never renews it silently (I2 review: a native session revoked while the device missed the push would
-- otherwise come back through a background renewal). Only the allowed values grow; every existing row passes (NULL or
-- REPLACED_BY_NEW_WEB_SESSION). The same installation's newer login still revokes without a reason (renewable 401).
ALTER TABLE sessions DROP CONSTRAINT sessions_revoked_reason_check;
ALTER TABLE sessions ADD CONSTRAINT sessions_revoked_reason_check
    CHECK (revoked_reason IN ('REPLACED_BY_NEW_WEB_SESSION', 'SIGNED_OUT', 'REMOTE_SIGN_OUT', 'DEVICE_REMOVED', 'ACCOUNT_DELETED'));
