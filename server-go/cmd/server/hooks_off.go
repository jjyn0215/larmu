//go:build !testhooks

package main

import (
	"context"
	"log/slog"

	"larmu.app/server/internal/config"
)

// testHooks is nil in every build but the parity harness's (-tags testhooks, hooks.go): the production binary has no
// control port, no settable clock and no way to point it at another database.
func testHooks(func(string) string) func(context.Context, *slog.Logger, *config.Config) error {
	return nil
}
