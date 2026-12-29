// Package hub is the event streams' wake-up hub and its LISTEN connection (Events.kt SyncHub, Worker.kt Listener): 64 user
// shards, 64 group shards and 64 user-device hint shards woken by commit-time NOTIFY. A shard can be shared by other users or
// groups, so a wake may be spurious; it only ever asks a stream to read again (PRD 6.2: payloads carry no IDs).
package hub

import (
	"encoding/binary"
	"math/bits"
	"sync"

	"github.com/google/uuid"
)

// Shards is the number of shards of each kind (the triggers' `& 63`).
const Shards = 64

// Kind is a shard family.
type Kind int

const (
	User     Kind = iota // alarm_sync: the user's log grew, or a session changed (notifyUser)
	Group                // alarm_group: a shared member status of a group changed (notifyGroup)
	UserHint             // alarm_user: the user's devices changed (notifyUserDevices)
	kinds
)

// Limits on open event streams (Routes.kt streamEvents, Config.kt maxSseConnections).
const (
	MaxConnections    = 200
	MaxStreamsPerUser = 3
)

// Wake is why a stream was woken: its kind and shard.
type Wake struct {
	Kind  Kind
	Shard int
}

// Hub fans wake-ups out to the streams that follow a shard.
type Hub struct {
	mu   sync.Mutex
	subs [kinds][Shards]map[*Subscription]struct{}

	open    int
	perUser map[uuid.UUID]int

	closing  chan struct{}
	shutdown sync.Once
}

// New is an empty hub.
func New() *Hub {
	h := &Hub{perUser: map[uuid.UUID]int{}, closing: make(chan struct{})}
	for k := range h.subs {
		for i := range h.subs[k] {
			h.subs[k][i] = map[*Subscription]struct{}{}
		}
	}
	return h
}

// GroupShardOf is SyncHub.groupShardOf: java.util.UUID.hashCode() & 63.
func GroupShardOf(id uuid.UUID) int {
	hi, lo := binary.BigEndian.Uint64(id[:8]), binary.BigEndian.Uint64(id[8:])
	x := hi ^ lo
	return int((int32(x>>32) ^ int32(x)) & (Shards - 1))
}

// Subscription is one stream's view of the hub: the shards it follows and the wakes not yet taken. Wakes conflate like the
// stream's unlimited channel drained at once (Routes.kt: receive, then tryReceive until empty). The stream only asks which
// kinds and shards woke it, so the pending wakes are a set (one bit per kind and shard): a stream that does not take them
// holds at most 3 × 64, not one per NOTIFY (Kotlin's Channel.UNLIMITED grows with them).
type Subscription struct {
	h       *Hub
	signal  chan struct{}
	mu      sync.Mutex
	pending [kinds]uint64
	follows map[Wake]bool
}

// Subscribe opens a subscription following nothing yet.
func (h *Hub) Subscribe() *Subscription {
	return &Subscription{h: h, signal: make(chan struct{}, 1), follows: map[Wake]bool{}}
}

// Follow makes the subscription follow exactly these shards of kind k (the others of that kind are dropped).
func (s *Subscription) Follow(k Kind, shards ...int) {
	want := map[int]bool{}
	for _, i := range shards {
		want[i&(Shards-1)] = true
	}
	s.h.mu.Lock()
	defer s.h.mu.Unlock()
	for w := range s.follows {
		if w.Kind == k && !want[w.Shard] {
			delete(s.h.subs[k][w.Shard], s)
			delete(s.follows, w)
		}
	}
	for i := range want {
		w := Wake{k, i}
		if !s.follows[w] {
			s.h.subs[k][i][s] = struct{}{}
			s.follows[w] = true
		}
	}
}

// Close stops every follow.
func (s *Subscription) Close() {
	s.h.mu.Lock()
	defer s.h.mu.Unlock()
	for w := range s.follows {
		delete(s.h.subs[w.Kind][w.Shard], s)
	}
	s.follows = map[Wake]bool{}
}

// C is signalled when wakes are pending.
func (s *Subscription) C() <-chan struct{} { return s.signal }

// Take returns the pending wakes, each kind and shard once (by kind, then shard), and clears them.
func (s *Subscription) Take() []Wake {
	s.mu.Lock()
	defer s.mu.Unlock()
	var out []Wake
	for k := Kind(0); k < kinds; k++ {
		for set := s.pending[k]; set != 0; set &= set - 1 {
			out = append(out, Wake{k, bits.TrailingZeros64(set)})
		}
		s.pending[k] = 0
	}
	select {
	case <-s.signal:
	default:
	}
	return out
}

func (s *Subscription) wake(w Wake) {
	s.mu.Lock()
	s.pending[w.Kind] |= 1 << w.Shard
	s.mu.Unlock()
	select {
	case s.signal <- struct{}{}:
	default:
	}
}

// Wake wakes the streams following shard i of kind k.
func (h *Hub) Wake(k Kind, i int) {
	i &= Shards - 1
	h.mu.Lock()
	subs := make([]*Subscription, 0, len(h.subs[k][i]))
	for s := range h.subs[k][i] {
		subs = append(subs, s)
	}
	h.mu.Unlock()
	for _, s := range subs {
		s.wake(Wake{k, i})
	}
}

// WakeAll wakes every shard of every kind (the LISTEN connection (re)connected: notifications may have been missed).
func (h *Hub) WakeAll() {
	for k := Kind(0); k < kinds; k++ {
		for i := 0; i < Shards; i++ {
			h.Wake(k, i)
		}
	}
}

// Open counts a new stream of user: false (nothing counted) past MaxConnections in all or MaxStreamsPerUser for the user
// (Routes.kt streamEvents 429 SSE_LIMIT).
func (h *Hub) Open(user uuid.UUID) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.open >= MaxConnections || h.perUser[user] >= MaxStreamsPerUser {
		return false
	}
	h.open++
	h.perUser[user]++
	return true
}

// Release uncounts a stream Open counted.
func (h *Hub) Release(user uuid.UUID) {
	h.mu.Lock()
	defer h.mu.Unlock()
	h.open--
	if h.perUser[user]--; h.perUser[user] <= 0 {
		delete(h.perUser, user)
	}
}

// Connections is the number of open streams (SyncHub.connections, in the housekeeping log line).
func (h *Hub) Connections() int {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.open
}

// Shutdown ends every open stream (http.Server.RegisterOnShutdown): Shutdown waits for handlers, and a stream only returns
// when its client goes or this channel closes.
func (h *Hub) Shutdown() { h.shutdown.Do(func() { close(h.closing) }) }

// Closing is closed by Shutdown.
func (h *Hub) Closing() <-chan struct{} { return h.closing }
