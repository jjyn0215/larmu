package domain

import "time"

// Limits on when an own action may say it happened (SPEC.md 2.6): up to 30 days ago (offline actions), up to 5 minutes ahead.
const (
	OfflineActionWindow = 30 * 24 * time.Hour
	ClientClockAhead    = 5 * time.Minute
)

// OwnActionRequest is a member's own DISMISS or SNOOZE of an occurrence.
type OwnActionRequest struct {
	ActionID           string
	Type               ActionType
	BaseMemberRevision int64
	ClientActionAt     time.Time
	SnoozeUntil        *time.Time
}

// OwnActionResult is how the server answers an own action.
type OwnActionResult string

const (
	OwnAccepted         OwnActionResult = "ACCEPTED"
	OwnAlreadyDismissed OwnActionResult = "ALREADY_DISMISSED"
	OwnConflict         OwnActionResult = "CONFLICT"
	OwnRejected         OwnActionResult = "REJECTED"
)

// OwnActionOutcome is the answer and the own state and gate after it (unchanged unless accepted; a CONFLICT carries the
// server's current own state).
type OwnActionOutcome struct {
	Result OwnActionResult
	Code   string
	Own    OwnState
	Gate   MemberActionGate
}

// AcceptOwnAction decides a member's own action on the occurrence planned at plannedAt, received at now (SPEC.md 5.2
// ownActions). In order: a client time more than 5 minutes ahead or more than 30 days ago, then a client time at or after
// expiry, are rejected. A dismiss is taken even on a stale base (twice is ALREADY_DISMISSED). A snooze needs snoozeUntil,
// a state that is not dismissed (else CONFLICT TERMINAL), the current revision as its base (else CONFLICT REVISION), a start
// not before plannedAt, a length that is a snooze step ending before expiry, and a free slot (total < 3).
func AcceptOwnAction(plannedAt time.Time, own OwnState, gate MemberActionGate, now time.Time, req OwnActionRequest) (OwnActionOutcome, error) {
	if err := own.check(); err != nil {
		return OwnActionOutcome{}, err
	}
	if err := gate.check(); err != nil {
		return OwnActionOutcome{}, err
	}
	if req.ActionID == "" {
		return OwnActionOutcome{}, invalidf("an own action has no actionId")
	}
	if req.Type != Dismiss && req.Type != Snooze {
		return OwnActionOutcome{}, invalidf("action type %q is not DISMISS or SNOOZE", req.Type)
	}
	unchanged := func(r OwnActionResult, code string) (OwnActionOutcome, error) {
		return OwnActionOutcome{Result: r, Code: code, Own: own, Gate: gate}, nil
	}
	at := req.ClientActionAt
	switch {
	case at.After(now.Add(ClientClockAhead)) || now.Sub(at) > OfflineActionWindow:
		return unchanged(OwnRejected, "CLIENT_TIME_RANGE")
	case !at.Before(ExpiresAt(plannedAt)):
		return unchanged(OwnRejected, "OCCURRENCE_CLOSED")
	}
	if req.Type == Dismiss {
		if own.Kind == OwnDismissed {
			return unchanged(OwnAlreadyDismissed, "")
		}
		return accept(own, gate, req, func(s *OwnState, g *MemberActionGate) {
			s.Kind, s.SnoozeUntil = OwnDismissed, nil
		})
	}
	switch {
	case req.SnoozeUntil == nil:
		return unchanged(OwnRejected, "INVALID_SNOOZE")
	case own.Kind == OwnDismissed:
		return unchanged(OwnConflict, "TERMINAL")
	case req.BaseMemberRevision != own.Revision:
		return unchanged(OwnConflict, "REVISION")
	case at.Before(plannedAt):
		return unchanged(OwnRejected, "NOT_STARTED")
	case !IsSnoozeStep(req.SnoozeUntil.Sub(at)) || !req.SnoozeUntil.Before(ExpiresAt(plannedAt)):
		return unchanged(OwnRejected, "INVALID_SNOOZE")
	case !gate.OwnAllowed():
		return unchanged(OwnRejected, "SNOOZE_LIMIT")
	}
	return accept(own, gate, req, func(s *OwnState, g *MemberActionGate) {
		until := *req.SnoozeUntil
		s.Kind, s.SnoozeUntil = OwnSnoozed, &until
		s.OwnSnoozeCount++
		g.SnoozeCount++
		s.RemoteSnoozeCount = g.RemoteSnoozeCount
	})
}

// accept writes an accepted action: revision and gate actionRevision + 1, actionAt and lastActionId, then change.
func accept(own OwnState, gate MemberActionGate, req OwnActionRequest, change func(*OwnState, *MemberActionGate)) (OwnActionOutcome, error) {
	s, g := own, gate.clone()
	var err error
	if s.Revision, err = next(own.Revision); err != nil {
		return OwnActionOutcome{}, err
	}
	if g.ActionRevision, err = next(gate.ActionRevision); err != nil {
		return OwnActionOutcome{}, err
	}
	at, id := req.ClientActionAt, req.ActionID
	s.ActionAt, s.LastActionID = &at, &id
	change(&s, &g)
	return OwnActionOutcome{Result: OwnAccepted, Own: s, Gate: g}, nil
}
