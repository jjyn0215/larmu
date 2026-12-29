package auth

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net/http"
)

// SDKCall is one Firebase Admin Go SDK call (FCM's Send, Auth's DeleteUser) made over SDKTransport: the final answer API
// came to, or its error. The SDK's own reading of the answer is not used; the caller reads this one as the Java SDK 9.11.0
// does (ADR 0039).
//
// The Go SDK (internal.WithDefaultRetryConfig) retries a 503 and every transport error up to 4 times (0 s, 1 s, 2 s, 4 s);
// the Java SDK retries a 503 only (0.5 s, 1 s, 2 s, 4 s, a Retry-After up to 60 s) and refreshes the access token after a
// 401: API's rules. They run within the SDK's first attempt; when API's final answer is one the Go SDK would retry (a 503
// or an error), the call's context is cancelled first, so the SDK's retry wait ends at once and it gives up: the SDK makes
// one attempt, the Java SDK's retries happen once.
type SDKCall struct {
	cancel   context.CancelCauseFunc
	attempts int
	// Answer is API's final answer; nil when no request went out (Err is set, or the SDK refused the call first).
	Answer *Answer
	// Err is API's token, transport or read failure, or the context's end.
	Err error
}

type sdkCallKey struct{}

// errSDKSettled is what the SDK gets instead of an answer it would retry: the call's context is already cancelled.
var errSDKSettled = errors.New("google api: the answer is final")

// StartSDKCall is the context one SDK call runs in, and its view of the HTTP call; stop releases the context.
func StartSDKCall(ctx context.Context) (callCtx context.Context, call *SDKCall, stop func()) {
	ctx, cancel := context.WithCancelCause(ctx)
	call = &SDKCall{cancel: cancel}
	return context.WithValue(ctx, sdkCallKey{}, call), call, func() { cancel(nil) }
}

// SDKTransport is the SDK's HTTP transport (option.WithHTTPClient): each request of an SDK call goes through API, once.
type SDKTransport struct {
	API *API
}

func (t *SDKTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	var body []byte
	if req.Body != nil {
		b, err := io.ReadAll(req.Body)
		_ = req.Body.Close()
		if err != nil {
			return nil, err
		}
		body = b
	}
	call, _ := req.Context().Value(sdkCallKey{}).(*SDKCall)
	if call == nil {
		return nil, errors.New("google api: a request outside an SDK call")
	}
	call.attempts++
	if call.attempts > 1 { // the SDK retried a settled answer: never sent twice
		call.cancel(errSDKSettled)
		return nil, errSDKSettled
	}
	answer, err := t.API.Do(req.Context(), req.Method, req.URL.String(), req.Header, body)
	call.Answer, call.Err = answer, err
	if err != nil || answer.Status == http.StatusServiceUnavailable {
		// internal.retryNetworkAndHTTPErrors(503) would retry these; the Java rules already ran.
		call.cancel(errSDKSettled)
		return nil, errSDKSettled
	}
	return &http.Response{
		Status: http.StatusText(answer.Status), StatusCode: answer.Status, Proto: "HTTP/1.1", ProtoMajor: 1, ProtoMinor: 1,
		Header: answer.Header, Body: io.NopCloser(bytes.NewReader(answer.Body)), ContentLength: int64(len(answer.Body)),
		Request: req,
	}, nil
}
