package domain

import (
	"time"
	"unicode/utf8"
)

// MaxTitleCodePoints bounds an alarm title: 1..80 Unicode code points, an emoji outside the BMP is one and a combining mark
// is one of its own; nothing is trimmed (SPEC.md 5.1 제목 한도).
const MaxTitleCodePoints = 80

// ValidTitle reports whether a title is valid UTF-8 of 1..80 code points.
func ValidTitle(title string) bool {
	n := utf8.RuneCountInString(title)
	return utf8.ValidString(title) && n >= 1 && n <= MaxTitleCodePoints
}

// Alarm is the server's alarm definition: its revision, title, current schedule version and deletion (a tombstone).
type Alarm struct {
	ID        string
	Revision  int64
	Title     string
	Schedule  ScheduleVersion
	DeletedAt *time.Time
}

// EditOutcome is the result of a conditional edit (SPEC.md 5.1 edits).
type EditOutcome string

// Edit results: accepted, the base revision is not the current one, the alarm is deleted.
const (
	EditAccepted EditOutcome = "ACCEPTED"
	EditConflict EditOutcome = "CONFLICT"
	EditGone     EditOutcome = "GONE"
)

// EditResult is an edit's outcome with the alarm after it (ACCEPTED) and, on CONFLICT, the current revision.
type EditResult struct {
	Outcome            EditOutcome
	Alarm              Alarm
	NewScheduleVersion bool
	CurrentRevision    int64
}

// EditAlarm applies an edit made against baseRevision and accepted at acceptedAt (SPEC.md 5.1): a deleted alarm is GONE, a
// base that is not the current revision a CONFLICT. Otherwise the revision goes up by one; a changed rule starts version
// + 1 effective at max(acceptedAt, previous effectiveAt + 1 ms), so it grows even when a local clock went back, and a new
// title alone keeps the version and its occurrence IDs. A title outside 1..80 code points or an invalid rule is refused.
func EditAlarm(current Alarm, baseRevision int64, title string, rule ScheduleRule, acceptedAt time.Time) (EditResult, error) {
	if current.DeletedAt != nil {
		return EditResult{Outcome: EditGone, Alarm: current}, nil
	}
	if baseRevision != current.Revision {
		return EditResult{Outcome: EditConflict, Alarm: current, CurrentRevision: current.Revision}, nil
	}
	if !ValidTitle(title) {
		return EditResult{}, invalidf("title is not 1..%d code points", MaxTitleCodePoints)
	}
	if _, err := rule.check(); err != nil {
		return EditResult{}, err
	}
	next := current
	next.Revision++
	next.Title = title
	changed := !rule.Equal(current.Schedule.Rule)
	if changed {
		effective := current.Schedule.EffectiveAt.Add(time.Millisecond)
		if acceptedAt.After(effective) {
			effective = acceptedAt
		}
		next.Schedule = ScheduleVersion{Version: current.Schedule.Version + 1, EffectiveAt: effective, Rule: rule}
	}
	return EditResult{Outcome: EditAccepted, Alarm: next, NewScheduleVersion: changed}, nil
}

// DeleteAlarm deletes against baseRevision at acceptedAt with the same GONE and CONFLICT checks: the revision goes up by
// one and deletedAt = acceptedAt. Occurrences after it are closed; the ones already started stay (SPEC.md 3.2).
func DeleteAlarm(current Alarm, baseRevision int64, acceptedAt time.Time) EditResult {
	if current.DeletedAt != nil {
		return EditResult{Outcome: EditGone, Alarm: current}
	}
	if baseRevision != current.Revision {
		return EditResult{Outcome: EditConflict, Alarm: current, CurrentRevision: current.Revision}
	}
	next := current
	next.Revision++
	at := acceptedAt
	next.DeletedAt = &at
	return EditResult{Outcome: EditAccepted, Alarm: next}
}
