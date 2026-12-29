package server

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strconv"
	"time"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/hub"
	"larmu.app/server/internal/service"
)

// heartbeatEvery is how long a stream waits for a wake before it reads again and writes a heartbeat (Routes.kt
// withTimeoutOrNull(15.seconds)): the wait is real time, never the server clock, and it is what recovers a lost NOTIFY.
var heartbeatEvery = 15 * time.Second

// frameWriteTimeout bounds each write of the stream (a frame, a flush). Kotlin's Netty engine has Ktor's default
// responseWriteTimeoutSeconds = 10 (NettyApplicationEngine.kt:79), a WriteTimeoutHandler(10) in every connection's pipeline
// (NettyChannelInitializer.kt:282): a write that does not complete in 10 s closes the connection. So a client that stopped
// reading, its TCP window full, gives its stream slot back after at most 10 s of a blocked write, in both (review G5 2).
var frameWriteTimeout = 10 * time.Second

// eventRoutes is the event stream (Routes.kt:599-670 streamEvents, PRD 6.2 실시간 SSE).
func (rs *routes) eventRoutes(rt *httpx.Router) {
	rt.Handle("GET "+v1+"/events", rs.events)
}

// events checks in Kotlin's order: the caller; the start cursor (Last-Event-ID, else the cursor parameter, else 0; Http.kt
// parseDecimal, 400 INVALID_CURSOR); the retained log (410 FULL_SYNC_REQUIRED); the stream limits (429 SSE_LIMIT); then
// the answer streams.
func (rs *routes) events(w http.ResponseWriter, r *http.Request) error {
	p, err := rs.principal(r)
	if err != nil {
		return err
	}
	start := int64(0)
	if vs := r.Header.Values("Last-Event-Id"); len(vs) > 0 {
		if start, err = parseDecimal(&vs[0], "INVALID_CURSOR"); err != nil {
			return err
		}
	} else if v, ok := firstQuery(r, "cursor"); ok {
		if start, err = parseDecimal(&v, "INVALID_CURSOR"); err != nil {
			return err
		}
	}
	ctx := r.Context()
	if err := rs.app.StreamStart(ctx, p, start); err != nil {
		return err
	}
	h := rs.app.Hub
	if !h.Open(p.UserID) {
		return httpx.TooMany("SSE_LIMIT")
	}
	defer h.Release(p.UserID)
	shard, err := rs.app.UserShard(ctx, p.UserID)
	if err != nil {
		return err
	}
	sub := h.Subscribe()
	defer sub.Close()
	sub.Follow(hub.User, shard)
	sub.Follow(hub.UserHint, shard)

	// Routes.kt adds its own Cache-Control to the one every answer has (Http.kt RequestIdPlugin), so it is sent twice;
	// respondTextWriter(ContentType.Text.EventStream) adds the UTF-8 charset.
	hdr := w.Header()
	hdr.Add("Cache-Control", "no-store")
	hdr.Set("X-Accel-Buffering", "no")
	hdr.Set("Content-Type", "text/event-stream; charset=UTF-8")
	w.WriteHeader(http.StatusOK)
	out := &frames{w: w, rc: http.NewResponseController(w)}
	out.write("retry: 15000\n\n")
	out.flush()

	cursor := start
	reasons := []hub.Wake{{Kind: hub.User, Shard: shard}}
	for out.err == nil {
		valid, groups, err := rs.app.StreamCheck(ctx, p)
		if err != nil {
			return err
		}
		if !valid {
			// U14: a token traded by /sessions/refresh was not revoked, its successor is the device's session: the stream
			// just ends (the app reconnects with the new token), never with session-revoked.
			reason, rotated, err := rs.app.StreamEnd(ctx, p)
			if err != nil {
				return err
			}
			if !rotated || reason != nil {
				data := "{}"
				if reason != nil {
					data = `{"reason":"` + *reason + `"}`
				}
				out.write("event: session-revoked\ndata: " + data + "\n\n")
				out.flush()
			}
			return nil
		}
		followed := map[int]bool{}
		shards := make([]int, 0, len(groups))
		for _, g := range groups {
			i := hub.GroupShardOf(g)
			followed[i] = true
			shards = append(shards, i)
		}
		sub.Follow(hub.Group, shards...)
		for {
			page, err := rs.app.SyncPage(ctx, p, cursor, service.PageMax)
			if err != nil {
				return err
			}
			for _, e := range page.Events {
				seq, data, err := envelopeFrame(e)
				if err != nil {
					return err
				}
				out.write("id: " + seq + "\nevent: envelope\ndata: " + string(data) + "\n\n")
			}
			cursor = int64(page.NextCursor)
			if !page.HasMore {
				break
			}
		}
		groupHint, devices := false, false
		for _, w := range reasons {
			switch w.Kind {
			case hub.Group:
				groupHint = groupHint || followed[w.Shard]
			case hub.UserHint:
				devices = true
			}
		}
		if groupHint {
			out.write("event: group\ndata: {\"kind\":\"GROUP_STATUS\"}\n\n")
		}
		if devices {
			out.write("event: user\ndata: {\"kind\":\"DEVICES\"}\n\n")
		}
		if len(reasons) == 0 {
			out.write(": heartbeat\n\n")
		}
		out.flush()
		if out.err != nil {
			break
		}
		var ended bool
		if reasons, ended = wait(r, h, sub); ended {
			break
		}
	}
	return nil // a failed write is the client gone (Http.kt ClientWriter)
}

// wait is the next wake-up: the wakes that arrived (Routes.kt: receive, then tryReceive until empty), none after
// heartbeatEvery, ended when the client goes or the server shuts down.
func wait(r *http.Request, h *hub.Hub, sub *hub.Subscription) (reasons []hub.Wake, ended bool) {
	timer := time.NewTimer(heartbeatEvery)
	defer timer.Stop()
	for {
		select {
		case <-sub.C():
			// A signal can outlive the wakes an earlier Take already returned: wait on, it is not the timeout.
			if w := sub.Take(); len(w) > 0 {
				return w, false
			}
		case <-timer.C:
			return nil, false
		case <-r.Context().Done():
			return nil, true
		case <-h.Closing():
			return nil, true
		}
	}
}

// envelopeFrame is one envelope of the page as the stream writes it: its eventSeq (Routes.kt event["eventSeq"] without
// the quotes) and the same JSON text as the element of GET /sync's events (kotlinx JsonObject.toString()).
func envelopeFrame(e json.RawMessage) (string, []byte, error) {
	var head struct {
		EventSeq api.Dec `json:"eventSeq"`
	}
	if err := json.Unmarshal(e, &head); err != nil {
		return "", nil, err
	}
	data, err := httpx.Encode(e)
	if err != nil {
		return "", nil, err
	}
	return strconv.FormatInt(int64(head.EventSeq), 10), data, nil
}

// frames writes the stream; the first failed write or flush ends it.
type frames struct {
	w   io.Writer
	rc  *http.ResponseController
	err error
}

func (f *frames) write(s string) {
	if f.deadline(); f.err == nil {
		_, f.err = io.WriteString(f.w, s)
	}
}

func (f *frames) flush() {
	if f.deadline(); f.err == nil {
		f.err = f.rc.Flush()
	}
}

// deadline gives the next write frameWriteTimeout from now; a connection without deadlines (none here: HTTP/1.1 over TCP)
// keeps none.
func (f *frames) deadline() {
	if f.err != nil {
		return
	}
	if err := f.rc.SetWriteDeadline(time.Now().Add(frameWriteTimeout)); err != nil && !errors.Is(err, http.ErrNotSupported) {
		f.err = err
	}
}
