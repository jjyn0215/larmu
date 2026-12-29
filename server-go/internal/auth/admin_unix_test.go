//go:build unix

package auth

import (
	"context"
	"os"
	"path/filepath"
	"syscall"
	"testing"
	"time"
)

// TestFirebaseAdminLooksForNoCredentials: making the auth client reads no Application Default Credentials (which would go
// on to probe the GCE metadata server). GOOGLE_APPLICATION_CREDENTIALS names a FIFO, so a read of it blocks until the test
// writes to it.
func TestFirebaseAdminLooksForNoCredentials(t *testing.T) {
	fifo := filepath.Join(t.TempDir(), "adc.json")
	if err := syscall.Mkfifo(fifo, 0o600); err != nil {
		t.Skip("no FIFO:", err)
	}
	t.Setenv("GOOGLE_APPLICATION_CREDENTIALS", fifo)
	api, _, _, _ := apiRig()
	made := make(chan error, 1)
	go func() {
		_, err := NewFirebaseAdmin(context.Background(), FirebaseAdminOptions{ProjectID: "p", API: api})
		made <- err
	}()
	select {
	case err := <-made:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(5 * time.Second):
		// Unblock the reader so the goroutine ends, then fail.
		if w, err := os.OpenFile(fifo, os.O_WRONLY, 0); err == nil {
			_ = w.Close()
		}
		<-made
		t.Fatal("the SDK read GOOGLE_APPLICATION_CREDENTIALS")
	}
}
