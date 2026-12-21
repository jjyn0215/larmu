package domain_test

// Server behaviour of one occurrence: memberReducer serverView (SPEC.md 4.2), snoozeGate (5.2), consent (5.3) and
// consentMatrix (5.4).

import (
	"crypto/sha1"
	"encoding/hex"
	"fmt"
	"maps"
	"slices"
	"strings"
	"time"

	"larmu.app/server/internal/domain"
)

var (
	actionTypes   = []string{"DISMISS", "SNOOZE"}
	scopes        = []string{"SELF_DEVICES", "CONSENTED_GROUP"}
	alarmScopes   = []string{"PERSONAL", "GROUP"}
	ownKinds      = []string{"NONE", "SNOOZED", "DISMISSED"}
	memberStatus  = []string{"SCHEDULED", "RINGING", "SNOOZED", "DISMISSED", "MISSED", "EXPIRED"}
	dismissSource = []string{"SELF", "GROUP_APPLIED"}
)

// effectNamespace is the effect ID namespace (SPEC.md 2.6), written here and not taken from the domain.
const effectNamespace = "a61a50bd-9854-51e1-857a-376681c7f649"

// runnerUUID5 is UUIDv5 (RFC 9562 5.5) written in the runner, independent of the domain's: the first 16 bytes of
// SHA-1(namespace ‖ name) with version 5 and the RFC variant.
func runnerUUID5(namespace, name string) string {
	ns, err := hex.DecodeString(strings.ReplaceAll(namespace, "-", ""))
	if err != nil || len(ns) != 16 {
		panic(fixtureError{"namespace " + namespace + " is not a UUID"})
	}
	h := sha1.New()
	h.Write(ns)
	h.Write([]byte(name))
	b := h.Sum(nil)[:16]
	b[6] = b[6]&0x0f | 0x50
	b[8] = b[8]&0x3f | 0x80
	x := hex.EncodeToString(b)
	return x[0:8] + "-" + x[8:12] + "-" + x[12:16] + "-" + x[16:20] + "-" + x[20:]
}

// ownState reads an OwnState with the defaults NONE, null, 0 and "0" (SPEC.md 4.2 입력 기본값); nil reads as all defaults.
func ownState(o *obj) domain.OwnState {
	if o == nil {
		return domain.OwnState{Kind: domain.OwnNone}
	}
	return domain.OwnState{
		Kind:              domain.OwnKind(o.optEnum("kind", "NONE", ownKinds...)),
		SnoozeUntil:       o.optInstantOrNil("snoozeUntil"),
		OwnSnoozeCount:    o.optI32("ownSnoozeCount", 0),
		RemoteSnoozeCount: o.optI32("remoteSnoozeCount", 0),
		Revision:          o.optDec("revision", 0),
		ActionAt:          o.optInstantOrNil("actionAt"),
		LastActionID:      o.optStrOrNil("lastActionId"),
	}
}

// gate reads a MemberActionGate; absent fields are 0 and no remote snooze (SPEC.md 5.2, "빈 게이트").
func gate(it *item, o *obj) domain.MemberActionGate {
	g := domain.MemberActionGate{LastRemoteByActor: map[string]time.Time{}}
	if o == nil {
		return g
	}
	g.ActionRevision = o.optDec("actionRevision", 0)
	g.SnoozeCount = o.optI32("snoozeCount", 0)
	g.RemoteSnoozeCount = o.optI32("remoteSnoozeCount", 0)
	if o.has("lastRemoteByActor") {
		g.LastRemoteByActor = o.instantsByKey(it, "lastRemoteByActor")
	}
	return g
}

// gateText renders a gate for comparison: "actionRevision snoozeCount remoteSnoozeCount {actor=instant ...}".
func gateText(g domain.MemberActionGate) string {
	var last []string
	for _, actor := range slices.Sorted(maps.Keys(g.LastRemoteByActor)) {
		last = append(last, actor+"="+specInstant(g.LastRemoteByActor[actor]))
	}
	return fmt.Sprintf("%d %d %d {%s}", g.ActionRevision, g.SnoozeCount, g.RemoteSnoozeCount, strings.Join(last, " "))
}

// participation reads a Participation with the consent defaults (SPEC.md 5.3): alarmId = alarm, opted in, revision "1",
// membershipEpoch "7" when the key is absent (null is no epoch), snoozeMinutes 5, both scopes SELF_DEVICES, no consent,
// consent epochs "0". userID, when given, is the member (the actor's participation has no userId of its own).
func participation(o *obj, alarm string, userID *string) domain.Participation {
	seven := int64(7)
	p := domain.Participation{
		AlarmID:             o.optStr("alarmId", alarm),
		OptedIn:             o.optBool("optedIn", true),
		Revision:            o.optDec("revision", 1),
		MembershipEpoch:     o.optDecOrNil("membershipEpoch", &seven),
		SnoozeMinutes:       o.optI32("snoozeMinutes", 5),
		DismissScope:        domain.Scope(o.optEnum("dismissScope", "SELF_DEVICES", scopes...)),
		SnoozeScope:         domain.Scope(o.optEnum("snoozeScope", "SELF_DEVICES", scopes...)),
		AllowRemoteDismiss:  o.optBool("allowRemoteDismiss", false),
		AllowRemoteSnooze:   o.optBool("allowRemoteSnooze", false),
		DismissConsentEpoch: o.optDec("dismissConsentEpoch", 0),
		SnoozeConsentEpoch:  o.optDec("snoozeConsentEpoch", 0),
	}
	if userID != nil {
		p.UserID = *userID
	} else {
		p.UserID = o.str("userId")
	}
	return p
}

// checkUUIDParams reads parameters that must be canonical UUIDs (they name the occurrence, alarm or members).
func checkUUIDParams(s *suite, it *item, keys ...string) {
	for _, k := range keys {
		v := s.root.str(k)
		if c, err := domain.CanonicalUUID(v); err != nil || c != v {
			panic(fixtureError{fmt.Sprintf("parameter %s %q is not a lowercase UUID", k, v)})
		}
	}
}

func init() {
	suiteJudges["memberReducer"] = suiteJudge{
		// occurrenceId and self are the device sections' (scenarios); serverView needs only plannedAt.
		params: func(s *suite, it *item) {
			checkUUIDParams(s, it, "occurrenceId", "self")
			s.root.instant("plannedAt")
		},
		sections: judges{"serverView": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				planned := s.root.instant("plannedAt")
				own := ownState(c.optChild(it, "own"))
				var applied []domain.AppliedEffect
				for _, e := range c.children(it, "applied") {
					t := e.enum("type", actionTypes...)
					a := domain.AppliedEffect{Type: domain.ActionType(t), AppliedAt: e.instant("appliedAt")}
					if t == "SNOOZE" {
						until := e.instant("snoozeUntil")
						a.SnoozeUntil = &until
					}
					applied = append(applied, a)
				}
				views := c.children(it, "views")
				if len(views) == 0 {
					panic(fixtureError{"a serverView case without views judges nothing"})
				}
				for i, view := range views {
					now := view.instant("now")
					got, err := domain.ProjectMember(planned, own, applied, now)
					if err != nil {
						it.failf("views[%d] at %s: %v", i, specInstant(now), err)
						continue
					}
					what := fmt.Sprintf("views[%d] at %s", i, specInstant(now))
					it.eq(what+" status", view.enum("status", memberStatus...), string(got.Status))
					var source *string
					if got.DismissSource != nil {
						x := string(*got.DismissSource)
						source = &x
					}
					it.eq(what+" dismissSource", textOrNull(view.enumOrNil("dismissSource", dismissSource...)), textOrNull(source))
				}
			})
		}},
	}

	suiteJudges["snoozeGate"] = suiteJudge{
		params: func(s *suite, it *item) {
			checkUUIDParams(s, it, "actor")
			s.root.instant("plannedAt")
		},
		sections: judges{
			"matrix": func(s *suite, sec *section, v any) {
				sec.each(v, func(it *item, o *obj) {
					own, remote := o.i32("ownSnoozeCount"), o.i32("remoteSnoozeCount")
					g := domain.MemberActionGate{SnoozeCount: own + remote, RemoteSnoozeCount: remote}
					// No remote snooze yet, so the time does not matter.
					skip := g.RemoteSkip(s.root.str("actor"), s.root.instant("plannedAt"))
					it.eq("remoteSkip", textOrNull(o.enumOrNil("remoteSkip", "REMOTE_LIMIT", "TOTAL_LIMIT", "COOLDOWN")), skipText(skip))
					it.eq("ownAllowed", o.boolean("ownAllowed"), g.OwnAllowed())
				})
			},
			"cooldown": func(s *suite, sec *section, v any) {
				sec.each(v, func(it *item, o *obj) {
					g := domain.MemberActionGate{LastRemoteByActor: o.instantsByKey(it, "lastRemoteByActor")}
					skip := g.RemoteSkip(s.root.str("actor"), o.instant("now"))
					it.eq("remoteSkip", textOrNull(o.enumOrNil("expect", "REMOTE_LIMIT", "TOTAL_LIMIT", "COOLDOWN")), skipText(skip))
				})
			},
			"ownActions": func(s *suite, sec *section, v any) {
				sec.each(v, func(it *item, c *obj) {
					own, g := ownState(c.child(it, "own")), gate(it, c.child(it, "gate"))
					rq := c.child(it, "request")
					req := domain.OwnActionRequest{
						ActionID:           rq.str("actionId"),
						Type:               domain.ActionType(rq.enum("type", actionTypes...)),
						BaseMemberRevision: rq.dec("baseMemberRevision"),
						ClientActionAt:     rq.instant("clientActionAt"),
						SnoozeUntil:        rq.optInstantOrNil("snoozeUntil"),
					}
					ex := c.child(it, "expected")
					result := ex.enum("result", "ACCEPTED", "ALREADY_DISMISSED", "CONFLICT", "REJECTED")
					code := ex.optStr("code", "")
					before := gateText(g)
					out, err := domain.AcceptOwnAction(s.root.instant("plannedAt"), own, g, c.instant("now"), req)
					if err != nil {
						it.failf("result 기대 <%s> 실제 <%v>", result, err)
						return
					}
					it.eq("result", result, string(out.Result))
					it.eq("code", code, out.Code)
					if e := ex.optChild(it, "own"); e != nil {
						compareOwn(it, e, out.Own)
					}
					if e := ex.optChild(it, "gate"); e != nil {
						if e.has("actionRevision") {
							it.eq("gate.actionRevision", e.dec("actionRevision"), out.Gate.ActionRevision)
						}
						if e.has("snoozeCount") {
							it.eq("gate.snoozeCount", e.i32("snoozeCount"), out.Gate.SnoozeCount)
						}
						if e.has("remoteSnoozeCount") {
							it.eq("gate.remoteSnoozeCount", e.i32("remoteSnoozeCount"), out.Gate.RemoteSnoozeCount)
						}
					}
					// SPEC.md 5.2: only an accepted action writes, and it records when and which action; the input gate is
					// never written in place.
					it.eq("input gate after the call", before, gateText(g))
					if out.Result == domain.OwnAccepted {
						it.eq("own.actionAt", specInstant(req.ClientActionAt), specInstantOrNull(out.Own.ActionAt))
						it.eq("own.lastActionId", req.ActionID, textOrNull(out.Own.LastActionID))
					} else {
						it.eq("own unchanged", fmt.Sprintf("%+v", ownText(own)), fmt.Sprintf("%+v", ownText(out.Own)))
						it.eq("gate unchanged", before, gateText(out.Gate))
					}
				})
			},
		},
	}

	suiteJudges["consent"] = suiteJudge{
		params: func(s *suite, it *item) {
			checkUUIDParams(s, it, "alarm", "actionId")
			s.root.instant("plannedAt")
		},
		sections: judges{
			"policy":     judgePolicy,
			"fanOut":     judgeFanOut,
			"visibility": judgeVisibility,
			"groupView":  judgeGroupView,
		},
	}

	suiteJudges["consentMatrix"] = suiteJudge{
		params: func(s *suite, it *item) {
			checkUUIDParams(s, it, "alarm", "actor", "target")
			for _, k := range []string{"plannedAt", "clientActionAt", "serverReceivedAt", "ringingReportedAt"} {
				s.root.instant(k)
			}
		},
		sections: judges{"cases": judgeConsentMatrix},
	}
}

func skipText(s domain.RemoteSkip) string {
	if s == domain.RemoteAllowed {
		return "null"
	}
	return string(s)
}

// ownText renders every OwnState field.
func ownText(s domain.OwnState) string {
	return fmt.Sprintf("%s %s %d %d %d %s %s", s.Kind, specInstantOrNull(s.SnoozeUntil), s.OwnSnoozeCount, s.RemoteSnoozeCount,
		s.Revision, specInstantOrNull(s.ActionAt), textOrNull(s.LastActionID))
}

// compareOwn compares the fields the fixture lists (null is null).
func compareOwn(it *item, e *obj, got domain.OwnState) {
	for _, k := range slices.Sorted(maps.Keys(e.m)) {
		switch k {
		case "kind":
			it.eq("own.kind", e.enum(k, ownKinds...), string(got.Kind))
		case "snoozeUntil":
			it.eq("own.snoozeUntil", specInstantOrNull(e.instantOrNil(k)), specInstantOrNull(got.SnoozeUntil))
		case "actionAt":
			it.eq("own.actionAt", specInstantOrNull(e.instantOrNil(k)), specInstantOrNull(got.ActionAt))
		case "ownSnoozeCount":
			it.eq("own.ownSnoozeCount", e.i32(k), got.OwnSnoozeCount)
		case "remoteSnoozeCount":
			it.eq("own.remoteSnoozeCount", e.i32(k), got.RemoteSnoozeCount)
		case "revision":
			it.eq("own.revision", e.dec(k), got.Revision)
		case "lastActionId":
			it.eq("own.lastActionId", textOrNull(e.strOrNil(k)), textOrNull(got.LastActionID))
		}
	}
}

func judgePolicy(s *suite, sec *section, v any) {
	sec.each(v, func(it *item, c *obj) {
		alarm := s.root.str("alarm")
		p := participation(c.child(it, "start"), alarm, nil)
		for i, op := range c.children(it, "ops") {
			what := fmt.Sprintf("ops[%d]", i)
			var err error
			switch name := op.enum("op", "setAllow", "revoke", "setScope"); name {
			case "setAllow":
				p, err = p.SetAllow(domain.ActionType(op.enum("type", actionTypes...)), op.boolean("allow"))
			case "revoke":
				var types []domain.ActionType
				for j, t := range op.strs("types") {
					if !slices.Contains(actionTypes, t) {
						panic(fixtureError{fmt.Sprintf("%s.types[%d] %q is not DISMISS or SNOOZE", op.path, j, t)})
					}
					types = append(types, domain.ActionType(t))
				}
				p, err = p.Revoke(types...)
			case "setScope":
				var change domain.ScopeChange
				p, change, err = p.SetScope(domain.ActionType(op.enum("type", actionTypes...)), domain.Scope(op.enum("scope", scopes...)),
					domain.AlarmScope(op.enum("alarmScope", alarmScopes...)))
				if err == nil {
					it.eq(what+" setScope", op.enum("expect", "OK", "PERSONAL_SELF_ONLY", "CONSENT_REQUIRED"), string(change))
				}
			}
			if err != nil {
				it.failf("%s: %v", what, err)
				return
			}
		}
		ex := c.child(it, "expected")
		for _, k := range slices.Sorted(maps.Keys(ex.m)) {
			var want, got any
			switch k {
			case "allowRemoteDismiss":
				want, got = ex.boolean(k), p.AllowRemoteDismiss
			case "allowRemoteSnooze":
				want, got = ex.boolean(k), p.AllowRemoteSnooze
			case "dismissConsentEpoch":
				want, got = ex.dec(k), p.DismissConsentEpoch
			case "snoozeConsentEpoch":
				want, got = ex.dec(k), p.SnoozeConsentEpoch
			case "dismissScope":
				want, got = ex.enum(k, scopes...), string(p.DismissScope)
			case "snoozeScope":
				want, got = ex.enum(k, scopes...), string(p.SnoozeScope)
			case "revision":
				want, got = ex.dec(k), p.Revision
			default:
				continue // reported as an unknown key
			}
			it.eq(k, want, got)
		}
	})
}

// effectText renders an effect's fields as the fixture lists them (SPEC.md 5.3 expected effects, absent = null).
func effectText(target, typ string, consentEpoch int64, membershipEpoch *int64, expires time.Time, until *time.Time, snoozes, remote *int,
	cycle, visible *string) string {
	n := func(p *int) string {
		if p == nil {
			return "null"
		}
		return fmt.Sprint(*p)
	}
	me := "null"
	if membershipEpoch != nil {
		me = fmt.Sprint(*membershipEpoch)
	}
	return fmt.Sprintf("target=%s type=%s targetConsentEpoch=%d membershipEpoch=%s expiresAt=%s snoozeUntil=%s snoozeCount=%s "+
		"remoteSnoozeCount=%s ringingCycleId=%s visibleActorId=%s", target, typ, consentEpoch, me, specInstant(expires),
		specInstantOrNull(until), n(snoozes), n(remote), textOrNull(cycle), textOrNull(visible))
}

var (
	noFanOutReasons = []string{"SELF_SCOPE", "PERSONAL_ALARM", "ACTOR_NOT_PARTICIPATING", "ACTOR_CONSENT_OFF", "ACTOR_SCOPE_SELF",
		"TOO_LATE", "NOT_STARTED", "OCCURRENCE_CLOSED"}
	skipReasons = []string{"NOT_PARTICIPATING", "CONSENT_OFF", "TERMINAL", "ALREADY_SNOOZED", "NOT_RINGING", "REMOTE_LIMIT",
		"TOTAL_LIMIT", "COOLDOWN", "PAST_EXPIRY"}
)

func noFanOutText(s string) string {
	if s == "" {
		return "null"
	}
	return s
}

func judgeFanOut(s *suite, sec *section, v any) {
	sec.each(v, func(it *item, c *obj) {
		alarm, actionID, planned := s.root.str("alarm"), s.root.str("actionId"), s.root.instant("plannedAt")
		a := c.child(it, "actor")
		actorID := a.str("userId")
		actor := domain.FanOutActor{
			Participation:    participation(a.child(it, "participation"), alarm, &actorID),
			MembershipActive: a.optBool("membershipActive", true),
			ShareResponse:    a.optBool("shareResponse", false),
		}
		rq := c.child(it, "request")
		req := domain.GroupActionRequest{
			ActionID:       actionID,
			Type:           domain.ActionType(rq.enum("type", actionTypes...)),
			RequestedScope: domain.Scope(rq.enum("requestedScope", scopes...)),
			ClientActionAt: rq.instant("clientActionAt"),
		}
		seven := int64(7)
		var candidates []domain.FanOutCandidate
		for _, co := range c.children(it, "candidates") {
			cand := domain.FanOutCandidate{
				Participation:          participation(co.child(it, "participation"), alarm, nil),
				MembershipActive:       co.optBool("membershipActive", true),
				CurrentMembershipEpoch: co.optDecOrNil("currentMembershipEpoch", &seven),
				Own:                    ownState(co.optChild(it, "own")),
				Gate:                   gate(it, co.optChild(it, "gate")),
			}
			if r := co.optChild(it, "ringing"); r != nil {
				cand.Ringing = &domain.RingingEvidence{ReportedAt: r.instant("reportedAt"), Ringing: r.boolean("ringing"), CycleID: r.str("cycleId")}
			}
			candidates = append(candidates, cand)
		}
		var gatesBefore []string
		for _, cand := range candidates {
			gatesBefore = append(gatesBefore, gateText(cand.Gate))
		}
		got, err := domain.FanOutGroupAction(domain.AlarmScope(c.enum("alarmScope", alarmScopes...)), planned, actor, req,
			c.instant("serverReceivedAt"), candidates)
		if err != nil {
			it.failf("fan-out: %v", err)
			return
		}
		ex := c.child(it, "expected")
		it.eq("noFanOut", textOrNull(ex.enumOrNil("noFanOut", noFanOutReasons...)), noFanOutText(got.NoFanOut))

		var want, have []string
		for _, e := range ex.children(it, "effects") {
			want = append(want, effectText(e.str("targetUserId"), e.enum("type", actionTypes...), e.dec("targetConsentEpoch"),
				e.decOrNil("membershipEpoch"), e.instant("expiresAt"), e.optInstantOrNil("snoozeUntil"), e.optI32OrNil("snoozeCount"),
				e.optI32OrNil("remoteSnoozeCount"), e.optStrOrNil("ringingCycleId"), e.strOrNil("visibleActorId")))
		}
		for _, e := range got.Effects {
			have = append(have, effectText(e.TargetUserID, string(e.Type), e.TargetConsentEpoch, e.MembershipEpoch, e.ExpiresAt,
				e.SnoozeUntil, e.SnoozeCount, e.RemoteSnoozeCount, e.RingingCycleID, e.VisibleActorID))
			// SPEC.md 5.3-5: effectId = effect ID (3.3) of (actionId, target, type), computed here independently.
			it.eq("effectId of "+e.TargetUserID, runnerUUID5(effectNamespace, actionID+"|"+e.TargetUserID+"|"+string(e.Type)), e.EffectID)
		}
		it.eq("effects", strings.Join(want, "\n"), strings.Join(have, "\n"))

		skipped := ex.child(it, "skipped")
		wantSkipped := map[string]string{}
		for k := range skipped.m {
			wantSkipped[k] = skipped.enum(k, skipReasons...)
		}
		it.eq("skipped", fmt.Sprint(wantSkipped), fmt.Sprint(got.Skipped))

		gates := ex.child(it, "gates")
		wantGates, haveGates := map[string]string{}, map[string]string{}
		for k := range gates.m {
			g := gates.child(it, k)
			// An expected gate lists every field.
			wantGates[k] = gateText(domain.MemberActionGate{ActionRevision: g.dec("actionRevision"), SnoozeCount: g.i32("snoozeCount"),
				RemoteSnoozeCount: g.i32("remoteSnoozeCount"), LastRemoteByActor: g.instantsByKey(it, "lastRemoteByActor")})
		}
		for k, g := range got.Gates {
			haveGates[k] = gateText(g)
		}
		it.eq("gates", fmt.Sprint(wantGates), fmt.Sprint(haveGates))

		var gatesAfter []string
		for _, cand := range candidates {
			gatesAfter = append(gatesAfter, gateText(cand.Gate))
		}
		it.eq("input gates after the call", strings.Join(gatesBefore, "; "), strings.Join(gatesAfter, "; "))
	})
}

func judgeVisibility(s *suite, sec *section, v any) {
	sec.each(v, func(it *item, c *obj) {
		var source *domain.DismissSource
		if x := c.enumOrNil("source", dismissSource...); x != nil {
			ds := domain.DismissSource(*x)
			source = &ds
		}
		got := domain.ViewResponse(c.str("viewer"), c.str("member"), c.boolean("shareResponse"),
			domain.MemberStatus(c.enum("status", memberStatus...)), source)
		ex := c.child(it, "expected")
		it.eq("visible", ex.boolean("visible"), got.Visible)
		gotStatus := "null"
		if got.Status != "" {
			gotStatus = string(got.Status)
		}
		it.eq("status", textOrNull(ex.enumOrNil("status", memberStatus...)), gotStatus)
		it.eq("source", textOrNull(ex.enumOrNil("source", dismissSource...)), sourceText(got.Source))
	})
}

func sourceText(s *domain.DismissSource) string {
	if s == nil {
		return "null"
	}
	return string(*s)
}

func judgeGroupView(s *suite, sec *section, v any) {
	sec.each(v, func(it *item, c *obj) {
		var rows []domain.GroupRow
		for _, r := range c.children(it, "rows") {
			row := domain.GroupRow{UserID: r.str("userId"), ShareResponse: r.boolean("shareResponse"),
				Status: domain.MemberStatus(r.enum("status", memberStatus...)), RespondedAt: r.instantOrNil("respondedAt")}
			if x := r.enumOrNil("source", dismissSource...); x != nil {
				ds := domain.DismissSource(*x)
				row.Source = &ds
			}
			rows = append(rows, row)
		}
		got := domain.ViewGroup(c.str("viewer"), rows)
		ex := c.child(it, "expected")
		var have []string
		for _, r := range got.Rows {
			have = append(have, fmt.Sprintf("%s %s %s %s", r.UserID, r.Status, sourceText(r.Source), specInstantOrNull(r.RespondedAt)))
		}
		it.eq("rows", strings.Join(ex.strs("rows"), "\n"), strings.Join(have, "\n"))
		it.eq("hiddenCount", ex.i32("hiddenCount"), got.HiddenCount)
		it.eq("publicUpdatedAt", specInstantOrNull(ex.instantOrNil("publicUpdatedAt")), specInstantOrNull(got.PublicUpdatedAt))
	})
}

// judgeConsentMatrix runs the 96 PRD 9.1 combinations through the same fan-out (SPEC.md 5.4) with the fixed inputs: a group
// alarm, the actor's participation with only that type's consent and scope set, a target with both consent epochs "1", active
// with epoch "7", own NONE, an empty gate and fresh ringing evidence.
func judgeConsentMatrix(s *suite, sec *section, v any) {
	actorStates := map[string]struct {
		allow bool
		scope string
	}{"off": {false, "SELF_DEVICES"}, "allow-self": {true, "SELF_DEVICES"}, "allow-group": {true, "CONSENTED_GROUP"}}
	sec.each(v, func(it *item, c *obj) {
		alarm, actorID, target := s.root.str("alarm"), s.root.str("actor"), s.root.str("target")
		typ := domain.ActionType(c.enum("type", actionTypes...))
		label := c.enum("actor", "off", "allow-self", "allow-group")
		allow, scope := c.boolean("actorAllow"), c.enum("actorScope", scopes...)
		if st := actorStates[label]; st.allow != allow || st.scope != scope {
			panic(fixtureError{fmt.Sprintf("actor %s is not actorAllow %v, actorScope %s", label, allow, scope)})
		}
		seven := int64(7)
		ap := domain.Participation{AlarmID: alarm, UserID: actorID, OptedIn: true, Revision: 1, MembershipEpoch: &seven, SnoozeMinutes: 5,
			DismissScope: domain.SelfDevices, SnoozeScope: domain.SelfDevices}
		if typ == domain.Dismiss {
			ap.AllowRemoteDismiss, ap.DismissScope = allow, domain.Scope(scope)
		} else {
			ap.AllowRemoteSnooze, ap.SnoozeScope = allow, domain.Scope(scope)
		}
		tp := domain.Participation{AlarmID: alarm, UserID: target, OptedIn: true, Revision: 1, MembershipEpoch: &seven, SnoozeMinutes: 5,
			DismissScope: domain.SelfDevices, SnoozeScope: domain.SelfDevices, AllowRemoteDismiss: c.boolean("recipientAllowDismiss"),
			AllowRemoteSnooze: c.boolean("recipientAllowSnooze"), DismissConsentEpoch: 1, SnoozeConsentEpoch: 1}
		cand := domain.FanOutCandidate{Participation: tp, MembershipActive: true, CurrentMembershipEpoch: &seven,
			Own: domain.OwnState{Kind: domain.OwnNone}, Gate: domain.MemberActionGate{LastRemoteByActor: map[string]time.Time{}},
			Ringing: &domain.RingingEvidence{ReportedAt: s.root.instant("ringingReportedAt"), Ringing: true, CycleID: "matrix-cycle"}}
		req := domain.GroupActionRequest{ActionID: "6f1e3a3c-0c1b-4c2e-9a4d-2b9f0e7d5c11", Type: typ,
			RequestedScope: domain.Scope(c.enum("requested", scopes...)), ClientActionAt: s.root.instant("clientActionAt")}
		got, err := domain.FanOutGroupAction(domain.GroupAlarm, s.root.instant("plannedAt"),
			domain.FanOutActor{Participation: ap, MembershipActive: true, ShareResponse: c.boolean("shareResponse")}, req,
			s.root.instant("serverReceivedAt"), []domain.FanOutCandidate{cand})
		if err != nil {
			it.failf("fan-out: %v", err)
			return
		}
		it.eq("noFanOut", textOrNull(c.enumOrNil("noFanOut", noFanOutReasons...)), noFanOutText(got.NoFanOut))
		targeted := false
		for _, e := range got.Effects {
			targeted = targeted || e.TargetUserID == target && e.Type == typ
		}
		it.eq("targeted", c.boolean("targeted"), targeted)
		var skipped *string
		if r, ok := got.Skipped[target]; ok {
			skipped = &r
		}
		it.eq("skipped", textOrNull(c.enumOrNil("skipped", skipReasons...)), textOrNull(skipped))
		var visible *string
		if len(got.Effects) > 0 {
			visible = got.Effects[0].VisibleActorID
		}
		it.eq("visibleActorId", textOrNull(c.strOrNil("visibleActorId")), textOrNull(visible))
	})
}
