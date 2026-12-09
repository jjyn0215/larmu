-- web-qr (user decision 2026-12-09): a browser signs in by QR like a PC. Its pairing row is platform WEB: installation_id is the
-- web device row's future installation ID ('web-' + random, as POST /sessions/web makes), registration the browser's request
-- (WebPairingCreate as JSON), alarm_enabled always false once approved. Nothing else of the table changes.
ALTER TABLE device_pairings DROP CONSTRAINT device_pairings_platform_check;
ALTER TABLE device_pairings ADD CONSTRAINT device_pairings_platform_check CHECK (platform IN ('DESKTOP', 'WEB'));
