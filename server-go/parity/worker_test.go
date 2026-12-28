//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
)

// Drain runs the current implementation's delivery worker once (POST /_test/worker: DeliveryWorker.drain at the scenario's
// clock, one row at a time in claim order) and records it as one exchange: how many rows it claimed, then each message the
// recording sender got, in order, as canonical JSON (keys sorted: Kotlin keeps the FCM data map's insertion order, Go a
// map). It returns the messages.
func (s *S) Drain(label string) []string {
	s.t.Helper()
	var claimed struct {
		Claimed *int `json:"claimed"`
	}
	if err := json.Unmarshal(s.current().call(s.t, "/_test/worker", map[string]string{}), &claimed); err != nil || claimed.Claimed == nil {
		s.t.Fatalf("%s: drain answer: %v", label, err)
	}
	s.drains = append(s.drains, s.now)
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
	s.log = append(s.log, Exchange{Label: label, Method: "WORKER", Path: "/_test/worker", Status: 200,
		RespBody: strings.Join(append(lines, pushes...), "\n")})
	return pushes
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
