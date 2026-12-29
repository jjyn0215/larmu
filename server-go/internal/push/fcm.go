package push

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"time"

	firebase "firebase.google.com/go/v4"
	"firebase.google.com/go/v4/messaging"
	"google.golang.org/api/option"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/domain"
)

// FCM is PUSH_SENDER=fcm (FcmPushSender): the Firebase Admin Go SDK's messaging client sends each message to FCM HTTP v1
// (ADR 0039). The SDK builds, checks and encodes the message and reads FCM's answer; the HTTP calls under it go through
// auth.API, which retries as the Java SDK 9.11.0 does, so the outcome of a send is the Kotlin server's:
//
//   - The Go SDK retries a 503 and every transport error up to 4 times (0 s, 1 s, 2 s, 4 s); the Java SDK retries a 503
//     only (0.5 s, 1 s, 2 s, 4 s, a Retry-After up to 60 s) and refreshes the access token after a 401. Both are a layer
//     under the delivery worker's own retries. auth.API applies the Java rules within the SDK's first attempt; when its
//     final answer is one the Go SDK would retry (a 503 or an error), the send's context is cancelled first, so the
//     SDK's retry wait ends at once and it gives up: the SDK makes one attempt, the Java SDK's retries happen once.
//   - The answer is then classified as FcmPushSender does (classify).
type FCM struct {
	client *messaging.Client
}

// FCMOptions configures NewFCM.
type FCMOptions struct {
	ProjectID string    // required (auth.ResolveProjectID): https://fcm.googleapis.com/v1/projects/<id>/messages:send
	API       *auth.API // the authorized HTTP calls (production: the service account's tokens)
}

// NewFCM builds the sender. It makes no network call.
func NewFCM(ctx context.Context, o FCMOptions) (*FCM, error) {
	if o.ProjectID == "" {
		return nil, errors.New("fcm: a project ID is required")
	}
	if o.API == nil || o.API.Tokens == nil {
		return nil, errors.New("fcm: authorized API calls are required")
	}
	// option.WithHTTPClient: the SDK reads no credentials and adds no authorization of its own; auth.API does both.
	app, err := firebase.NewApp(ctx, &firebase.Config{ProjectID: o.ProjectID},
		option.WithHTTPClient(&http.Client{Transport: &sdkTransport{api: o.API}}))
	if err != nil {
		return nil, err
	}
	client, err := app.Messaging(ctx)
	if err != nil {
		return nil, err
	}
	return &FCM{client: client}, nil
}

// Send sends m once (with the Java SDK's retries) and classifies the answer. ctx bounds it (the worker's 10 s).
func (f *FCM) Send(ctx context.Context, m Message) Result {
	ctx, cancel := context.WithCancelCause(ctx)
	defer cancel(nil)
	st := &sendState{cancel: cancel}
	// The SDK's own error is not used: classify reads the final answer as the Java SDK does.
	_, _ = f.client.Send(context.WithValue(ctx, sendKey{}, st), Envelope(m))
	return st.classify()
}

// Envelope is fcmMessage: an FID goes in fid (the recommended target), anything else is a registration token from before
// I2 and goes in token; Android priority high only for current-ringing control (PRD 6.4); the TTL in whole milliseconds,
// never negative (AndroidConfig: "%ds", or "%d.%09ds" with a fraction).
func Envelope(m Message) *messaging.Message {
	priority := "normal"
	if m.Priority == domain.PriorityHigh {
		priority = "high"
	}
	ttl := max(m.TTL.Truncate(time.Millisecond), 0)
	msg := &messaging.Message{Data: m.Data, Android: &messaging.AndroidConfig{Priority: priority, TTL: &ttl}}
	if IsFID(m.Token) {
		msg.Fid = m.Token
	} else {
		msg.Token = m.Token
	}
	return msg
}

// sendState is one Send's view of its HTTP call: the final answer auth.API came to, or its error.
type sendState struct {
	cancel   context.CancelCauseFunc
	attempts int
	answer   *auth.Answer
	err      error
}

type sendKey struct{}

// errSettled is what the SDK gets instead of an answer it would retry: the send's context is already cancelled.
var errSettled = errors.New("fcm: the answer is final")

// sdkTransport is the SDK's HTTP transport: each request goes through auth.API.
type sdkTransport struct {
	api *auth.API
}

func (t *sdkTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	var body []byte
	if req.Body != nil {
		b, err := io.ReadAll(req.Body)
		_ = req.Body.Close()
		if err != nil {
			return nil, err
		}
		body = b
	}
	st, _ := req.Context().Value(sendKey{}).(*sendState)
	if st == nil {
		return nil, errors.New("fcm: a request outside Send")
	}
	st.attempts++
	if st.attempts > 1 { // the SDK retried a settled answer: never sent twice
		st.cancel(errSettled)
		return nil, errSettled
	}
	answer, err := t.api.Do(req.Context(), req.Method, req.URL.String(), req.Header, body)
	st.answer, st.err = answer, err
	if err != nil || answer.Status == http.StatusServiceUnavailable {
		// internal.retryNetworkAndHTTPErrors(503) would retry these; the Java rules already ran.
		st.cancel(errSettled)
		return nil, errSettled
	}
	return &http.Response{
		Status: http.StatusText(answer.Status), StatusCode: answer.Status, Proto: "HTTP/1.1", ProtoMajor: 1, ProtoMinor: 1,
		Header: answer.Header, Body: io.NopCloser(bytes.NewReader(answer.Body)), ContentLength: int64(len(answer.Body)),
		Request: req,
	}, nil
}

// classify is FcmPushSender.send's mapping, on what the Java SDK makes of the same final answer:
//
//	2xx whose body Jackson reads as the send response   → Sent
//	FcmError UNREGISTERED, SENDER_ID_MISMATCH           → Terminal, the address is dead (tokenInvalid)
//	FcmError INVALID_ARGUMENT, THIRD_PARTY_AUTH_ERROR (also APNS_AUTH_ERROR) → Terminal
//	FcmError INTERNAL, QUOTA_EXCEEDED, UNAVAILABLE      → Retry with that code
//	any other answer (no FcmError detail, an unknown code, a body that is not that JSON, a 3xx, a 2xx body that does
//	not parse) and a transport, read or access-token failure → Retry FCM_ERROR
//
// The Java SDK turns every IOException into a FirebaseMessagingException without a messaging code
// (ErrorHandlingHttpClient.send → handleIOException), so FcmPushSender's `catch (IOException) → Retry("IO")` is never
// reached: a transport failure is FCM_ERROR there too. What the Go SDK made of the answer is not used.
func (st *sendState) classify() Result {
	switch {
	case st.err != nil:
		return Result{Outcome: Retry, Code: "FCM_ERROR"}
	case st.answer == nil:
		// The SDK refused the message before sending (validateMessage: no address). The Java Message.Builder throws
		// IllegalArgumentException instead; an address is 16–4096 characters (assignPushToken), so neither happens.
		return Result{Outcome: Retry, Code: "FCM_ERROR"}
	case st.answer.Status >= 200 && st.answer.Status <= 299:
		// ErrorHandlingHttpClient.parse: a body that does not parse is handleParseException, a FirebaseMessagingException
		// whose code comes from the same body (none, as it did not parse).
		if readsAsSendResponse(st.answer.Body) {
			return Result{Outcome: Sent}
		}
		return Result{Outcome: Retry, Code: "FCM_ERROR"}
	}
	code, _ := MessagingErrorCode(st.answer.Body)
	switch code {
	case "UNREGISTERED", "SENDER_ID_MISMATCH":
		return Result{Outcome: Terminal, Code: code, TokenInvalid: true}
	case "INVALID_ARGUMENT", "THIRD_PARTY_AUTH_ERROR":
		return Result{Outcome: Terminal, Code: code}
	case "":
		return Result{Outcome: Retry, Code: "FCM_ERROR"}
	}
	return Result{Outcome: Retry, Code: code}
}

// firstValue decodes the body's first JSON value into v, as Jackson's parseAndClose does: what follows it is not read.
func firstValue(body []byte, v any) error {
	return json.NewDecoder(bytes.NewReader(body)).Decode(v)
}

// readsAsSendResponse: the body binds to MessagingServiceResponse (an object; its name, when present, a string or null).
// An empty body, another JSON value or a name of another type makes the Java SDK throw an unchecked exception out of the
// send instead (README); here they do not read.
func readsAsSendResponse(body []byte) bool {
	var obj map[string]json.RawMessage
	if firstValue(body, &obj) != nil || obj == nil {
		return false
	}
	if raw, ok := obj["name"]; ok && !isJSONString(raw) && !bytes.Equal(bytes.TrimSpace(raw), []byte("null")) {
		return false
	}
	return true
}

// fcmErrorType is MessagingServiceErrorResponse.FCM_ERROR_TYPE.
const fcmErrorType = "type.googleapis.com/google.firebase.fcm.v1.FcmError"

// messagingErrorCodes is MessagingServiceErrorResponse.MESSAGING_ERROR_CODES: FCM's code → MessagingErrorCode.
var messagingErrorCodes = map[string]string{
	"APNS_AUTH_ERROR":        "THIRD_PARTY_AUTH_ERROR",
	"INTERNAL":               "INTERNAL",
	"INVALID_ARGUMENT":       "INVALID_ARGUMENT",
	"QUOTA_EXCEEDED":         "QUOTA_EXCEEDED",
	"SENDER_ID_MISMATCH":     "SENDER_ID_MISMATCH",
	"THIRD_PARTY_AUTH_ERROR": "THIRD_PARTY_AUTH_ERROR",
	"UNAVAILABLE":            "UNAVAILABLE",
	"UNREGISTERED":           "UNREGISTERED",
}

// MessagingErrorCode is MessagingServiceErrorResponse.getMessagingErrorCode over an error body (safeParse: a body that
// is empty or does not bind is a response without one; its first JSON value is read): error.details must be an array; its first object whose "@type"
// is the FcmError type decides, by its errorCode through MESSAGING_ERROR_CODES (an unknown or absent one: none). found
// is false when no such detail exists. An errorCode that is not a string makes the Java SDK throw ClassCastException
// out of the send; here it is none (README).
func MessagingErrorCode(body []byte) (code string, found bool) {
	var top map[string]json.RawMessage
	if len(body) == 0 || firstValue(body, &top) != nil {
		return "", false
	}
	var errObj map[string]json.RawMessage
	if raw, ok := top["error"]; !ok || json.Unmarshal(raw, &errObj) != nil || errObj == nil {
		return "", false
	}
	var details []json.RawMessage
	if raw, ok := errObj["details"]; !ok || json.Unmarshal(raw, &details) != nil {
		return "", false
	}
	for _, d := range details {
		var detail map[string]json.RawMessage
		if json.Unmarshal(d, &detail) != nil || detail == nil {
			continue // not a Map
		}
		var typ string
		if raw, ok := detail["@type"]; !ok || !isJSONString(raw) || json.Unmarshal(raw, &typ) != nil || typ != fcmErrorType {
			continue
		}
		var fcm string
		if raw, ok := detail["errorCode"]; ok && isJSONString(raw) && json.Unmarshal(raw, &fcm) == nil {
			return messagingErrorCodes[fcm], true
		}
		return "", true
	}
	return "", false
}

func isJSONString(raw json.RawMessage) bool {
	raw = bytes.TrimLeft(raw, " \t\r\n")
	return len(raw) > 0 && raw[0] == '"'
}
