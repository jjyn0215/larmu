package main

import (
	"bytes"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestQuantile(t *testing.T) {
	var l []time.Duration
	for i := 1; i <= 100; i++ {
		l = append(l, time.Duration(i)*time.Millisecond)
	}
	for q, want := range map[float64]time.Duration{0.5: 50 * time.Millisecond, 0.95: 95 * time.Millisecond, 0.99: 99 * time.Millisecond, 1: 100 * time.Millisecond} {
		if got := quantile(l, q); got != want {
			t.Errorf("quantile(%v) = %v, want %v", q, got, want)
		}
	}
	if quantile(nil, 0.5) != 0 || quantile(l[:1], 0.99) != time.Millisecond {
		t.Error("empty or single latencies")
	}
}

func TestRecorderCountsUnexpectedAnswers(t *testing.T) {
	r := newRecorder()
	r.record("GET /x", []int{200}, 200, time.Millisecond, nil)
	r.record("GET /x", []int{200}, 500, time.Millisecond, nil)
	r.record("GET /x", []int{200}, 0, 0, errors.New("read tcp 10.0.0.1:1->10.0.0.2:2: connection reset by peer"))
	r.record("PUT /y", []int{200, 409}, 409, time.Millisecond, nil)
	s := r.summary()
	if len(s) != 2 || s[0].Op != "GET /x" || s[0].Unexpected != 2 || s[0].Errors["connection reset"] != 1 || s[0].Count != 2 {
		t.Fatalf("summary %+v", s)
	}
	if s[1].Unexpected != 0 || s[1].Statuses["409"] != 1 {
		t.Fatalf("an expected 409 counted: %+v", s[1])
	}
}

func TestSamplerReadsTheCgroup(t *testing.T) {
	dir := t.TempDir()
	write := func(name, body string) {
		if err := os.WriteFile(filepath.Join(dir, name), []byte(body), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	write("memory.current", "104857600\n")
	write("cpu.stat", "usage_usec 1000000\nuser_usec 800000\nnr_periods 100\nnr_throttled 10\nthrottled_usec 5000\n")
	write("memory.peak", "209715200\n")
	write("memory.stat", "anon 52428800\nfile 10485760\nkernel 1\n")
	write("memory.events", "low 0\nhigh 0\nmax 3\noom 0\noom_kill 0\n")
	s := newSampler(dir)
	s.setPhase("steady")
	s.take()
	s.samples[0].At = time.Unix(100, 0)
	write("memory.current", "157286400\n")
	write("cpu.stat", "usage_usec 3000000\nnr_periods 140\nnr_throttled 20\n")
	s.take()
	s.samples[1].At = time.Unix(104, 0)
	r := s.report()
	if len(r.Problems) > 0 || len(r.Phases) != 1 {
		t.Fatalf("report %+v", r)
	}
	p := r.Phases[0]
	if p.MaxMiB != 150 || p.EndMiB != 150 || p.Seconds != 4 || p.CPUPercent != 50 || p.ThrottledPercent != 25 {
		t.Fatalf("phase %+v", p)
	}
	if r.PeakMiB != 200 || r.AnonMiB != 50 || r.FileMiB != 10 || r.Max != 3 || r.OOMKill != 0 {
		t.Fatalf("end figures %+v", r)
	}
	write("memory.events", "max 3\noom 1\noom_kill 1\n")
	if r := s.report(); len(r.Problems) != 1 || !strings.Contains(r.Problems[0], "OOM") {
		t.Fatalf("an OOM kill is not a problem: %+v", r.Problems)
	}
	if r := newSampler(filepath.Join(dir, "absent")); func() bool { r.take(); return len(r.report().Problems) == 0 }() {
		t.Fatal("an unreadable cgroup is not a problem")
	}
}

func TestSummarizeGoGCTrace(t *testing.T) {
	log := strings.Join([]string{
		"2026-12-30T00:00:01.000Z gc 1 @0.012s 1%: 0.020+1.1+0.010 ms clock, 0.080+0.2/0.9/0+0.040 ms cpu, 3->4->1 MB, 4 MB goal, 0 MB stacks, 0 MB globals, 4 P",
		`{"level":"INFO","msg":"listening"}`,
		"gc 2 @5.000s 2%: 0.500+3.0+0.250 ms clock, 2.0+1/2/0+1.0 ms cpu, 40->42->12 MB, 44 MB goal, 0 MB stacks, 0 MB globals, 4 P",
		"gc 3 @9.000s 3% (forced): 0.1+1+0.1 ms clock, ...", // not a trace line this parser knows
	}, "\n")
	s, err := summarizeGC("go", strings.NewReader(log))
	if err != nil {
		t.Fatal(err)
	}
	want := gcSummary{Format: "go", Cycles: 2, HeapMaxMiB: 40, LiveMaxMiB: 12, GoalMaxMiB: 44, PauseTotalMs: 0.8, PauseMaxMs: 0.8, CPUPercentEnd: 2}
	if s != want {
		t.Fatalf("got %+v\nwant %+v", s, want)
	}
}

func TestSummarizeJVMGCLog(t *testing.T) {
	log := strings.Join([]string{
		"[0.012s][info][gc] Using Serial",
		"[3.100s][info][gc] GC(0) Pause Young (Allocation Failure) 34M->5M(123M) 12.345ms",
		"[9.100s][info][gc] GC(1) Pause Full (Allocation Failure) 1G->200M(1280M) 120.5ms",
		"[9.200s][info][gc] GC(2) Pause Young (Normal) (G1 Evacuation Pause) 512K->256K(4M) 0.5ms",
		"[9.300s][info][gc] GC(3) Concurrent Mark Cycle 12.000ms",
	}, "\n")
	s, err := summarizeGC("jvm", strings.NewReader(log))
	if err != nil {
		t.Fatal(err)
	}
	want := gcSummary{Format: "jvm", Cycles: 3, HeapMaxMiB: 1024, LiveMaxMiB: 200, CommitMaxMiB: 1280, PauseTotalMs: 133.3, PauseMaxMs: 120.5}
	if s != want {
		t.Fatalf("got %+v\nwant %+v", s, want)
	}
	if _, err := summarizeGC("python", strings.NewReader("")); err == nil {
		t.Fatal("an unknown format is accepted")
	}
}

func TestGCCommand(t *testing.T) {
	var out bytes.Buffer
	if code := gcCommand([]string{"-format", "go"}, strings.NewReader("gc 1 @0.1s 0%: 0.1+0.1+0.1 ms clock, 0+0/0/0+0 ms cpu, 1->1->0 MB, 4 MB goal, 0 MB stacks, 0 MB globals, 1 P\n"), &out); code != 0 {
		t.Fatalf("exit %d", code)
	}
	if !strings.Contains(out.String(), `"cycles": 1`) {
		t.Fatalf("output %s", out.String())
	}
	if code := gcCommand([]string{"-format", "x"}, strings.NewReader(""), &out); code != 2 {
		t.Fatalf("an unknown format exits %d", code)
	}
}

func TestAddressesAreDistinct(t *testing.T) {
	seen := map[string]int{}
	for i := range 20_000 {
		a := addressOf(i)
		if j, ok := seen[a]; ok {
			t.Fatalf("person %d and %d share %s", i, j, a)
		}
		seen[a] = i
	}
}

func TestDecimalLess(t *testing.T) {
	for _, c := range []struct {
		a, b string
		want bool
	}{{"9", "10", true}, {"10", "9", false}, {"10", "10", false}, {"0", "1", true}, {"123", "124", true}} {
		if got := decimalLess(c.a, c.b); got != c.want {
			t.Errorf("decimalLess(%s, %s) = %t", c.a, c.b, got)
		}
	}
}

func TestRequestsAreRecordedByPhase(t *testing.T) {
	c := newClient("http://127.0.0.1:1", newRecorder())
	if got := c.key("GET /sync"); got != "GET /sync" {
		t.Fatalf("before any phase: %q", got)
	}
	c.setPhase("steady")
	if got := c.key("GET /sync"); got != "steady: GET /sync" {
		t.Fatalf("in the steady phase: %q", got)
	}
	if got := c.key("setup: POST /devices"); got != "setup: POST /devices" {
		t.Fatalf("a setup step: %q", got)
	}
}
