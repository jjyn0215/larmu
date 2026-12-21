package domain

import (
	"slices"
	"time"
)

// Outcome is what a rule did with an incoming change (SPEC.md 2.5).
type Outcome string

// Outcomes: applied, already applied (idempotent), outdated (dropped), refused (a judgment, not an error).
const (
	Applied   Outcome = "APPLIED"
	Duplicate Outcome = "DUPLICATE"
	Stale     Outcome = "STALE"
	Rejected  Outcome = "REJECTED"
)

// GuardRevision orders changes of one aggregate by revision (SPEC.md 5.1 guard): nothing yet (nil) or a higher incoming
// revision applies, the same one is a duplicate, a lower one is stale. Alarm, participation and member-state revisions are
// separate sequences.
func GuardRevision(current *int64, incoming int64) Outcome {
	switch {
	case current == nil || incoming > *current:
		return Applied
	case incoming == *current:
		return Duplicate
	default:
		return Stale
	}
}

// EpochCheck compares a membership or session epoch (SPEC.md 5.1 epochs).
type EpochCheck string

// Epoch results: exactly the same (nil and nil included), behind or half missing, ahead.
const (
	EpochMatch EpochCheck = "MATCH"
	EpochStale EpochCheck = "STALE"
	EpochAhead EpochCheck = "AHEAD"
)

// CheckEpoch is MATCH only for the same epoch (two nils are the same); one nil or a lower incoming epoch is STALE, a higher
// one AHEAD. Only MATCH is accepted.
func CheckEpoch(current, incoming *int64) EpochCheck {
	switch {
	case current == nil && incoming == nil:
		return EpochMatch
	case current == nil || incoming == nil || *incoming < *current:
		return EpochStale
	case *incoming == *current:
		return EpochMatch
	default:
		return EpochAhead
	}
}

// VersionBound is a schedule version's number and acceptance instant.
type VersionBound struct {
	Version     int64
	EffectiveAt time.Time
}

// RetainedVersions is the versions still needed after retainAfter, ascending (SPEC.md 5.1 prune): a version stays if the
// upper end of its window (the next version's effectiveAt or deletedAt, the earlier) is after retainAfter, if it has no
// upper end, or if it is the last version.
func RetainedVersions(versions []VersionBound, deletedAt *time.Time, retainAfter time.Time) []int64 {
	vs := slices.Clone(versions)
	slices.SortFunc(vs, func(a, b VersionBound) int {
		switch {
		case a.Version < b.Version:
			return -1
		case a.Version > b.Version:
			return 1
		}
		return 0
	})
	var kept []int64
	for i, v := range vs {
		var upper *time.Time
		if i+1 < len(vs) {
			e := vs[i+1].EffectiveAt
			upper = &e
		}
		if deletedAt != nil && (upper == nil || deletedAt.Before(*upper)) {
			d := *deletedAt
			upper = &d
		}
		if i == len(vs)-1 || upper == nil || upper.After(retainAfter) {
			kept = append(kept, v.Version)
		}
	}
	return kept
}
