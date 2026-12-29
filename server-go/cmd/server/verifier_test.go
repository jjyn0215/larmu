package main

import (
	"bytes"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"log/slog"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/push"
)

// keyFile is a service-account key file made in the test (the key never leaves it).
func keyFile(t *testing.T, edit func(map[string]any)) []byte {
	t.Helper()
	k, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	der, _ := x509.MarshalPKCS8PrivateKey(k)
	m := map[string]any{
		"type": "service_account", "project_id": "from-file", "private_key_id": "kid-1", "client_id": "1",
		"private_key":  string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})),
		"client_email": "sa@from-file.iam.gserviceaccount.com",
	}
	if edit != nil {
		edit(m)
	}
	b, _ := json.Marshal(m)
	return b
}

func firebaseConfig(t *testing.T, env map[string]string) (*config.Config, error) {
	t.Helper()
	base := map[string]string{"JDBC_URL": "jdbc:postgresql://db:5432/alarm", "DB_USER": "a", "DB_PASSWORD": "pw", "AUTH_VERIFIER": "firebase"}
	for k, v := range env {
		base[k] = v
	}
	cfg, _, err := config.FromLookup(envOf(base))
	return cfg, err
}

func TestNewVerifierFirebase(t *testing.T) {
	file := keyFile(t, nil)
	path := filepath.Join(t.TempDir(), "sa.json")
	if err := os.WriteFile(path, file, 0o600); err != nil {
		t.Fatal(err)
	}
	logs := &bytes.Buffer{}
	log := slog.New(slog.NewTextHandler(logs, nil))
	none := envOf(nil)

	// From a file, the project from the key file.
	cfg, err := firebaseConfig(t, map[string]string{"FIREBASE_CREDENTIALS_FILE": path})
	if err != nil {
		t.Fatal(err)
	}
	v, err := newVerifier(cfg, clock.System{}, log, none)
	if _, isFirebase := v.(*auth.Firebase); err != nil || !isFirebase {
		t.Fatalf("file: %T %v", v, err)
	}
	if !strings.Contains(logs.String(), "project=from-file") || strings.Contains(logs.String(), "PRIVATE") {
		t.Errorf("log %q", logs.String())
	}
	// From base64, FIREBASE_PROJECT_ID first.
	cfg, err = firebaseConfig(t, map[string]string{"FIREBASE_CREDENTIALS_B64": base64.StdEncoding.EncodeToString(file), "FIREBASE_PROJECT_ID": "explicit"})
	if err != nil {
		t.Fatal(err)
	}
	logs.Reset()
	if _, err := newVerifier(cfg, clock.System{}, log, none); err != nil || !strings.Contains(logs.String(), "project=explicit") {
		t.Errorf("base64: %v %q", err, logs.String())
	}

	refusals := []struct {
		name string
		env  map[string]string
		key  []byte
		get  map[string]string
		want string
	}{
		{"emulator", nil, file, map[string]string{"FIREBASE_AUTH_EMULATOR_HOST": "127.0.0.1:9099"}, "FIREBASE_AUTH_EMULATOR_HOST"},
		{"unreadable file", map[string]string{"FIREBASE_CREDENTIALS_FILE": filepath.Join(t.TempDir(), "missing.json")}, nil, nil, "not readable"},
		{"a directory", map[string]string{"FIREBASE_CREDENTIALS_FILE": t.TempDir()}, nil, nil, "not readable"},
		{"not a service account", nil, keyFile(t, func(m map[string]any) { m["type"] = "authorized_user" }), nil, "service_account"},
		{"no project anywhere", nil, keyFile(t, func(m map[string]any) { delete(m, "project_id") }), nil, "no project ID"},
	}
	for _, c := range refusals {
		env := c.env
		if c.key != nil {
			env = map[string]string{"FIREBASE_CREDENTIALS_B64": base64.StdEncoding.EncodeToString(c.key)}
		}
		cfg, err := firebaseConfig(t, env)
		if err != nil {
			t.Fatalf("%s: %v", c.name, err)
		}
		_, err = newVerifier(cfg, clock.System{}, slog.New(slog.DiscardHandler), envOf(c.get))
		if err == nil || !strings.Contains(err.Error(), c.want) || strings.Contains(err.Error(), "BEGIN") {
			t.Errorf("%s: %v", c.name, err)
		}
	}
	// GOOGLE_CLOUD_PROJECT fills in a key file without project_id.
	cfg, _ = firebaseConfig(t, map[string]string{"FIREBASE_CREDENTIALS_B64": base64.StdEncoding.EncodeToString(keyFile(t, func(m map[string]any) { delete(m, "project_id") }))})
	if _, err := newVerifier(cfg, clock.System{}, slog.New(slog.DiscardHandler), envOf(map[string]string{"GOOGLE_CLOUD_PROJECT": "gcp"})); err != nil {
		t.Errorf("GOOGLE_CLOUD_PROJECT: %v", err)
	}
}

// TestNewSender: PUSH_SENDER picks the sender; fcm reads the same key file and project as the verifier, and refuses to
// start on what the verifier refuses (the SDK would start and fail every send).
func TestNewSender(t *testing.T) {
	ctx := t.Context()
	none := envOf(nil)
	senderConfig := func(env map[string]string) *config.Config {
		t.Helper()
		base := map[string]string{"JDBC_URL": "jdbc:postgresql://db:5432/alarm", "DB_USER": "a", "DB_PASSWORD": "pw", "AUTH_VERIFIER": "dev-insecure"}
		for k, v := range env {
			base[k] = v
		}
		cfg, _, err := config.FromLookup(envOf(base))
		if err != nil {
			t.Fatal(err)
		}
		return cfg
	}
	discard := slog.New(slog.DiscardHandler)
	if s, err := newSender(ctx, senderConfig(map[string]string{"PUSH_SENDER": "log"}), discard, none); err != nil {
		t.Errorf("log: %T %v", s, err)
	} else if _, ok := s.(push.Log); !ok {
		t.Errorf("log: %T", s)
	}
	if s, err := newSender(ctx, senderConfig(nil), discard, none); err != nil {
		t.Errorf("disabled: %v", err)
	} else if _, ok := s.(push.Disabled); !ok {
		t.Errorf("disabled: %T", s)
	}
	logs := &bytes.Buffer{}
	b64 := func(key []byte) map[string]string {
		return map[string]string{"PUSH_SENDER": "fcm", "FIREBASE_CREDENTIALS_B64": base64.StdEncoding.EncodeToString(key)}
	}
	s, err := newSender(ctx, senderConfig(b64(keyFile(t, nil))), slog.New(slog.NewTextHandler(logs, nil)), none)
	if _, ok := s.(*push.FCM); err != nil || !ok {
		t.Fatalf("fcm: %T %v", s, err)
	}
	if !strings.Contains(logs.String(), "project=from-file") || strings.Contains(logs.String(), "PRIVATE") {
		t.Errorf("log %q", logs.String())
	}
	for name, key := range map[string][]byte{
		"not a service account": keyFile(t, func(m map[string]any) { m["type"] = "authorized_user" }),
		"no project anywhere":   keyFile(t, func(m map[string]any) { delete(m, "project_id") }),
		"a bad key": keyFile(t, func(m map[string]any) {
			m["private_key"] = "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n"
		}),
	} {
		if _, err := newSender(ctx, senderConfig(b64(key)), discard, none); err == nil || !strings.HasPrefix(err.Error(), "PUSH_SENDER=fcm: ") ||
			strings.Contains(err.Error(), "BEGIN") {
			t.Errorf("%s: %v", name, err)
		}
	}
	missing := map[string]string{"PUSH_SENDER": "fcm", "FIREBASE_CREDENTIALS_FILE": filepath.Join(t.TempDir(), "missing.json")}
	if _, err := newSender(ctx, senderConfig(missing), discard, none); err == nil || !strings.Contains(err.Error(), "not readable") {
		t.Errorf("unreadable file: %v", err)
	}
}
