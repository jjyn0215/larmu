package domain

import (
	"slices"
	"time"
)

// Group action limits (SPEC.md 2.6).
const (
	GroupPropagationWindow = 120 * time.Second // server receipt − action time
	CommandTTL             = 120 * time.Second // a control command's lifetime
	RingingEvidenceFresh   = 30 * time.Second  // how long a "ringing" report counts
)

// RingingEvidence is a device's last report that the member's occurrence is ringing.
type RingingEvidence struct {
	ReportedAt time.Time // server time
	Ringing    bool
	CycleID    string
}

// FanOutActor is the member whose own action may reach others.
type FanOutActor struct {
	Participation    Participation
	MembershipActive bool
	ShareResponse    bool
}

// GroupActionRequest is the actor's own action as far as the fan-out needs it.
type GroupActionRequest struct {
	ActionID       string
	Type           ActionType
	RequestedScope Scope
	ClientActionAt time.Time
}

// FanOutCandidate is another member of the alarm's group with what the server knows of them.
type FanOutCandidate struct {
	Participation          Participation
	MembershipActive       bool
	CurrentMembershipEpoch *int64
	Own                    OwnState
	Gate                   MemberActionGate
	Ringing                *RingingEvidence
}

// RemoteEffect is a group effect for one target member.
type RemoteEffect struct {
	EffectID           string
	TargetUserID       string
	Type               ActionType
	TargetConsentEpoch int64
	MembershipEpoch    *int64
	ExpiresAt          time.Time
	SnoozeUntil        *time.Time
	SnoozeCount        *int
	RemoteSnoozeCount  *int
	RingingCycleID     *string
	VisibleActorID     *string
}

// FanOut is the server's choice of group targets for one action: why nothing goes out (NoFanOut, "" when something may),
// the effects in target order, why the other candidates were skipped, and the gates written for remote snoozes.
type FanOut struct {
	NoFanOut string
	Effects  []RemoteEffect
	Skipped  map[string]string
	Gates    map[string]MemberActionGate
}

// FanOutGroupAction picks the members an actor's action reaches on a group alarm (SPEC.md 5.3 fanOut, 5.4).
//
// Nothing goes out, in order: a SELF_DEVICES request, a personal alarm, an actor who is not an active participant, has not
// consented to the type themselves or whose scope for it is not the group, a receipt more than 120 s after the action, before
// plannedAt or at or after expiry. Then each other candidate by userId: not an active participant with the group's current
// epoch, no consent to the type, or already dismissed is skipped. A dismiss reaches the rest with a TTL of
// min(receipt + 120 s, expiry). A remote snooze also needs fresh ringing evidence (30 s), the target's gate (5.2) and an end
// (receipt + the target's snooze length) before expiry; it writes the gate and lasts until min(TTL, its end).
func FanOutGroupAction(alarmScope AlarmScope, plannedAt time.Time, actor FanOutActor, req GroupActionRequest, receivedAt time.Time,
	candidates []FanOutCandidate) (FanOut, error) {
	out := FanOut{Effects: []RemoteEffect{}, Skipped: map[string]string{}, Gates: map[string]MemberActionGate{}}
	if err := checkType(req.Type); err != nil {
		return out, err
	}
	if !validScope(req.RequestedScope) {
		return out, invalidf("requested scope %q is not SELF_DEVICES or CONSENTED_GROUP", req.RequestedScope)
	}
	if alarmScope != PersonalAlarm && alarmScope != GroupAlarm {
		return out, invalidf("alarm scope %q is not PERSONAL or GROUP", alarmScope)
	}
	if err := actor.Participation.check(); err != nil {
		return out, err
	}
	expiry := ExpiresAt(plannedAt)
	ap := actor.Participation
	switch {
	case req.RequestedScope == SelfDevices:
		out.NoFanOut = "SELF_SCOPE"
	case actorRefusal(alarmScope, actor, req.Type) != "":
		out.NoFanOut = actorRefusal(alarmScope, actor, req.Type)
	case receivedAt.Sub(req.ClientActionAt) > GroupPropagationWindow:
		out.NoFanOut = "TOO_LATE"
	case receivedAt.Before(plannedAt):
		out.NoFanOut = "NOT_STARTED"
	case !receivedAt.Before(expiry):
		out.NoFanOut = "OCCURRENCE_CLOSED"
	}
	if out.NoFanOut != "" {
		return out, nil
	}

	sorted := slices.Clone(candidates)
	slices.SortStableFunc(sorted, func(a, b FanOutCandidate) int {
		switch {
		case a.Participation.UserID < b.Participation.UserID:
			return -1
		case a.Participation.UserID > b.Participation.UserID:
			return 1
		}
		return 0
	})
	ttl := receivedAt.Add(CommandTTL)
	if expiry.Before(ttl) {
		ttl = expiry
	}
	var visible *string
	if actor.ShareResponse {
		id := ap.UserID
		visible = &id
	}
	for i, c := range sorted {
		target := c.Participation.UserID
		if i > 0 && target == sorted[i-1].Participation.UserID {
			return out, invalidf("candidate %s appears twice", target)
		}
		if err := c.Participation.check(); err != nil {
			return out, err
		}
		if err := c.Own.check(); err != nil {
			return out, err
		}
		if err := c.Gate.check(); err != nil {
			return out, err
		}
		if target == ap.UserID {
			continue
		}
		if skip := standingSkip(c, req.Type); skip != "" {
			out.Skipped[target] = skip
			continue
		}
		id, err := EffectID(req.ActionID, target, req.Type)
		if err != nil {
			return out, err
		}
		effect := RemoteEffect{
			EffectID: id, TargetUserID: target, Type: req.Type, TargetConsentEpoch: c.Participation.ConsentEpoch(req.Type),
			MembershipEpoch: c.Participation.MembershipEpoch, ExpiresAt: ttl, VisibleActorID: visible,
		}
		if req.Type == Snooze {
			ev := c.Ringing
			if ev == nil || !ev.Ringing || receivedAt.Sub(ev.ReportedAt) > RingingEvidenceFresh {
				if c.Own.Kind == OwnSnoozed {
					out.Skipped[target] = "ALREADY_SNOOZED"
				} else {
					out.Skipped[target] = "NOT_RINGING"
				}
				continue
			}
			if skip := c.Gate.RemoteSkip(ap.UserID, receivedAt); skip != RemoteAllowed {
				out.Skipped[target] = string(skip)
				continue
			}
			until := receivedAt.Add(time.Duration(c.Participation.SnoozeMinutes) * time.Minute)
			if !until.Before(expiry) {
				out.Skipped[target] = "PAST_EXPIRY"
				continue
			}
			g := c.Gate.clone()
			if g.ActionRevision, err = next(g.ActionRevision); err != nil {
				return out, err
			}
			g.SnoozeCount++
			g.RemoteSnoozeCount++
			g.LastRemoteByActor[ap.UserID] = receivedAt
			out.Gates[target] = g
			snoozes, remote, cycle := g.SnoozeCount, g.RemoteSnoozeCount, ev.CycleID
			effect.SnoozeUntil, effect.SnoozeCount, effect.RemoteSnoozeCount, effect.RingingCycleID = &until, &snoozes, &remote, &cycle
			if until.Before(effect.ExpiresAt) {
				effect.ExpiresAt = until
			}
		}
		out.Effects = append(out.Effects, effect)
	}
	return out, nil
}

// actorRefusal is why the actor may not send a group action of type t on this alarm at all, "" when they may.
func actorRefusal(alarmScope AlarmScope, actor FanOutActor, t ActionType) string {
	ap := actor.Participation
	switch {
	case alarmScope == PersonalAlarm:
		return "PERSONAL_ALARM"
	case !actor.MembershipActive || !ap.OptedIn:
		return "ACTOR_NOT_PARTICIPATING"
	case !ap.Allows(t):
		return "ACTOR_CONSENT_OFF"
	case ap.ScopeOf(t) != ConsentedGroup:
		return "ACTOR_SCOPE_SELF"
	}
	return ""
}

// standingSkip is why a target is skipped whatever the moment of the action (not an active participant with the group's
// current epoch, no consent to the type, already dismissed), "" when it is not.
func standingSkip(c FanOutCandidate, t ActionType) string {
	p := c.Participation
	switch {
	case !c.MembershipActive || !p.OptedIn || CheckEpoch(c.CurrentMembershipEpoch, p.MembershipEpoch) != EpochMatch:
		return "NOT_PARTICIPATING"
	case !p.Allows(t):
		return "CONSENT_OFF"
	case c.Own.Kind == OwnDismissed:
		return "TERMINAL"
	}
	return ""
}

// GroupActionReaches is whether a group action of type t by the actor on this occurrence would reach anyone else now: the
// actor may send it (FanOutGroupAction's actor checks) and some other candidate passes the checks that do not depend on
// the moment of the action. A snooze reaches a target only if it rings when the action comes, so true says "maybe"; false
// says no one, whatever the moment, and an actor who may not send it learns only false (개정 10 보류 정확도, server only:
// SPEC.md has no suite for it).
func GroupActionReaches(alarmScope AlarmScope, actor FanOutActor, t ActionType, candidates []FanOutCandidate) (bool, error) {
	if err := checkType(t); err != nil {
		return false, err
	}
	if alarmScope != PersonalAlarm && alarmScope != GroupAlarm {
		return false, invalidf("alarm scope %q is not PERSONAL or GROUP", alarmScope)
	}
	if err := actor.Participation.check(); err != nil {
		return false, err
	}
	for _, c := range candidates {
		if err := c.Participation.check(); err != nil {
			return false, err
		}
		if err := c.Own.check(); err != nil {
			return false, err
		}
	}
	if actorRefusal(alarmScope, actor, t) != "" {
		return false, nil
	}
	for _, c := range candidates {
		if c.Participation.UserID != actor.Participation.UserID && standingSkip(c, t) == "" {
			return true, nil
		}
	}
	return false, nil
}
