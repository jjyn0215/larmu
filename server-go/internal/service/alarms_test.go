package service

import (
	"testing"
	"time"

	"github.com/google/uuid"
)

// java.util.UUID.hashCode, measured with JDK 17.0.19 (SyncHub.groupShardOf is it & 63).
func TestJavaUUIDHash(t *testing.T) {
	for s, want := range map[string]int32{
		"0e8a3b1c-6f2d-4a5e-9b7c-1d2e3f405162": -979682034,
		"ffffffff-ffff-4fff-bfff-ffffffffffff": 1073786880,
		"00000000-0000-4000-8000-000000000000": -2147467264,
		"8f14e45f-ceea-467a-9575-2a0a1b2c3d4e": -811092639,
	} {
		if got := javaUUIDHash(uuid.MustParse(s)); got != want {
			t.Errorf("%s: %d, want %d", s, got, want)
		}
	}
	if got := javaUUIDHash(uuid.MustParse("8f14e45f-ceea-467a-9575-2a0a1b2c3d4e")) & 63; got != 33 {
		t.Errorf("shard %d, want 33", got)
	}
}

// pgJDBC rounds a client instant half up to microseconds before PostgreSQL keeps it (TimestampUtils.toString).
func TestStoredInstant(t *testing.T) {
	base := time.Date(2026, 12, 1, 0, 0, 0, 0, time.UTC)
	for ns, want := range map[int]int{0: 0, 123456000: 123456000, 123456499: 123456000, 123456500: 123457000, 123456789: 123457000,
		999999499: 999999000} {
		if got := storedInstant(base.Add(time.Duration(ns))); !got.Equal(base.Add(time.Duration(want))) {
			t.Errorf("%d ns: %v", ns, got)
		}
	}
	if got := storedInstant(base.Add(999999500)); !got.Equal(base.Add(time.Second)) {
		t.Errorf("wrap: %v", got)
	}
}
