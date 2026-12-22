// Package clock is the server's wall clock (service/Core.kt ServerClock): every instant the server writes or compares is
// the clock's time truncated to milliseconds, so it round-trips through TIMESTAMPTZ and the wire unchanged. The parity
// harness replaces the source with a settable one (cmd/server testhooks build).
package clock

import (
	"sync/atomic"
	"time"
)

// Source is where time comes from.
type Source interface{ Now() time.Time }

// System is the process clock.
type System struct{}

// Now is time.Now.
func (System) Now() time.Time { return time.Now() }

// Server truncates its source to milliseconds, in UTC.
type Server struct{ src Source }

// NewServer wraps src.
func NewServer(src Source) Server { return Server{src} }

// Now is the source's time truncated to whole milliseconds (Instant.fromEpochMilliseconds(now.toEpochMilliseconds())).
func (c Server) Now() time.Time { return Millis(c.src.Now()) }

// Raw is the source's own time, untruncated (the dev-insecure verifier reads the raw clock, Application.kt buildApp).
func (c Server) Raw() time.Time { return c.src.Now() }

// Millis floors t to whole milliseconds in UTC.
func Millis(t time.Time) time.Time { return time.UnixMilli(t.UnixMilli()).UTC() }

// Fixed is a settable source for tests and the parity hooks.
type Fixed struct{ ns atomic.Int64 }

// NewFixed starts at t.
func NewFixed(t time.Time) *Fixed { f := &Fixed{}; f.Set(t); return f }

// Now is the time last set.
func (f *Fixed) Now() time.Time { return time.Unix(0, f.ns.Load()).UTC() }

// Set moves the clock to t.
func (f *Fixed) Set(t time.Time) { f.ns.Store(t.UnixNano()) }

// Advance moves the clock by d.
func (f *Fixed) Advance(d time.Duration) { f.ns.Add(int64(d)) }
