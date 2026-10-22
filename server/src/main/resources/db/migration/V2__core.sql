-- M3 core schema (PRD 7.1). The M0 skeleton queue never held product data; it is replaced by delivery_outbox.
DROP TRIGGER IF EXISTS outbox_insert ON outbox;
DROP FUNCTION IF EXISTS notify_outbox();
DROP TABLE IF EXISTS outbox;

CREATE TABLE users (
    id UUID PRIMARY KEY,
    auth_subject TEXT UNIQUE,
    email TEXT,
    display_name TEXT,
    ui_language TEXT NOT NULL,
    format_locale TEXT NOT NULL,
    display_zone_id TEXT NOT NULL,
    hour_cycle TEXT NOT NULL CHECK (hour_cycle IN ('H12', 'H23')),
    -- 16+ self-confirmation only: no birth date / age / ID document is ever stored (PRD 5.3, FR-026).
    age16_confirmed_at TIMESTAMPTZ NOT NULL,
    age_policy_version TEXT NOT NULL,
    terms_version TEXT NOT NULL,
    privacy_version TEXT NOT NULL,
    account_epoch BIGINT NOT NULL DEFAULT 1,
    event_seq BIGINT NOT NULL DEFAULT 0,
    event_floor BIGINT NOT NULL DEFAULT 0,
    profile_revision BIGINT NOT NULL DEFAULT 1,
    deletion_status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (deletion_status IN ('ACTIVE', 'PENDING', 'DELETED')),
    deletion_requested_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK (deletion_status = 'DELETED' OR auth_subject IS NOT NULL)
);

CREATE TABLE devices (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    installation_id TEXT NOT NULL,
    platform TEXT NOT NULL CHECK (platform IN ('ANDROID', 'IOS', 'DESKTOP', 'WEB')),
    alarm_enabled BOOLEAN NOT NULL,
    capabilities TEXT NOT NULL DEFAULT '[]',
    engine_version TEXT,
    plan_algorithm_version INTEGER,
    tzdb_version TEXT,
    schema_version INTEGER,
    app_version TEXT,
    os_version TEXT,
    session_epoch BIGINT NOT NULL DEFAULT 0,
    push_token_cipher BYTEA,
    push_token_hash TEXT,
    push_environment TEXT,
    last_seen_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (user_id, installation_id),
    CHECK (platform <> 'WEB' OR alarm_enabled = false),
    CHECK (revoked_at IS NULL OR alarm_enabled = false),
    CHECK ((push_token_cipher IS NULL) = (push_token_hash IS NULL))
);
-- One FCM token routes to exactly one device row (no cross-account delivery, PRD 8 기기 신뢰).
CREATE UNIQUE INDEX devices_push_token ON devices(push_token_hash) WHERE push_token_hash IS NOT NULL;
CREATE INDEX devices_user ON devices(user_id);

CREATE TABLE sessions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    device_id UUID NOT NULL REFERENCES devices(id),
    kind TEXT NOT NULL CHECK (kind IN ('NATIVE', 'WEB')),
    token_hash TEXT NOT NULL UNIQUE,
    session_epoch BIGINT NOT NULL,
    account_epoch BIGINT NOT NULL,
    reauth_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    last_used_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ
);
CREATE INDEX sessions_device ON sessions(device_id);
CREATE INDEX sessions_user ON sessions(user_id);

CREATE TABLE groups (
    id UUID PRIMARY KEY,
    name TEXT NOT NULL CHECK (char_length(name) BETWEEN 1 AND 60),
    revision BIGINT NOT NULL DEFAULT 1,
    archived_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE memberships (
    group_id UUID NOT NULL REFERENCES groups(id),
    user_id UUID NOT NULL REFERENCES users(id),
    role TEXT NOT NULL CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER')),
    membership_epoch BIGINT NOT NULL,
    share_response BOOLEAN NOT NULL DEFAULT false,
    share_revision BIGINT NOT NULL DEFAULT 0,
    successor_consent BOOLEAN NOT NULL DEFAULT false,
    joined_at TIMESTAMPTZ NOT NULL,
    removed_at TIMESTAMPTZ,
    PRIMARY KEY (group_id, user_id)
);
-- Exactly one active Owner per group; ownership changes are a single transaction (PRD 7.1 Group).
CREATE UNIQUE INDEX memberships_one_owner ON memberships(group_id) WHERE role = 'OWNER' AND removed_at IS NULL;
CREATE INDEX memberships_user ON memberships(user_id) WHERE removed_at IS NULL;

CREATE TABLE invites (
    id UUID PRIMARY KEY,
    group_id UUID NOT NULL REFERENCES groups(id),
    code_hmac TEXT NOT NULL UNIQUE,
    creator_id UUID,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    max_uses INTEGER NOT NULL CHECK (max_uses BETWEEN 1 AND 20),
    used_count INTEGER NOT NULL DEFAULT 0 CHECK (used_count >= 0 AND used_count <= max_uses),
    revoked_at TIMESTAMPTZ,
    CHECK (expires_at > created_at AND expires_at <= created_at + INTERVAL '7 days')
);
CREATE INDEX invites_group ON invites(group_id);

CREATE TABLE alarms (
    id UUID PRIMARY KEY,
    scope TEXT NOT NULL CHECK (scope IN ('PERSONAL', 'GROUP')),
    owner_user_id UUID REFERENCES users(id),
    group_id UUID REFERENCES groups(id),
    title TEXT NOT NULL CHECK (char_length(title) BETWEEN 1 AND 80),
    revision BIGINT NOT NULL CHECK (revision > 0),
    schedule_version BIGINT NOT NULL CHECK (schedule_version > 0),
    effective_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK ((scope = 'PERSONAL' AND owner_user_id IS NOT NULL AND group_id IS NULL)
        OR (scope = 'GROUP' AND group_id IS NOT NULL AND owner_user_id IS NULL))
);
CREATE INDEX alarms_owner ON alarms(owner_user_id) WHERE owner_user_id IS NOT NULL;
CREATE INDEX alarms_group ON alarms(group_id) WHERE group_id IS NOT NULL;

-- Every schedule version is kept while it can own an open occurrence (started ones keep their version, PRD 6.3).
CREATE TABLE alarm_versions (
    alarm_id UUID NOT NULL REFERENCES alarms(id) ON DELETE CASCADE,
    version BIGINT NOT NULL CHECK (version > 0),
    effective_at TIMESTAMPTZ NOT NULL,
    local_time TEXT NOT NULL CHECK (local_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    weekdays INTEGER NOT NULL CHECK (weekdays BETWEEN 0 AND 127),
    zone_id TEXT NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE,
    enabled BOOLEAN NOT NULL,
    PRIMARY KEY (alarm_id, version)
);

CREATE TABLE participations (
    alarm_id UUID NOT NULL REFERENCES alarms(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id),
    opted_in BOOLEAN NOT NULL,
    revision BIGINT NOT NULL,
    membership_epoch BIGINT,
    snooze_minutes INTEGER NOT NULL CHECK (snooze_minutes IN (5, 10, 15)),
    dismiss_scope TEXT NOT NULL CHECK (dismiss_scope IN ('SELF_DEVICES', 'CONSENTED_GROUP')),
    snooze_scope TEXT NOT NULL CHECK (snooze_scope IN ('SELF_DEVICES', 'CONSENTED_GROUP')),
    allow_remote_dismiss BOOLEAN NOT NULL DEFAULT false,
    allow_remote_snooze BOOLEAN NOT NULL DEFAULT false,
    dismiss_consent_epoch BIGINT NOT NULL DEFAULT 0,
    snooze_consent_epoch BIGINT NOT NULL DEFAULT 0,
    consent_changed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (alarm_id, user_id),
    -- GROUP scope requires the sender's own consent for that action (PRD 7.1 Participation).
    CHECK (dismiss_scope = 'SELF_DEVICES' OR allow_remote_dismiss),
    CHECK (snooze_scope = 'SELF_DEVICES' OR allow_remote_snooze)
);
CREATE INDEX participations_user ON participations(user_id);

CREATE TABLE device_alarm_bindings (
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    alarm_id UUID NOT NULL REFERENCES alarms(id) ON DELETE CASCADE,
    enabled BOOLEAN NOT NULL,
    revision BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (device_id, alarm_id)
);

-- Deterministic IDs from shared planning; rows exist only once something referenced the occurrence.
CREATE TABLE occurrences (
    id UUID PRIMARY KEY,
    alarm_id UUID NOT NULL REFERENCES alarms(id) ON DELETE CASCADE,
    schedule_version BIGINT NOT NULL,
    planned_at TIMESTAMPTZ NOT NULL,
    local_date DATE NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX occurrences_alarm_planned ON occurrences(alarm_id, planned_at);

CREATE TABLE member_states (
    occurrence_id UUID NOT NULL REFERENCES occurrences(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id),
    own_kind TEXT NOT NULL CHECK (own_kind IN ('NONE', 'SNOOZED', 'DISMISSED')),
    own_snooze_until TIMESTAMPTZ,
    own_snooze_count INTEGER NOT NULL DEFAULT 0 CHECK (own_snooze_count BETWEEN 0 AND 3),
    revision BIGINT NOT NULL DEFAULT 0,
    action_at TIMESTAMPTZ,
    last_action_id UUID,
    received_at TIMESTAMPTZ,
    membership_epoch BIGINT,
    PRIMARY KEY (occurrence_id, user_id)
);
CREATE INDEX member_states_user ON member_states(user_id);

-- MemberActionGate: server-accepted counts, never refunded. The CHECKs are the last line of NFR-004.
CREATE TABLE member_action_gates (
    occurrence_id UUID NOT NULL REFERENCES occurrences(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id),
    action_revision BIGINT NOT NULL DEFAULT 0,
    snooze_count INTEGER NOT NULL DEFAULT 0 CHECK (snooze_count BETWEEN 0 AND 3),
    remote_snooze_count INTEGER NOT NULL DEFAULT 0 CHECK (remote_snooze_count BETWEEN 0 AND 2 AND remote_snooze_count <= snooze_count),
    PRIMARY KEY (occurrence_id, user_id)
);

CREATE TABLE remote_snooze_cooldowns (
    occurrence_id UUID NOT NULL,
    user_id UUID NOT NULL,
    actor_id UUID NOT NULL,
    last_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (occurrence_id, user_id, actor_id),
    FOREIGN KEY (occurrence_id, user_id) REFERENCES member_action_gates(occurrence_id, user_id) ON DELETE CASCADE
);

CREATE TABLE remote_effects (
    id UUID PRIMARY KEY,
    origin_action_id UUID NOT NULL,
    actor_id UUID,
    visible_actor_id UUID,
    target_user_id UUID NOT NULL REFERENCES users(id),
    occurrence_id UUID NOT NULL REFERENCES occurrences(id) ON DELETE CASCADE,
    alarm_id UUID NOT NULL,
    type TEXT NOT NULL CHECK (type IN ('DISMISS', 'SNOOZE')),
    target_consent_epoch BIGINT NOT NULL,
    target_action_revision BIGINT,
    membership_epoch BIGINT,
    snooze_until TIMESTAMPTZ,
    snooze_count INTEGER,
    remote_snooze_count INTEGER,
    ringing_cycle_id TEXT,
    expires_at TIMESTAMPTZ NOT NULL,
    effect_revision BIGINT NOT NULL DEFAULT 1,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'APPLIED', 'PARTIAL', 'REVOKED', 'EXPIRED')),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE (origin_action_id, target_user_id, type)
);
CREATE INDEX remote_effects_target ON remote_effects(target_user_id, status);
CREATE INDEX remote_effects_occurrence ON remote_effects(occurrence_id);

CREATE TABLE effect_applications (
    effect_id UUID NOT NULL REFERENCES remote_effects(id) ON DELETE CASCADE,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    consent_epoch BIGINT NOT NULL,
    result TEXT NOT NULL,
    applied_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (effect_id, device_id)
);

CREATE TABLE device_executions (
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    occurrence_id UUID NOT NULL REFERENCES occurrences(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    status TEXT NOT NULL,
    started_at TIMESTAMPTZ,
    stopped_at TIMESTAMPTZ,
    reason TEXT,
    applied_revision BIGINT,
    execution_seq BIGINT NOT NULL,
    ringing_cycle_id TEXT,
    reported_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (device_id, occurrence_id)
);
CREATE INDEX device_executions_occurrence ON device_executions(occurrence_id, user_id);

CREATE TABLE action_receipts (
    user_id UUID NOT NULL,
    idem_key TEXT NOT NULL,
    request_hash TEXT NOT NULL,
    response_status INTEGER,
    response_body TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, idem_key)
);
CREATE INDEX action_receipts_created ON action_receipts(created_at);

-- Durable per-user event log; the payload is the recipient's own projection (PRD 6.4, 7.3).
CREATE TABLE sync_events (
    user_id UUID NOT NULL,
    event_seq BIGINT NOT NULL,
    event_id UUID NOT NULL UNIQUE,
    type TEXT NOT NULL,
    channel TEXT NOT NULL CHECK (channel IN ('STATE', 'COMMAND')),
    aggregate_id UUID NOT NULL,
    aggregate_revision BIGINT NOT NULL,
    group_id UUID,
    membership_epoch BIGINT,
    closes_membership BOOLEAN NOT NULL DEFAULT false,
    occurrence_id UUID,
    effect_id UUID,
    origin_action_id UUID,
    source TEXT,
    target_consent_epoch BIGINT,
    issued_at TIMESTAMPTZ NOT NULL,
    effective_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    payload TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, event_seq)
);
CREATE INDEX sync_events_created ON sync_events(created_at);

CREATE TABLE delivery_outbox (
    id BIGSERIAL PRIMARY KEY,
    event_id UUID NOT NULL,
    user_id UUID NOT NULL,
    event_seq BIGINT NOT NULL,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    effect_id UUID,
    priority TEXT NOT NULL CHECK (priority IN ('NORMAL', 'HIGH')),
    session_epoch BIGINT NOT NULL,
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'leased', 'retry', 'sent', 'dead')),
    lease_owner TEXT,
    lease_until TIMESTAMPTZ,
    attempt INTEGER NOT NULL DEFAULT 0 CHECK (attempt >= 0),
    next_attempt_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    sent_at TIMESTAMPTZ,
    error_code TEXT,
    payload_bytes INTEGER,
    downgraded BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (event_id, device_id),
    FOREIGN KEY (user_id, event_seq) REFERENCES sync_events(user_id, event_seq) ON DELETE CASCADE,
    CHECK (status <> 'leased' OR (lease_owner IS NOT NULL AND lease_until IS NOT NULL))
);
CREATE INDEX delivery_outbox_due ON delivery_outbox(next_attempt_at) WHERE status IN ('pending', 'retry');
CREATE INDEX delivery_outbox_lease ON delivery_outbox(lease_until) WHERE status = 'leased';
CREATE INDEX delivery_outbox_created ON delivery_outbox(created_at);

CREATE TABLE delivery_acks (
    event_id UUID NOT NULL,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    status TEXT NOT NULL,
    applied_revision BIGINT,
    reason TEXT,
    received_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (event_id, device_id)
);

CREATE TABLE imports (
    user_id UUID NOT NULL REFERENCES users(id),
    import_id UUID NOT NULL,
    local_alarm_id TEXT NOT NULL,
    alarm_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, import_id, local_alarm_id)
);

CREATE TABLE export_jobs (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'READY', 'EXPIRED', 'FAILED')),
    requested_at TIMESTAMPTZ NOT NULL,
    ready_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    result TEXT
);

CREATE TABLE deletion_jobs (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    auth_subject TEXT,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    status_token_hash TEXT NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    steps TEXT NOT NULL DEFAULT '',
    attempts INTEGER NOT NULL DEFAULT 0,
    last_error TEXT
);

-- Revocation journal (PRD 6.7 외부 철회 원장): exported to a sink outside the DB and re-applied after a restore.
CREATE TABLE revocation_journal (
    seq BIGSERIAL PRIMARY KEY,
    kind TEXT NOT NULL CHECK (kind IN ('ACCOUNT_DELETED', 'ACCOUNT_SESSIONS_REVOKED', 'SESSION_REVOKED', 'DEVICE_REVOKED',
        'MEMBERSHIP_ENDED', 'CONSENT_REVOKED', 'SHARING_OFF')),
    user_id UUID NOT NULL,
    subject_id TEXT,
    detail TEXT,
    epoch BIGINT,
    at TIMESTAMPTZ NOT NULL,
    exported_at TIMESTAMPTZ
);
CREATE INDEX revocation_journal_unexported ON revocation_journal(seq) WHERE exported_at IS NULL;

-- Security audit with keyed, truncated references only (no raw IDs/emails/tokens), 90 days (PRD 5.3, NFR-009).
CREATE TABLE audit_events (
    id BIGSERIAL PRIMARY KEY,
    at TIMESTAMPTZ NOT NULL,
    request_id TEXT,
    action TEXT NOT NULL,
    actor_ref TEXT,
    target_type TEXT,
    target_ref TEXT,
    result TEXT NOT NULL
);
CREATE INDEX audit_events_at ON audit_events(at);

-- Commit-time wake-ups only; payloads carry no personal data (PRD 6.2 NOTIFY).
CREATE FUNCTION notify_delivery() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN PERFORM pg_notify('alarm_outbox', 'due'); RETURN NULL; END;
$$;
CREATE TRIGGER delivery_outbox_notify AFTER INSERT ON delivery_outbox FOR EACH STATEMENT EXECUTE FUNCTION notify_delivery();

CREATE FUNCTION notify_sync() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN PERFORM pg_notify('alarm_sync', (hashtext(NEW.user_id::text) & 63)::text); RETURN NULL; END;
$$;
CREATE TRIGGER sync_events_notify AFTER INSERT ON sync_events FOR EACH ROW EXECUTE FUNCTION notify_sync();
