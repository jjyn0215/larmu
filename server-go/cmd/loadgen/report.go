package main

import (
	"fmt"
	"io"
	"sort"
	"strings"
)

// writeMarkdown is the run's summary for the job's step summary and the README: the phases, the memory, the streams and
// a line per operation.
func writeMarkdown(w io.Writer, r report) {
	fmt.Fprintf(w, "### Load: %s\n\n", r.Label)
	fmt.Fprintf(w, "%d people, groups of %d, %d streams, %.0f req/s steady for %s, burst %s at %.0f fan-out/s, rest %s.\n\n",
		r.Config["users"], r.Config["groupSize"], r.Config["streams"], r.Config["rps"], r.Config["steady"], r.Config["burst"],
		r.Config["fanout"], r.Config["cool"])
	if len(r.Failures) > 0 {
		fmt.Fprintf(w, "**Failed:** %s\n\n", strings.Join(r.Failures, "; "))
	}
	for _, x := range []struct {
		name string
		m    *memoryReport
	}{{"Server", r.Memory}, {"PostgreSQL", r.DB}} {
		m := x.m
		if m == nil {
			continue
		}
		fmt.Fprintf(w, "%s:\n\n| phase | seconds | memory max (MiB) | memory at end (MiB) | CPU (%% of one core) | throttled (%% of periods) |\n|---|---:|---:|---:|---:|---:|\n", x.name)
		for _, p := range m.Phases {
			fmt.Fprintf(w, "| %s | %.0f | %.1f | %.1f | %.1f | %.1f |\n", p.Phase, p.Seconds, p.MaxMiB, p.EndMiB, p.CPUPercent, p.ThrottledPercent)
		}
		fmt.Fprintf(w, "\nmemory.peak %.1f MiB, at the end anon %.1f MiB and file %.1f MiB; memory.events max %d, oom %d, oom_kill %d.\n\n",
			m.PeakMiB, m.AnonMiB, m.FileMiB, m.Max, m.OOM, m.OOMKill)
	}
	keys := make([]string, 0, len(r.Streams))
	for k := range r.Streams {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	var parts []string
	for _, k := range keys {
		parts = append(parts, fmt.Sprintf("%s %d", k, r.Streams[k]))
	}
	fmt.Fprintf(w, "Streams: %s. Edits: personal %d, group %d, burst %d (skipped while one was in flight: %d). Ticks skipped at the in-flight limit: %d.\n\n",
		strings.Join(parts, ", "), r.Edits["personal"], r.Edits["group"], r.Edits["burstGroup"], r.Edits["lockedSkips"], r.Skipped)
	if r.Acks != nil {
		fmt.Fprintf(w, "Acks: %d recorded, %d ignored by the server.\n\n", r.Acks["recorded"], r.Acks["ignored"])
	}
	fmt.Fprintf(w, "| operation | count | statuses | p50 ms | p95 ms | p99 ms | max ms |\n|---|---:|---|---:|---:|---:|---:|\n")
	for _, o := range r.Ops {
		st := make([]string, 0, len(o.Statuses))
		for s, n := range o.Statuses {
			st = append(st, fmt.Sprintf("%s×%d", s, n))
		}
		for e, n := range o.Errors {
			st = append(st, fmt.Sprintf("%s×%d", e, n))
		}
		sort.Strings(st)
		fmt.Fprintf(w, "| %s | %d | %s | %.1f | %.1f | %.1f | %.1f |\n", o.Op, o.Count, strings.Join(st, " "), o.P50ms, o.P95ms, o.P99ms, o.MaxMs)
	}
	fmt.Fprintln(w)
}
