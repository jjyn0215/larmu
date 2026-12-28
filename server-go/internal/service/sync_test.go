package service

import (
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// TestRequireReplayable is Sync.kt requireReplayable: below the floor 410, SERVER_RESTORED only across a sync generation.
func TestRequireReplayable(t *testing.T) {
	const gen = int64(1) << syncGenerationShift
	for _, c := range []struct {
		cursor, floor int64
		want          string // "" none, "410", "410 SERVER_RESTORED"
	}{
		{0, 0, ""}, {5, 5, ""}, {6, 5, ""}, {4, 5, "410"}, {0, 5, "410"},
		{gen - 1, gen, "410 SERVER_RESTORED"}, {0, gen, "410 SERVER_RESTORED"}, {gen, gen, ""}, {gen, gen + 3, "410"},
		{gen + 2, 2*gen + 1, "410 SERVER_RESTORED"},
	} {
		err := requireReplayable(c.cursor, c.floor)
		got := ""
		var he *httpx.Error
		if errors.As(err, &he) {
			got = "410"
			if he.Status != 410 || he.Code != "FULL_SYNC_REQUIRED" {
				t.Errorf("cursor %d floor %d: %d %s", c.cursor, c.floor, he.Status, he.Code)
			}
			if he.Reason != nil {
				got += " " + *he.Reason
			}
		} else if err != nil {
			t.Fatal(err)
		}
		if got != c.want {
			t.Errorf("cursor %d floor %d: %q, want %q", c.cursor, c.floor, got, c.want)
		}
	}
}

// TestKotlinTake is String.take(n) as pgJDBC stores it: UTF-16 units, a high surrogate left alone written as '?'.
func TestKotlinTake(t *testing.T) {
	str := func(s string) *string { return &s }
	if kotlinTake(nil, 64) != nil {
		t.Fatal("nil taken")
	}
	for _, c := range []struct{ in, want string }{
		{"", ""},
		{strings.Repeat("a", 64), strings.Repeat("a", 64)},
		{strings.Repeat("a", 65), strings.Repeat("a", 64)},
		{strings.Repeat("é", 65), strings.Repeat("é", 64)},              // one unit each
		{strings.Repeat("a", 62) + "😀b", strings.Repeat("a", 62) + "😀"}, // the pair whole in units 63 and 64
		{strings.Repeat("a", 63) + "😀b", strings.Repeat("a", 63) + "?"}, // cut through the pair
		{strings.Repeat("😀", 33), strings.Repeat("😀", 32)},
		{strings.Repeat("a", 63) + "😀", strings.Repeat("a", 63) + "?"}, // 65 units
	} {
		if got := *kotlinTake(str(c.in), 64); got != c.want {
			t.Errorf("take(%q) = %q, want %q", c.in, got, c.want)
		}
	}
}

// TestKeptVersions is AlarmAggregateReducer.prune: a version stays while its window's end is after retainAfter; the last
// always.
func TestKeptVersions(t *testing.T) {
	t0 := time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC)
	t1, t2 := t0.Add(12*time.Hour), t0.Add(14*time.Hour)
	vs := []store.AlarmVersion{{Version: 1, EffectiveAt: t0}, {Version: 2, EffectiveAt: t1}, {Version: 3, EffectiveAt: t2}}
	kept := func(retainAfter time.Time, deleted *time.Time) string {
		var out []string
		for _, v := range keptVersions(alarmRecord{row: store.Alarm{DeletedAt: deleted}, versions: vs}, retainAfter) {
			out = append(out, string(rune('0'+v.Version)))
		}
		return strings.Join(out, ",")
	}
	for _, c := range []struct {
		retainAfter time.Time
		deleted     *time.Time
		want        string
	}{
		{t1.Add(-time.Nanosecond), nil, "1,2,3"},
		{t1, nil, "2,3"},
		{t2.Add(-time.Nanosecond), nil, "2,3"},
		{t2, nil, "3"},
		{t2.Add(time.Hour), nil, "3"},
		// The deletion ends the window it falls in.
		{t1.Add(-time.Minute), ptr(t1.Add(-time.Minute)), "3"},
		{t1.Add(-2 * time.Minute), ptr(t1.Add(-time.Minute)), "1,2,3"},
	} {
		if got := kept(c.retainAfter, c.deleted); got != c.want {
			t.Errorf("retain after %s (deleted %v): %s, want %s", c.retainAfter, c.deleted, got, c.want)
		}
	}
	if got := keptVersions(alarmRecord{versions: vs[:1]}, t2.Add(time.Hour)); len(got) != 1 {
		t.Errorf("a single version: %v", got)
	}
}

// TestDeliverable is Events.kt deliverable.
func TestDeliverable(t *testing.T) {
	now := time.Date(2026, 12, 22, 22, 30, 0, 0, time.UTC)
	g, effect := uuid.New(), uuid.New()
	epoch := func(n int64) *int64 { return &n }
	removed := now.Add(-time.Hour)
	active := map[uuid.UUID]*store.Membership{g: {GroupID: g, MembershipEpoch: 2}}
	left := map[uuid.UUID]*store.Membership{g: {GroupID: g, MembershipEpoch: 2, RemovedAt: &removed}}
	none := map[uuid.UUID]*store.Membership{}
	expires := now.Add(time.Second)
	state := store.SyncEvent{Type: "ALARM_UPSERT"}
	command := store.SyncEvent{Type: "SNOOZE_OCCURRENCE", ExpiresAt: &expires, EffectID: &effect}
	inGroup := func(e store.SyncEvent, ep int64, closes bool) store.SyncEvent {
		e.GroupID, e.MembershipEpoch, e.ClosesMembership = &g, epoch(ep), closes
		return e
	}
	for _, c := range []struct {
		name   string
		ev     store.SyncEvent
		ms     map[uuid.UUID]*store.Membership
		status string
		at     time.Time
		want   bool
	}{
		{"a personal event", state, none, "", now, true},
		{"the same period", inGroup(state, 2, false), active, "", now, true},
		{"an earlier period", inGroup(state, 1, false), active, "", now, false},
		{"an earlier period's closing", inGroup(state, 1, true), active, "", now, true},
		{"a period that ended", inGroup(state, 2, false), left, "", now, false},
		{"a period that ended, its closing", inGroup(state, 2, true), left, "", now, true},
		{"no membership", inGroup(state, 2, false), none, "", now, false},
		{"a group event without an epoch", store.SyncEvent{Type: "ALARM_UPSERT", GroupID: &g}, active, "", now, false},
		{"a pending command", command, none, "PENDING", now, true},
		{"an applied command", command, none, "APPLIED", now, true},
		{"a revoked command", command, none, "REVOKED", now, false},
		{"a command of no effect row", command, none, "", now, false},
		{"a command at its expiry", command, none, "PENDING", expires, false},
		{"a command just before", command, none, "PENDING", expires.Add(-time.Nanosecond), true},
		{"a closing command of an earlier period", inGroup(command, 1, true), active, "PENDING", now, true},
		{"an expired closing command", inGroup(command, 1, true), active, "PENDING", expires, false},
		{"a state event of an effect", store.SyncEvent{Type: "REMOTE_EFFECT_REVOKED", EffectID: &effect, ExpiresAt: &expires}, none, "", expires, true},
	} {
		statuses := map[uuid.UUID]string{}
		if c.status != "" {
			statuses[effect] = c.status
		}
		got, err := deliverable(c.ev, c.at, c.ms, statuses)
		if err != nil {
			t.Fatal(err)
		}
		if got != c.want {
			t.Errorf("%s: %t, want %t", c.name, got, c.want)
		}
	}
	if _, err := deliverable(store.SyncEvent{Type: "UNKNOWN"}, now, none, nil); err == nil {
		t.Error("an unknown type was deliverable")
	}
}

// TestPayloadFor is SyncEventRow.payloadFor: a PARTICIPATION_CHANGED binding to the device it is about only.
func TestPayloadFor(t *testing.T) {
	device, other := uuid.New(), uuid.New()
	alarm, user := uuid.NewString(), uuid.NewString()
	part := domain.ParticipationWire{Participation: domain.Participation{AlarmID: alarm, UserID: user, OptedIn: true, Revision: 2,
		SnoozeMinutes: 5, DismissScope: domain.SelfDevices, SnoozeScope: domain.SelfDevices}}
	with := string(domain.EncodeBody(domain.ParticipationChanged{Participation: part,
		Binding: &domain.BindingWire{DeviceID: device.String(), AlarmID: alarm, Enabled: false, Revision: 1}}))
	without := string(domain.EncodeBody(domain.ParticipationChanged{Participation: part}))
	if !strings.Contains(with, `"binding"`) || strings.Contains(without, `"binding"`) {
		t.Fatalf("%s / %s", with, without)
	}
	for _, c := range []struct {
		name    string
		ev      store.SyncEvent
		device  uuid.UUID
		payload string
	}{
		{"the device the binding is about", store.SyncEvent{Type: "PARTICIPATION_CHANGED", Payload: with}, device, with},
		{"another device", store.SyncEvent{Type: "PARTICIPATION_CHANGED", Payload: with}, other, without},
		{"no binding", store.SyncEvent{Type: "PARTICIPATION_CHANGED", Payload: without}, other, without},
		{"another type", store.SyncEvent{Type: "ALARM_UPSERT", Payload: `{"type":"ALARM_UPSERT","binding":{}}`}, other,
			`{"type":"ALARM_UPSERT","binding":{}}`},
	} {
		got, err := payloadFor(c.ev, c.device)
		if err != nil {
			t.Fatal(err)
		}
		if got != c.payload {
			t.Errorf("%s:\n got  %s\n want %s", c.name, got, c.payload)
		}
	}
}
