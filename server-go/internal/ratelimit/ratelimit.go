// Package ratelimit is the in-memory sliding-window limiter of the single server process (service/Core.kt RateLimiter):
// logins, enrolment, refreshes, resyncs, invite and pairing enumeration, action floods (PRD 8). Keys, limits and windows are
// the callers', the same as the Kotlin server's.
package ratelimit

import (
	"sync"
	"time"

	"larmu.app/server/internal/clock"
)

type bucket struct {
	window int64   // the longest window (ms) this key was hit with
	hits   []int64 // accepted hits, epoch ms, oldest first
}

// Limiter counts accepted hits per key within a window. Safe for concurrent use; each key is updated atomically.
type Limiter struct {
	clock   clock.Server
	mu      sync.Mutex
	buckets map[string]*bucket
}

// New returns an empty limiter on the server clock.
func New(c clock.Server) *Limiter { return &Limiter{clock: c, buckets: map[string]*bucket{}} }

// TryHit records a hit and reports true, or reports false without recording when limit hits already lie within window
// (RateLimiter.tryHit): hits at or before now−window have left it.
func (l *Limiter) TryHit(key string, limit int, window time.Duration) bool {
	now := l.clock.Now().UnixMilli()
	span := window.Milliseconds()
	l.mu.Lock()
	defer l.mu.Unlock()
	b := l.buckets[key]
	if b == nil {
		b = &bucket{window: span}
		l.buckets[key] = b
	}
	b.window = max(b.window, span)
	i := 0
	for i < len(b.hits) && b.hits[i] <= now-span {
		i++
	}
	b.hits = b.hits[i:]
	if len(b.hits) >= limit {
		return false
	}
	b.hits = append(b.hits, now)
	return true
}

// Count is the number of hits of key within window (RateLimiter.count).
func (l *Limiter) Count(key string, window time.Duration) int {
	now := l.clock.Now().UnixMilli()
	l.mu.Lock()
	defer l.mu.Unlock()
	n := 0
	if b := l.buckets[key]; b != nil {
		for _, h := range b.hits {
			if h > now-window.Milliseconds() {
				n++
			}
		}
	}
	return n
}

// Prune drops every key whose last hit lies behind its longest window and returns how many keys remain
// (RateLimiter.prune, run by housekeeping).
func (l *Limiter) Prune() int {
	now := l.clock.Now().UnixMilli()
	l.mu.Lock()
	defer l.mu.Unlock()
	for k, b := range l.buckets {
		if len(b.hits) == 0 || b.hits[len(b.hits)-1] <= now-b.window {
			delete(l.buckets, k)
		}
	}
	return len(l.buckets)
}

// Keys is the number of keys held.
func (l *Limiter) Keys() int { l.mu.Lock(); defer l.mu.Unlock(); return len(l.buckets) }
