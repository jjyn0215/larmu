package push

import (
	"bytes"
	"context"
	"fmt"
	"log/slog"
	"strings"
	"testing"
	"time"
)

// TestIsFID is FcmAddress.isFid: 22 URL-safe base64 characters, the first c–f.
func TestIsFID(t *testing.T) {
	for address, want := range map[string]bool{
		"cAbCdEfGhIjKlMnOpQrStU":   true,
		"f_-0123456789abcdefghij":  false, // 23
		"fA_-123456789abcdefghi":   true,
		"aAbCdEfGhIjKlMnOpQrStU":   false, // a registration token's alphabet, not a FID's first character
		"cAbCdEfGhIjKlMnOpQrSt":    false, // 21
		"cAbCdEfGhIjKlMnOpQrSt=":   false,
		"push-token-alice-000001":  false,
		"":                         false,
		"cAbCdEfGhIjKlMnOpQrStU\n": false,
	} {
		if got := IsFID(address); got != want {
			t.Errorf("IsFID(%q) = %v", address, got)
		}
	}
}

// TestMessageRedacted: no rendering of a message carries its address (PushMessage.toString), and the log-only sender
// logs the metadata only.
func TestMessageRedacted(t *testing.T) {
	m := Message{Token: "push-token-secret-000001", Data: map[string]string{"type": "ALARM_UPSERT", "eventId": "e"}, Priority: "HIGH",
		TTL: time.Minute, EventType: "ALARM_UPSERT"}
	want := "PushMessage(type=ALARM_UPSERT, priority=HIGH, keys=2, token=<redacted>)"
	for _, s := range []string{m.String(), fmt.Sprint(m), fmt.Sprintf("%v %+v %#v %s", m, m, m, m)} {
		if strings.Contains(s, m.Token) || !strings.Contains(s, want) {
			t.Errorf("rendered %q", s)
		}
	}
	var out bytes.Buffer
	if r := (Log{Log: slog.New(slog.NewJSONHandler(&out, nil))}).Send(context.Background(), m); r != (Result{Outcome: Sent}) {
		t.Errorf("Log.Send = %+v", r)
	}
	if strings.Contains(out.String(), m.Token) || !strings.Contains(out.String(), want) {
		t.Errorf("logged %s", out.String())
	}
	if r := (Disabled{}).Send(context.Background(), m); r != (Result{Outcome: Terminal, Code: "PUSH_DISABLED"}) {
		t.Errorf("Disabled.Send = %+v", r)
	}
}
