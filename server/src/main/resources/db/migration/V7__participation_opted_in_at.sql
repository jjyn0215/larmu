-- S1-d9 follow-up (docs/s1-verification.md 14.14, user decision 2026-11-29): when a member last opted in to a group alarm in the
-- current membership period. Occurrences planned before it are not theirs to ring, late-ring or count as missed. Set on an opt-in,
-- cleared on an opt-out; every existing row starts without one (NULL = no bound, the behaviour so far). Additive only.
ALTER TABLE participations ADD COLUMN opted_in_at TIMESTAMPTZ;
