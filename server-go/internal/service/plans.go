package service

import (
	"cmp"
	"context"
	"fmt"
	"slices"
	"strings"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/labels"
	"larmu.app/server/internal/store"
)

// Window and item bounds of the server-computed schedules (Core.kt Limits).
const (
	PlanMaxDays      = 31
	PlanMaxItems     = 2000
	RingPlanMaxDays  = 7
	RingPlanMaxItems = 200
)

// lateRingWindow is RingingContract.LATE_RING_WINDOW: a skipped occurrence may still ring this long after it was due.
const lateRingWindow = 10 * time.Minute

// occurrenceWindow is Events.kt OCCURRENCE_WINDOW (RingingContract.OCCURRENCE_EXPIRY): how far back an open occurrence goes.
const occurrenceWindow = domain.OccurrenceOpenFor

const day = 24 * time.Hour

// ViewQuery is the rendering a read route's query asks for (displayZoneId, formatLocale, hourCycle, uiLanguage), each
// nil when absent.
type ViewQuery struct{ Zone, FormatLocale, HourCycle, UILanguage *string }

// viewPrefs is Alarms.kt ViewPrefs: the zone, format locale, hour cycle and UI language a label is made with.
type viewPrefs struct {
	zone         string
	loc          *time.Location
	formatLocale string
	hourCycle    api.HourCycle
	uiLanguage   *string
}

// prefs is Alarms.kt prefs (:476-485): the query's values over the account's, read in this order — the user row, the zone
// (Zones.requireIana: 400 INVALID_REQUEST, and the names Kotlin's java.time refuses, writableZone), the format locale (400
// INVALID_LOCALE), the hour cycle (upper-cased, H12 or H23, else 400 INVALID_HOUR_CYCLE), the UI language (400
// INVALID_LOCALE; the account's is not checked).
func (a *App) prefs(ctx context.Context, q *store.Queries, p Principal, v ViewQuery) (viewPrefs, error) {
	user, err := q.UserByID(ctx, p.UserID)
	if err != nil {
		return viewPrefs{}, err
	}
	pr := viewPrefs{zone: user.DisplayZoneID, formatLocale: user.FormatLocale, hourCycle: api.HourCycle(user.HourCycle), uiLanguage: &user.UiLanguage}
	if v.Zone != nil {
		pr.zone = *v.Zone
	}
	if err := writableZone(pr.zone); err != nil {
		return viewPrefs{}, err
	}
	if pr.loc, err = domain.LoadZone(pr.zone); err != nil {
		return viewPrefs{}, err
	}
	if v.FormatLocale != nil {
		pr.formatLocale = *v.FormatLocale
	}
	if err := validLocale(pr.formatLocale); err != nil {
		return viewPrefs{}, err
	}
	if v.HourCycle != nil {
		switch h := api.HourCycle(strings.ToUpper(*v.HourCycle)); h {
		case api.H12, api.H23:
			pr.hourCycle = h
		default:
			return viewPrefs{}, httpx.BadRequest("INVALID_HOUR_CYCLE")
		}
	}
	if v.UILanguage != nil {
		if err := validLocale(*v.UILanguage); err != nil {
			return viewPrefs{}, err
		}
		pr.uiLanguage = v.UILanguage
	}
	return pr, nil
}

// label is Labels.label with the viewer's prefs; labels.ErrLocale is the exception Kotlin answers 500 to.
func (pr viewPrefs) label(at time.Time) (string, error) {
	return labels.Label(at, pr.loc, pr.formatLocale, pr.hourCycle == api.H23, pr.uiLanguage)
}

// occurrenceDto is Alarms.kt occurrenceDto: the alarm's local date and the viewer's, the viewer's label.
func occurrenceDto(o domain.Occurrence, alarmID string, pr viewPrefs, title *string, scope *domain.AlarmScope) (api.PlanOccurrenceDto, error) {
	l, err := pr.label(o.PlannedAt)
	if err != nil {
		return api.PlanOccurrenceDto{}, err
	}
	return api.PlanOccurrenceDto{OccurrenceID: o.ID, AlarmID: alarmID, ScheduleVersion: api.Dec(o.ScheduleVersion),
		PlannedAt: api.Instant(o.PlannedAt), AlarmLocalDate: api.LocalDate{Date: o.LocalDate},
		DisplayLocalDate: api.LocalDate{Date: domain.DateOf(o.PlannedAt, pr.loc)}, LocalLabel: l, Title: title, Scope: scope}, nil
}

// timeline is AlarmRecord.timeline: every kept version and the deletion.
func (a alarmRecord) timeline() (*domain.Timeline, error) {
	vs := make([]domain.ScheduleVersion, len(a.versions))
	for i, v := range a.versions {
		rule, err := ruleOf(v)
		if err != nil {
			return nil, err
		}
		vs[i] = domain.ScheduleVersion{Version: v.Version, EffectiveAt: v.EffectiveAt, Rule: rule}
	}
	return domain.NewTimeline(a.row.ID.String(), vs, a.row.DeletedAt)
}

// planOf is OccurrencePlanner.plan(alarm.timeline, from, until). A stored version the domain refuses is 400 INVALID_REQUEST,
// as Kotlin answers a stored zone its java.time refuses (Core.kt:279-283): here a SystemV/* zone, which Kotlin plans and Go's
// tzdb list lacks (README 알려진 차이 17).
func planOf(a alarmRecord, from, until time.Time) ([]domain.Occurrence, error) {
	t, err := a.timeline()
	if err != nil {
		return nil, invalidRequest(err)
	}
	occ, err := t.Plan(from, until)
	return occ, invalidRequest(err)
}

// window is the plan routes' window check: 400 PLAN_WINDOW_TOO_LARGE when it ends before it starts or spans more than
// maxDays.
func window(start, end time.Time, maxDays int) error {
	if end.Before(start) || end.Sub(start) > time.Duration(maxDays)*day {
		return httpx.BadRequest("PLAN_WINDOW_TOO_LARGE")
	}
	return nil
}

// AlarmPlan is GET /alarms/{id}/plan (Alarms.kt plan): the prefs, then a readable alarm (404), then the window (from or
// now, to or from + 7 days, at most 31 days); the alarm's occurrences in it with the viewer's labels.
func (a *App) AlarmPlan(ctx context.Context, p Principal, alarmID uuid.UUID, from, until *time.Time, v ViewQuery) (api.AlarmPlanProjection, error) {
	var out api.AlarmPlanProjection
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		pr, err := a.prefs(ctx, q, p, v)
		if err != nil {
			return err
		}
		r, err := a.requireReadable(ctx, q, p, alarmID, false)
		if err != nil {
			return err
		}
		now := a.Now()
		start := now
		if from != nil {
			start = *from
		}
		end := start.Add(7 * day)
		if until != nil {
			end = *until
		}
		if err := window(start, end, PlanMaxDays); err != nil {
			return err
		}
		occ, err := planOf(r.alarm, start, end)
		if err != nil {
			return err
		}
		cur, err := r.alarm.current()
		if err != nil {
			return err
		}
		out = api.AlarmPlanProjection{AlarmID: r.alarm.row.ID.String(), ScheduleVersion: api.Dec(cur.Version),
			PlanAlgorithmVersion: domain.PlanAlgorithmVersion, DisplayZoneID: pr.zone, FormatLocale: pr.formatLocale,
			HourCycle: pr.hourCycle, Occurrences: []api.PlanOccurrenceDto{}, GeneratedAt: api.Instant(now)}
		for _, o := range occ {
			d, err := occurrenceDto(o, out.AlarmID, pr, nil, nil)
			if err != nil {
				return err
			}
			out.Occurrences = append(out.Occurrences, d)
		}
		return nil
	})
	return out, err
}

// viewerAlarm is Plans.kt ViewerAlarm: an alarm the user can read now and whether the user takes part in it (a personal
// alarm always; a group alarm opted in during the current membership period).
type viewerAlarm struct {
	alarm   alarmRecord
	optedIn bool
}

// viewerOccurrence is Plans.kt ViewerOccurrence.
type viewerOccurrence struct {
	source     *viewerAlarm
	occurrence domain.Occurrence
}

// viewerAlarms is Plans.kt viewerAlarms: the user's personal alarms and the alarms of the groups the user is a current
// member of, alive, or with deletedAfter also those deleted after it.
func viewerAlarms(ctx context.Context, q *store.Queries, userID uuid.UUID, deletedAfter *time.Time) ([]viewerAlarm, error) {
	ms, err := q.ActiveMembershipsOfUser(ctx, userID)
	if err != nil {
		return nil, err
	}
	epochs := make(map[uuid.UUID]int64, len(ms))
	groups := make([]uuid.UUID, 0, len(ms))
	for _, m := range ms {
		epochs[m.GroupID] = m.MembershipEpoch
		groups = append(groups, m.GroupID)
	}
	rows, err := q.ViewerAlarms(ctx, store.ViewerAlarmsParams{UserID: &userID, GroupIds: groups, DeletedAfter: deletedAfter})
	if err != nil {
		return nil, err
	}
	alarms, err := withVersions(ctx, q, rows)
	if err != nil || len(alarms) == 0 {
		return nil, err
	}
	ids := make([]uuid.UUID, len(alarms))
	for i, al := range alarms {
		ids[i] = al.row.ID
	}
	parts, err := q.OptedInParticipationsOfAlarms(ctx, store.OptedInParticipationsOfAlarmsParams{UserID: userID, AlarmIds: ids})
	if err != nil {
		return nil, err
	}
	optedIn := make(map[uuid.UUID]*int64, len(parts))
	for _, pt := range parts {
		optedIn[pt.AlarmID] = pt.MembershipEpoch
	}
	out := make([]viewerAlarm, len(alarms))
	for i, al := range alarms {
		out[i] = viewerAlarm{alarm: al, optedIn: true}
		if al.scope() == domain.GroupAlarm {
			if al.row.GroupID == nil {
				return nil, fmt.Errorf("group alarm %s has no group", al.row.ID)
			}
			e, member := epochs[*al.row.GroupID]
			if !member {
				return nil, fmt.Errorf("group alarm %s of a group the user is not in", al.row.ID) // epochs.getValue
			}
			got, ok := optedIn[al.row.ID]
			out[i].optedIn = ok && got != nil && *got == e
		}
	}
	return out, nil
}

// viewerOccurrences is Plans.kt viewerOccurrences: the alarms' occurrences with from ≤ plannedAt < until, by plannedAt
// and then the alarm ID's text.
func viewerOccurrences(alarms []viewerAlarm, from, until time.Time) ([]viewerOccurrence, error) {
	var out []viewerOccurrence
	for i := range alarms {
		occ, err := planOf(alarms[i].alarm, from, until)
		if err != nil {
			return nil, err
		}
		for _, o := range occ {
			out = append(out, viewerOccurrence{source: &alarms[i], occurrence: o})
		}
	}
	slices.SortStableFunc(out, func(x, y viewerOccurrence) int {
		if c := x.occurrence.PlannedAt.Compare(y.occurrence.PlannedAt); c != 0 {
			return c
		}
		return cmp.Compare(x.source.alarm.row.ID.String(), y.source.alarm.row.ID.String())
	})
	return out, nil
}

// capByInstant is Plans.kt capByInstant: at most max items without splitting one instant, so the kept list is complete up
// to the returned until and from = until continues it; an instant that alone holds more than max is kept whole.
func capByInstant(items []viewerOccurrence, max int, until time.Time) ([]viewerOccurrence, bool, time.Time) {
	if len(items) <= max {
		return items, false, until
	}
	at := func(i int) time.Time { return items[i].occurrence.PlannedAt }
	end := max
	for end > 0 && at(end-1).Equal(at(max)) {
		end--
	}
	if end == 0 {
		end = max
		for end < len(items) && at(end).Equal(at(0)) {
			end++
		}
		if end == len(items) {
			return items, false, until
		}
	}
	return items[:end], true, at(end)
}

// SchedulePlan is GET /plan (Alarms.kt schedulePlan): the prefs, then the window (from or now, to or from + 7 days, at
// most 31 days); every occurrence of the alarms the caller can read, opted in or not, at most 2,000 by capByInstant.
func (a *App) SchedulePlan(ctx context.Context, p Principal, from, until *time.Time, v ViewQuery) (api.SchedulePlanResponse, error) {
	var out api.SchedulePlanResponse
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		pr, err := a.prefs(ctx, q, p, v)
		if err != nil {
			return err
		}
		now := a.Now()
		start := now
		if from != nil {
			start = *from
		}
		end := start.Add(7 * day)
		if until != nil {
			end = *until
		}
		if err := window(start, end, PlanMaxDays); err != nil {
			return err
		}
		alarms, err := viewerAlarms(ctx, q, p.UserID, nil)
		if err != nil {
			return err
		}
		occ, err := viewerOccurrences(alarms, start, end)
		if err != nil {
			return err
		}
		items, truncated, to := capByInstant(occ, PlanMaxItems, end)
		out = api.SchedulePlanResponse{DisplayZoneID: pr.zone, FormatLocale: pr.formatLocale, HourCycle: pr.hourCycle,
			From: api.Instant(start), To: api.Instant(to), Items: make([]api.PlanOccurrenceDto, 0, len(items)),
			GeneratedAt: api.Instant(now), Truncated: truncated}
		for _, it := range items {
			al := it.source.alarm
			title, scope := al.row.Title, al.scope()
			d, err := occurrenceDto(it.occurrence, al.row.ID.String(), pr, &title, &scope)
			if err != nil {
				return err
			}
			opted := it.source.optedIn
			d.OptedIn = &opted
			out.Items = append(out.Items, d)
		}
		return nil
	})
	return out, err
}

// Today is GET /today (Alarms.kt today): the prefs; the occurrences of the alarms the caller takes part in from an hour
// ago to a day ahead, each alarm's in turn in the database's order of the alarms (participatingAlarms), then sorted by
// plannedAt only (a stable sort, so one instant keeps that order).
func (a *App) Today(ctx context.Context, p Principal, v ViewQuery) (api.TodayResponse, error) {
	var out api.TodayResponse
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		pr, err := a.prefs(ctx, q, p, v)
		if err != nil {
			return err
		}
		now := a.Now()
		alarms, err := participatingAlarms(ctx, q, p.UserID)
		if err != nil {
			return err
		}
		items := []api.PlanOccurrenceDto{}
		for _, al := range alarms {
			occ, err := planOf(al, now.Add(-occurrenceWindow), now.Add(day))
			if err != nil {
				return err
			}
			for _, o := range occ {
				title, scope := al.row.Title, al.scope()
				d, err := occurrenceDto(o, al.row.ID.String(), pr, &title, &scope)
				if err != nil {
					return err
				}
				items = append(items, d)
			}
		}
		slices.SortStableFunc(items, func(x, y api.PlanOccurrenceDto) int {
			return time.Time(x.PlannedAt).Compare(time.Time(y.PlannedAt))
		})
		out = api.TodayResponse{DisplayZoneID: pr.zone, FormatLocale: pr.formatLocale, HourCycle: pr.hourCycle, Items: items,
			GeneratedAt: api.Instant(now)}
		return nil
	})
	return out, err
}

// requireRinger is Accounts.kt requireRinger: a browser session only while its device is registered to ring (403
// RINGER_NOT_ENABLED); an app session always.
func (a *App) requireRinger(ctx context.Context, q *store.Queries, p Principal) (*time.Time, error) {
	if p.Kind != Web {
		return nil, nil
	}
	d, err := q.DeviceByID(ctx, p.DeviceID)
	if err != nil {
		return nil, err
	}
	if d.RingerEnabledAt == nil {
		return nil, httpx.Forbidden("RINGER_NOT_ENABLED")
	}
	return d.RingerEnabledAt, nil
}

// boundOf is RingingContract.boundOf: the latest of the bounds that apply.
func boundOf(bounds ...*time.Time) *time.Time {
	var out *time.Time
	for _, b := range bounds {
		if b != nil && (out == nil || b.After(*out)) {
			out = b
		}
	}
	return out
}

// ringable is RingingContract.ringable: an occurrence is the account's to ring if something recorded it, there is no
// bound, it is after the bound, or it is not yet due.
func ringable(plannedAt, now time.Time, bound *time.Time, recorded bool) bool {
	return recorded || bound == nil || plannedAt.After(*bound) || plannedAt.After(now)
}

// RingPlan is GET /ring-plan (Alarms.kt ringPlan), in one REPEATABLE READ snapshot: requireRinger, the prefs, the window
// (from or now − 60 minutes, to or now + 48 hours, at most 7 days); the occurrences of the alarms the caller takes part in
// (alive, or deleted after the window starts), less those before the caller's bound that no own state records, at most
// 200 by capByInstant, each with the caller's own state, counts, settings and a held group command.
func (a *App) RingPlan(ctx context.Context, p Principal, from, until *time.Time, v ViewQuery) (api.RingPlanResponse, error) {
	var out api.RingPlanResponse
	err := a.SnapshotReadTx(ctx, func(q *store.Queries) error {
		ringer, err := a.requireRinger(ctx, q, p)
		if err != nil {
			return err
		}
		pr, err := a.prefs(ctx, q, p, v)
		if err != nil {
			return err
		}
		now := a.Now()
		start := now.Add(-occurrenceWindow)
		if from != nil {
			start = *from
		}
		end := now.Add(48 * time.Hour)
		if until != nil {
			end = *until
		}
		if err := window(start, end, RingPlanMaxDays); err != nil {
			return err
		}
		user, err := q.UserByID(ctx, p.UserID)
		if err != nil {
			return err
		}
		all, err := viewerAlarms(ctx, q, p.UserID, &start)
		if err != nil {
			return err
		}
		var alarms []viewerAlarm
		for _, va := range all {
			if va.optedIn {
				alarms = append(alarms, va)
			}
		}
		parts := map[uuid.UUID]participation{}
		if len(alarms) > 0 {
			ids := make([]uuid.UUID, len(alarms))
			for i, va := range alarms {
				ids[i] = va.alarm.row.ID
			}
			rows, err := q.ParticipationsOfUser(ctx, store.ParticipationsOfUserParams{UserID: p.UserID, AlarmIds: ids})
			if err != nil {
				return err
			}
			for _, r := range rows {
				parts[r.AlarmID] = participationOf(r)
			}
		}
		occ, err := viewerOccurrences(alarms, start, end)
		if err != nil {
			return err
		}
		occ, err = ringableOccurrences(ctx, q, p.UserID, occ, parts, ringer, now)
		if err != nil {
			return err
		}
		items, truncated, to := capByInstant(occ, RingPlanMaxItems, end)
		ids := make([]uuid.UUID, len(items))
		for i, it := range items {
			if ids[i], err = uuid.Parse(it.occurrence.ID); err != nil {
				return err
			}
		}
		own, gates := map[uuid.UUID]store.MemberState{}, map[uuid.UUID]store.MemberActionGate{}
		var stops map[uuid.UUID]*api.RingPlanRemoteStop
		if len(ids) > 0 {
			ss, err := q.MemberStatesOf(ctx, store.MemberStatesOfParams{UserID: p.UserID, OccurrenceIds: ids})
			if err != nil {
				return err
			}
			for _, s := range ss {
				own[s.OccurrenceID] = s
			}
			gs, err := q.GatesOf(ctx, store.GatesOfParams{UserID: p.UserID, OccurrenceIds: ids})
			if err != nil {
				return err
			}
			for _, g := range gs {
				gates[g.OccurrenceID] = g
			}
			if stops, err = remoteStops(ctx, q, p.UserID, ids, parts, now); err != nil {
				return err
			}
		}
		out = api.RingPlanResponse{UserID: p.UserID.String(), ServerNow: api.Instant(now), GeneratedAt: api.Instant(now),
			Cursor: api.Dec(user.EventSeq), From: api.Instant(start), To: api.Instant(to), Truncated: truncated,
			Items: make([]api.RingPlanItem, 0, len(items))}
		for i, it := range items {
			o, al := it.occurrence, it.source.alarm
			part, ok := parts[al.row.ID]
			if !ok {
				part = ownerParticipation(al.row.ID, p.UserID)
			}
			kind, revision, snoozeUntil := domain.OwnNone, int64(0), (*time.Time)(nil)
			if s, ok := own[ids[i]]; ok {
				kind, revision, snoozeUntil = domain.OwnKind(s.OwnKind), s.Revision, s.OwnSnoozeUntil
			}
			l, err := pr.label(o.PlannedAt)
			if err != nil {
				return err
			}
			item := api.RingPlanItem{OccurrenceID: o.ID, AlarmID: al.row.ID.String(), ScheduleVersion: api.Dec(o.ScheduleVersion),
				PlannedAt: api.Instant(o.PlannedAt), ExpiresAt: api.Instant(domain.ExpiresAt(o.PlannedAt)),
				LateRingUntil: api.Instant(o.PlannedAt.Add(lateRingWindow)), Title: al.row.Title, Scope: al.scope(),
				GroupID: uuidText(al.row.GroupID), LocalLabel: l, OwnState: kind, SnoozeUntil: api.InstantPtr(snoozeUntil),
				MemberRevision: api.Dec(revision), SnoozeMinutes: part.SnoozeMinutes, DismissScope: part.DismissScope,
				SnoozeScope: part.SnoozeScope, RemoteStopped: stops[ids[i]], Sound: part.Sound}
			if g, ok := gates[ids[i]]; ok {
				item.SnoozeCount, item.RemoteSnoozeCount = int(g.SnoozeCount), int(g.RemoteSnoozeCount)
			}
			out.Items = append(out.Items, item)
		}
		return nil
	})
	return out, err
}

// ringableOccurrences is Alarms.kt ringableOccurrences (S1-d9): an occurrence at or before its bound (the alarm came to
// the server, the caller opted in, a browser registered to ring) and already due stays only where the caller's own state
// records it.
func ringableOccurrences(ctx context.Context, q *store.Queries, userID uuid.UUID, occ []viewerOccurrence,
	parts map[uuid.UUID]participation, ringer *time.Time, now time.Time) ([]viewerOccurrence, error) {
	var doubtful []uuid.UUID
	for _, v := range occ {
		var optedInAt *time.Time
		if pt, ok := parts[v.source.alarm.row.ID]; ok {
			optedInAt = pt.OptedInAt
		}
		if !ringable(v.occurrence.PlannedAt, now, boundOf(v.source.alarm.ringableFrom(), optedInAt, ringer), false) {
			id, err := uuid.Parse(v.occurrence.ID)
			if err != nil {
				return nil, err
			}
			doubtful = append(doubtful, id)
		}
	}
	if len(doubtful) == 0 {
		return occ, nil
	}
	recorded, err := q.RecordedOccurrences(ctx, store.RecordedOccurrencesParams{UserID: userID, OccurrenceIds: doubtful})
	if err != nil {
		return nil, err
	}
	left := map[string]bool{}
	for _, id := range doubtful {
		if !slices.Contains(recorded, id) {
			left[id.String()] = true
		}
	}
	out := occ[:0:0]
	for _, v := range occ {
		if !left[v.occurrence.ID] {
			out = append(out, v)
		}
	}
	return out, nil
}

// remoteStops is Alarms.kt remoteStops (W-D1): group commands to the user that are not revoked, inside their TTL, and sent
// under the user's current consent epoch of that action and current membership period; dismiss wins, among snoozes the
// latest until.
func remoteStops(ctx context.Context, q *store.Queries, userID uuid.UUID, occurrences []uuid.UUID, parts map[uuid.UUID]participation,
	now time.Time) (map[uuid.UUID]*api.RingPlanRemoteStop, error) {
	rows, err := q.HeldEffects(ctx, store.HeldEffectsParams{TargetUserID: userID, OccurrenceIds: occurrences, Now: now})
	if err != nil {
		return nil, err
	}
	type held struct {
		dismiss bool
		until   *time.Time
	}
	by := map[uuid.UUID]*held{}
	for _, r := range rows {
		part, ok := parts[r.AlarmID]
		if !ok {
			continue
		}
		t := domain.ActionType(r.Type)
		if t != domain.Dismiss && t != domain.Snooze {
			return nil, fmt.Errorf("remote effect %s has type %q", r.ID, r.Type) // ActionType.valueOf
		}
		if !part.OptedIn || !part.Allows(t) || part.ConsentEpoch(t) != r.TargetConsentEpoch || !eqInt64(part.MembershipEpoch, r.MembershipEpoch) {
			continue
		}
		h := by[r.OccurrenceID]
		if h == nil {
			h = &held{}
			by[r.OccurrenceID] = h
		}
		if t == domain.Dismiss {
			h.dismiss = true
		} else if r.SnoozeUntil != nil && (h.until == nil || r.SnoozeUntil.After(*h.until)) {
			h.until = r.SnoozeUntil
		}
	}
	out := make(map[uuid.UUID]*api.RingPlanRemoteStop, len(by))
	for id, h := range by {
		if h.dismiss {
			out[id] = &api.RingPlanRemoteStop{Type: domain.Dismiss}
		} else {
			out[id] = &api.RingPlanRemoteStop{Type: domain.Snooze, Until: api.InstantPtr(h.until)}
		}
	}
	return out, nil
}
