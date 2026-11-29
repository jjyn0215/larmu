-- PRD rev 9 (user decision 2026-11-29): no age check in the app; who may use the service is in the terms. A new account has no
-- age values (an older app's self-confirmation is still kept as sent). Existing rows keep theirs. Relaxing only: V7 is s1d9's
-- participations.opted_in_at, on another branch; the two apply in order once merged.
ALTER TABLE users ALTER COLUMN age16_confirmed_at DROP NOT NULL;
ALTER TABLE users ALTER COLUMN age_policy_version DROP NOT NULL;
