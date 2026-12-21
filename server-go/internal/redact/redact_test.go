package redact

import (
	"errors"
	"fmt"
	"net"
	"os"
	"strings"
	"syscall"
	"testing"

	"github.com/jackc/pgx/v5/pgconn"
)

func TestErrorKeepsTypesNotMessages(t *testing.T) {
	pg := &pgconn.PgError{Code: "23505", Message: "duplicate key value (title)=(secret title)", Detail: "secret detail"}
	got := Error(fmt.Errorf("insert alarm %q: %w", "secret title", pg))
	if got != "*fmt.wrapError <- *pgconn.PgError sqlState=23505" {
		t.Errorf("Error = %s", got)
	}
	dial := &net.OpError{Op: "dial", Net: "tcp", Err: os.NewSyscallError("connect", syscall.ECONNREFUSED)}
	got = Error(dial)
	if !strings.HasPrefix(got, "*net.OpError <- *os.SyscallError <- syscall.Errno errno=connection_refused") {
		t.Errorf("Error = %s", got)
	}
	if Error(nil) != "<nil>" || strings.Contains(Error(errors.New("secret")), "secret") {
		t.Error("nil or message")
	}
	if Error(&pgconn.PgError{Code: "bad code!"}) != "*pgconn.PgError" {
		t.Error("an odd SQLSTATE is left out")
	}
	deep := errors.New("root")
	for range 10 {
		deep = fmt.Errorf("wrap: %w", deep)
	}
	if n := strings.Count(Error(deep), " <- "); n != maxChain-1 {
		t.Errorf("chain of %d", n+1)
	}
}

func TestPanicKeepsLocationsNotMessages(t *testing.T) {
	got := func() (s string) {
		defer func() { s = Panic(recover(), 3, 4) }()
		panic("secret panic text")
	}()
	if !strings.HasPrefix(got, "panic string at ") || strings.Contains(got, "secret") || !strings.Contains(got, "TestPanicKeepsLocationsNotMessages") {
		t.Errorf("Panic = %s", got)
	}
}
