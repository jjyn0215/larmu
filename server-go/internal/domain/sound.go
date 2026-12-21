package domain

import (
	"regexp"
	"slices"
)

// Alarm sound ids (docs/sound-plan.md): the platform's own alarm sound, the bundled sounds in their order, the default for a
// new alarm and the one played when a sound cannot be.
const (
	SoundSystemDefault = "system_default"
	SoundDefault       = "larmu_wind_chimes"
	SoundFallback      = "larmu_wind_chimes"
)

var bundledSounds = []string{
	"larmu_wind_chimes", "larmu_pendulum_clock", "larmu_wind_up_clock", "larmu_electronic_alarm",
	"larmu_dawn_birds", "larmu_blackbird", "larmu_steel_drum",
}

// BundledSounds is the bundled sound ids in their order.
func BundledSounds() []string { return slices.Clone(bundledSounds) }

// KnownSound reports whether an alarm may be written with this sound: system_default or a bundled id.
func KnownSound(id string) bool {
	return id == SoundSystemDefault || slices.Contains(bundledSounds, id)
}

var soundIDShape = regexp.MustCompile(`^[a-z0-9_]{1,64}$`)

// WellFormedSoundID reports whether an id has the shape of a sound id (lower-case letters, digits, _; 1..64): an unknown id
// of this shape, from a newer app, is kept as it is.
func WellFormedSoundID(id string) bool { return soundIDShape.MatchString(id) }
