//go:build parity

package parity

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/jackc/pgx/v5"
)

// Concurrent requests (G7 2단계 뒷부분). Which of the requests of a race wins depends on the run, so their answers cannot
// be compared byte for byte the way every other exchange is. A race records its requests (they are fixed) in their order,
// and of the answers only what must hold whoever wins: how many had each status and error code. What a scenario reads
// before and after the race stays in the transcript as usual; the final dump keeps every table but the ones the race left
// in a winner-dependent state, and those are replaced by queries of what must hold in them (Summarize).

// Race sends reqs at once and waits for every answer; want is the count of answers per status and code
// ("201 ×3, 422 DEVICE_LIMIT_EXCEEDED ×5", sorted). The answers are returned for the scenario's own invariants (S.invariant).
func (s *S) Race(label, want string, reqs ...Req) []Resp {
	s.t.Helper()
	return s.RaceBy(label, func(rs []Resp) string {
		outcomes := make([]string, len(rs))
		for i, r := range rs {
			outcomes[i] = outcome(r)
		}
		return tally(outcomes)
	}, want, reqs...)
}

// RaceBy is Race for answers whose tally depends on which request won (a leave and a transfer: the transfer is taken or
// finds the Owner gone): by says what must hold of them whoever won, and that is recorded and asserted.
//
// PARITY_RACE_SERIAL=1 (a local check, never in CI) sends the requests one after another instead, in their order in the
// runs G and GG and in reverse in G2: Go against itself then runs both winners, so a column a scenario forgot to fold
// shows as a G/G2 difference instead of waiting for an unlucky run.
func (s *S) RaceBy(label string, by func([]Resp) string, want string, reqs ...Req) []Resp {
	s.t.Helper()
	type result struct {
		e    Exchange
		resp Resp
		err  error
	}
	results := make([]result, len(reqs))
	send := func(i int) {
		e, resp, err := s.exchange(fmt.Sprintf("%s #%d", label, i+1), reqs[i])
		results[i] = result{e, resp, err}
	}
	if os.Getenv("PARITY_RACE_SERIAL") == "1" {
		for k := range reqs {
			i := k
			if s.mode == "G2" {
				i = len(reqs) - 1 - k
			}
			send(i)
		}
	} else {
		start := make(chan struct{})
		var wg sync.WaitGroup
		for i := range reqs {
			wg.Add(1)
			go func() {
				defer wg.Done()
				<-start
				send(i)
			}()
		}
		close(start)
		wg.Wait()
	}
	resps := make([]Resp, len(reqs))
	for i, res := range results {
		if res.err != nil {
			s.t.Fatalf("%s/%s %s #%d: %v", s.mode, s.current().name, label, i+1, res.err)
		}
		e := res.e
		e.Status, e.RespHeader, e.RespBody = 0, nil, "(raced: counted in "+label+")"
		s.log = append(s.log, e)
		resps[i] = res.resp
	}
	summary := by(resps)
	s.log = append(s.log, Exchange{Label: label, Method: "RACE", Path: "/_test/race", Status: 200, RespBody: summary})
	s.assert(label, summary, want)
	return resps
}

// outcome is an answer's status and, for a refusal, its error code.
func outcome(r Resp) string {
	var body struct {
		Code string `json:"code"`
	}
	if r.Status >= 400 && json.Unmarshal([]byte(r.Body), &body) == nil && body.Code != "" {
		return fmt.Sprintf("%d %s", r.Status, body.Code)
	}
	return fmt.Sprint(r.Status)
}

// tally is how many times each value occurs, sorted: "201 ×3, 422 DEVICE_LIMIT_EXCEEDED ×5".
func tally(values []string) string {
	n := map[string]int{}
	for _, v := range values {
		n[v]++
	}
	keys := make([]string, 0, len(n))
	for k := range n {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	parts := make([]string, len(keys))
	for i, k := range keys {
		parts[i] = fmt.Sprintf("%s ×%d", k, n[k])
	}
	return strings.Join(parts, ", ")
}

// invariant records a value the scenario derived from a race's answers (or anything else that holds whoever won) and
// asserts it.
func (s *S) invariant(label, got, want string) {
	s.t.Helper()
	s.log = append(s.log, Exchange{Label: label, Method: "INVARIANT", Path: "/_test/invariant", Status: 200, RespBody: got})
	s.assert(label, got, want)
}

// summary is what stands in for a table's rows in the final dump: a query of its own, or the table's columns with some
// dropped ("") or replaced by an expression, counted by the rest (Count).
type summary struct {
	query   string
	replace map[string]string
	where   string
}

// Summarize replaces table's rows in the final dump by query's rows (as row_to_json): for a table a race left in a state
// that depends on which request won. The query should keep everything that holds whoever won.
func (s *S) Summarize(table, query string) {
	if s.summaries == nil {
		s.summaries = map[string]summary{}
	}
	s.summaries[table] = summary{query: query}
}

// Count replaces table's rows in the final dump by its rows counted by every column but the ones replace names: those are
// dropped ("") or replaced by the expression (say, an installation ID the race chose folded into "raced"). Every other
// column stays, so a value that holds whoever won (an epoch, a reason, a time) still has to be the same on both servers. A
// column replace names that the table does not have fails the run (the schema moved).
func (s *S) Count(table string, replace map[string]string) {
	s.CountWhere(table, "", replace)
}

// CountWhere is Count of the rows where holds (a row only one winner writes, say the receipt of a request the other
// order refuses, is left out; the scenario then asserts what holds of it).
func (s *S) CountWhere(table, where string, replace map[string]string) {
	if s.summaries == nil {
		s.summaries = map[string]summary{}
	}
	s.summaries[table] = summary{replace: replace, where: where}
}

// countQuery is Count's query: every column as text (json has no equality), in the table's order, grouped and ordered.
func countQuery(ctx context.Context, conn *pgx.Conn, table string, replace map[string]string, where string) (string, error) {
	rows, err := conn.Query(ctx, `SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema()
		AND table_name = $1 ORDER BY ordinal_position`, table)
	if err != nil {
		return "", err
	}
	cols, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		return "", err
	}
	known := map[string]bool{}
	var sel []string
	for _, c := range cols {
		known[c] = true
		name := pgx.Identifier{c}.Sanitize()
		expr, ok := replace[c]
		switch {
		case !ok:
			sel = append(sel, name+"::text AS "+name)
		case expr != "":
			sel = append(sel, "("+expr+")::text AS "+name)
		}
	}
	for c := range replace {
		if !known[c] {
			return "", fmt.Errorf("%s has no column %s", table, c)
		}
	}
	if len(sel) == 0 {
		return "", fmt.Errorf("%s: every column dropped", table)
	}
	pos := make([]string, len(sel))
	for i := range sel {
		pos[i] = strconv.Itoa(i + 1)
	}
	by := strings.Join(pos, ", ")
	if where != "" {
		where = " WHERE " + where
	}
	return "SELECT " + strings.Join(sel, ", ") + ", count(*) AS n FROM " + pgx.Identifier{table}.Sanitize() + where + " GROUP BY " + by +
		" ORDER BY " + by, nil
}

// applySummaries puts the summaries in place of their tables, once the dump and the ciphertexts have been checked: the
// table becomes "<table> (summary)" with the query as its first row, and the plaintexts of its ciphertexts (keyed by its
// rows' ids) a count.
func (s *S) applySummaries(o *Observation) {
	s.t.Helper()
	if len(s.summaries) == 0 {
		return
	}
	ctx := context.Background()
	conn := s.connect()
	defer conn.Close(ctx)
	tables := make([]string, 0, len(s.summaries))
	for t := range s.summaries {
		tables = append(tables, t)
	}
	sort.Strings(tables)
	for _, t := range tables {
		sm := s.summaries[t]
		if _, ok := o.Tables[t]; !ok {
			s.t.Errorf("%s: summary of %s: no such table", s.mode, t)
			continue
		}
		q := sm.query
		if q == "" {
			var err error
			if q, err = countQuery(ctx, conn, t, sm.replace, sm.where); err != nil {
				s.t.Fatalf("summary of %s: %v", t, err)
			}
		}
		rows, err := conn.Query(ctx, "SELECT row_to_json(x)::text FROM ("+q+") x")
		if err != nil {
			s.t.Fatalf("summary of %s: %v", t, err)
		}
		got, err := pgx.CollectRows(rows, pgx.RowTo[string])
		if err != nil {
			s.t.Fatalf("summary of %s: %v", t, err)
		}
		query, _ := json.Marshal(map[string]string{"query": q})
		delete(o.Tables, t)
		o.Tables[t+" (summary)"] = append([]string{string(query)}, got...)
		opened := 0
		for k := range o.Plaintexts {
			if strings.HasPrefix(k, t+".") {
				delete(o.Plaintexts, k)
				opened++
			}
		}
		if opened > 0 {
			v := fmt.Sprintf("%d opened", opened)
			o.Plaintexts[t+".* (summary)"] = &v
		}
	}
}

// Hold locks the rows of query (a SELECT … FOR UPDATE, $1… args) in a transaction of its own until the returned release:
// the requests sent meanwhile queue behind it in the order they reach the lock (waiters).
func (s *S) Hold(query string, args ...any) (release func()) {
	s.t.Helper()
	conn := s.connect()
	tx, err := conn.Begin(context.Background())
	if err != nil {
		s.t.Fatal(err)
	}
	rows, err := tx.Query(context.Background(), query, args...)
	if err != nil {
		s.t.Fatalf("%s: %v", query, err)
	}
	n := 0
	for rows.Next() {
		n++
	}
	if rows.Close(); rows.Err() != nil || n == 0 {
		s.t.Fatalf("%s: %d rows, %v", query, n, rows.Err())
	}
	return func() {
		_ = tx.Rollback(context.Background())
		_ = conn.Close(context.Background())
	}
}

// pending is a request sent aside (Send) and recorded where the scenario reads its answer (Record), so that every mode's
// transcript keeps one order.
type pending struct {
	s     *S
	label string
	want  int
	done  chan struct{}
	e     Exchange
	resp  Resp
	err   error
}

// Send sends r now, aside: for a request that is to wait on a lock the scenario holds.
func (s *S) Send(label string, want int, r Req) *pending {
	p := &pending{s: s, label: label, want: want, done: make(chan struct{})}
	go func() {
		defer close(p.done)
		p.e, p.resp, p.err = s.exchange(label, r)
	}()
	return p
}

func (p *pending) answered() bool {
	select {
	case <-p.done:
		return true
	default:
		return false
	}
}

// Record waits for the answer and records the exchange here.
func (p *pending) Record() Resp {
	p.s.t.Helper()
	<-p.done
	if p.err != nil {
		p.s.t.Fatalf("%s/%s %s: %v", p.s.mode, p.s.current().name, p.label, p.err)
	}
	return p.s.record(p.e, p.resp, p.want)
}

// waiters is until n transactions of the run's database wait on a lock (true), or every one of ps has answered (false: a
// request that never waited); false after ten seconds.
func (s *S) waiters(n int, ps ...*pending) bool {
	s.t.Helper()
	conn := s.connect()
	defer conn.Close(context.Background())
	deadline := time.Now().Add(10 * time.Second)
	for time.Now().Before(deadline) {
		var waiting int
		if err := conn.QueryRow(context.Background(), `SELECT count(*) FROM pg_locks l JOIN pg_stat_activity a ON a.pid = l.pid
			WHERE NOT l.granted AND a.datname = current_database()`).Scan(&waiting); err != nil {
			s.t.Fatal(err)
		}
		if waiting >= n {
			return true
		}
		done := len(ps) > 0
		for _, p := range ps {
			done = done && p.answered()
		}
		if done {
			return false
		}
		time.Sleep(20 * time.Millisecond)
	}
	return false
}

// rowFree is whether the row of query (a SELECT … FOR UPDATE NOWAIT) can be locked now, by a transaction that then
// lets it go: "free" or "locked".
func (s *S) rowFree(query string, args ...any) string {
	s.t.Helper()
	conn := s.connect()
	defer conn.Close(context.Background())
	tx, err := conn.Begin(context.Background())
	if err != nil {
		s.t.Fatal(err)
	}
	defer func() { _ = tx.Rollback(context.Background()) }()
	if _, err := tx.Exec(context.Background(), query, args...); err != nil {
		if strings.Contains(err.Error(), "55P03") {
			return "locked"
		}
		s.t.Fatalf("%s: %v", query, err)
	}
	return "free"
}

// Blind is Do for an answer that names a race's winner (a list in row order, a winner's ID): the exchange keeps the
// request, the status and only what summarize reads from the answer, which must hold whoever won.
func (s *S) Blind(label string, want int, r Req, summarize func(Resp) string) Resp {
	s.t.Helper()
	e, resp, err := s.exchange(label, r)
	if err != nil {
		s.t.Fatalf("%s/%s %s: %v", s.mode, s.current().name, label, err)
	}
	e.RespHeader, e.RespBody = nil, "(blind) "+summarize(resp)
	return s.record(e, resp, want)
}

// mustJSON decodes an answer's body (a summary of a blind answer); a body that is not one fails the run.
func mustJSON(r Resp, v any) {
	if err := json.Unmarshal([]byte(r.Body), v); err != nil {
		panic(fmt.Sprintf("answer %d %q: %v", r.Status, r.Body, err))
	}
}
