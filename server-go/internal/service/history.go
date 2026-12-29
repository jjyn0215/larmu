package service

import (
	"context"
	"slices"
	"strconv"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// historyDays is how far back GET /history/me reaches (PRD 5.3 30일 최소 기록).
const historyDays = 30 * 24 * time.Hour

// appliedEffect is one group command applied to a member and its visible sender (set only if the sender shared responses).
type appliedEffect struct {
	effect  domain.AppliedEffect
	visible *uuid.UUID
}

// memberRow is Alarms.kt memberView: one member's own state and the server's view of their occurrence from it and the group
// effects applied to them (in the order they were applied), and when they last responded.
type memberRow struct {
	own         domain.OwnState
	view        domain.MemberView
	applied     []appliedEffect
	respondedAt *time.Time
}

func memberView(ctx context.Context, q *store.Queries, occurrenceID uuid.UUID, plannedAt time.Time, userID uuid.UUID,
	now time.Time) (memberRow, error) {
	own, err := loadOwnState(ctx, q, occurrenceID, userID, false)
	if err != nil {
		return memberRow{}, err
	}
	rows, err := q.AppliedEffectsOf(ctx, store.AppliedEffectsOfParams{OccurrenceID: occurrenceID, TargetUserID: userID})
	if err != nil {
		return memberRow{}, err
	}
	m := memberRow{own: own, respondedAt: own.ActionAt}
	effects := make([]domain.AppliedEffect, len(rows))
	for i, r := range rows {
		effects[i] = domain.AppliedEffect{Type: domain.ActionType(r.Type), AppliedAt: r.AppliedAt, SnoozeUntil: r.SnoozeUntil}
		m.applied = append(m.applied, appliedEffect{effect: effects[i], visible: r.VisibleActorID})
		if at := r.AppliedAt; m.respondedAt == nil || at.After(*m.respondedAt) {
			m.respondedAt = &at
		}
	}
	if m.view, err = domain.ProjectMember(plannedAt, own, effects, now); err != nil {
		return memberRow{}, err
	}
	return m, nil
}

// sender is a (group, sender) pair of senderNames.
type sender struct{ group, user uuid.UUID }

// senderNames is Alarms.kt senderNames (G13): the names of group command senders the viewer's history may show, only while
// the viewer and the sender are both current members of that group, the sender still shares responses and the account is
// active.
func senderNames(ctx context.Context, q *store.Queries, viewer uuid.UUID, senders map[sender]bool) (map[sender]string, error) {
	out := map[sender]string{}
	if len(senders) == 0 {
		return out, nil
	}
	var groups, users []uuid.UUID
	for s := range senders {
		if !slices.Contains(groups, s.group) {
			groups = append(groups, s.group)
		}
		if !slices.Contains(users, s.user) {
			users = append(users, s.user)
		}
	}
	rows, err := q.SenderNames(ctx, store.SenderNamesParams{GroupIds: groups, UserIds: users, Viewer: viewer})
	if err != nil {
		return nil, err
	}
	for _, r := range rows {
		if k := (sender{r.GroupID, r.UserID}); senders[k] && r.DisplayName != nil {
			out[k] = *r.DisplayName
		}
	}
	return out, nil
}

// offsetPage is the next offset cursor of a page: set when more items follow.
func offsetPage(total, cursor, limit int) *string {
	if total > cursor+limit {
		c := strconv.Itoa(cursor + limit)
		return &c
	}
	return nil
}

func pageOf[T any](all []T, cursor, limit int) []T {
	if cursor >= len(all) {
		return nil
	}
	return all[cursor:min(len(all), cursor+limit)]
}

// History is GET /history/me (Alarms.kt history): the caller's own records of the last 30 days, newest first. An occurrence
// counts when the caller's own state row is there and it was planned in the last 30 days, or a group command was created
// for the caller in them. A former member keeps their records but not the group alarm's current title.
func (a *App) History(ctx context.Context, p Principal, cursor, limit int) (api.HistoryPage, error) {
	var out api.HistoryPage
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		var err error
		out, err = a.history(ctx, q, p.UserID, cursor, limit)
		return err
	})
	return out, err
}

// history is Alarms.kt history in the caller's transaction (also the export's, Rights.kt buildExport).
func (a *App) history(ctx context.Context, q *store.Queries, userID uuid.UUID, cursor, limit int) (api.HistoryPage, error) {
	var out api.HistoryPage
	err := func() error {
		now := a.Now()
		since := now.Add(-historyDays)
		stated, err := q.StatedOccurrencesSince(ctx, store.StatedOccurrencesSinceParams{UserID: userID, PlannedAt: since})
		if err != nil {
			return err
		}
		targeted, err := q.EffectOccurrencesSince(ctx, store.EffectOccurrencesSinceParams{TargetUserID: userID, CreatedAt: since})
		if err != nil {
			return err
		}
		var ids []uuid.UUID
		seen := map[uuid.UUID]bool{}
		for _, id := range append(stated, targeted...) {
			if !seen[id] {
				seen[id] = true
				ids = append(ids, id)
			}
		}
		var occurrences []store.Occurrence
		if len(ids) > 0 {
			if occurrences, err = q.OccurrencesByIDs(ctx, ids); err != nil {
				return err
			}
		}
		slices.SortStableFunc(occurrences, func(x, y store.Occurrence) int { return y.PlannedAt.Compare(x.PlannedAt) })
		memberships, err := q.ActiveMembershipsOfUser(ctx, userID)
		if err != nil {
			return err
		}
		active := map[uuid.UUID]bool{}
		for _, m := range memberships {
			active[m.GroupID] = true
		}
		var alarmIDs []uuid.UUID
		seenAlarm := map[uuid.UUID]bool{}
		for _, o := range occurrences {
			if !seenAlarm[o.AlarmID] {
				seenAlarm[o.AlarmID] = true
				alarmIDs = append(alarmIDs, o.AlarmID)
			}
		}
		titles, groupOf := map[uuid.UUID]*string{}, map[uuid.UUID]*uuid.UUID{}
		if len(alarmIDs) > 0 {
			rows, err := q.AlarmRowsByIDs(ctx, alarmIDs)
			if err != nil {
				return err
			}
			for _, r := range rows {
				title := r.Title
				if r.GroupID == nil || active[*r.GroupID] {
					titles[r.ID] = &title
				} else {
					titles[r.ID] = nil
				}
				groupOf[r.ID] = r.GroupID
			}
		}
		page := pageOf(occurrences, cursor, limit)
		views := make([]memberRow, len(page))
		senders := map[sender]bool{}
		for i, o := range page {
			if views[i], err = memberView(ctx, q, o.ID, o.PlannedAt, userID, now); err != nil {
				return err
			}
			if g := groupOf[o.AlarmID]; g != nil {
				for _, e := range views[i].applied {
					if e.visible != nil {
						senders[sender{*g, *e.visible}] = true
					}
				}
			}
		}
		names, err := senderNames(ctx, q, userID, senders)
		if err != nil {
			return err
		}
		out = api.HistoryPage{Items: make([]api.HistoryItem, 0, len(page)), NextCursor: offsetPage(len(occurrences), cursor, limit)}
		for i, o := range page {
			v := views[i]
			item := api.HistoryItem{OccurrenceID: o.ID.String(), AlarmID: o.AlarmID.String(), Title: titles[o.AlarmID],
				PlannedAt: api.Instant(o.PlannedAt), Status: v.view.Status, Source: v.view.DismissSource,
				OwnState: api.OwnStateDtoOf(o.ID.String(), v.own), AppliedEffects: make([]domain.ActionType, 0, len(v.applied))}
			for _, e := range v.applied {
				item.AppliedEffects = append(item.AppliedEffects, e.effect.Type)
				h := api.HistoryEffectDto{Type: e.effect.Type}
				if g := groupOf[o.AlarmID]; g != nil && e.visible != nil {
					if name, ok := names[sender{*g, *e.visible}]; ok {
						h.ActorDisplayName = &name
					}
				}
				item.Effects = append(item.Effects, h)
			}
			out.Items = append(out.Items, item)
		}
		return nil
	}()
	return out, err
}

// startOfDay is kotlinx LocalDate.atStartOfDayIn (java.time LocalDate.atStartOfDay): the earlier instant of midnight, or
// the end of a gap that holds it.
func startOfDay(d domain.Date, loc *time.Location) time.Time {
	t := domain.WallToInstant(d, 0, 0, 0, loc)
	if local := t.In(loc); local.Hour() != 0 || local.Minute() != 0 || local.Second() != 0 || domain.DateOf(t, loc) != d {
		start, _ := local.ZoneBounds()
		return start.UTC()
	}
	return t
}

// GroupOccurrences is GET /groups/{id}/occurrences (Alarms.kt groupOccurrences): the group's occurrences of one day in the
// viewer's display zone (today by default), by plannedAt, after the prefs and then the viewer's membership (404). Each
// occurrence shows the viewer's own row and the rows of the participants who share responses (D4), the rest only counted;
// respondedAt is the latest of the own action and the applied group commands, publicUpdatedAt the latest among the sharing
// rows (G5).
func (a *App) GroupOccurrences(ctx context.Context, p Principal, groupID uuid.UUID, date *domain.Date, c, l int,
	v ViewQuery) (api.GroupOccurrencesPage, error) {
	var out api.GroupOccurrencesPage
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		pr, err := a.prefs(ctx, q, p, v)
		if err != nil {
			return err
		}
		m, err := activeMembership(ctx, q, groupID, p.UserID)
		if err != nil {
			return err
		}
		if m == nil {
			return httpx.NotFound("")
		}
		now := a.Now()
		day := domain.DateOf(now, pr.loc)
		if date != nil {
			day = *date
		}
		from, until := startOfDay(day, pr.loc), startOfDay(day.AddDays(1), pr.loc)
		rows, err := q.GroupAlarmsSince(ctx, store.GroupAlarmsSinceParams{GroupID: &groupID, DeletedAt: &from})
		if err != nil {
			return err
		}
		alarms, err := withVersions(ctx, q, rows)
		if err != nil {
			return err
		}
		members, err := q.ActiveMembers(ctx, groupID)
		if err != nil {
			return err
		}
		ids := make([]uuid.UUID, len(members))
		for i, mb := range members {
			ids[i] = mb.UserID
		}
		names := map[uuid.UUID]string{}
		if len(ids) > 0 {
			rs, err := q.UserDisplayNames(ctx, ids)
			if err != nil {
				return err
			}
			for _, r := range rs {
				names[r.ID] = ""
				if r.DisplayName != nil {
					names[r.ID] = *r.DisplayName
				}
			}
		}
		type item struct {
			alarm alarmRecord
			o     domain.Occurrence
		}
		var all []item
		for _, al := range alarms {
			occ, err := planOf(al, from, until)
			if err != nil {
				return err
			}
			for _, o := range occ {
				all = append(all, item{al, o})
			}
		}
		slices.SortStableFunc(all, func(x, y item) int { return x.o.PlannedAt.Compare(y.o.PlannedAt) })
		page := pageOf(all, c, l)
		out = api.GroupOccurrencesPage{Items: make([]api.GroupOccurrenceDto, 0, len(page)), NextCursor: offsetPage(len(all), c, l)}
		for _, it := range page {
			parts, err := q.OptedInParticipationsOfAlarm(ctx, it.alarm.row.ID)
			if err != nil {
				return err
			}
			epochs := map[uuid.UUID]*int64{}
			for _, pt := range parts {
				epochs[pt.UserID] = pt.MembershipEpoch
			}
			occurrenceID, err := uuid.Parse(it.o.ID)
			if err != nil {
				return err
			}
			var rows []domain.GroupRow
			for _, mb := range members {
				e, ok := epochs[mb.UserID]
				if !ok || e == nil || *e != mb.MembershipEpoch {
					continue
				}
				r, err := memberView(ctx, q, occurrenceID, it.o.PlannedAt, mb.UserID, now)
				if err != nil {
					return err
				}
				rows = append(rows, domain.GroupRow{UserID: mb.UserID.String(), ShareResponse: mb.ShareResponse, Status: r.view.Status,
					Source: r.view.DismissSource, RespondedAt: r.respondedAt})
			}
			view := domain.ViewGroup(p.UserID.String(), rows)
			label, err := pr.label(it.o.PlannedAt)
			if err != nil {
				return err
			}
			dto := api.GroupOccurrenceDto{OccurrenceID: it.o.ID, AlarmID: it.alarm.row.ID.String(), Title: it.alarm.row.Title,
				PlannedAt: api.Instant(it.o.PlannedAt), DisplayLocalDate: api.LocalDate{Date: domain.DateOf(it.o.PlannedAt, pr.loc)},
				LocalLabel: label, Members: make([]api.MemberStatusView, 0, len(view.Rows)), HiddenCount: view.HiddenCount,
				PublicUpdatedAt: api.InstantPtr(view.PublicUpdatedAt)}
			for _, r := range view.Rows {
				id, err := uuid.Parse(r.UserID)
				if err != nil {
					return err
				}
				status := r.Status
				dto.Members = append(dto.Members, api.MemberStatusView{UserID: r.UserID, DisplayName: names[id], Visible: true,
					Status: &status, Source: r.Source, RespondedAt: api.InstantPtr(r.RespondedAt)})
			}
			out.Items = append(out.Items, dto)
		}
		return nil
	})
	return out, err
}
