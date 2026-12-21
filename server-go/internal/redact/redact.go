// Package redact renders failures for the logs without their messages (Http.kt Throwable.redacted): a message can carry
// request content (a statement's values, a title, a token), and the logs hold no personal data (docs/legal privacy policy 4).
// What stays is enough to diagnose: the error types of the chain, PostgreSQL's SQLSTATE, a system call's errno name, and
// for a panic the code locations.
package redact

import (
	"errors"
	"fmt"
	"runtime"
	"strings"
	"syscall"

	"github.com/jackc/pgx/v5/pgconn"
)

const maxChain = 5

// Error is the redacted cause chain of err: "*pgconn.ConnectError <- *pgconn.PgError sqlState=28P01".
func Error(err error) string {
	if err == nil {
		return "<nil>"
	}
	var parts []string
	for e := err; e != nil && len(parts) < maxChain; e = errors.Unwrap(e) {
		part := fmt.Sprintf("%T", e)
		var pg *pgconn.PgError
		if errors.As(e, &pg) && e == error(pg) && validSQLState(pg.Code) {
			part += " sqlState=" + pg.Code
		}
		if errno, ok := e.(syscall.Errno); ok {
			part += " errno=" + errnoName(errno)
		}
		parts = append(parts, part)
	}
	return strings.Join(parts, " <- ")
}

// Panic is a recovered value's type with the stack's code locations (function:line), at most frames of them.
func Panic(v any, skip, frames int) string {
	var b strings.Builder
	if err, ok := v.(error); ok {
		b.WriteString("panic " + Error(err))
	} else {
		fmt.Fprintf(&b, "panic %T", v)
	}
	pcs := make([]uintptr, frames)
	n := runtime.Callers(skip, pcs)
	it := runtime.CallersFrames(pcs[:n])
	for {
		f, more := it.Next()
		fmt.Fprintf(&b, " at %s:%d", f.Function, f.Line)
		if !more {
			break
		}
	}
	return b.String()
}

func validSQLState(code string) bool {
	if len(code) != 5 {
		return false
	}
	for _, c := range code {
		if !(c >= '0' && c <= '9' || c >= 'A' && c <= 'Z') {
			return false
		}
	}
	return true
}

// errnoName is a fixed system text ("connection refused"), never input.
func errnoName(e syscall.Errno) string { return strings.ReplaceAll(e.Error(), " ", "_") }
