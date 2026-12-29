package parity

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"time"
)

// The delivery worker's retry waits a random time (Worker.kt backoff: kotlin.random.Random, which a test cannot seed):
// 2 s·2ⁿ⁻¹ capped at 10 minutes, then a uniform draw in its upper half. So the next_attempt_at a retry writes differs
// between any two runs, and it stays on the row once a later attempt finishes it (sent or dead leave the column alone).
// The harness checks each such write instead, at the drain that made it (checkRetries: S.Drain reads the rows before and
// after every drain): a row whose next_attempt_at moved must be a retry, claimed once in that drain, waiting its own
// attempt's range from that drain's clock. maskBackoff then replaces exactly the checked values with <backoff> in the
// comparison; any other moved next_attempt_at stays as it is (the comparison then fails) and is reported.

// backoffText is what a checked next_attempt_at reads as.
const backoffText = "<backoff>"

// backoffRange is the retry's wait after attempt n: [cap/2, cap] with cap = min(2 s << clamp(n-1, 0, 12), 10 min).
func backoffRange(attempt int) (lo, hi time.Duration) {
	shift := min(max(attempt-1, 0), 12)
	capped := min(int64(2_000)<<shift, int64(10*time.Minute/time.Millisecond))
	return time.Duration(capped/2) * time.Millisecond, time.Duration(capped) * time.Millisecond
}

// outboxRow is what checkRetries reads of one delivery_outbox row.
type outboxRow struct {
	Attempt int
	Status  string
	Next    time.Time
}

// checkRetries compares the delivery_outbox rows before and after one drain at the clock at: a row whose next_attempt_at
// moved must now be in status retry, claimed once more than before, with the wait of the attempt it just made from at.
// Each such value is recorded in checked (row id → next_attempt_at), the latest one per row.
func checkRetries(before, after map[int64]outboxRow, at time.Time, checked map[int64]time.Time) []string {
	ids := make([]int64, 0, len(after))
	for id := range after {
		ids = append(ids, id)
	}
	slices.Sort(ids)
	var problems []string
	for _, id := range ids {
		r := after[id]
		b, ok := before[id]
		if !ok {
			problems = append(problems, fmt.Sprintf("row %d appeared during the drain", id))
			continue
		}
		if b.Next.Equal(r.Next) {
			continue
		}
		lo, hi := backoffRange(r.Attempt)
		switch {
		case r.Status != "retry":
			problems = append(problems, fmt.Sprintf("row %d's next_attempt_at moved, but it is %s", id, r.Status))
		case r.Attempt != b.Attempt+1:
			problems = append(problems, fmt.Sprintf("row %d's retry went from attempt %d to %d", id, b.Attempt, r.Attempt))
		case r.Next.Before(at.Add(lo)) || r.Next.After(at.Add(hi)):
			problems = append(problems, fmt.Sprintf("row %d's retry after attempt %d waits %v from the drain, not %v..%v",
				id, r.Attempt, r.Next.Sub(at), lo, hi))
		default:
			checked[id] = r.Next
		}
	}
	return problems
}

// maskBackoff rewrites next_attempt_at of every delivery_outbox row to <backoff> when it is the value checkRetries last
// checked for that row; a row whose next_attempt_at is still its created_at was never retried and stays as it is.
func maskBackoff(tables map[string][]string, checked map[int64]time.Time) error {
	rows := tables["delivery_outbox"]
	var problems []string
	for i, row := range rows {
		var r struct {
			ID            int64  `json:"id"`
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
		created, err := time.Parse(dumpLayout, r.CreatedAt)
		if err != nil {
			return fmt.Errorf("delivery_outbox created_at %q: %w", r.CreatedAt, err)
		}
		if v, ok := checked[r.ID]; !ok || !v.Equal(next) {
			if !next.Equal(created) {
				problems = append(problems, fmt.Sprintf("row %d (%s, attempt %d): next_attempt_at %s is no retry a drain checked",
					r.ID, r.Status, r.Attempt, r.NextAttemptAt))
			}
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
