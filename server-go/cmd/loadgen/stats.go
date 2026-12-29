package main

import (
	"fmt"
	"math"
	"slices"
	"sort"
	"strings"
	"sync"
	"time"
)

// recorder keeps every request's outcome by operation: the latencies (all of them: a run is minutes, not millions of
// requests) and the status counts, with the statuses the operation expects. Anything else is a failure of the run.
type recorder struct {
	mu  sync.Mutex
	ops map[string]*opStats
}

type opStats struct {
	latencies []time.Duration
	statuses  map[int]int
	errors    map[string]int // transport errors (no status), by kind
	expected  []int
}

func newRecorder() *recorder { return &recorder{ops: map[string]*opStats{}} }

func (r *recorder) record(op string, expected []int, status int, d time.Duration, err error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	s := r.ops[op]
	if s == nil {
		s = &opStats{statuses: map[int]int{}, errors: map[string]int{}, expected: expected}
		r.ops[op] = s
	}
	if err != nil {
		s.errors[errorKind(err)]++
		return
	}
	s.statuses[status]++
	s.latencies = append(s.latencies, d)
}

// errorKind names a transport error without its addresses (the report is kept as an artifact).
func errorKind(err error) string {
	msg := err.Error()
	for _, k := range []string{"timeout", "connection reset", "connection refused", "EOF", "broken pipe", "context canceled", "context deadline exceeded"} {
		if strings.Contains(msg, k) {
			return k
		}
	}
	return "other"
}

// opSummary is one operation's line of the report.
type opSummary struct {
	Op         string         `json:"op"`
	Count      int            `json:"count"`
	Statuses   map[string]int `json:"statuses"`
	Errors     map[string]int `json:"errors,omitempty"`
	Unexpected int            `json:"unexpected"`
	P50ms      float64        `json:"p50Ms"`
	P95ms      float64        `json:"p95Ms"`
	P99ms      float64        `json:"p99Ms"`
	MaxMs      float64        `json:"maxMs"`
}

func (r *recorder) summary() []opSummary {
	r.mu.Lock()
	defer r.mu.Unlock()
	var out []opSummary
	for op, s := range r.ops {
		l := slices.Clone(s.latencies)
		slices.Sort(l)
		sum := opSummary{Op: op, Count: len(l), Statuses: map[string]int{}, P50ms: ms(quantile(l, 0.50)),
			P95ms: ms(quantile(l, 0.95)), P99ms: ms(quantile(l, 0.99)), MaxMs: ms(quantile(l, 1))}
		for status, n := range s.statuses {
			sum.Statuses[fmt.Sprint(status)] = n
			if !slices.Contains(s.expected, status) {
				sum.Unexpected += n
			}
		}
		if len(s.errors) > 0 {
			sum.Errors = map[string]int{}
			for k, n := range s.errors {
				sum.Errors[k] = n
				sum.Unexpected += n
			}
		}
		out = append(out, sum)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Op < out[j].Op })
	return out
}

// quantile is the nearest-rank quantile of sorted latencies (q in (0, 1]); 0 for none.
func quantile(sorted []time.Duration, q float64) time.Duration {
	if len(sorted) == 0 {
		return 0
	}
	rank := int(math.Ceil(q*float64(len(sorted)))) - 1
	return sorted[max(0, min(rank, len(sorted)-1))]
}

func ms(d time.Duration) float64 { return math.Round(float64(d)/float64(time.Millisecond)*10) / 10 }
