package main

import (
	"bufio"
	"fmt"
	"io"
	"regexp"
	"strconv"
)

// gcSummary is what the server's GC log says over a run: the Go runtime's GODEBUG=gctrace=1 lines or the JVM's -Xlog:gc
// lines (as the load script starts each server). Heap figures are MiB; pauses are the stop-the-world parts.
type gcSummary struct {
	Format        string  `json:"format"`
	Cycles        int     `json:"cycles"`
	HeapMaxMiB    float64 `json:"heapMaxMiB"`    // Go: heap at a cycle's start; JVM: heap before a pause
	LiveMaxMiB    float64 `json:"liveMaxMiB"`    // Go: marked live heap; JVM: heap after a pause
	GoalMaxMiB    float64 `json:"goalMaxMiB"`    // Go only: the heap goal (GOGC, GOMEMLIMIT)
	CommitMaxMiB  float64 `json:"commitMaxMiB"`  // JVM only: the heap's committed size
	PauseTotalMs  float64 `json:"pauseTotalMs"`  // stop-the-world time over all cycles
	PauseMaxMs    float64 `json:"pauseMaxMs"`    // the longest single stop
	CPUPercentEnd int     `json:"cpuPercentEnd"` // Go only: the GC's share of CPU since start, at the last cycle
}

var (
	// gc 12 @3.456s 1%: 0.012+1.5+0.004 ms clock, 0.048+0.3/1.2/0+0.016 ms cpu, 4->5->2 MB, 5 MB goal, 0 MB stacks, ...
	goGC = regexp.MustCompile(`gc \d+ @[0-9.]+s (\d+)%: ([0-9.]+)\+[0-9.]+\+([0-9.]+) ms clock, .*? (\d+)->(\d+)->(\d+) MB, (\d+) MB goal`)
	// [12.345s][info][gc] GC(3) Pause Young (Allocation Failure) 34M->5M(123M) 12.345ms
	jvmGC = regexp.MustCompile(`GC\(\d+\) Pause .*? (\d+)([KMG])->(\d+)([KMG])\((\d+)([KMG])\) ([0-9.]+)ms`)
)

func summarizeGC(format string, r io.Reader) (gcSummary, error) {
	s := gcSummary{Format: format}
	var re *regexp.Regexp
	switch format {
	case "go":
		re = goGC
	case "jvm":
		re = jvmGC
	default:
		return s, fmt.Errorf("gc format %q: go or jvm", format)
	}
	sc := bufio.NewScanner(r)
	sc.Buffer(make([]byte, 64<<10), 1<<20)
	for sc.Scan() {
		m := re.FindStringSubmatch(sc.Text())
		if m == nil {
			continue
		}
		s.Cycles++
		if format == "go" {
			s.CPUPercentEnd = atoi(m[1])
			stop := atof(m[2]) + atof(m[3]) // sweep termination + mark termination
			s.PauseTotalMs += stop
			s.PauseMaxMs = max(s.PauseMaxMs, stop)
			s.HeapMaxMiB = max(s.HeapMaxMiB, mbToMiB(atof(m[4])))
			s.LiveMaxMiB = max(s.LiveMaxMiB, mbToMiB(atof(m[6])))
			s.GoalMaxMiB = max(s.GoalMaxMiB, mbToMiB(atof(m[7])))
			continue
		}
		pause := atof(m[7])
		s.PauseTotalMs += pause
		s.PauseMaxMs = max(s.PauseMaxMs, pause)
		s.HeapMaxMiB = max(s.HeapMaxMiB, unitMiB(m[1], m[2]))
		s.LiveMaxMiB = max(s.LiveMaxMiB, unitMiB(m[3], m[4]))
		s.CommitMaxMiB = max(s.CommitMaxMiB, unitMiB(m[5], m[6]))
	}
	s.PauseTotalMs = round1(s.PauseTotalMs)
	s.PauseMaxMs = round1(s.PauseMaxMs)
	return s, sc.Err()
}

// mbToMiB: gctrace's "MB" is MiB (runtime: bytes >> 20).
func mbToMiB(v float64) float64 { return v }

// unitMiB: the JVM's K, M and G are binary units.
func unitMiB(v, unit string) float64 {
	f := atof(v)
	switch unit {
	case "K":
		return round1(f / 1024)
	case "G":
		return f * 1024
	}
	return f
}

func atoi(s string) int { n, _ := strconv.Atoi(s); return n }

func atof(s string) float64 { f, _ := strconv.ParseFloat(s, 64); return f }
