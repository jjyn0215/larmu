//go:build parity

package parity

import (
	"bufio"
	"context"
	"io"
	"net/http"
	"sort"
	"strings"
	"time"
)

// heartbeat is the frame a stream writes after 15 s without a wake (Routes.kt streamEvents). When it comes depends on the
// wall clock, so it is counted, never recorded: the transcripts of two runs cannot hold the same number of them.
const heartbeat = ": heartbeat\n\n"

// streamWait bounds every wait for frames: a stream that lost its NOTIFY reads again within 15 s.
const streamWait = 25 * time.Second

// Stream is an open GET /events answer, read frame by frame as the scenario goes. Refusals are S.Do's (their body ends).
type Stream struct {
	s          *S
	label      string
	path       string
	cancel     context.CancelFunc
	frames     chan string
	readErr    error // why the answer ended, once frames is closed
	ended      bool
	heartbeats int
}

// Open sends r (a GET /events) and records its status, headers and first frame under label; the answer must be 200.
func (s *S) Open(label string, r Req) *Stream {
	s.t.Helper()
	path := "/api/v1" + r.Path
	ctx, cancel := context.WithCancel(context.Background())
	req, err := http.NewRequestWithContext(ctx, r.Method, s.base+path, nil)
	if err != nil {
		cancel()
		s.t.Fatal(err)
	}
	for _, h := range r.Headers {
		req.Header.Add(h[0], h[1])
	}
	// s.client's timeout covers the body: a stream needs a client without one (its transport opens a connection per request).
	resp, err := (&http.Client{Transport: s.client.Transport, CheckRedirect: s.client.CheckRedirect}).Do(req)
	if err != nil {
		cancel()
		s.t.Fatalf("%s/%s %s: %v", s.mode, s.current().name, label, err)
	}
	var hdr [][2]string
	names := make([]string, 0, len(resp.Header))
	for k := range resp.Header {
		names = append(names, k)
	}
	sort.Strings(names)
	for _, k := range names {
		if !transport[strings.ToLower(k)] {
			for _, v := range resp.Header[k] {
				hdr = append(hdr, [2]string{strings.ToLower(k), v})
			}
		}
	}
	st := &Stream{s: s, label: label, path: path, cancel: cancel, frames: make(chan string, 256)}
	if resp.StatusCode != http.StatusOK {
		b, _ := io.ReadAll(resp.Body)
		resp.Body.Close()
		cancel()
		s.log = append(s.log, Exchange{Label: label, Method: r.Method, Path: path, ReqHeaders: r.Headers, Status: resp.StatusCode,
			RespHeader: hdr, RespBody: string(b)})
		s.t.Fatalf("%s/%s %s: status %d, want 200: %s", s.mode, s.current().name, label, resp.StatusCode, b)
	}
	go func() {
		defer close(st.frames)
		defer resp.Body.Close()
		br := bufio.NewReader(resp.Body)
		var frame strings.Builder
		for {
			line, err := br.ReadString('\n')
			frame.WriteString(line)
			if err != nil {
				if frame.Len() > 0 {
					st.frames <- "<unterminated> " + frame.String()
				}
				st.readErr = err
				return
			}
			if line == "\n" {
				st.frames <- frame.String()
				frame.Reset()
			}
		}
	}()
	first := st.take(label, 1)
	s.log = append(s.log, Exchange{Label: label, Method: r.Method, Path: path, ReqHeaders: r.Headers, Status: resp.StatusCode,
		RespHeader: hdr, RespBody: strings.Join(first, "")})
	if len(first) == 1 && first[0] != "retry: 15000\n\n" {
		s.t.Errorf("%s/%s %s: the first frame is %q", s.mode, s.current().name, label, first[0])
	}
	return st
}

// take is the next n frames that are not heartbeats, fewer when the answer ends or streamWait passes (an error then).
func (st *Stream) take(label string, n int) []string {
	st.s.t.Helper()
	var got []string
	deadline := time.NewTimer(streamWait)
	defer deadline.Stop()
	for len(got) < n {
		select {
		case f, ok := <-st.frames:
			if !ok {
				st.ended = true
				st.s.t.Errorf("%s/%s %s: the stream ended after %d of %d frames (%v): %q", st.s.mode, st.s.current().name, label,
					len(got), n, st.readErr, got)
				return got
			}
			if f == heartbeat {
				st.heartbeats++
				continue
			}
			got = append(got, f)
		case <-deadline.C:
			st.s.t.Errorf("%s/%s %s: %d of %d frames in %s: %q", st.s.mode, st.s.current().name, label, len(got), n, streamWait, got)
			return got
		}
	}
	return got
}

func (st *Stream) record(label string, frames []string) {
	st.s.log = append(st.s.log, Exchange{Label: label, Method: "SSE", Path: st.path, Status: http.StatusOK, RespBody: strings.Join(frames, "")})
}

// Next is the next n frames (heartbeats left out), recorded under label.
func (st *Stream) Next(label string, n int) []string {
	st.s.t.Helper()
	got := st.take(label, n)
	st.record(label, got)
	return got
}

// Quiet waits d: no frame but heartbeats may come, nor may the answer end.
func (st *Stream) Quiet(label string, d time.Duration) {
	st.s.t.Helper()
	timer := time.NewTimer(d)
	defer timer.Stop()
	for {
		select {
		case f, ok := <-st.frames:
			if !ok {
				st.ended = true
				st.s.t.Errorf("%s/%s %s: the stream ended (%v)", st.s.mode, st.s.current().name, label, st.readErr)
				return
			}
			if f == heartbeat {
				st.heartbeats++
				continue
			}
			st.record(label, []string{f})
			st.s.t.Errorf("%s/%s %s: an unexpected frame %q", st.s.mode, st.s.current().name, label, f)
		case <-timer.C:
			return
		}
	}
}

// End reads to the end of the answer (the server closes the stream), recording the frames before it under label.
func (st *Stream) End(label string) []string {
	st.s.t.Helper()
	var got []string
	deadline := time.NewTimer(streamWait)
	defer deadline.Stop()
	for {
		select {
		case f, ok := <-st.frames:
			if !ok {
				st.ended = true
				if st.readErr != io.EOF {
					st.s.t.Errorf("%s/%s %s: the stream ended with %v", st.s.mode, st.s.current().name, label, st.readErr)
				}
				st.record(label+" (ended)", got)
				return got
			}
			if f != heartbeat {
				got = append(got, f)
			}
		case <-deadline.C:
			st.record(label, got)
			st.s.t.Errorf("%s/%s %s: the stream did not end in %s: %q", st.s.mode, st.s.current().name, label, streamWait, got)
			return got
		}
	}
}

// Heartbeats is how many heartbeats the stream has written so far (of the frames read).
func (st *Stream) Heartbeats() int { return st.heartbeats }

// Close ends the request (the client goes) and waits for the reader.
func (st *Stream) Close() {
	st.cancel()
	timer := time.NewTimer(5 * time.Second)
	defer timer.Stop()
	for {
		select {
		case _, ok := <-st.frames:
			if !ok {
				return
			}
		case <-timer.C:
			st.s.t.Errorf("%s/%s %s: the reader did not stop", st.s.mode, st.s.current().name, st.label)
			return
		}
	}
}

// DropNotifications makes the current implementation's LISTEN connection ignore what arrives (POST /_test/listener).
func (s *S) DropNotifications(drop bool) {
	s.t.Helper()
	s.current().call(s.t, "/_test/listener", map[string]bool{"drop": drop})
}

// framesOf is frames as "id/event/data" lines, for asserting a stream's content.
func framesOf(frames []string) string {
	var out []string
	for _, f := range frames {
		out = append(out, strings.TrimSuffix(strings.ReplaceAll(f, "\n", "|"), "||"))
	}
	return strings.Join(out, " ")
}
