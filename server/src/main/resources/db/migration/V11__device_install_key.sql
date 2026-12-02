-- Same app reinstalled on the same phone (2026-12-02, devices cleanup): the client sends an install key (app-scoped, survives
-- a reinstall or a data clear of the same app on the same phone, not a factory reset). The server keeps only
-- HMAC(install-key-v1, userId:key), so the value links nothing across accounts. A new installation whose key matches a live
-- row of the same account and platform takes that row over instead of adding one more device (the old installation is gone:
-- one install of a package per Android user). NULL for rows registered before and for clients that do not send it.
ALTER TABLE devices ADD COLUMN install_key_hash TEXT;
-- One live row per account, platform and key: the server clears the key from the other rows before it sets it on one.
CREATE UNIQUE INDEX devices_user_install_key ON devices (user_id, platform, install_key_hash) WHERE install_key_hash IS NOT NULL AND revoked_at IS NULL;
