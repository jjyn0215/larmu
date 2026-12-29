package service

import (
	"testing"
	"time"
)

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
