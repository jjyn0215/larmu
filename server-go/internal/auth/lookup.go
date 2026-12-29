package auth

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"regexp"
	"strings"
	"time"

	"larmu.app/server/internal/httpx"
)

// accountLookup is checkRevoked: FirebaseUserManager.getUserById (POST accounts:lookup {"localId":[uid]}, authorized
// with the service account's access token) and RevocationCheckDecorator.validateDisabledOrRevoked.
//
// Retries are the SDK's DEFAULT_RETRY_CONFIG behind HttpCredentialsAdapter, sharing 4 retries: a 401 refreshes the
// access token and retries (unless a Bearer WWW-Authenticate challenge lacks error=invalid_token); a 503 waits its
// Retry-After (when longer than 60 s it is not retried at all) or else 0.5 s, 1 s, 2 s, 4 s. Transport errors are not
// retried. Every failure that is not one of the three account answers is 503 AUTH_UNAVAILABLE.
type accountLookup struct {
	url          string
	client       *http.Client
	tokens       *accessTokens
	quotaProject string
	now          func() time.Time
	sleep        func(context.Context, time.Duration) error
}

// lookupUnavailable names the failing step for the log line.
type lookupUnavailable string

func (l lookupUnavailable) Error() string { return "firebase account lookup: " + string(l) }

const (
	lookupRetries           = 4     // DEFAULT_RETRY_CONFIG maxRetries
	lookupMaxIntervalMillis = 60000 // DEFAULT_RETRY_CONFIG maxIntervalMillis
	lookupFirstBackoff      = 500 * time.Millisecond
	maxLookupResponse       = 1 << 20
)

func (l *accountLookup) checkAccount(ctx context.Context, uid string, iat int64) error {
	body, err := json.Marshal(map[string][]string{"localId": {uid}})
	if err != nil {
		return lookupUnavailable("REQUEST")
	}
	backoff := lookupFirstBackoff
	force := false
	for retries := 0; ; retries++ {
		token, err := l.tokens.get(ctx, force)
		if err != nil {
			return lookupUnavailable("ACCESS_TOKEN")
		}
		force = false
		status, header, answer, err := l.post(ctx, token, body)
		if err != nil {
			return lookupUnavailable("UNREACHABLE")
		}
		if status >= 200 && status <= 299 {
			return decideAccount(answer, iat)
		}
		if retries < lookupRetries {
			if refreshOnUnauthorized(status, header) {
				force = true
				continue
			}
			if status == http.StatusServiceUnavailable {
				// RetryUnsuccessfulResponseHandler.waitAndRetry: a Retry-After decides when present and positive (a
				// longer one than 60 s means no retry at all); otherwise the back-off, which only advances when used.
				if ra := header.Get("Retry-After"); ra != "" {
					wait := retryAfterMillis(ra, l.now())
					if wait > lookupMaxIntervalMillis {
						return errorAnswer(status, answer)
					}
					if wait > 0 {
						if l.sleep(ctx, time.Duration(wait)*time.Millisecond) != nil {
							return lookupUnavailable("CANCELLED")
						}
						continue
					}
				}
				if l.sleep(ctx, backoff) != nil {
					return lookupUnavailable("CANCELLED")
				}
				backoff *= 2
				continue
			}
		}
		return errorAnswer(status, answer)
	}
}

func (l *accountLookup) post(ctx context.Context, token string, body []byte) (int, http.Header, []byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, l.url, bytes.NewReader(body))
	if err != nil {
		return 0, nil, nil, err
	}
	req.Header.Set("Content-Type", "application/json; charset=UTF-8")
	req.Header.Set("Authorization", "Bearer "+token)
	if l.quotaProject != "" {
		req.Header.Set("x-goog-user-project", l.quotaProject) // addQuotaProjectIdToRequestMetadata
	}
	resp, err := l.client.Do(req)
	if err != nil {
		return 0, nil, nil, err
	}
	defer resp.Body.Close()
	answer, err := io.ReadAll(io.LimitReader(resp.Body, maxLookupResponse))
	if err != nil {
		return 0, nil, nil, err
	}
	return resp.StatusCode, resp.Header, answer, nil
}

// invalidTokenChallenge is HttpCredentialsAdapter.INVALID_TOKEN_ERROR (found anywhere in the challenge).
var invalidTokenChallenge = regexp.MustCompile(`[ \t\n\x0B\f\r]*error[ \t\n\x0B\f\r]*=[ \t\n\x0B\f\r]*"?invalid_token"?`)

// refreshOnUnauthorized is HttpCredentialsAdapter.handleResponse: the first WWW-Authenticate value starting with
// "Bearer" decides (refresh only with error=invalid_token); without one, a 401 refreshes. The prefix is
// AuthHttpConstants.BEARER, with no space (google-auth-library 1.52.0 bytecode): a bare "Bearer" counts, and so does
// "Bearerx" (String.startsWith).
func refreshOnUnauthorized(status int, header http.Header) bool {
	for _, challenge := range header.Values("WWW-Authenticate") {
		if strings.HasPrefix(challenge, "Bearer") {
			return invalidTokenChallenge.MatchString(challenge)
		}
	}
	return status == http.StatusUnauthorized
}

// decideAccount reads a 2xx lookup answer. No user is USER_NOT_FOUND (401 INVALID_ID_TOKEN in Kotlin's mapping);
// disabled is USER_DISABLED and validSince × 1000 after iat × 1000 is REVOKED_ID_TOKEN (both 401 ID_TOKEN_REVOKED).
// An answer the SDK's binding or UserRecord would refuse (users not an array of objects, an empty or missing localId,
// disabled or validSince of the wrong type) is 503; other fields are not read (README).
func decideAccount(answer []byte, iat int64) error {
	resp, ok := jsonObject(answer)
	if !ok {
		return lookupUnavailable("ANSWER")
	}
	raw, present := resp["users"]
	if !present || kindOf(raw) == kindNull {
		return httpx.Unauthorized("INVALID_ID_TOKEN")
	}
	if kindOf(raw) != kindArray {
		return lookupUnavailable("ANSWER")
	}
	var users []json.RawMessage
	if json.Unmarshal(raw, &users) != nil {
		return lookupUnavailable("ANSWER")
	}
	if len(users) == 0 {
		return httpx.Unauthorized("INVALID_ID_TOKEN")
	}
	for _, u := range users {
		if kindOf(u) != kindObject {
			return lookupUnavailable("ANSWER")
		}
	}
	user, _ := jsonObject(users[0])
	if user == nil {
		return lookupUnavailable("ANSWER")
	}
	// checkArgument(!isNullOrEmpty(uid)): a String field bound to null or {} is null or "".
	localID, good := optString(user, "localId")
	if !good || localID == nil || *localID == "" {
		return lookupUnavailable("ANSWER")
	}
	disabled, good := primitiveBoolean(user, "disabled")
	if !good {
		return lookupUnavailable("ANSWER")
	}
	validSince, good := primitiveLong(user, "validSince")
	if !good {
		return lookupUnavailable("ANSWER")
	}
	if disabled {
		return httpx.Unauthorized("ID_TOKEN_REVOKED")
	}
	if validSince*1000 > iat*1000 { // tokensValidAfterTimestamp > issuedAtInSeconds * 1000, Java long arithmetic
		return httpx.Unauthorized("ID_TOKEN_REVOKED")
	}
	return nil
}

// primitiveBoolean is a google-http-client `boolean` field: absent is false, a JSON boolean is itself, a string is
// Boolean.valueOf (true only for "true" in any case); null, numbers, arrays and objects are refused.
func primitiveBoolean(obj map[string]json.RawMessage, name string) (bool, bool) {
	raw, present := obj[name]
	if !present {
		return false, true
	}
	switch kindOf(raw) {
	case kindBool:
		var b bool
		return b, json.Unmarshal(raw, &b) == nil
	case kindString:
		var s string
		if json.Unmarshal(raw, &s) != nil {
			return false, false
		}
		return strings.EqualFold(s, "true"), true
	}
	return false, false
}

// primitiveLong is a google-http-client `long` field: absent is 0, a JSON integer, or a string Long.valueOf reads (a
// primitive is not a Number subclass, so a quoted value is allowed); null and anything else are refused.
func primitiveLong(obj map[string]json.RawMessage, name string) (int64, bool) {
	raw, present := obj[name]
	if !present {
		return 0, true
	}
	switch kindOf(raw) {
	case kindNumber:
		return jsonLong(raw)
	case kindString:
		var s string
		if json.Unmarshal(raw, &s) != nil {
			return 0, false
		}
		n, err := javaLongValueOf(s)
		return n, err == nil
	}
	return 0, false
}

// errorAnswer maps a non-2xx answer: AuthErrorHandler reads error.message's code (before the first ':', trimmed, or the
// whole message), and Kotlin's tokenErrorCode turns USER_NOT_FOUND into 401 INVALID_ID_TOKEN only for HTTP 400 and
// 404; every other answer is 503.
func errorAnswer(status int, answer []byte) error {
	if status != http.StatusBadRequest && status != http.StatusNotFound {
		return lookupUnavailable("STATUS")
	}
	resp, ok := jsonObject(answer)
	if !ok {
		return lookupUnavailable("STATUS")
	}
	errObj, ok := jsonObject(resp["error"])
	if !ok {
		return lookupUnavailable("STATUS")
	}
	message, good := optString(errObj, "message")
	if !good || message == nil {
		return lookupUnavailable("STATUS")
	}
	code := *message
	if i := strings.IndexByte(code, ':'); i >= 0 {
		code = javaTrim(code[:i])
	}
	if code == "USER_NOT_FOUND" {
		return httpx.Unauthorized("INVALID_ID_TOKEN")
	}
	return lookupUnavailable("STATUS")
}

// javaTrim is String.trim(): it drops code units up to U+0020 at both ends.
func javaTrim(s string) string {
	return strings.TrimFunc(s, func(r rune) bool { return r <= ' ' })
}
