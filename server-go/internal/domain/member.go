package domain

import (
	"math"
	"time"
)

// OccurrenceOpenFor is how long an occurrence stays open: it closes at plannedAt + 60 minutes (SPEC.md 2.6 회차 만료).
const OccurrenceOpenFor = 60 * time.Minute

// ExpiresAt is the instant an occurrence planned at plannedAt closes (from this instant on it is closed).
func ExpiresAt(plannedAt time.Time) time.Time { return plannedAt.Add(OccurrenceOpenFor) }

// OwnKind is the kind of a member's confirmed own state of one occurrence (SPEC.md 4.2 OwnState).
type OwnKind string

const (
	OwnNone      OwnKind = "NONE"
	OwnSnoozed   OwnKind = "SNOOZED"
	OwnDismissed OwnKind = "DISMISSED"
)

// OwnState is a member's confirmed own state of one occurrence, the server's record of the member's own actions.
type OwnState struct {
	Kind              OwnKind
	SnoozeUntil       *time.Time
	OwnSnoozeCount    int
	RemoteSnoozeCount int
	Revision          int64
	ActionAt          *time.Time
	LastActionID      *string
}

func (s OwnState) check() error {
	switch s.Kind {
	case OwnNone, OwnDismissed:
	case OwnSnoozed:
		if s.SnoozeUntil == nil {
			return invalidf("a SNOOZED own state has no snoozeUntil")
		}
	default:
		return invalidf("own state kind %q is not NONE, SNOOZED or DISMISSED", s.Kind)
	}
	if s.OwnSnoozeCount < 0 || s.RemoteSnoozeCount < 0 || s.Revision < 0 {
		return invalidf("own state counts and revision are not negative")
	}
	return nil
}

// MemberStatus is a member's status of one occurrence as shown in the group view and history.
type MemberStatus string

const (
	StatusScheduled MemberStatus = "SCHEDULED"
	StatusRinging   MemberStatus = "RINGING"
	StatusSnoozed   MemberStatus = "SNOOZED"
	StatusDismissed MemberStatus = "DISMISSED"
	StatusMissed    MemberStatus = "MISSED"
	StatusExpired   MemberStatus = "EXPIRED"
)

// DismissSource says who ended the occurrence for the member: the member (SELF) or an applied group dismiss.
type DismissSource string

const (
	DismissedBySelf  DismissSource = "SELF"
	DismissedByGroup DismissSource = "GROUP_APPLIED"
)

// AppliedEffect is a group effect the server applied to the member (refused and revoked effects are never applied).
type AppliedEffect struct {
	Type        ActionType
	AppliedAt   time.Time
	SnoozeUntil *time.Time
}

// MemberView is one member's row of an occurrence on the server.
type MemberView struct {
	Status        MemberStatus
	DismissSource *DismissSource
}

// ProjectMember is the server's view of one member for an occurrence planned at plannedAt, from the confirmed own state and
// the group effects applied to the member in applied order (SPEC.md 4.2 serverView). The server keeps no ring or missed marks
// and no action journal, so it never says RINGING or MISSED: a dismiss (own first, then an applied group dismiss) is
// DISMISSED even after expiry; otherwise from expiry on EXPIRED; an own or applied snooze is SNOOZED until expiry, also after
// its end; otherwise SCHEDULED.
func ProjectMember(plannedAt time.Time, own OwnState, applied []AppliedEffect, now time.Time) (MemberView, error) {
	if err := own.check(); err != nil {
		return MemberView{}, err
	}
	var groupDismiss, groupSnooze bool
	for _, e := range applied {
		switch e.Type {
		case Dismiss:
			groupDismiss = true
		case Snooze:
			if e.SnoozeUntil == nil {
				return MemberView{}, invalidf("an applied SNOOZE has no snoozeUntil")
			}
			groupSnooze = true
		default:
			return MemberView{}, invalidf("applied effect type %q is not DISMISS or SNOOZE", e.Type)
		}
	}
	var source *DismissSource
	switch {
	case own.Kind == OwnDismissed:
		s := DismissedBySelf
		source = &s
	case groupDismiss:
		s := DismissedByGroup
		source = &s
	}
	switch {
	case source != nil:
		return MemberView{StatusDismissed, source}, nil
	case !now.Before(ExpiresAt(plannedAt)):
		return MemberView{Status: StatusExpired}, nil
	case own.Kind == OwnSnoozed || groupSnooze:
		return MemberView{Status: StatusSnoozed}, nil
	}
	return MemberView{Status: StatusScheduled}, nil
}

// Snooze limits (SPEC.md 2.6).
const (
	MaxSnoozes           = 3                // own and remote together
	MaxRemoteSnoozes     = 2                // by other members
	RemoteSnoozeCooldown = 60 * time.Second // between remote snoozes of one actor
)

// SnoozeStepMinutes are the snooze lengths a snooze may have (SPEC.md 2.6 스누즈 길이 단계).
var SnoozeStepMinutes = []int{1, 2, 3, 4, 5, 10, 15, 20, 25, 30}

// IsSnoozeStep tells whether d is exactly one of the snooze lengths.
func IsSnoozeStep(d time.Duration) bool {
	for _, m := range SnoozeStepMinutes {
		if d == time.Duration(m)*time.Minute {
			return true
		}
	}
	return false
}

// MemberActionGate is the server's per (occurrence, member) record of accepted actions (SPEC.md 5.2): SnoozeCount counts own
// and remote snoozes, RemoteSnoozeCount the remote ones, LastRemoteByActor each actor's last accepted remote snooze. Counts
// are written when an action is accepted and never given back.
type MemberActionGate struct {
	ActionRevision    int64
	SnoozeCount       int
	RemoteSnoozeCount int
	LastRemoteByActor map[string]time.Time
}

func (g MemberActionGate) check() error {
	if g.ActionRevision < 0 || g.SnoozeCount < 0 || g.RemoteSnoozeCount < 0 {
		return invalidf("gate counts and revision are not negative")
	}
	return nil
}

func (g MemberActionGate) clone() MemberActionGate {
	c := g
	c.LastRemoteByActor = make(map[string]time.Time, len(g.LastRemoteByActor))
	for k, v := range g.LastRemoteByActor {
		c.LastRemoteByActor[k] = v
	}
	return c
}

// RemoteSkip is why a remote snooze by another member is not taken ("" when it may be).
type RemoteSkip string

const (
	RemoteAllowed     RemoteSkip = ""
	RemoteLimit       RemoteSkip = "REMOTE_LIMIT"
	TotalLimit        RemoteSkip = "TOTAL_LIMIT"
	RemoteCooldownHit RemoteSkip = "COOLDOWN"
)

// RemoteSkip checks a remote snooze by actor at now: two remote snoozes, three in all, or the same actor's last remote snooze
// less than 60 seconds ago stop it. Others can never take the member's last slot: a member's own snooze needs only total < 3.
func (g MemberActionGate) RemoteSkip(actor string, now time.Time) RemoteSkip {
	switch {
	case g.RemoteSnoozeCount >= MaxRemoteSnoozes:
		return RemoteLimit
	case g.SnoozeCount >= MaxSnoozes:
		return TotalLimit
	}
	if last, ok := g.LastRemoteByActor[actor]; ok && now.Sub(last) < RemoteSnoozeCooldown {
		return RemoteCooldownHit
	}
	return RemoteAllowed
}

// OwnAllowed tells whether the member's own snooze still has a slot.
func (g MemberActionGate) OwnAllowed() bool { return g.SnoozeCount < MaxSnoozes }

// next is n + 1 for revisions and epochs, refused past 2^63-1.
func next(n int64) (int64, error) {
	if n == math.MaxInt64 {
		return 0, invalidf("%d has no next value", n)
	}
	return n + 1, nil
}
