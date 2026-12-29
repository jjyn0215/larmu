package parity

import (
	"fmt"
	"strconv"
	"strings"
)

// Shard is one part of the scenarios for a CI job (PARITY_SHARD=i/n). Each scenario still runs whole, on its own fresh
// databases and in its fixed order of runs (K, G, KG, GK); only which job runs it changes. The zero Shard is all of them.
type Shard struct{ Index, Count int } // Index 1..Count

// shardPinned are scenarios that run in the first shard whatever their place: web-contract writes the Go web contract
// goldens the first shard's CI job then checks (pnpm test:contract).
var shardPinned = map[string]bool{"web-contract": true}

// ParseShard reads PARITY_SHARD: empty is every scenario, otherwise "i/n" with 1 <= i <= n.
func ParseShard(s string) (Shard, error) {
	if s == "" {
		return Shard{}, nil
	}
	is, ns, ok := strings.Cut(s, "/")
	i, err1 := strconv.Atoi(is)
	n, err2 := strconv.Atoi(ns)
	if !ok || err1 != nil || err2 != nil || n < 1 || i < 1 || i > n {
		return Shard{}, fmt.Errorf("PARITY_SHARD=%q: want i/n with 1 <= i <= n", s)
	}
	return Shard{i, n}, nil
}

// Assign gives each name its shard (1..Count): the pinned ones the first, the others in turn by their place among the
// unpinned ones, which splits the scenarios' time about evenly (the slow ones are spread through the list). Without a
// Count everything is in shard 1.
func (s Shard) Assign(names []string) []int {
	out := make([]int, len(names))
	k := 0
	for i, name := range names {
		switch {
		case s.Count <= 1 || shardPinned[name]:
			out[i] = 1
		default:
			out[i] = k%s.Count + 1
			k++
		}
	}
	return out
}

// Runs tells whether this shard runs the shard-wide checks that belong to no scenario (the receipt seal rule): the first.
func (s Shard) Runs(shard int) bool { return s.Count == 0 || shard == s.Index }
