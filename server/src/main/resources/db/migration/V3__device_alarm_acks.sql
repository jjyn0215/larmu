-- G1 apply evidence per device session (S1-a review, 2026-10-22). Written on definition ACKs and apply reports, kept
-- independently of the 30-day sync_events retention. Rows of an older session (re-login, logout) are ignored by comparing
-- session_epoch with devices.session_epoch when read, and replaced by the next write of the new session.
CREATE TABLE device_alarm_acks (
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    alarm_id UUID NOT NULL REFERENCES alarms(id) ON DELETE CASCADE,
    session_epoch BIGINT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('RECEIVED', 'APPLIED', 'UNSUPPORTED', 'STALE', 'FAILED')),
    revision BIGINT NOT NULL CHECK (revision > 0),
    applied_revision BIGINT CHECK (applied_revision > 0),
    at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (device_id, alarm_id)
);
CREATE INDEX device_alarm_acks_alarm ON device_alarm_acks(alarm_id);
