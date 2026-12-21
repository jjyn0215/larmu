package httpx

import (
	"io"
	"net/http"
	"unicode/utf16"
	"unicode/utf8"
)

// MaxBodyChars is Http.kt MAX_BODY_CHARS: 128 Ki characters (UTF-16 units, as the Kotlin server counts a String).
const MaxBodyChars = 128 * 1024

// maxBodyBytes bounds what is read without a Content-Length: one UTF-16 unit is at most 3 UTF-8 bytes, so more bytes than
// this are more than MaxBodyChars characters whatever they are.
const maxBodyBytes = 3 * MaxBodyChars

// ReadBody reads a request body under the Kotlin server's limit (Http.kt receiveBody): a declared Content-Length above
// MaxBodyChars is refused before reading, then the text read must be at most MaxBodyChars characters, both with 413
// BODY_TOO_LARGE. Like Ktor's receiveText the Content-Type is not looked at.
func ReadBody(r *http.Request) ([]byte, error) {
	if r.ContentLength > MaxBodyChars {
		return nil, PayloadTooLarge()
	}
	data, err := io.ReadAll(io.LimitReader(r.Body, maxBodyBytes+1))
	if err != nil {
		return nil, err
	}
	if len(data) > maxBodyBytes || (len(data) > MaxBodyChars && utf16Len(data) > MaxBodyChars) {
		return nil, PayloadTooLarge()
	}
	return data, nil
}

// utf16Len counts the UTF-16 units of data decoded as UTF-8, an invalid byte counting as one replacement character.
func utf16Len(data []byte) int {
	n := 0
	for len(data) > 0 {
		r, size := utf8.DecodeRune(data)
		data = data[size:]
		n += utf16.RuneLen(r)
	}
	return n
}
