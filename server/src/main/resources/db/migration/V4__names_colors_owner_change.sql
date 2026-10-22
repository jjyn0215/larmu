-- S1-b (m4-api-gap G3·D2·D5·G9b, 2026-10-22): one bundle of nullable columns; no table rewrite, no new lock pattern.
-- Rows written before V4 keep NULL wherever the value is unknown (clients fall back: platform/OS as the device name,
-- a groupId-hashed orb color, "언제" only in the 409 comparison, an owner banner without a reason).

-- G3: human-readable device name (model), 1..40 characters as validated by the API (code points = char_length in UTF8).
ALTER TABLE devices ADD COLUMN display_name TEXT CHECK (char_length(display_name) BETWEEN 1 AND 40);

-- D2: group orb color index 0..5, chosen by the creator or a manager.
ALTER TABLE groups ADD COLUMN color SMALLINT CHECK (color BETWEEN 0 AND 5);

-- G9b: why the current Owner got the group, for the "you are the Owner now" banner. previous_owner_id has no FK, like
-- alarms.created_by and invites.creator_id (no extra KEY SHARE locks on users rows); the purge clears it.
ALTER TABLE groups ADD COLUMN owner_changed_at TIMESTAMPTZ;
ALTER TABLE groups ADD COLUMN owner_change_reason TEXT CHECK (owner_change_reason IN ('AUTO_LEFT', 'AUTO_DELETED', 'TRANSFER'));
ALTER TABLE groups ADD COLUMN previous_owner_id UUID;
ALTER TABLE groups ADD CONSTRAINT groups_owner_change_complete CHECK ((owner_changed_at IS NULL) = (owner_change_reason IS NULL));

-- D5: who made the latest accepted write of the definition (NULL = system change or unknown). No FK, as created_by.
ALTER TABLE alarms ADD COLUMN updated_by UUID;
-- Backfill only what is certain: a personal alarm is written by its owner alone, and a group alarm still at revision 1 was
-- never written after its creation. A group alarm edited before V4 has an unknown last writer and stays NULL.
UPDATE alarms SET updated_by = owner_user_id WHERE scope = 'PERSONAL';
UPDATE alarms SET updated_by = created_by WHERE scope = 'GROUP' AND revision = 1;
