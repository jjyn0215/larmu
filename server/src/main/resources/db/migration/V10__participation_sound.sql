-- docs/sound-plan.md (user decision 2026-12-01): each member chooses the sound they ring an alarm with, kept with their
-- participation like the snooze length. Existing rows take the default (wind chimes). V9 is m10-qr's (desktop QR sign-in), on
-- another branch; the two apply in order once merged. A new bundled sound widens this CHECK in a later migration.
ALTER TABLE participations ADD COLUMN sound TEXT NOT NULL DEFAULT 'larmu_wind_chimes'
    CHECK (sound IN ('system_default', 'larmu_wind_chimes', 'larmu_pendulum_clock', 'larmu_wind_up_clock', 'larmu_electronic_alarm',
                     'larmu_dawn_birds', 'larmu_blackbird', 'larmu_steel_drum'));
