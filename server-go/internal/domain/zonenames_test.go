package domain

import (
	"archive/zip"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// The accepted names are the zip's of the Go release building this (go generate after an upgrade), and each loads.
func TestZoneNamesAreTheTzdbs(t *testing.T) {
	out, err := exec.Command("go", "env", "GOROOT").Output()
	if err != nil {
		t.Skipf("no go command: %v", err)
	}
	r, err := zip.OpenReader(filepath.Join(strings.TrimSpace(string(out)), "lib", "time", "zoneinfo.zip"))
	if err != nil {
		t.Skipf("no zoneinfo.zip in GOROOT: %v", err)
	}
	defer r.Close()
	inZip := map[string]bool{}
	for _, f := range r.File {
		if f.Name != "Factory" && f.Name != "GMT+0" && f.Name != "GMT-0" {
			inZip[f.Name] = true
		}
	}
	for n := range inZip {
		if !zoneNames[n] {
			t.Errorf("%s is in Go's tzdb and not in zonenames.go (go generate ./internal/domain)", n)
		}
	}
	for n := range zoneNames {
		if !inZip[n] {
			t.Errorf("%s is in zonenames.go (tzdb %s) and not in Go's tzdb (go generate ./internal/domain)", n, zoneNamesTzdb)
		}
		if _, err := time.LoadLocation(n); err != nil {
			t.Errorf("%s does not load: %v", n, err)
		}
	}
}
