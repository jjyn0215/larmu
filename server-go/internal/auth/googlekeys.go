package auth

import (
	"bytes"
	"context"
	"crypto"
	"crypto/x509"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

// publicKeys is google-api-client's GooglePublicKeysManager as the SDK uses it: the keys are fetched on first use and
// again whenever now + 5 minutes passes the expiry; the expiry is now + max-age − Age (at least 0) from the response.
// The lock is held over the fetch, so concurrent verifications wait for one fetch, as there.
//
// One deliberate difference (README): the manager sets the expiry before it parses the key document, so a document
// that fails half-way leaves a partial key list cached until that expiry; Go caches nothing from a failed fetch and
// fetches again on the next verification.
type publicKeys struct {
	url    string
	client *http.Client
	now    func() time.Time

	mu        sync.Mutex
	keys      []crypto.PublicKey // nil until a fetch succeeded
	expiresMs int64
}

// refreshSkewMillis is GooglePublicKeysManager.REFRESH_SKEW_MILLIS.
const refreshSkewMillis = 300000

// maxKeyDocument bounds the key document, whitespace after the object included; Google's is a few kilobytes. The SDK
// has no bound (README).
const maxKeyDocument = 1 << 20

func (p *publicKeys) get(ctx context.Context) ([]crypto.PublicKey, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.keys == nil || p.now().UnixMilli()+refreshSkewMillis > p.expiresMs {
		// refresh() starts from an empty list: a failed fetch leaves no keys behind, and the old expiry stays, so the
		// next call fetches again.
		p.keys = nil
		keys, expires, err := p.fetch(ctx)
		if err != nil {
			return nil, err
		}
		p.keys, p.expiresMs = keys, expires
	}
	return p.keys, nil
}

func (p *publicKeys) fetch(ctx context.Context) ([]crypto.PublicKey, int64, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, p.url, nil)
	if err != nil {
		return nil, 0, err
	}
	resp, err := p.client.Do(req)
	if err != nil {
		return nil, 0, err
	}
	defer resp.Body.Close()
	// HttpRequest.execute throws HttpResponseException for a status outside 2xx.
	if resp.StatusCode < 200 || resp.StatusCode > 299 {
		return nil, 0, fmt.Errorf("key fetch: status %d", resp.StatusCode)
	}
	seconds, err := cacheSeconds(resp.Header)
	if err != nil {
		return nil, 0, err
	}
	expires := p.now().UnixMilli() + seconds*1000 // Java long arithmetic
	// One byte past the bound is read, so a longer document fails instead of being cut to its first object.
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxKeyDocument+1))
	if err != nil {
		return nil, 0, fmt.Errorf("key fetch: %w", err)
	}
	if len(body) > maxKeyDocument {
		return nil, 0, errors.New("key fetch: key document over 1 MiB")
	}
	keys, err := parseKeyDocument(body)
	if err != nil {
		return nil, 0, err
	}
	return keys, expires, nil
}

// maxAge is GooglePublicKeysManager.MAX_AGE_PATTERN, matched against a whole comma-separated directive. Java's \s and
// \d are ASCII: [ \t\n\x0B\f\r] and [0-9] (Go's \s lacks \x0B).
var maxAge = regexp.MustCompile(`^[ \t\n\x0B\f\r]*max-age[ \t\n\x0B\f\r]*=[ \t\n\x0B\f\r]*([0-9]+)[ \t\n\x0B\f\r]*$`)

// cacheSeconds is getCacheTimeInSec over HttpHeaders: the first Cache-Control value's first max-age directive (none:
// 0), minus the first Age value, at least 0. Long.parseLong of the digits and of Age fails out of range (or for an
// Age that is not a number), which fails the fetch.
func cacheSeconds(h http.Header) (int64, error) {
	var seconds int64
	if values := h.Values("Cache-Control"); len(values) > 0 {
		for _, arg := range strings.Split(values[0], ",") {
			if m := maxAge.FindStringSubmatch(arg); m != nil {
				n, err := strconv.ParseInt(m[1], 10, 64)
				if err != nil {
					return 0, errors.New("key fetch: max-age out of range")
				}
				seconds = n
				break
			}
		}
	}
	if values := h.Values("Age"); len(values) > 0 {
		age, err := javaLongValueOf(values[0])
		if err != nil {
			return 0, errors.New("key fetch: unreadable Age")
		}
		seconds -= age
	}
	return max(seconds, 0), nil
}

// javaLongValueOf is Long.valueOf(String): an optional sign, ASCII digits, in range.
func javaLongValueOf(s string) (int64, error) {
	if !validKotlinLong(s) {
		return 0, strconv.ErrSyntax
	}
	return strconv.ParseInt(s, 10, 64)
}

// parseKeyDocument reads the JSON object of PEM certificates in document order (repeated names included, as the
// manager's streaming loop does) and keeps each certificate's public key. Anything that is not an object of strings,
// or a value that is not a certificate, fails the fetch (CertificateException / IOException → 503). The document is the
// object alone: whitespace may follow it, anything else fails the fetch (the SDK stops reading at the closing brace;
// README).
func parseKeyDocument(doc []byte) ([]crypto.PublicKey, error) {
	dec := json.NewDecoder(bytes.NewReader(doc))
	tok, err := dec.Token()
	if err != nil {
		return nil, fmt.Errorf("key fetch: %w", err)
	}
	if d, ok := tok.(json.Delim); !ok || d != '{' {
		return nil, errors.New("key fetch: not an object")
	}
	keys := []crypto.PublicKey{}
	for dec.More() {
		if _, err := dec.Token(); err != nil { // the name
			return nil, fmt.Errorf("key fetch: %w", err)
		}
		tok, err := dec.Token()
		if err != nil {
			return nil, fmt.Errorf("key fetch: %w", err)
		}
		certPEM, ok := tok.(string)
		if !ok {
			return nil, errors.New("key fetch: a value is not a certificate")
		}
		key, err := certificateKey(certPEM)
		if err != nil {
			return nil, err
		}
		keys = append(keys, key)
	}
	if _, err := dec.Token(); err != nil { // the closing brace
		return nil, fmt.Errorf("key fetch: %w", err)
	}
	if _, err := dec.Token(); err != io.EOF {
		return nil, errors.New("key fetch: content after the object")
	}
	return keys, nil
}

// certificateKey is CertificateFactory("X.509").generateCertificate(...).getPublicKey() for a PEM certificate. The
// certificate's dates and issuer are not checked, as there: only its key is used.
func certificateKey(certPEM string) (crypto.PublicKey, error) {
	block, _ := pem.Decode([]byte(certPEM))
	if block == nil || block.Type != "CERTIFICATE" {
		return nil, errors.New("key fetch: a value is not a PEM certificate")
	}
	cert, err := x509.ParseCertificate(block.Bytes)
	if err != nil {
		return nil, errors.New("key fetch: unreadable certificate")
	}
	return cert.PublicKey, nil
}
