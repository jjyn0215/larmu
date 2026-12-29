package auth

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net/http"
	"time"
)

// TokenSource is an OAuth2 access-token cache. force drops the cached token first (OAuth2Credentials.refresh).
type TokenSource interface {
	Token(ctx context.Context, force bool) (string, error)
}

// ServiceAccountTokens is the service account's access-token cache (ServiceAccountCredentials behind OAuth2Credentials,
// the same rules as the account lookup's: accessTokens) for another Google API the server calls with it (FCM). client
// posts the token requests; nil: a 20-second client that follows no redirect.
func ServiceAccountTokens(account *ServiceAccount, client *http.Client) TokenSource {
	if client == nil {
		client = &http.Client{Timeout: requestTimeout, CheckRedirect: refuseRedirect}
	}
	return &accessTokens{account: account, client: client, now: time.Now, sleep: sleepCtx}
}

// Token is get.
func (a *accessTokens) Token(ctx context.Context, force bool) (string, error) {
	return a.get(ctx, force)
}

func refuseRedirect(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }

// API sends one request the way the Admin SDK sends a call to a Google API (FCM's messages:send): the authorized request
// factory (ApiClientUtils.newAuthorizedRequestFactory: HttpCredentialsAdapter, RetryInitializer with DEFAULT_RETRY_CONFIG)
// behind ErrorHandlingHttpClient.send.
//
//   - The access token is read once, when the request is built (HttpCredentialsAdapter.initialize), and added with the
//     quota project (GoogleCredentials.getRequestMetadata).
//   - Up to 4 retries in all (HttpRequest numberOfRetries). For an answer that is not 2xx, HttpCredentialsAdapter decides
//     first (RetryHandlerDecorator): a 401, or a Bearer challenge with error=invalid_token, refreshes the token and
//     retries; when the refresh fails it declines. Then RetryUnsuccessfulResponseHandler: only a 503 is retried, after
//     its Retry-After when that is present and positive (longer than 60 s: no retry at all), else after the back-off of
//     0.5 s, 1 s, 2 s, 4 s (no jitter), which only advances when used.
//   - A transport error, or a body that cannot be read, is not retried (retryOnIOExceptions is false); the caller gets it.
//
// Redirects are not followed (Client's CheckRedirect is replaced), as for the account lookup: a bearer token never
// follows one. The body is read whole, up to 1 MiB (the SDK has no limit; a longer one is an error here).
type API struct {
	Tokens       TokenSource
	QuotaProject string       // x-goog-user-project, when the key file names one
	Client       *http.Client // nil: no timeout (FirebaseOptions' 0); the caller's context bounds the call
	Now          func() time.Time
	Sleep        func(ctx context.Context, d time.Duration) error
}

// Answer is the final HTTP answer: status, headers and the whole body.
type Answer struct {
	Status int
	Header http.Header
	Body   []byte
}

const (
	apiRetries           = 4     // DEFAULT_RETRY_CONFIG maxRetries
	apiMaxIntervalMillis = 60000 // DEFAULT_RETRY_CONFIG maxIntervalMillis
	apiFirstBackoff      = 500 * time.Millisecond
	maxAPIResponse       = 1 << 20
)

// ErrAPIResponseTooLarge is a body longer than 1 MiB.
var ErrAPIResponseTooLarge = errors.New("google api: response body longer than 1 MiB")

// Do sends the request with header (the caller's; Authorization and x-goog-user-project are set here) and returns the
// final answer, whatever its status. An error is a token, transport or read failure, or ctx ending; it never quotes a
// token or a body.
func (a *API) Do(ctx context.Context, method, url string, header http.Header, body []byte) (*Answer, error) {
	token, err := a.Tokens.Token(ctx, false)
	if err != nil {
		return nil, err
	}
	sleep := a.Sleep
	if sleep == nil {
		sleep = sleepCtx
	}
	now := a.Now
	if now == nil {
		now = time.Now
	}
	backoff := apiFirstBackoff
	for retries := 0; ; retries++ {
		answer, err := a.send(ctx, method, url, header, body, token)
		if err != nil {
			return nil, err
		}
		if answer.Status >= 200 && answer.Status <= 299 {
			return answer, nil
		}
		if retries >= apiRetries {
			return answer, nil
		}
		if refreshOnUnauthorized(answer.Status, answer.Header) {
			fresh, err := a.Tokens.Token(ctx, true)
			if err == nil {
				token = fresh
				continue
			}
			// credentials.refresh() threw: the adapter declines and the 503 handler decides.
		}
		if answer.Status != http.StatusServiceUnavailable {
			return answer, nil
		}
		wait, advance := backoff, true
		if ra := answer.Header.Get("Retry-After"); ra != "" {
			ms := retryAfterMillis(ra, now())
			if ms > apiMaxIntervalMillis {
				return answer, nil
			}
			if ms > 0 {
				wait, advance = time.Duration(ms)*time.Millisecond, false
			}
		}
		if err := sleep(ctx, wait); err != nil {
			return nil, err
		}
		if advance {
			backoff *= 2
		}
	}
}

func (a *API) send(ctx context.Context, method, url string, header http.Header, body []byte, token string) (*Answer, error) {
	req, err := http.NewRequestWithContext(ctx, method, url, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header = header.Clone()
	if req.Header == nil {
		req.Header = http.Header{}
	}
	req.Header.Set("Authorization", "Bearer "+token)
	if a.QuotaProject != "" {
		req.Header.Set("x-goog-user-project", a.QuotaProject)
	}
	client := http.Client{}
	if a.Client != nil {
		client = *a.Client // a copy: the caller's client is not changed
	}
	client.CheckRedirect = refuseRedirect
	resp, err := client.Do(req)
	if err != nil {
		return nil, errors.New("google api: request failed")
	}
	defer resp.Body.Close()
	answer, err := io.ReadAll(io.LimitReader(resp.Body, maxAPIResponse+1))
	if err != nil {
		return nil, errors.New("google api: response unreadable")
	}
	if len(answer) > maxAPIResponse {
		return nil, ErrAPIResponseTooLarge
	}
	return &Answer{Status: resp.StatusCode, Header: resp.Header, Body: answer}, nil
}
