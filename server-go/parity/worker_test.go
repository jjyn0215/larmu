//go:build parity

package parity

import (
	"context"
	"encoding/json"
	"fmt"
	"regexp"
	"sort"
	"strings"
	"time"
)

// Drain runs the current implementation's delivery worker once (POST /_test/worker: DeliveryWorker.drain at the scenario's
// clock, one row at a time in claim order) and records it as one exchange: how many rows it claimed, then each message the
// recording sender got, in order, as canonical JSON (keys sorted: Kotlin keeps the FCM data map's insertion order, Go a
// map). It returns the messages. The retry waits the drain wrote are checked here (checkRetries, backoff.go).
func (s *S) Drain(label string) []string {
	s.t.Helper()
	return s.drain(label, nil)
}

// DrainSorted is Drain for a fan-out to many people, sent in the order of their random user IDs: each message is recorded
// with the IDs in names replaced by their labels and any other UUID by "uuid", and the lines sorted. It returns the
// messages as sent.
func (s *S) DrainSorted(label string, names map[string]string) []string {
	s.t.Helper()
	return s.drain(label, func(pushes []string) []string {
		out := make([]string, len(pushes))
		for i, p := range pushes {
			for id, name := range names {
				p = strings.ReplaceAll(p, id, name)
			}
			out[i] = anyUUID.ReplaceAllString(p, "uuid")
		}
		sort.Strings(out)
		return out
	})
}

var anyUUID = regexp.MustCompile(`[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}`)

func (s *S) drain(label string, relabel func([]string) []string) []string {
	s.t.Helper()
	before := outboxRows(s)
	var claimed struct {
		Claimed *int `json:"claimed"`
	}
	if err := json.Unmarshal(s.current().call(s.t, "/_test/worker", map[string]string{}), &claimed); err != nil || claimed.Claimed == nil {
		s.t.Fatalf("%s: drain answer: %v", label, err)
	}
	if s.retries == nil {
		s.retries = map[int64]time.Time{}
	}
	for _, p := range checkRetries(before, outboxRows(s), s.now, s.retries) {
		s.t.Errorf("%s: %s", label, p)
	}
	var sent []map[string]any
	if err := json.Unmarshal(s.current().call(s.t, "/_test/pushes", map[string]string{}), &sent); err != nil {
		s.t.Fatalf("%s: pushes: %v", label, err)
	}
	lines := []string{fmt.Sprintf(`{"claimed":%d}`, *claimed.Claimed)}
	pushes := make([]string, 0, len(sent))
	for _, p := range sent {
		b, err := json.Marshal(p) // map keys sorted, numbers as JSON numbers
		if err != nil {
			s.t.Fatal(err)
		}
		pushes = append(pushes, string(b))
	}
	recorded := pushes
	if relabel != nil {
		recorded = relabel(pushes)
	}
	s.log = append(s.log, Exchange{Label: label, Method: "WORKER", Path: "/_test/worker", Status: 200,
		RespBody: strings.Join(append(lines, recorded...), "\n")})
	return pushes
}

// outboxRows reads every delivery_outbox row's attempt, status and next_attempt_at, by id.
func outboxRows(s *S) map[int64]outboxRow {
	s.t.Helper()
	conn := s.connect()
	defer conn.Close(context.Background())
	rows, err := conn.Query(context.Background(), `SELECT id, attempt, status, next_attempt_at FROM delivery_outbox`)
	if err != nil {
		s.t.Fatal(err)
	}
	defer rows.Close()
	out := map[int64]outboxRow{}
	for rows.Next() {
		var id int64
		var r outboxRow
		if err := rows.Scan(&id, &r.Attempt, &r.Status, &r.Next); err != nil {
			s.t.Fatal(err)
		}
		out[id] = r
	}
	if err := rows.Err(); err != nil {
		s.t.Fatal(err)
	}
	return out
}

// fcmAnswer is one answer the fake FCM gives (hooks.go fakeFCM, ParityServer.kt FakeFcm): a status (200 when 0), headers
// (Content-Type application/json; charset=UTF-8 unless given), a body; or, with IO, a broken connection.
type fcmAnswer struct {
	Status  int               `json:"status,omitempty"`
	Headers map[string]string `json:"headers,omitempty"`
	Body    string            `json:"body,omitempty"`
	IO      bool              `json:"io,omitempty"`
}

// FCM switches the current implementation's worker to its production FCM sender over the fake FCM, until the next reset
// (POST /_test/fcm), and adds these answers to the fake's script; past the script it answers 200 with a message name.
func (s *S) FCM(answers ...fcmAnswer) {
	s.t.Helper()
	if answers == nil {
		answers = []fcmAnswer{}
	}
	s.current().call(s.t, "/_test/fcm", map[string]any{"answers": answers})
}

// FCMRequests records, as one exchange, the requests the fake FCM got since the last call (renderFCM, fcmwire.go) and how
// many scripted answers are left, and returns how many requests there were.
func (s *S) FCMRequests(label string) int {
	s.t.Helper()
	var got struct {
		Requests []fcmRequest `json:"requests"`
		Left     *int         `json:"left"`
	}
	if err := json.Unmarshal(s.current().call(s.t, "/_test/fcm-requests", map[string]string{}), &got); err != nil || got.Left == nil {
		s.t.Fatalf("%s: fcm requests: %v", label, err)
	}
	parts := []string{fmt.Sprintf(`{"left":%d}`, *got.Left)}
	for i, r := range got.Requests {
		text, err := renderFCM(r)
		if err != nil {
			s.t.Errorf("%s: request %d: %v", label, i+1, err)
			text = fmt.Sprintf("<%v>", err)
		}
		parts = append(parts, text)
	}
	s.log = append(s.log, Exchange{Label: label, Method: "FCM", Path: "/_test/fcm-requests", Status: 200,
		RespBody: strings.Join(parts, "\n\n")})
	return len(got.Requests)
}

// PushResults scripts what the next sends to each address come to (POST /_test/push-results).
func (s *S) PushResults(results map[string][]string) {
	s.t.Helper()
	s.current().call(s.t, "/_test/push-results", results)
}

// pushSummary is one recorded message as "eventType priority ttlMillis token", for asserting what was sent.
func pushSummary(s *S, pushes []string) string {
	s.t.Helper()
	out := make([]string, 0, len(pushes))
	for _, p := range pushes {
		var m struct {
			Token     string            `json:"token"`
			Data      map[string]string `json:"data"`
			Priority  string            `json:"priority"`
			TTLMillis int64             `json:"ttlMillis"`
			EventType string            `json:"eventType"`
		}
		if err := json.Unmarshal([]byte(p), &m); err != nil {
			s.t.Fatal(err)
		}
		typ := m.EventType
		if m.Data["type"] != m.EventType {
			typ += "→" + m.Data["type"] // downgraded to a fetch hint
		}
		out = append(out, fmt.Sprintf("%s %s %d %s", typ, m.Priority, m.TTLMillis, m.Token))
	}
	return strings.Join(out, ", ")
}

// outbox is every delivery_outbox row as "status[:error_code]/attempt", in id order.
func outbox(s *S) string {
	return s.Stored(`SELECT COALESCE(string_agg(status || COALESCE(':' || error_code, '') || '/' || attempt, ' ' ORDER BY id), '')
		FROM delivery_outbox`)
}
