package auth

import (
	"net/http"
	"testing"
)

// Rig is the fake Google (keys, token endpoint, accounts:lookup) and a verifier on it, for the route test in
// routes_test.go (package auth_test, which reaches the server's routes).
type Rig struct{ r *rig }

func NewRig(t *testing.T) Rig { return Rig{newRig(t, nil)} }

// Verifier is the verifier, on the fake's clock (t0).
func (r Rig) Verifier() *Firebase { return r.r.v }

// Token is a good ID token for uid-1, its claims edited.
func (r Rig) Token(edit func(map[string]any)) string { return token(nil, edit) }

// T0 is the verifier's now, in Unix seconds.
func (r Rig) T0() int64 { return t0.Unix() }

// ServeKeys makes the key document status 200 with body.
func (r Rig) ServeKeys(body string) { r.r.certs = keyDocument("max-age=60", body) }

// FailKeys makes the key document a status 500.
func (r Rig) FailKeys() {
	r.r.certs = func(w http.ResponseWriter) { w.WriteHeader(500) }
}

// KeysUnreachable and LookupUnreachable point the verifier at a port nothing listens on.
func (r Rig) KeysUnreachable()   { r.r.v.keys.url = "http://127.0.0.1:1/certs" }
func (r Rig) LookupUnreachable() { r.r.v.lookup.url = "http://127.0.0.1:1/accounts:lookup" }

// Counts is how many key fetches, token exchanges and lookups the fake has served.
func (r Rig) Counts() (certs, tokens, lookups int) { return r.r.counts() }
