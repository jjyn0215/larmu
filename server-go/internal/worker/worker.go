// Package worker is the delivery worker inside the API process (worker/Worker.kt DeliveryWorker, PRD 6.2): NOTIFY wakes
// it, a backup poll of WORKER_POLL_SECONDS recovers lost notifications, rows are claimed with FOR UPDATE SKIP LOCKED and a
// lease that commits before any network I/O, completion is conditional on the lease owner, and every send is
// re-authorized against the current session, membership and consent first.
package worker

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"math/rand/v2"
	"sync"
	"sync/atomic"
	"time"

	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/push"
	"larmu.app/server/internal/redact"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// Options are DeliveryWorker's constructor parameters; zero values are Kotlin's defaults.
type Options struct {
	PollInterval  time.Duration // app.config.pollInterval (WORKER_POLL_SECONDS)
	LeaseDuration time.Duration // 30 s
	BatchSize     int           // 50
	Parallelism   int           // 4
	MaxAttempts   int           // 8
	SendTimeout   time.Duration // 10 s
	// Jitter draws the backoff's random part in [0, n] (kotlin.random.Random.nextLong(n + 1)); nil: math/rand/v2.
	Jitter func(n int64) int64
}

// Metrics are WorkerMetrics, logged by housekeeping (G6).
type Metrics struct {
	Claimed, Sent, Retried, Dead, Downgraded atomic.Int64
	LastClaimToSendMs                        atomic.Int64
}

// String is WorkerMetrics.toString.
func (m *Metrics) String() string {
	return fmt.Sprintf("claimed=%d sent=%d retried=%d dead=%d hint=%d lastLatencyMs=%d", m.Claimed.Load(), m.Sent.Load(),
		m.Retried.Load(), m.Dead.Load(), m.Downgraded.Load(), m.LastClaimToSendMs.Load())
}

// Worker is one delivery worker.
type Worker struct {
	app    *service.App
	sender push.Sender
	log    *slog.Logger
	opt    Options
	id     string
	signal chan struct{}
	// Metrics counts what the worker did.
	Metrics Metrics
}

// New is a worker with its own lease owner ID ("w-" + 6 random bytes, as there).
func New(app *service.App, sender push.Sender, log *slog.Logger, opt Options) *Worker {
	if opt.PollInterval == 0 {
		opt.PollInterval = app.Cfg.PollInterval
	}
	if opt.LeaseDuration == 0 {
		opt.LeaseDuration = 30 * time.Second
	}
	if opt.BatchSize == 0 {
		opt.BatchSize = 50
	}
	if opt.Parallelism == 0 {
		opt.Parallelism = 4
	}
	if opt.MaxAttempts == 0 {
		opt.MaxAttempts = 8
	}
	if opt.SendTimeout == 0 {
		opt.SendTimeout = 10 * time.Second
	}
	if opt.Jitter == nil {
		opt.Jitter = func(n int64) int64 { return rand.Int64N(n + 1) }
	}
	return &Worker{app: app, sender: sender, log: log, opt: opt, id: "w-" + crypto.Token(6), signal: make(chan struct{}, 1)}
}

// Wake asks for a pass now (the LISTEN connection's alarm_outbox, and its (re)connect); wakes conflate.
func (w *Worker) Wake() {
	select {
	case w.signal <- struct{}{}:
	default:
	}
}

// Run passes until ctx ends: on a wake, or after the poll interval without one. A failed pass is logged and the worker
// waits a second.
func (w *Worker) Run(ctx context.Context) {
	for {
		timer := time.NewTimer(w.opt.PollInterval)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-w.signal:
		case <-timer.C:
		}
		timer.Stop()
		if _, err := w.Drain(ctx); err != nil {
			if ctx.Err() != nil {
				return
			}
			w.log.Warn("delivery pass failed", "error", redact.Error(err))
			select {
			case <-ctx.Done():
				return
			case <-time.After(time.Second):
			}
		}
	}
}

// maxBatches bounds one pass (drain(maxBatches = 20)).
const maxBatches = 20

// Drain claims and processes batches until the due set is empty, at most 20 batches; it returns how many rows it claimed.
func (w *Worker) Drain(ctx context.Context) (int, error) {
	total := 0
	for range maxBatches {
		n, err := w.runOnce(ctx)
		total += n
		if err != nil {
			return total, err
		}
		if n < w.opt.BatchSize {
			break
		}
	}
	return total, nil
}

// runOnce claims one batch and processes it, at most Parallelism rows at a time, started in claim order (the coroutines
// wait on a fair semaphore in launch order). The first failure cancels the rest of the batch (coroutineScope + awaitAll)
// and is returned once all of it has stopped; rows it never reached keep their lease until it lapses.
func (w *Worker) runOnce(ctx context.Context) (int, error) {
	var claimed []store.ClaimOutboxRow
	err := w.app.Tx(ctx, func(q *store.Queries) error {
		now := w.app.Now()
		var err error
		claimed, err = q.ClaimOutbox(ctx, store.ClaimOutboxParams{Now: now, Batch: int32(w.opt.BatchSize), Owner: w.id,
			LeaseUntil: now.Add(w.opt.LeaseDuration)})
		return err
	})
	if err != nil || len(claimed) == 0 {
		return 0, err
	}
	w.Metrics.Claimed.Add(int64(len(claimed)))
	batch, cancel := context.WithCancel(ctx)
	defer cancel()
	permits := make(chan struct{}, w.opt.Parallelism)
	var wg sync.WaitGroup
	var once sync.Once
	var first error
	fail := func(err error) { once.Do(func() { first = err; cancel() }) }
dispatch:
	for _, item := range claimed {
		select {
		case permits <- struct{}{}:
		case <-batch.Done():
			break dispatch
		}
		if batch.Err() != nil {
			break
		}
		wg.Add(1)
		go func() {
			defer wg.Done()
			defer func() { <-permits }()
			if err := w.process(batch, item); err != nil {
				fail(err)
			}
		}()
	}
	wg.Wait()
	if first == nil && ctx.Err() != nil {
		first = ctx.Err()
	}
	return len(claimed), first
}

func (w *Worker) process(ctx context.Context, item store.ClaimOutboxRow) error {
	started := w.app.Now()
	d, err := w.app.PrepareDelivery(ctx, item, started)
	if err != nil {
		return err
	}
	if d.Drop != "" {
		code := d.Drop
		return w.finish(ctx, item, "dead", &code, nil, false)
	}
	result := w.send(ctx, d.Message)
	if ctx.Err() != nil {
		return ctx.Err() // cancelled: the lease lapses and another pass takes the row over
	}
	w.Metrics.LastClaimToSendMs.Store(w.app.Now().Sub(started).Milliseconds())
	switch result.Outcome {
	case push.Sent:
		var code *string
		if d.Downgraded {
			w.Metrics.Downgraded.Add(1)
			hint := "HINT"
			code = &hint
		}
		bytes := int32(d.Bytes)
		if err := w.finish(ctx, item, "sent", code, &bytes, d.Downgraded); err != nil {
			return err
		}
		if d.ClearTokenAfter {
			return w.clearToken(ctx, item, d.TokenHash, &d.DeviceEpoch)
		}
	case push.Retry:
		next := w.app.Now().Add(w.Backoff(int(item.Attempt)))
		expired := item.ExpiresAt != nil && !next.Before(*item.ExpiresAt)
		if int(item.Attempt) >= w.opt.MaxAttempts || expired {
			code := result.Code
			if err := w.finish(ctx, item, "dead", &code, nil, false); err != nil {
				return err
			}
			// The address was kept only to deliver this SESSION_REVOKED; given up, it goes like a delivered one.
			if d.ClearTokenAfter {
				return w.clearToken(ctx, item, d.TokenHash, &d.DeviceEpoch)
			}
			return nil
		}
		return w.retry(ctx, item, next, result.Code)
	case push.Terminal:
		code := result.Code
		if err := w.finish(ctx, item, "dead", &code, nil, false); err != nil {
			return err
		}
		// A dead address goes whatever the session; a revocation clean-up only under the epoch it was read with.
		if result.TokenInvalid {
			return w.clearToken(ctx, item, d.TokenHash, nil)
		}
		if d.ClearTokenAfter {
			return w.clearToken(ctx, item, d.TokenHash, &d.DeviceEpoch)
		}
	default:
		return fmt.Errorf("push result %d", result.Outcome)
	}
	return nil
}

// send is one send bounded by SendTimeout: a send that has not ended by then is Retry TIMEOUT (withTimeoutOrNull). A send
// that FCM accepted just as the deadline passed is TIMEOUT too, so the message goes once more: Worker.kt does the same
// (withTimeoutOrNull answers null once its time is up), and devices drop the copy by eventId.
func (w *Worker) send(ctx context.Context, m push.Message) push.Result {
	sendCtx, cancel := context.WithTimeout(ctx, w.opt.SendTimeout)
	defer cancel()
	result := w.sender.Send(sendCtx, m)
	if ctx.Err() == nil && errors.Is(sendCtx.Err(), context.DeadlineExceeded) {
		return push.Result{Outcome: push.Retry, Code: "TIMEOUT"}
	}
	return result
}

// Backoff is exponential with full jitter: 2 s·2ⁿ capped at 10 minutes, then a uniform half (PRD 6.4 큐).
func (w *Worker) Backoff(attempt int) time.Duration {
	shift := min(max(attempt-1, 0), 12)
	capped := min(int64(2_000)<<shift, int64(10*time.Minute/time.Millisecond))
	return time.Duration(capped/2+w.opt.Jitter(capped/2)) * time.Millisecond
}

// finish completes the row only for the current lease owner: a lost lease means another worker took it over (devices
// drop duplicates by eventId).
func (w *Worker) finish(ctx context.Context, item store.ClaimOutboxRow, status string, code *string, bytes *int32, downgraded bool) error {
	var updated int64
	err := w.app.Tx(ctx, func(q *store.Queries) error {
		var err error
		updated, err = q.FinishOutbox(ctx, store.FinishOutboxParams{Status: status, ErrorCode: code, Now: w.app.Now(),
			PayloadBytes: bytes, Downgraded: downgraded, ID: item.ID, Owner: w.id})
		return err
	})
	if err == nil && updated == 1 {
		if status == "sent" {
			w.Metrics.Sent.Add(1)
		} else {
			w.Metrics.Dead.Add(1)
		}
	}
	return err
}

func (w *Worker) retry(ctx context.Context, item store.ClaimOutboxRow, next time.Time, code string) error {
	err := w.app.Tx(ctx, func(q *store.Queries) error {
		return q.RetryOutbox(ctx, store.RetryOutboxParams{NextAttemptAt: next, ErrorCode: code, ID: item.ID, Owner: w.id})
	})
	if err == nil {
		w.Metrics.Retried.Add(1)
	}
	return err
}

// clearToken clears hash from the row only if it still holds it (and, with epoch, under that session epoch). A nil hash
// clears nothing; it cannot come up, as a device row has a hash exactly when it has a cipher (V2__core.sql CHECK), and
// Worker.kt (its `!!`) would fail the pass instead.
func (w *Worker) clearToken(ctx context.Context, item store.ClaimOutboxRow, hash *string, epoch *int64) error {
	return w.app.Tx(ctx, func(q *store.Queries) error {
		if epoch == nil {
			return q.ClearDeviceToken(ctx, store.ClearDeviceTokenParams{ID: item.DeviceID, PushTokenHash: hash})
		}
		return q.ClearDeviceTokenAtEpoch(ctx, store.ClearDeviceTokenAtEpochParams{ID: item.DeviceID, PushTokenHash: hash,
			SessionEpoch: *epoch})
	})
}
