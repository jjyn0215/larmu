// Command loadgen is the load test of docs/server-go-plan.md 4.2 3 and 4.4 (G7 stage 4): the same load against the Kotlin
// server and the Go server, started by .github/ci/server-load.sh in the deploy compose stack with the production limits,
// run by hand (.github/workflows/load.yaml). It signs up people with phones, puts them in groups with group alarms, holds
// event streams open, then sends an open-loop mix of the phones' requests at a fixed rate, adds a burst of group alarm
// edits (each one fanned out to every member's device), and rests. Meanwhile it samples the server container's cgroup.
//
// The default load is PRD NFR-006's verification target for the shared VM: 200 simultaneous event streams, 20 API
// requests a second, fan-out bursts of 100 a second (here: 5 group alarm edits a second to groups of 20).
//
// Any 5xx, transport error or other unexpected status fails the run (exit 1), as does an OOM kill or a stream count
// below the target; latencies and memory are reported, not judged. `loadgen gc -format go|jvm < log` summarizes the
// server's GC log.
//
// It is not part of the server image (deploy/server-go.Dockerfile builds ./cmd/server only).
package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"math/rand/v2"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

type config struct {
	base         string
	users        int
	groupSize    int
	personal     int
	groupAlarms  int
	streams      int
	rps          float64
	steady       time.Duration
	burst        time.Duration
	fanout       float64
	cool         time.Duration
	inflight     int
	setupWorkers int
	seed         uint64
	cgroup       string
	dbCgroup     string
	out          string
	label        string
}

func main() {
	if len(os.Args) > 1 && os.Args[1] == "gc" {
		os.Exit(gcCommand(os.Args[2:], os.Stdin, os.Stdout))
	}
	var c config
	flag.StringVar(&c.base, "base", "", "the server's address, e.g. http://172.18.0.3:8080 (not Caddy's)")
	flag.IntVar(&c.users, "users", 200, "people, each with an ANDROID phone")
	flag.IntVar(&c.groupSize, "group-size", 20, "people per group (the free plan's member limit is 20); the rest have no group")
	flag.IntVar(&c.personal, "personal", 3, "personal alarms per person")
	flag.IntVar(&c.groupAlarms, "group-alarms", 2, "group alarms per group, every member taking part")
	flag.IntVar(&c.streams, "streams", 200, "event streams held open (one per person; the server allows 200 in all)")
	flag.Float64Var(&c.rps, "rps", 20, "requests a second in the steady mix")
	flag.DurationVar(&c.steady, "steady", 10*time.Minute, "the steady phase")
	flag.DurationVar(&c.burst, "burst", time.Minute, "the burst phase (the steady mix goes on)")
	flag.Float64Var(&c.fanout, "fanout", 100, "fan-out deliveries a second in the burst: group alarm edits a second times the group size")
	flag.DurationVar(&c.cool, "cool", time.Minute, "the rest at the end, streams still open")
	flag.IntVar(&c.inflight, "inflight", 128, "requests in flight at most; a tick finding the limit reached is counted as skipped")
	flag.IntVar(&c.setupWorkers, "setup-workers", 8, "people set up at once")
	flag.Uint64Var(&c.seed, "seed", 1, "the operation mix's random seed")
	flag.StringVar(&c.cgroup, "cgroup", "", "the server container's cgroup v2 directory (memory.current, cpu.stat); empty: no memory figures")
	flag.StringVar(&c.dbCgroup, "db-cgroup", "", "PostgreSQL's container's cgroup v2 directory; empty: no database figures")
	flag.StringVar(&c.out, "out", "", "the JSON report's file (the Markdown summary goes to stdout)")
	flag.StringVar(&c.label, "label", "", "the report's name for the server under load")
	flag.Parse()
	if c.base == "" || c.users < 1 || c.groupSize < 2 || c.streams > c.users || c.rps <= 0 {
		fmt.Fprintln(os.Stderr, "loadgen: -base is required; -users ≥ 1, -group-size ≥ 2, -streams ≤ -users, -rps > 0")
		os.Exit(2)
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	rep, err := run(ctx, c)
	if c.out != "" {
		if b, jerr := json.MarshalIndent(rep, "", "  "); jerr == nil {
			_ = os.WriteFile(c.out, append(b, '\n'), 0o644)
		}
	}
	writeMarkdown(os.Stdout, rep)
	if err != nil {
		fmt.Fprintln(os.Stderr, "loadgen:", err)
		os.Exit(1)
	}
	if len(rep.Failures) > 0 {
		fmt.Fprintln(os.Stderr, "loadgen: the run failed:", strings.Join(rep.Failures, "; "))
		os.Exit(1)
	}
}

func gcCommand(args []string, in io.Reader, out io.Writer) int {
	fs := flag.NewFlagSet("gc", flag.ContinueOnError)
	format := fs.String("format", "", "go (GODEBUG=gctrace=1) or jvm (-Xlog:gc)")
	if fs.Parse(args) != nil {
		return 2
	}
	s, err := summarizeGC(*format, in)
	if err != nil {
		fmt.Fprintln(os.Stderr, "loadgen gc:", err)
		return 2
	}
	b, _ := json.MarshalIndent(s, "", "  ")
	fmt.Fprintln(out, string(b))
	return 0
}

// report is the run's outcome.
type report struct {
	Label    string         `json:"label"`
	Config   map[string]any `json:"config"`
	Started  time.Time      `json:"started"`
	Phases   []phaseTime    `json:"phases"`
	Ops      []opSummary    `json:"ops"`
	Streams  map[string]int `json:"streams"`
	Skipped  int64          `json:"skippedTicks"`
	Edits    map[string]int `json:"edits"`
	Acks     map[string]int `json:"acks"`
	Memory   *memoryReport  `json:"memory,omitempty"`
	DB       *memoryReport  `json:"database,omitempty"`
	Failures []string       `json:"failures,omitempty"`
}

type phaseTime struct {
	Phase   string  `json:"phase"`
	Seconds float64 `json:"seconds"`
}

type world struct {
	c       *client
	people  []*person
	groups  []*group
	alarms  []*alarm // personal ones, then group ones
	startOn string   // the schedules' startDate: today in Asia/Seoul

	acked, ignored atomic.Int64 // POST /sync/acks answers: acks recorded, acks the server ignored
}

func run(ctx context.Context, c config) (rep report, err error) {
	rec := newRecorder()
	cl := newClient(c.base, rec)
	rep = report{Label: c.label, Started: time.Now().UTC(), Config: map[string]any{
		"users": c.users, "groupSize": c.groupSize, "personal": c.personal, "groupAlarms": c.groupAlarms, "streams": c.streams,
		"rps": c.rps, "steady": c.steady.String(), "burst": c.burst.String(), "fanout": c.fanout, "cool": c.cool.String(),
		"inflight": c.inflight, "seed": c.seed}}
	var smp, dbs *sampler
	sctx, scancel := context.WithCancel(context.Background())
	var swg sync.WaitGroup
	for _, x := range []struct {
		dir string
		s   **sampler
	}{{c.cgroup, &smp}, {c.dbCgroup, &dbs}} {
		if x.dir != "" {
			*x.s = newSampler(x.dir)
			swg.Add(1)
			go func(s *sampler) { defer swg.Done(); s.run(sctx) }(*x.s)
		}
	}
	phase := func(name string) func() {
		for _, s := range []*sampler{smp, dbs} {
			if s != nil {
				s.setPhase(name)
			}
		}
		cl.setPhase(name)
		start := time.Now()
		return func() { rep.Phases = append(rep.Phases, phaseTime{name, round1(time.Since(start).Seconds())}) }
	}
	st := &streams{}
	var edits editCounts
	defer func() {
		scancel()
		swg.Wait()
		rep.Ops = rec.summary()
		rep.Streams = map[string]int{"target": c.streams, "opened": int(st.opened.Load()), "maxOpen": int(st.maxOpen.Load()),
			"refused": int(st.refused.Load()), "broken": int(st.broken.Load()), "envelopes": int(st.envelopes.Load())}
		rep.Edits = map[string]int{"personal": int(edits.personal.Load()), "group": int(edits.group.Load()),
			"burstGroup": int(edits.burst.Load()), "lockedSkips": int(edits.locked.Load())}
		if smp != nil {
			m := smp.report()
			rep.Memory = &m
			rep.Failures = append(rep.Failures, m.Problems...)
		}
		if dbs != nil {
			m := dbs.report()
			rep.DB = &m
			rep.Failures = append(rep.Failures, prefixed("database: ", m.Problems)...)
		}
		for _, o := range rep.Ops {
			if o.Unexpected > 0 {
				rep.Failures = append(rep.Failures, fmt.Sprintf("%s: %d unexpected answers %v %v", o.Op, o.Unexpected, o.Statuses, o.Errors))
			}
		}
		if err == nil && int(st.maxOpen.Load()) < c.streams {
			rep.Failures = append(rep.Failures, fmt.Sprintf("event streams: at most %d open, want %d", st.maxOpen.Load(), c.streams))
		}
		if err == nil && st.broken.Load() > 0 {
			rep.Failures = append(rep.Failures, fmt.Sprintf("event streams: %d ended while the run still held them", st.broken.Load()))
		}
	}()

	done := phase("setup")
	w, err := setup(ctx, cl, c)
	done()
	if err != nil {
		return rep, err
	}
	defer func() { rep.Acks = map[string]int{"recorded": int(w.acked.Load()), "ignored": int(w.ignored.Load())} }()

	// The streams stay open until the very end (the rest included).
	streamCtx, stopStreams := context.WithCancel(ctx)
	var held sync.WaitGroup
	defer func() { stopStreams(); held.Wait() }()
	done = phase("streams")
	for _, p := range w.people[:c.streams] {
		held.Add(1)
		go func() { defer held.Done(); cl.hold(streamCtx, p, st) }()
	}
	deadline := time.Now().Add(30 * time.Second)
	for st.open.Load() < int64(c.streams) && time.Now().Before(deadline) && ctx.Err() == nil {
		time.Sleep(200 * time.Millisecond)
	}
	if st.open.Load() < int64(c.streams) {
		done()
		return rep, fmt.Errorf("event streams: %d open after 30 s, want %d", st.open.Load(), c.streams)
	}
	sleep(ctx, 15*time.Second) // let the open settle before the steady phase is measured
	done()

	rng := rand.New(rand.NewPCG(c.seed, 0x6c61726d75))
	var rmu sync.Mutex
	pick := func(n int) int { rmu.Lock(); defer rmu.Unlock(); return rng.IntN(n) }
	var inflight atomic.Int64
	var reqs sync.WaitGroup
	tick := func(op func(context.Context)) {
		if inflight.Add(1) > int64(c.inflight) {
			inflight.Add(-1)
			rep.Skipped++
			return
		}
		reqs.Add(1)
		go func() { defer reqs.Done(); defer inflight.Add(-1); op(ctx) }()
	}
	mix := w.mix(pick, &edits)
	steady := func(until time.Time, extra func()) {
		every := time.Duration(float64(time.Second) / c.rps)
		t := time.NewTicker(every)
		defer t.Stop()
		for time.Now().Before(until) && ctx.Err() == nil {
			select {
			case <-ctx.Done():
			case <-t.C:
				tick(mix())
				if extra != nil {
					extra()
				}
			}
		}
	}

	done = phase("steady")
	steady(time.Now().Add(c.steady), nil)
	done()

	done = phase("burst")
	if g := len(w.groups); g > 0 && c.burst > 0 && c.fanout > 0 {
		editsPerSecond := c.fanout / float64(c.groupSize)
		var due float64
		perTick := editsPerSecond / c.rps
		n := 0
		steady(time.Now().Add(c.burst), func() {
			for due += perTick; due >= 1; due-- {
				a := w.groupAlarm(n)
				n++
				tick(func(ctx context.Context) { w.editAlarm(ctx, a, "PATCH /alarms/{id} (burst)", &edits.burst, &edits) })
			}
		})
	} else {
		steady(time.Now().Add(c.burst), nil)
	}
	reqs.Wait()
	done()

	done = phase("cool")
	sleep(ctx, c.cool)
	done()
	return rep, ctx.Err()
}

func sleep(ctx context.Context, d time.Duration) {
	select {
	case <-ctx.Done():
	case <-time.After(d):
	}
}

type editCounts struct {
	personal, group, burst, locked atomic.Int64
}

// setup signs everyone up (enroll, then the phone), makes the groups (the first person of each block of group-size the
// Owner, one invite the others accept), the alarms (personal ones for everyone, group ones by each Owner, every member
// taking part on its phone), and reads each phone's sync cursor.
func setup(ctx context.Context, c *client, cfg config) (*world, error) {
	w := &world{c: c, startOn: time.Now().In(seoul()).Format("2006-01-02")}
	for i := range cfg.users {
		w.people = append(w.people, &person{n: i, sub: fmt.Sprintf("load-%05d", i), addr: addressOf(i), cursor: "0"})
	}
	if err := parallel(ctx, cfg.setupWorkers, w.people, func(ctx context.Context, p *person) error {
		return w.signUp(ctx, p, cfg.personal)
	}); err != nil {
		return nil, err
	}
	for i := 0; i+cfg.groupSize <= len(w.people); i += cfg.groupSize {
		w.groups = append(w.groups, &group{owner: w.people[i], members: w.people[i+1 : i+cfg.groupSize]})
	}
	if err := parallel(ctx, cfg.setupWorkers, w.groups, func(ctx context.Context, g *group) error {
		return w.makeGroup(ctx, g, cfg.groupAlarms)
	}); err != nil {
		return nil, err
	}
	for _, p := range w.people {
		w.alarms = append(w.alarms, p.personal...)
	}
	for _, g := range w.groups {
		w.alarms = append(w.alarms, g.alarms...)
	}
	// Every phone catches up once (the group joins and alarms made events), so the streams start from the end.
	err := parallel(ctx, cfg.setupWorkers, w.people, func(ctx context.Context, p *person) error {
		for range 100 {
			a, err := c.must(ctx, "setup: GET /sync", p, http.MethodGet, "/sync?cursor="+p.cursor, nil, 200)
			if err != nil {
				return err
			}
			p.cursor = a.field("nextCursor")
			if a.field("hasMore") != "true" {
				return nil
			}
		}
		return errors.New("setup: GET /sync: still more after 100 pages")
	})
	return w, err
}

func (w *world) schedule(minute int) map[string]any {
	return map[string]any{"localTime": fmt.Sprintf("%02d:%02d", 6+minute/60%12, minute%60), "weekdays": 127,
		"zoneId": "Asia/Seoul", "startDate": w.startOn}
}

func (w *world) signUp(ctx context.Context, p *person, personal int) error {
	c := w.c
	if _, err := c.must(ctx, "setup: POST /account/enroll", p, http.MethodPost, "/account/enroll", map[string]any{
		"idToken": "dev:" + p.sub, "termsVersion": "terms-2026-10", "privacyVersion": "privacy-2026-10",
		"displayName": fmt.Sprintf("Load %d", p.n), "uiLanguage": "ko", "formatLocale": "ko-KR", "displayZoneId": "Asia/Seoul",
	}, 200); err != nil {
		return err
	}
	a, err := c.must(ctx, "setup: POST /devices", p, http.MethodPost, "/devices", map[string]any{
		"idToken": "dev:" + p.sub, "installationId": "load-inst-" + p.sub, "platform": "ANDROID", "planAlgorithmVersion": 1,
		"schemaVersion": 1, "alarmEnabled": true, "pushToken": "load-push-token-" + p.sub,
	}, 201)
	if err != nil {
		return err
	}
	p.token, p.userID = a.field("session", "sessionToken"), a.field("session", "userId")
	if p.token == "" {
		return errors.New("setup: POST /devices: no session token")
	}
	for k := range personal {
		body := map[string]any{"scope": "PERSONAL", "title": fmt.Sprintf("Personal %d", k), "schedule": w.schedule(p.n*personal + k)}
		a, err := c.must(ctx, "setup: POST /alarms", p, http.MethodPost, "/alarms", body, 201)
		if err != nil {
			return err
		}
		p.personal = append(p.personal, &alarm{id: a.field("definition", "alarmId"), editor: p, rev: a.field("definition", "revision"),
			created: mustJSON(body["schedule"])})
	}
	return nil
}

func (w *world) makeGroup(ctx context.Context, g *group, alarms int) error {
	c := w.c
	a, err := c.must(ctx, "setup: POST /groups", g.owner, http.MethodPost, "/groups", map[string]any{"name": fmt.Sprintf("Load %d", g.owner.n)}, 201)
	if err != nil {
		return err
	}
	g.id = a.field("groupId")
	if g.id == "" {
		g.id = a.field("group", "groupId")
	}
	if g.id == "" {
		return fmt.Errorf("setup: POST /groups: no groupId: %s", truncate(a.body))
	}
	inv, err := c.must(ctx, "setup: POST /groups/{id}/invites", g.owner, http.MethodPost, "/groups/"+g.id+"/invites",
		map[string]any{"maxUses": len(g.members)}, 201)
	if err != nil {
		return err
	}
	for _, m := range g.members {
		if _, err := c.must(ctx, "setup: POST /invites/accept", m, http.MethodPost, "/invites/accept", map[string]any{"token": inv.field("token")}, 200); err != nil {
			return err
		}
	}
	for k := range alarms {
		body := map[string]any{"scope": "GROUP", "groupId": g.id, "title": fmt.Sprintf("Group %d", k), "schedule": w.schedule(k * 7)}
		a, err := c.must(ctx, "setup: POST /alarms (group)", g.owner, http.MethodPost, "/alarms", body, 201)
		if err != nil {
			return err
		}
		al := &alarm{id: a.field("definition", "alarmId"), editor: g.owner, group: g, rev: a.field("definition", "revision"),
			created: mustJSON(body["schedule"])}
		g.alarms = append(g.alarms, al)
		for _, m := range g.members {
			if err := w.takePart(ctx, al, m); err != nil {
				return err
			}
		}
	}
	return nil
}

// takePart opts m's phone in to a group alarm (its own devices only, no remote consent): from revision 0, else from the
// one a 409 names.
func (w *world) takePart(ctx context.Context, al *alarm, m *person) error {
	body := map[string]any{"optedIn": true, "snoozeMinutes": 5, "dismissScope": "SELF_DEVICES", "snoozeScope": "SELF_DEVICES",
		"allowRemoteDismiss": false, "allowRemoteSnooze": false, "baseRevision": "0"}
	a, err := w.c.do(ctx, "setup: PUT /alarms/{id}/participation", m, http.MethodPut, "/alarms/"+al.id+"/participation", body, 200, 409)
	if err != nil {
		return err
	}
	if a.status == 409 {
		body["baseRevision"] = a.field("currentRevision")
		_, err = w.c.must(ctx, "setup: PUT /alarms/{id}/participation (again)", m, http.MethodPut, "/alarms/"+al.id+"/participation", body, 200)
		return err
	}
	if a.status != 200 {
		return fmt.Errorf("setup: participation: %d: %s", a.status, truncate(a.body))
	}
	return nil
}

func (w *world) groupAlarm(n int) *alarm {
	var all []*alarm
	for _, g := range w.groups {
		all = append(all, g.alarms...)
	}
	return all[n%len(all)]
}

// editAlarm renames an alarm (title only, the schedule sent again) from its current revision; an alarm being edited is
// left alone (counted), so no edit conflicts with another of this run.
func (w *world) editAlarm(ctx context.Context, a *alarm, op string, counter *atomic.Int64, all *editCounts) {
	if !a.mu.TryLock() {
		all.locked.Add(1)
		return
	}
	defer a.mu.Unlock()
	a.edits++
	var sched any
	_ = json.Unmarshal([]byte(a.created), &sched)
	ans, err := w.c.do(ctx, op, a.editor, http.MethodPatch, "/alarms/"+a.id, map[string]any{
		"title": fmt.Sprintf("Edited %d", a.edits), "schedule": sched, "baseRevision": a.rev}, 200)
	if err == nil && ans.status == 200 {
		a.rev = ans.field("definition", "revision")
		counter.Add(1)
	}
}

// mix is the steady phase's operations, weighted as a phone uses the API (sync reads most, then the screens' reads,
// edits a few).
func (w *world) mix(pick func(int) int, edits *editCounts) func() func(context.Context) {
	type op struct {
		weight int
		run    func(context.Context, *person)
	}
	c := w.c
	get := func(name, path string) func(context.Context, *person) {
		return func(ctx context.Context, p *person) { _, _ = c.do(ctx, name, p, http.MethodGet, path, nil, 200) }
	}
	ops := []op{
		{30, func(ctx context.Context, p *person) { w.syncPull(ctx, p) }},
		{10, func(ctx context.Context, p *person) { w.ack(ctx, p) }},
		{10, get("GET /today", "/today")},
		{8, get("GET /plan", "/plan")},
		{10, get("GET /alarms", "/alarms")},
		{4, func(ctx context.Context, p *person) {
			if len(p.personal) > 0 {
				_, _ = c.do(ctx, "GET /alarms/{id}/plan", p, http.MethodGet, "/alarms/"+p.personal[0].id+"/plan", nil, 200)
			}
		}},
		{5, get("GET /devices", "/devices")},
		{5, func(ctx context.Context, p *person) {
			if g := w.groupOf(p); g != nil {
				_, _ = c.do(ctx, "GET /groups/{id}", p, http.MethodGet, "/groups/"+g.id, nil, 200)
			}
		}},
		{4, get("GET /history/me", "/history/me")},
		{4, get("GET /account/profile", "/account/profile")},
		{8, func(ctx context.Context, p *person) {
			if len(p.personal) > 0 {
				w.editAlarm(ctx, p.personal[pick(len(p.personal))], "PATCH /alarms/{id} (personal)", &edits.personal, edits)
			}
		}},
		{2, func(ctx context.Context, p *person) {
			if len(w.groups) > 0 {
				w.editAlarm(ctx, w.groupAlarm(pick(1<<20)), "PATCH /alarms/{id} (group)", &edits.group, edits)
			}
		}},
	}
	total := 0
	for _, o := range ops {
		total += o.weight
	}
	return func() func(context.Context) {
		n := pick(total)
		p := w.people[pick(len(w.people))]
		for _, o := range ops {
			if n < o.weight {
				return func(ctx context.Context) { o.run(ctx, p) }
			}
			n -= o.weight
		}
		panic("unreachable")
	}
}

func (w *world) groupOf(p *person) *group {
	for _, g := range w.groups {
		if g.owner == p {
			return g
		}
		for _, m := range g.members {
			if m == p {
				return g
			}
		}
	}
	return nil
}

// syncPull is a phone's GET /sync from its cursor; the events it reads are acked by the next ack.
func (w *world) syncPull(ctx context.Context, p *person) {
	p.mu.Lock()
	cursor := p.cursor
	p.mu.Unlock()
	a, err := w.c.do(ctx, "GET /sync", p, http.MethodGet, "/sync?cursor="+cursor, nil, 200)
	if err != nil || a.status != 200 {
		return
	}
	var page struct {
		Events []struct {
			EventID string `json:"eventId"`
		} `json:"events"`
		NextCursor string `json:"nextCursor"`
	}
	if json.Unmarshal(a.body, &page) != nil {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if page.NextCursor != "" && decimalLess(p.cursor, page.NextCursor) {
		p.cursor = page.NextCursor
	}
	for _, e := range page.Events {
		if len(p.seen) < 100 {
			p.seen = append(p.seen, e.EventID)
		}
	}
}

// ack is POST /sync/acks of the events the phone read (RECEIVED): those meant for its device count, the others are
// ignored by the server, both answered 200.
func (w *world) ack(ctx context.Context, p *person) {
	p.mu.Lock()
	ids := p.seen
	p.seen = nil
	p.mu.Unlock()
	acks := []map[string]any{}
	for _, id := range ids {
		acks = append(acks, map[string]any{"eventId": id, "status": "RECEIVED"})
	}
	a, err := w.c.do(ctx, "POST /sync/acks", p, http.MethodPost, "/sync/acks", map[string]any{"acks": acks}, 200)
	if err == nil && a.status == 200 {
		var r struct{ Acks, Ignored int64 }
		if json.Unmarshal(a.body, &r) == nil {
			w.acked.Add(r.Acks)
			w.ignored.Add(r.Ignored)
		}
	}
}

// decimalLess compares two non-negative decimal strings.
func decimalLess(a, b string) bool {
	if len(a) != len(b) {
		return len(a) < len(b)
	}
	return a < b
}

func parallel[T any](ctx context.Context, workers int, items []T, f func(context.Context, T) error) error {
	ctx, cancel := context.WithCancelCause(ctx)
	defer cancel(nil)
	ch := make(chan T)
	var wg sync.WaitGroup
	for range max(1, workers) {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for it := range ch {
				if err := f(ctx, it); err != nil {
					cancel(err)
				}
			}
		}()
	}
	for _, it := range items {
		if ctx.Err() != nil {
			break
		}
		ch <- it
	}
	close(ch)
	wg.Wait()
	if err := context.Cause(ctx); err != nil && !errors.Is(err, context.Canceled) {
		return err
	}
	return ctx.Err()
}

func seoul() *time.Location {
	l, err := time.LoadLocation("Asia/Seoul")
	if err != nil {
		return time.FixedZone("KST", 9*3600)
	}
	return l
}

func mustJSON(v any) string {
	b, err := json.Marshal(v)
	if err != nil {
		panic(err)
	}
	return string(b)
}

func prefixed(prefix string, l []string) []string {
	out := make([]string, len(l))
	for i, x := range l {
		out[i] = prefix + x
	}
	return out
}
