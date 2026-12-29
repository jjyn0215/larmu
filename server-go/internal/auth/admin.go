package auth

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"strings"

	firebase "firebase.google.com/go/v4"
	fbauth "firebase.google.com/go/v4/auth"
	"golang.org/x/oauth2"
	"google.golang.org/api/option"
)

// FirebaseAdmin is FirebaseAuthAdmin (Identity.kt:186): the Firebase Admin Go SDK's auth client deletes the account at
// Identity Toolkit (POST …/v1/projects/<project>/accounts:delete {"localId": subject}), as FirebaseAuth.deleteUser does in
// the Java SDK 9.11.0 (ADR 0039). The HTTP call under it goes through API over SDKTransport: the Java SDK's retries (a 503;
// a 401 refreshes the access token) happen once, the Go SDK's are settled (SDKCall). The final answer is then read as the
// Java SDK reads it (deleted).
type FirebaseAdmin struct {
	client *fbauth.Client
}

// FirebaseAdminOptions configures NewFirebaseAdmin.
type FirebaseAdminOptions struct {
	ProjectID string // required (ResolveProjectID)
	API       *API   // the authorized HTTP calls (production: the verifier's, Firebase.Admin)
}

// authEmulatorEnv makes the Go SDK's auth client call an emulator with a fixed token and its own HTTP client, past API.
const authEmulatorEnv = "FIREBASE_AUTH_EMULATOR_HOST"

// NewFirebaseAdmin builds the auth client. It makes no network call.
func NewFirebaseAdmin(ctx context.Context, o FirebaseAdminOptions) (*FirebaseAdmin, error) {
	if o.ProjectID == "" {
		return nil, errors.New("firebase admin: a project ID is required")
	}
	if o.API == nil || o.API.Tokens == nil {
		return nil, errors.New("firebase admin: authorized API calls are required")
	}
	if os.Getenv(authEmulatorEnv) != "" { // the SDK reads it from the process environment
		return nil, errors.New("firebase admin: " + authEmulatorEnv + " is set, and the Go server has no emulator mode")
	}
	// option.WithHTTPClient: the SDK adds no authorization of its own; API does. option.WithTokenSource: the auth client
	// looks for credentials when it is made (transport.Creds, for a signer), and without one it would search the
	// Application Default Credentials, probing the GCE metadata server. This source is never asked.
	app, err := firebase.NewApp(ctx, &firebase.Config{ProjectID: o.ProjectID},
		option.WithHTTPClient(&http.Client{Transport: &SDKTransport{API: o.API}}), option.WithTokenSource(sdkNoToken{}))
	if err != nil {
		return nil, err
	}
	client, err := app.Auth(ctx)
	if err != nil {
		return nil, err
	}
	return &FirebaseAdmin{client: client}, nil
}

// Admin is FirebaseAuthAdmin on the verifier's FirebaseApp (Application.kt:85): the same project, access tokens and
// API client as the account lookup (one GoogleCredentials in Kotlin): each request is bounded by 20 s, where the Java SDK
// has FirebaseOptions' 0 (no timeout), as for the lookup (README).
func (f *Firebase) Admin(ctx context.Context) (*FirebaseAdmin, error) {
	l := f.lookup
	return NewFirebaseAdmin(ctx, FirebaseAdminOptions{ProjectID: f.projectID, API: &API{
		Tokens: l.tokens, QuotaProject: l.quotaProject, Client: l.client, Now: l.now, Sleep: l.sleep,
	}})
}

// sdkNoToken is the SDK's own token source, which it never asks (see NewFirebaseAdmin).
type sdkNoToken struct{}

func (sdkNoToken) Token() (*oauth2.Token, error) {
	return nil, errors.New("firebase admin: the SDK's own token source is not used")
}

// errUnchecked is a Java SDK answer that ends in an exception other than FirebaseAuthException, which processDeletions'
// runCatching logs.
var errUnchecked = errors.New("firebase admin: the answer ends in an unchecked exception in the Java SDK")

// DeleteUser deletes subject's account (once, with the Java SDK's retries) and reads the answer as FirebaseAuthAdmin does.
func (f *FirebaseAdmin) DeleteUser(ctx context.Context, subject string) (bool, error) {
	ctx, call, stop := StartSDKCall(ctx)
	defer stop()
	// The SDK's own error is used only when it sent nothing; deleted reads the final answer as the Java SDK does.
	sdkErr := f.client.DeleteUser(ctx, subject)
	return deleted(call, sdkErr)
}

// deleted is FirebaseAuthAdmin.deleteUser (`try { auth.deleteUser(subject); true } catch (FirebaseAuthException e) {
// e.authErrorCode == USER_NOT_FOUND }`) on what the Java SDK makes of the same final answer (FirebaseUserManager.deleteUser:
// post(…, GenericJson.class) through ErrorHandlingHttpClient and AuthErrorHandler; bytecode read):
//
//	2xx whose first JSON value is an object or null (parseAndClose(GenericJson); the result is not used)  → true
//	2xx that is empty or another JSON value (IllegalArgumentException: unchecked)                       → false, logged
//	2xx that does not parse (handleParseException), and every other status: the body's error code
//	(authErrorCode) is USER_NOT_FOUND                                                                    → true
//	                                                         another code, or none                       → false
//	                                                         error or message of another type            → false, logged
//	a transport, read or access-token failure (handleIOException: a FirebaseAuthException without a code) → false
//	nothing sent: the Go SDK refused the subject (validateUID: empty or longer than 128 characters)      → false, logged
//
// A 3xx is an answer like the others here (API follows no redirect); google-http-client follows one with a Location.
func deleted(call *SDKCall, sdkErr error) (bool, error) {
	switch {
	case call.Err != nil:
		return false, nil
	case call.Answer == nil:
		// The Java SDK's deleteUser throws IllegalArgumentException for an empty uid and sends a longer one; a subject
		// comes from a verified ID token (sub: 1 to 128 characters), so neither happens.
		if sdkErr == nil {
			sdkErr = errors.New("firebase admin: nothing was sent")
		}
		return false, sdkErr
	case call.Answer.Status >= 200 && call.Answer.Status <= 299:
		switch readsAsGenericJSON(call.Answer.Body) {
		case jsonRead:
			return true, nil
		case jsonUnchecked:
			return false, errUnchecked
		}
	}
	code, unchecked := authErrorCode(call.Answer.Body)
	if unchecked {
		return false, errUnchecked
	}
	return code == "USER_NOT_FOUND", nil
}

type jsonOutcome int

const (
	jsonRead      jsonOutcome = iota // bound
	jsonUnchecked                    // IllegalArgumentException out of the parse
	jsonMalformed                    // an IOException: handleParseException
)

// readsAsGenericJSON is google-http-client's JsonParser.parseAndClose(GenericJson.class) over Jackson: the first JSON value
// is read and what follows it is not. No value at all ("no JSON input found") and a value that is not an object or null
// ("expected …" checks) are IllegalArgumentException; a syntax error before that is an IOException.
func readsAsGenericJSON(body []byte) jsonOutcome {
	var raw json.RawMessage
	switch err := json.NewDecoder(bytes.NewReader(body)).Decode(&raw); {
	case errors.Is(err, io.EOF):
		return jsonUnchecked
	case err != nil:
		return jsonMalformed
	}
	switch raw[0] {
	case '{', 'n':
		return jsonRead
	}
	return jsonUnchecked
}

// authErrorCode is AuthErrorHandler's code for an answer's body: safeParse fills an AuthServiceErrorResponse member by
// member (JsonParser.parse(Object), catching IOException only), so what was read before a syntax error stays; then
// getCode takes error.message up to its first ':' and trims it (String.trim), or the whole message when it has none.
//
//   - An empty body is no code (isNullOrEmpty); a body of whitespace only is IllegalArgumentException ("no JSON input
//     found"): unchecked.
//   - Only a top-level object has members; another value is no code.
//   - error is set when its whole value has been read, each time it appears (the last one wins): an object, or null (no
//     message). Another type is IllegalArgumentException out of the parse: unchecked.
//   - A message that is not a string is ClassCastException (the cast in getMessage): unchecked.
func authErrorCode(body []byte) (code string, unchecked bool) {
	if len(body) == 0 {
		return "", false
	}
	d := json.NewDecoder(bytes.NewReader(body))
	tok, err := d.Token()
	if errors.Is(err, io.EOF) {
		return "", true
	}
	if delim, ok := tok.(json.Delim); err != nil || !ok || delim != '{' {
		return "", false
	}
	var errorMember map[string]json.RawMessage
	for {
		tok, err := d.Token()
		key, ok := tok.(string)
		if err != nil || !ok { // a syntax error, the end of the body, or the object's end
			break
		}
		var raw json.RawMessage
		if d.Decode(&raw) != nil {
			break
		}
		if key != "error" {
			continue
		}
		switch raw[0] {
		case '{':
			errorMember = nil
			if json.Unmarshal(raw, &errorMember) != nil {
				return "", false // not reached: Decode read the whole value
			}
		case 'n':
			errorMember = map[string]json.RawMessage{}
		default:
			return "", true
		}
	}
	raw, ok := errorMember["message"]
	if !ok || bytes.Equal(raw, []byte("null")) {
		return "", false
	}
	var message string
	if json.Unmarshal(raw, &message) != nil {
		return "", true
	}
	if i := strings.IndexByte(message, ':'); i >= 0 {
		return javaTrim(message[:i]), false
	}
	return message, false
}
