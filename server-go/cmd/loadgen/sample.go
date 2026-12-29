package main

import (
	"bufio"
	"context"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

// sampler reads a container's cgroup (v2) once a second: memory.current (what the kernel charges the container, the figure
// mem_limit bounds: anonymous memory, page cache, kernel memory) and cpu.stat (the CPU used, and how often the cpus limit
// throttled it). At the end memory.peak, memory.events (an OOM kill fails the run) and memory.stat's anon and file. The
// run samples the server's container and, when given, PostgreSQL's.
type sampler struct {
	dir string

	mu      sync.Mutex
	phase   string
	samples []sample
}

type sample struct {
	At        time.Time
	Phase     string
	Memory    int64 // memory.current, bytes
	CPUUsec   int64 // cpu.stat usage_usec, cumulative
	Periods   int64 // cpu.stat nr_periods: CFS periods (100 ms) with the container runnable, cumulative
	Throttled int64 // cpu.stat nr_throttled: of those, the ones the cpus limit cut short
	Disabled  bool
}

func newSampler(dir string) *sampler { return &sampler{dir: dir, phase: "start"} }

func (s *sampler) setPhase(p string) {
	s.mu.Lock()
	s.phase = p
	s.mu.Unlock()
}

// run samples until ctx ends.
func (s *sampler) run(ctx context.Context) {
	t := time.NewTicker(time.Second)
	defer t.Stop()
	s.take()
	for {
		select {
		case <-ctx.Done():
			s.take()
			return
		case <-t.C:
			s.take()
		}
	}
}

func (s *sampler) take() {
	mem, err1 := readInt(filepath.Join(s.dir, "memory.current"))
	stat := filepath.Join(s.dir, "cpu.stat")
	cpu, err2 := statField(stat, "usage_usec")
	periods, _ := statField(stat, "nr_periods") // absent without a cpus limit
	throttled, _ := statField(stat, "nr_throttled")
	s.mu.Lock()
	defer s.mu.Unlock()
	s.samples = append(s.samples, sample{At: time.Now(), Phase: s.phase, Memory: mem, CPUUsec: cpu, Periods: periods,
		Throttled: throttled, Disabled: err1 != nil || err2 != nil})
}

// phaseSummary is one phase's memory and CPU: the largest memory.current seen, the last one, the CPU the container used
// over the phase as a share of one core, and the share of its CFS periods the cpus limit throttled.
type phaseSummary struct {
	Phase            string  `json:"phase"`
	Seconds          float64 `json:"seconds"`
	MaxMiB           float64 `json:"maxMiB"`
	EndMiB           float64 `json:"endMiB"`
	CPUPercent       float64 `json:"cpuPercentOfOneCore"`
	ThrottledPercent float64 `json:"throttledPercentOfPeriods"`
}

type memoryReport struct {
	Phases   []phaseSummary `json:"phases"`
	PeakMiB  float64        `json:"peakMiB"` // memory.peak: the kernel's own high-water mark, between samples too
	AnonMiB  float64        `json:"anonMiB"` // memory.stat at the end
	FileMiB  float64        `json:"fileMiB"`
	OOM      int64          `json:"oom"`
	OOMKill  int64          `json:"oomKill"`
	Max      int64          `json:"maxEvents"` // memory.events max: times the limit was reached
	Problems []string       `json:"problems,omitempty"`
}

func (s *sampler) report() memoryReport {
	s.mu.Lock()
	samples := append([]sample(nil), s.samples...)
	s.mu.Unlock()
	var r memoryReport
	if len(samples) == 0 || samples[0].Disabled {
		r.Problems = append(r.Problems, "the cgroup files could not be read: "+s.dir)
		return r
	}
	for i := 0; i < len(samples); {
		j := i
		for j+1 < len(samples) && samples[j+1].Phase == samples[i].Phase {
			j++
		}
		p := phaseSummary{Phase: samples[i].Phase}
		for _, x := range samples[i : j+1] {
			p.MaxMiB = max(p.MaxMiB, mib(x.Memory))
		}
		p.EndMiB = mib(samples[j].Memory)
		// The phase's span runs from the sample before it (if any) to its last one.
		from := i
		if i > 0 {
			from = i - 1
		}
		if span := samples[j].At.Sub(samples[from].At).Seconds(); span > 0 {
			p.Seconds = round1(span)
			p.CPUPercent = round1(float64(samples[j].CPUUsec-samples[from].CPUUsec) / 1e6 / span * 100)
		}
		if n := samples[j].Periods - samples[from].Periods; n > 0 {
			p.ThrottledPercent = round1(float64(samples[j].Throttled-samples[from].Throttled) / float64(n) * 100)
		}
		r.Phases = append(r.Phases, p)
		i = j + 1
	}
	if peak, err := readInt(filepath.Join(s.dir, "memory.peak")); err == nil {
		r.PeakMiB = mib(peak)
	} else {
		r.Problems = append(r.Problems, "memory.peak: "+err.Error())
	}
	stat := filepath.Join(s.dir, "memory.stat")
	if v, err := statField(stat, "anon"); err == nil {
		r.AnonMiB = mib(v)
	}
	if v, err := statField(stat, "file"); err == nil {
		r.FileMiB = mib(v)
	}
	events := filepath.Join(s.dir, "memory.events")
	r.OOM, _ = statField(events, "oom")
	r.OOMKill, _ = statField(events, "oom_kill")
	r.Max, _ = statField(events, "max")
	if r.OOMKill > 0 {
		r.Problems = append(r.Problems, fmt.Sprintf("the server was OOM-killed %d time(s)", r.OOMKill))
	}
	return r
}

func readInt(path string) (int64, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return 0, err
	}
	return strconv.ParseInt(strings.TrimSpace(string(b)), 10, 64)
}

// statField is the value of "name <value>" in a flat-keyed cgroup file (cpu.stat, memory.stat, memory.events).
func statField(path, name string) (int64, error) {
	f, err := os.Open(path)
	if err != nil {
		return 0, err
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	for sc.Scan() {
		k, v, ok := strings.Cut(sc.Text(), " ")
		if ok && k == name {
			return strconv.ParseInt(strings.TrimSpace(v), 10, 64)
		}
	}
	if err := sc.Err(); err != nil {
		return 0, err
	}
	return 0, fmt.Errorf("%s: no %s", filepath.Base(path), name)
}

func mib(b int64) float64 { return round1(float64(b) / (1 << 20)) }

func round1(f float64) float64 { return float64(int64(f*10+0.5)) / 10 }
