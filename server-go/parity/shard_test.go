package parity

import (
	"slices"
	"testing"
)

func TestParseShard(t *testing.T) {
	for in, want := range map[string]Shard{"": {}, "1/1": {1, 1}, "1/2": {1, 2}, "2/2": {2, 2}, "3/4": {3, 4}} {
		if got, err := ParseShard(in); err != nil || got != want {
			t.Errorf("ParseShard(%q) = %v, %v; want %v", in, got, err, want)
		}
	}
	for _, in := range []string{"1", "0/2", "3/2", "1/0", "a/2", "1/b", "-1/2", "1/2/3", " 1/2"} {
		if _, err := ParseShard(in); err == nil {
			t.Errorf("ParseShard(%q) accepted", in)
		}
	}
}

// TestShardAssign: every scenario lands in exactly one shard, web-contract in the first, the others in turn.
func TestShardAssign(t *testing.T) {
	names := []string{"a", "b", "web-contract", "c", "d", "e"}
	if got := (Shard{}).Assign(names); !slices.Equal(got, []int{1, 1, 1, 1, 1, 1}) {
		t.Errorf("no shard: %v", got)
	}
	if got := (Shard{1, 2}).Assign(names); !slices.Equal(got, []int{1, 2, 1, 1, 2, 1}) {
		t.Errorf("two shards: %v", got)
	}
	if got := (Shard{2, 3}).Assign(names); !slices.Equal(got, []int{1, 2, 1, 3, 1, 2}) {
		t.Errorf("three shards: %v", got)
	}
	if !(Shard{}).Runs(1) || !(Shard{1, 2}).Runs(1) || (Shard{2, 2}).Runs(1) {
		t.Error("Runs")
	}
}
