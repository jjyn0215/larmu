CREATE TABLE outbox (
    event_id UUID PRIMARY KEY,
    state TEXT NOT NULL DEFAULT 'pending' CHECK (state IN ('pending','leased','retry','sent','dead')),
    payload JSONB NOT NULL,
    lease_until TIMESTAMPTZ,
    lease_owner TEXT,
    attempt INTEGER NOT NULL DEFAULT 0 CHECK (attempt >= 0),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX outbox_due ON outbox(next_attempt_at) WHERE state IN ('pending','retry','leased');
CREATE FUNCTION notify_outbox() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN PERFORM pg_notify('alarm_outbox', 'due'); RETURN NEW; END;
$$;
CREATE TRIGGER outbox_insert AFTER INSERT ON outbox FOR EACH ROW EXECUTE FUNCTION notify_outbox();
