package service

import (
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
)

// zonesRefusedUntilS10 are the zone names Go's tzdb list (domain.LoadZone) takes and the Kotlin server's java.time refuses
// (README 알려진 차이 17). Kotlin parses an alarm's zone whenever it loads the alarm (Core.kt:279-283), so one stored here
// would make the alarm, its user's alarm and device lists (every member's alarm list, for a group alarm) 400 there after
// a rollback. Until the Kotlin server is removed (docs/server-go-plan.md S10) every write of a zone refuses them as Kotlin
// does: 400 INVALID_REQUEST at the zone check (user decision 2026-12-28). The rendering zone of a plan read (prefs, the
// query's displayZoneId or the account's) is checked by writableZone too, as Kotlin's prefs checks it with requireIana;
// loading a stored alarm is unaffected. At S10 delete this set and its uses (toRule, writableZone).
var zonesRefusedUntilS10 = map[string]bool{"EST": true, "HST": true, "MST": true, "ROC": true}

// writableZone is the zone check of a displayZoneId write and of a plan's rendering zone (Zones.requireIana there): an IANA
// name domain.LoadZone takes, less zonesRefusedUntilS10; anything else is 400 INVALID_REQUEST.
func writableZone(name string) error {
	if zonesRefusedUntilS10[name] {
		return httpx.ErrInvalidRequest
	}
	if _, err := domain.LoadZone(name); err != nil {
		return httpx.ErrInvalidRequest // Zones.requireIana: IllegalArgumentException → 400 INVALID_REQUEST
	}
	return nil
}
