package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/google/uuid"
)

const v1 = "/api/v1"

// client talks to one server for every simulated person. It connects to the server directly, not through Caddy: each
// person sends its own X-Forwarded-For (the last entry is the address the rate limits key on, httpx.ClientAddress and
// Routes.kt clientAddress alike), as Caddy would write each phone's own address, so a few hundred sign-ins from this one
// machine do not share one address's login limit.
type client struct {
	base   string
	http   *http.Client // ordinary requests, each bounded
	stream *http.Client // event streams, unbounded
	rec    *recorder
	phase  atomic.Pointer[string] // the phase each request is recorded under (setup steps name themselves)
}

func (c *client) setPhase(p string) { c.phase.Store(&p) }

// key is the name op is recorded under: "<phase>: <op>", setup steps as they are.
func (c *client) key(op string) string {
	if strings.HasPrefix(op, "setup: ") {
		return op
	}
	if p := c.phase.Load(); p != nil {
		return *p + ": " + op
	}
	return op
}

func newClient(base string, rec *recorder) *client {
	tr := &http.Transport{MaxIdleConns: 512, MaxIdleConnsPerHost: 512, IdleConnTimeout: 90 * time.Second}
	return &client{base: strings.TrimRight(base, "/"), rec: rec,
		http: &http.Client{Transport: tr, Timeout: 30 * time.Second}, stream: &http.Client{Transport: tr.Clone()}}
}

// person is one simulated account with its phone (an ANDROID device session).
type person struct {
	n      int
	sub    string
	addr   string
	token  string
	userID string

	mu     sync.Mutex
	cursor string
	seen   []string // event IDs read since the last ack

	personal []*alarm
}

// alarm is an alarm the run edits; its mutex keeps one edit at a time, so an edit's baseRevision is the current one.
type alarm struct {
	id      string
	editor  *person
	group   *group
	mu      sync.Mutex
	rev     string
	edits   int
	created string // the create request's schedule, sent again with every edit
}

type group struct {
	id      string
	owner   *person
	members []*person // without the owner
	alarms  []*alarm
}

// addressOf is person n's X-Forwarded-For: 10.77.0.0/16, one address each (up to 65,000 people).
func addressOf(n int) string { return fmt.Sprintf("10.77.%d.%d", n/250, n%250+1) }

type answer struct {
	status int
	body   []byte
}

func (a answer) field(path ...string) string {
	var v any
	if json.Unmarshal(a.body, &v) != nil {
		return ""
	}
	for _, k := range path {
		m, ok := v.(map[string]any)
		if !ok {
			return ""
		}
		v = m[k]
	}
	switch x := v.(type) {
	case string:
		return x
	case nil:
		return ""
	default:
		b, _ := json.Marshal(x)
		return string(b)
	}
}

// do sends one request as p (nil: no session, the address of person 0) and records it under op; the answer is returned
// whatever its status, err only when no answer came.
func (c *client) do(ctx context.Context, op string, p *person, method, path string, body any, expected ...int) (answer, error) {
	var rd io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			return answer{}, err
		}
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, c.base+v1+path, rd)
	if err != nil {
		return answer{}, err
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if p != nil {
		req.Header.Set("X-Forwarded-For", p.addr)
		if p.token != "" {
			req.Header.Set("Authorization", "Bearer "+p.token)
		}
	}
	if method != http.MethodGet && !strings.HasPrefix(path, "/account/enroll") && path != "/devices" {
		req.Header.Set("Idempotency-Key", "load-"+uuid.NewString())
	}
	op = c.key(op)
	start := time.Now()
	resp, err := c.http.Do(req)
	if err != nil {
		c.rec.record(op, expected, 0, 0, err)
		return answer{}, err
	}
	defer resp.Body.Close()
	b, err := io.ReadAll(resp.Body)
	d := time.Since(start)
	if err != nil {
		c.rec.record(op, expected, 0, 0, err)
		return answer{}, err
	}
	c.rec.record(op, expected, resp.StatusCode, d, nil)
	return answer{status: resp.StatusCode, body: b}, nil
}

// must is do for a step the run cannot go on without: an answer other than want stops the run.
func (c *client) must(ctx context.Context, op string, p *person, method, path string, body any, want int) (answer, error) {
	a, err := c.do(ctx, op, p, method, path, body, want)
	if err != nil {
		return a, fmt.Errorf("%s: %w", op, err)
	}
	if a.status != want {
		return a, fmt.Errorf("%s: %d, want %d: %s", op, a.status, want, truncate(a.body))
	}
	return a, nil
}

func truncate(b []byte) string {
	if len(b) > 300 {
		return string(b[:300]) + "…"
	}
	return string(b)
}

// streams are the event streams the run holds open: one GET /events per person (the server allows three a person and 200
// in all) with the person's session, read to the end and opened again a second later from the last event's ID.
type streams struct {
	opened    atomic.Int64 // 200 answers
	open      atomic.Int64 // streams open now
	maxOpen   atomic.Int64
	refused   atomic.Int64 // any other answer (429 SSE_LIMIT among them)
	broken    atomic.Int64 // a stream that ended while the run still wanted it
	envelopes atomic.Int64 // "id:" lines: one per event delivered
}

func (c *client) hold(ctx context.Context, p *person, st *streams) {
	// The stream keeps its own cursor (from the phone's at the start): the phone's sync reads go on from theirs, so the
	// events they read are acked.
	p.mu.Lock()
	cursor := p.cursor
	p.mu.Unlock()
	for ctx.Err() == nil {
		c.streamOnce(ctx, p, &cursor, st)
		select {
		case <-ctx.Done():
		case <-time.After(time.Second):
		}
	}
}

func (c *client) streamOnce(ctx context.Context, p *person, cursor *string, st *streams) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.base+v1+"/events?cursor="+*cursor, nil)
	if err != nil {
		return
	}
	req.Header.Set("Authorization", "Bearer "+p.token)
	req.Header.Set("X-Forwarded-For", p.addr)
	req.Header.Set("Accept", "text/event-stream")
	op := c.key("GET /events")
	start := time.Now()
	resp, err := c.stream.Do(req)
	if err != nil {
		if ctx.Err() == nil {
			c.rec.record(op, []int{200}, 0, 0, err)
		}
		return
	}
	defer resp.Body.Close()
	c.rec.record(op, []int{200}, resp.StatusCode, time.Since(start), nil)
	if resp.StatusCode != http.StatusOK {
		st.refused.Add(1)
		_, _ = io.Copy(io.Discard, resp.Body)
		return
	}
	st.opened.Add(1)
	n := st.open.Add(1)
	for {
		m := st.maxOpen.Load()
		if n <= m || st.maxOpen.CompareAndSwap(m, n) {
			break
		}
	}
	defer st.open.Add(-1)
	sc := bufio.NewScanner(resp.Body)
	sc.Buffer(make([]byte, 64<<10), 1<<20)
	for sc.Scan() {
		if id, ok := strings.CutPrefix(sc.Text(), "id:"); ok {
			st.envelopes.Add(1)
			*cursor = strings.TrimSpace(id)
		}
	}
	if ctx.Err() == nil {
		st.broken.Add(1)
	}
}
