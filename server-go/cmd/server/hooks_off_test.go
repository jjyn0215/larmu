//go:build !testhooks

package main

import "testing"

// The production build has no control port, whatever the environment says.
func TestNoTestHooksInProductionBuild(t *testing.T) {
	env := map[string]string{"TEST_HOOKS": "1", "TEST_HOOKS_ADDR_FILE": "/tmp/x"}
	if testHooks(func(k string) string { return env[k] }) != nil {
		t.Fatal("test hooks in a build without -tags testhooks")
	}
}
