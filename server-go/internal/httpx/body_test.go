package httpx

import (
	"bytes"
	"errors"
	"io"
	"net/http/httptest"
	"strings"
	"testing"
)

func read(t *testing.T, body []byte, chunked bool) error {
	t.Helper()
	r := httptest.NewRequest("POST", "/", bytes.NewReader(body))
	if chunked {
		r.ContentLength = -1
		r.Body = io.NopCloser(bytes.NewReader(body))
	}
	got, err := ReadBody(r)
	if err == nil && !bytes.Equal(got, body) {
		t.Fatal("body changed")
	}
	return err
}

func tooLarge(err error) bool {
	var e *Error
	return errors.As(err, &e) && e.Status == 413 && e.Code == "BODY_TOO_LARGE"
}

// The Kotlin server, 2026-12-21: Content-Length 131072 is read and 131073 refused; without a length, 131073 ASCII characters
// are refused while 50000 Hangul (150000 bytes) are read, since the limit counts characters.
func TestReadBodyLimit(t *testing.T) {
	ascii := func(n int) []byte { return []byte("{" + strings.Repeat(" ", n-2) + "}") }
	if err := read(t, ascii(MaxBodyChars), false); err != nil {
		t.Errorf("131072 bytes with a length: %v", err)
	}
	if err := read(t, ascii(MaxBodyChars+1), false); !tooLarge(err) {
		t.Errorf("131073 bytes with a length: %v", err)
	}
	if err := read(t, ascii(MaxBodyChars+1), true); !tooLarge(err) {
		t.Errorf("131073 characters without a length: %v", err)
	}
	if err := read(t, ascii(MaxBodyChars), true); err != nil {
		t.Errorf("131072 characters without a length: %v", err)
	}
	hangul := []byte(`{"idToken":"` + strings.Repeat("가", 50000) + `"}`)
	if err := read(t, hangul, false); !tooLarge(err) {
		t.Errorf("150000 bytes with a length: %v", err)
	}
	if err := read(t, hangul, true); err != nil {
		t.Errorf("50015 characters (150015 bytes) without a length: %v", err)
	}
	if err := read(t, []byte(strings.Repeat("가", MaxBodyChars)), true); err != nil {
		t.Errorf("131072 Hangul without a length: %v", err)
	}
	if err := read(t, []byte(strings.Repeat("가", MaxBodyChars+1)), true); !tooLarge(err) {
		t.Errorf("131073 Hangul without a length: %v", err)
	}
	// A character outside the BMP is two UTF-16 units in four bytes.
	if err := read(t, []byte(strings.Repeat("😀", MaxBodyChars/2+1)), true); !tooLarge(err) {
		t.Errorf("65537 emoji without a length: %v", err)
	}
	if err := read(t, []byte(strings.Repeat("😀", MaxBodyChars/2)), true); err != nil {
		t.Errorf("65536 emoji without a length: %v", err)
	}
}
