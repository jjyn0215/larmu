package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// The delivery worker's retry waits a random time (Worker.kt backoff: kotlin.random.Random, which a test cannot seed):
// 2 s·2ⁿ⁻¹ capped at 10 minutes, then a uniform draw in its upper half. So the next_attempt_at a retry writes differs
// between any two runs, and it stays on the row once a later attempt finishes it (sent or dead leave the column alone).
// maskBackoff checks it instead: it must lie in that range after one of the run's drains, and then it reads <backoff> in
// the comparison. A value outside every drain's range stays as it is (the comparison then fails) and is reported.

// backoffText is what a checked next_attempt_at reads as.
const backoffText = "<backoff>"

// backoffRange is the retry's wait after attempt n: [cap/2, cap] with cap = min(2 s << clamp(n-1, 0, 12), 10 min).
func backoffRange(attempt int) (lo, hi time.Duration) {
	shift := min(max(attempt-1, 0), 12)
	capped := min(int64(2_000)<<shift, int64(10*time.Minute/time.Millisecond))
	return time.Duration(capped/2) * time.Millisecond, time.Duration(capped) * time.Millisecond
}

// maskBackoff rewrites next_attempt_at of every delivery_outbox row a retry moved, once a drain explains it: a row in
// status retry waits after its current attempt; any other row whose next_attempt_at is not its created_at was retried
// after one of its earlier attempts (the last one, unless a lapsed lease counted one more since).
func maskBackoff(tables map[string][]string, drains []time.Time) error {
	rows := tables["delivery_outbox"]
	var problems []string
	for i, row := range rows {
		var r struct {
			Status        string `json:"status"`
			Attempt       int    `json:"attempt"`
			NextAttemptAt string `json:"next_attempt_at"`
			CreatedAt     string `json:"created_at"`
		}
		if err := json.Unmarshal([]byte(row), &r); err != nil {
			return fmt.Errorf("delivery_outbox row: %w", err)
		}
		next, err := time.Parse(dumpLayout, r.NextAttemptAt)
		if err != nil {
			return fmt.Errorf("delivery_outbox next_attempt_at %q: %w", r.NextAttemptAt, err)
		}
		first, last := r.Attempt, r.Attempt // the attempts the retry may have followed
		if r.Status != "retry" {
			created, err := time.Parse(dumpLayout, r.CreatedAt)
			if err != nil {
				return fmt.Errorf("delivery_outbox created_at %q: %w", r.CreatedAt, err)
			}
			if next.Equal(created) {
				continue // never retried
			}
			first, last = 1, r.Attempt-1
		}
		explained := false
		for k := first; k <= last && !explained; k++ {
			lo, hi := backoffRange(k)
			for _, at := range drains {
				if !next.Before(at.Add(lo)) && !next.After(at.Add(hi)) {
					explained = true
					break
				}
			}
		}
		if !explained {
			problems = append(problems, fmt.Sprintf("a %s row's next_attempt_at %s (attempt %d) is no retry's wait after a drain",
				r.Status, r.NextAttemptAt, r.Attempt))
			continue
		}
		field := `"next_attempt_at":"` + r.NextAttemptAt + `"`
		if strings.Count(row, field) != 1 {
			return fmt.Errorf("delivery_outbox row: next_attempt_at not found once in %s", row)
		}
		rows[i] = strings.Replace(row, field, `"next_attempt_at":"`+backoffText+`"`, 1)
	}
	if len(problems) > 0 {
		return fmt.Errorf("delivery backoff: %s", strings.Join(problems, "; "))
	}
	return nil
}

// dumpLayout is how the dump writes a timestamptz.
const dumpLayout = "2006-01-02T15:04:05.999999Z07:00"
