// Package domain is the Go server's own alarm logic (docs/server-go-plan.md G2, ADR 0031): occurrence planning across
// schedule versions in IANA zones, occurrence and effect IDs, revision and epoch rules, conditional edits, idempotency
// receipts, ownership succession and the sound ids the server accepts.
//
// It is written from shared/fixtures/SPEC.md, not translated from the frozen Kotlin shared module, and judged by the
// fixture runner in conformance_test.go against shared/fixtures (fixture-manifest.json says which suites apply).
//
// Bad input is refused with an error that wraps ErrInvalidInput; any other error or a panic is a fault.
// The package depends on the standard library only and has no clock: every operation takes the instants it needs.
package domain
