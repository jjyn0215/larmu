package domain_test

// SPEC.md rules the shared fixtures do not pin (no case tells the two readings apart), written from the SPEC text. The frozen
// Kotlin reads them the same way (shared/domain ActionGate.kt and Consent.kt); a shared fixture for each would let every
// runner judge them.

import (
	"errors"
	"testing"
	"time"

	"larmu.app/server/internal/domain"
)

var (
	planned = time.Date(2026, 10, 13, 7, 0, 0, 0, time.UTC)
	expiry  = planned.Add(time.Hour)
	seven   = int64(7)
)

func member(id string) domain.Participation {
	return domain.Participation{AlarmID: "7c9e6679-7425-40de-944b-e07fc1f90ae7", UserID: id, OptedIn: true, Revision: 1,
		MembershipEpoch: &seven, SnoozeMinutes: 5, DismissScope: domain.SelfDevices, SnoozeScope: domain.SelfDevices}
}

func emptyGate() domain.MemberActionGate {
	return domain.MemberActionGate{LastRemoteByActor: map[string]time.Time{}}
}

// SPEC.md 5.2-1: only more than 30 days back is out of range; exactly 30 days, and exactly 5 minutes ahead, are taken.
func TestOwnActionTimeRangeBoundaries(t *testing.T) {
	now := planned.Add(30*24*time.Hour + 10*time.Minute)
	at := now.Add(-30 * 24 * time.Hour)
	out, err := domain.AcceptOwnAction(planned, domain.OwnState{Kind: domain.OwnNone}, emptyGate(), now,
		domain.OwnActionRequest{ActionID: "a", Type: domain.Dismiss, ClientActionAt: at})
	if err != nil || out.Result != domain.OwnAccepted {
		t.Errorf("a dismiss exactly 30 days old: %v %v %q", err, out.Result, out.Code)
	}
	now = planned.Add(time.Minute)
	out, err = domain.AcceptOwnAction(planned, domain.OwnState{Kind: domain.OwnNone}, emptyGate(), now,
		domain.OwnActionRequest{ActionID: "a", Type: domain.Dismiss, ClientActionAt: now.Add(5 * time.Minute)})
	if err != nil || out.Result != domain.OwnAccepted {
		t.Errorf("a dismiss exactly 5 minutes ahead: %v %v %q", err, out.Result, out.Code)
	}
}

// SPEC.md 5.2-4: a snooze of a dismissed state is CONFLICT TERMINAL before the base revision is looked at.
func TestOwnSnoozeTerminalBeforeRevision(t *testing.T) {
	until := planned.Add(6 * time.Minute)
	out, err := domain.AcceptOwnAction(planned, domain.OwnState{Kind: domain.OwnDismissed, Revision: 2}, emptyGate(), planned.Add(2*time.Minute),
		domain.OwnActionRequest{ActionID: "a", Type: domain.Snooze, BaseMemberRevision: 1, ClientActionAt: planned.Add(time.Minute), SnoozeUntil: &until})
	if err != nil || out.Result != domain.OwnConflict || out.Code != "TERMINAL" {
		t.Errorf("snooze of a dismissed state on a stale base: %v %v %q", err, out.Result, out.Code)
	}
}

// SPEC.md 5.2-4: an accepted own snooze takes remoteSnoozeCount from the gate, not from the own state it replaces.
func TestOwnSnoozeTakesRemoteCountFromGate(t *testing.T) {
	until := planned.Add(6 * time.Minute)
	g := emptyGate()
	g.ActionRevision, g.SnoozeCount, g.RemoteSnoozeCount = 2, 2, 2
	out, err := domain.AcceptOwnAction(planned, domain.OwnState{Kind: domain.OwnNone}, g, planned.Add(2*time.Minute),
		domain.OwnActionRequest{ActionID: "a", Type: domain.Snooze, ClientActionAt: planned.Add(time.Minute), SnoozeUntil: &until})
	if err != nil || out.Result != domain.OwnAccepted || out.Own.RemoteSnoozeCount != 2 || out.Gate.SnoozeCount != 3 {
		t.Errorf("own snooze after two remote ones: %v %v own remote %d gate total %d", err, out.Result, out.Own.RemoteSnoozeCount, out.Gate.SnoozeCount)
	}
}

// SPEC.md 5.3 policy setScope: the group scope on a personal alarm is PERSONAL_SELF_ONLY even without consent.
func TestSetScopePersonalBeforeConsent(t *testing.T) {
	_, change, err := member("11111111-1111-4111-8111-111111111111").SetScope(domain.Dismiss, domain.ConsentedGroup, domain.PersonalAlarm)
	if err != nil || change != domain.ScopePersonalOnly {
		t.Errorf("group scope on a personal alarm without consent: %v %v", err, change)
	}
}

// SPEC.md 5.3 fanOut 1: the no-fan-out reasons in order; each step clears the first one.
func TestNoFanOutOrder(t *testing.T) {
	actor := domain.FanOutActor{Participation: member("11111111-1111-4111-8111-111111111111")}
	actor.Participation.OptedIn = false
	req := domain.GroupActionRequest{ActionID: "0f8fad5b-d9cb-469f-a165-70867728950e", Type: domain.Dismiss, RequestedScope: domain.SelfDevices,
		ClientActionAt: planned.Add(-10 * time.Minute)}
	scope, received := domain.PersonalAlarm, planned.Add(-time.Second)
	steps := []struct {
		want string
		fix  func()
	}{
		{"SELF_SCOPE", func() { req.RequestedScope = domain.ConsentedGroup }},
		{"PERSONAL_ALARM", func() { scope = domain.GroupAlarm }},
		{"ACTOR_NOT_PARTICIPATING", func() { actor.MembershipActive, actor.Participation.OptedIn = true, true }},
		{"ACTOR_CONSENT_OFF", func() { actor.Participation.AllowRemoteDismiss = true }},
		{"ACTOR_SCOPE_SELF", func() { actor.Participation.DismissScope = domain.ConsentedGroup }},
		{"TOO_LATE", func() { req.ClientActionAt = received.Add(-time.Second) }},
		{"NOT_STARTED", func() { received, req.ClientActionAt = expiry, expiry.Add(-time.Second) }},
		{"OCCURRENCE_CLOSED", func() {}},
	}
	for _, step := range steps {
		got, err := domain.FanOutGroupAction(scope, planned, actor, req, received, nil)
		if err != nil || got.NoFanOut != step.want {
			t.Errorf("want %s, got %q (%v)", step.want, got.NoFanOut, err)
		}
		step.fix()
	}
}

// SPEC.md 5.3 fanOut 2-3: targets in userId order whatever the input order, the TTL never past expiry, and the same
// candidate twice is bad input.
func TestFanOutOrderAndTTL(t *testing.T) {
	actor := domain.FanOutActor{Participation: member("11111111-1111-4111-8111-111111111111"), MembershipActive: true}
	actor.Participation.AllowRemoteDismiss, actor.Participation.DismissScope = true, domain.ConsentedGroup
	candidate := func(id string) domain.FanOutCandidate {
		p := member(id)
		p.AllowRemoteDismiss = true
		return domain.FanOutCandidate{Participation: p, MembershipActive: true, CurrentMembershipEpoch: &seven, Own: domain.OwnState{Kind: domain.OwnNone},
			Gate: emptyGate()}
	}
	received := expiry.Add(-30 * time.Second)
	req := domain.GroupActionRequest{ActionID: "0f8fad5b-d9cb-469f-a165-70867728950e", Type: domain.Dismiss, RequestedScope: domain.ConsentedGroup,
		ClientActionAt: received}
	got, err := domain.FanOutGroupAction(domain.GroupAlarm, planned, actor, req, received,
		[]domain.FanOutCandidate{candidate("33333333-3333-4333-8333-333333333333"), candidate("22222222-2222-4222-8222-222222222222")})
	if err != nil || len(got.Effects) != 2 {
		t.Fatalf("two targets: %v %+v", err, got)
	}
	if got.Effects[0].TargetUserID != "22222222-2222-4222-8222-222222222222" || got.Effects[1].TargetUserID != "33333333-3333-4333-8333-333333333333" {
		t.Errorf("targets not in userId order: %s, %s", got.Effects[0].TargetUserID, got.Effects[1].TargetUserID)
	}
	for _, e := range got.Effects {
		if !e.ExpiresAt.Equal(expiry) {
			t.Errorf("%s expires at %s, not at the occurrence's expiry %s", e.TargetUserID, e.ExpiresAt, expiry)
		}
	}
	_, err = domain.FanOutGroupAction(domain.GroupAlarm, planned, actor, req, received,
		[]domain.FanOutCandidate{candidate("22222222-2222-4222-8222-222222222222"), candidate("22222222-2222-4222-8222-222222222222")})
	if !errors.Is(err, domain.ErrInvalidInput) {
		t.Errorf("the same candidate twice: %v", err)
	}
}

// GroupActionReaches is ActionGate.kt reaches: false for an actor who may not send the action, else whether any other
// candidate passes the standing checks (participating in the period, consented, not dismissed); the actor's own row and a
// candidate's ringing never count.
func TestGroupActionReaches(t *testing.T) {
	const actorID, otherID = "11111111-1111-4111-8111-111111111111", "22222222-2222-4222-8222-222222222222"
	type setup struct {
		scope     domain.AlarmScope
		actor     domain.FanOutActor
		candidate domain.FanOutCandidate
		others    bool
	}
	base := func() setup {
		a := member(actorID)
		a.AllowRemoteDismiss, a.DismissScope, a.AllowRemoteSnooze, a.SnoozeScope = true, domain.ConsentedGroup, true, domain.ConsentedGroup
		c := member(otherID)
		c.AllowRemoteDismiss = true
		return setup{scope: domain.GroupAlarm, actor: domain.FanOutActor{Participation: a, MembershipActive: true},
			candidate: domain.FanOutCandidate{Participation: c, MembershipActive: true, CurrentMembershipEpoch: &seven,
				Own: domain.OwnState{Kind: domain.OwnNone}, Gate: emptyGate()}, others: true}
	}
	eight := int64(8)
	for _, c := range []struct {
		name            string
		change          func(*setup)
		dismiss, snooze bool
	}{
		{"as set", func(*setup) {}, true, false},
		{"both consented", func(s *setup) { s.candidate.Participation.AllowRemoteSnooze = true }, true, true},
		{"a personal alarm", func(s *setup) { s.scope = domain.PersonalAlarm }, false, false},
		{"the actor not opted in", func(s *setup) { s.actor.Participation.OptedIn = false }, false, false},
		{"the actor's membership ended", func(s *setup) { s.actor.MembershipActive = false }, false, false},
		{"the actor's dismiss consent off", func(s *setup) { s.actor.Participation.AllowRemoteDismiss = false }, false, false},
		{"the actor's dismiss scope SELF", func(s *setup) { s.actor.Participation.DismissScope = domain.SelfDevices }, false, false},
		{"the other dismissed", func(s *setup) { s.candidate.Own = domain.OwnState{Kind: domain.OwnDismissed, Revision: 1} }, false, false},
		{"the other snoozed", func(s *setup) {
			until := planned.Add(5 * time.Minute)
			s.candidate.Own = domain.OwnState{Kind: domain.OwnSnoozed, SnoozeUntil: &until, OwnSnoozeCount: 1, Revision: 1}
		}, true, false},
		{"the other not opted in", func(s *setup) { s.candidate.Participation.OptedIn = false }, false, false},
		{"the other in another period", func(s *setup) { s.candidate.CurrentMembershipEpoch = &eight }, false, false},
		{"the other's membership ended", func(s *setup) { s.candidate.MembershipActive = false }, false, false},
		{"the actor's own row only", func(s *setup) {
			s.candidate.Participation.UserID = actorID
		}, false, false},
		{"nobody else", func(s *setup) { s.others = false }, false, false},
	} {
		s := base()
		c.change(&s)
		var candidates []domain.FanOutCandidate
		if s.others {
			candidates = append(candidates, s.candidate)
		}
		for typ, want := range map[domain.ActionType]bool{domain.Dismiss: c.dismiss, domain.Snooze: c.snooze} {
			got, err := domain.GroupActionReaches(s.scope, s.actor, typ, candidates)
			if err != nil {
				t.Fatalf("%s %s: %v", c.name, typ, err)
			}
			if got != want {
				t.Errorf("%s: %s reaches %t, want %t", c.name, typ, got, want)
			}
		}
	}
	bad := base()
	bad.candidate.Participation.SnoozeMinutes = 7
	if _, err := domain.GroupActionReaches(bad.scope, bad.actor, domain.Dismiss, []domain.FanOutCandidate{bad.candidate}); !errors.Is(err, domain.ErrInvalidInput) {
		t.Errorf("a candidate's 7-minute snooze: %v", err)
	}
	if _, err := domain.GroupActionReaches(bad.scope, base().actor, "WAKE", nil); !errors.Is(err, domain.ErrInvalidInput) {
		t.Errorf("an unknown type: %v", err)
	}
}
