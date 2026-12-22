package server

import "testing"

// Kotlin String.toIntOrNull on the JVM, measured with kotlin-stdlib 2.4.20 (2026-12-23).
func TestKotlinToInt(t *testing.T) {
	for in, want := range map[string]int32{"+5": 5, "-5": -5, "05": 5, "٥": 5, "５": 5, "1٣": 13, "2147483647": 2147483647,
		"-2147483648": -2147483648, "๙๐": 90} {
		if got, ok := kotlinToInt(in); !ok || got != want {
			t.Errorf("%q: %d %v, want %d", in, got, ok, want)
		}
	}
	for _, in := range []string{"+", "-", "", "5 ", " 5", "2147483648", "-2147483649", "\U0001D7CE", "1e2", "0x1", "1_0", "½", "①"} {
		if got, ok := kotlinToInt(in); ok {
			t.Errorf("%q: taken as %d", in, got)
		}
	}
}
