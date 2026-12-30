package domain

import (
	"archive/zip"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"os"
	"sort"
	"time"
)

// ZoneinfoReport is what CheckZoneinfo found in the zip $ZONEINFO names.
type ZoneinfoReport struct {
	// Tzdb is the release the zone list (zonenames.go) was taken from; the image build checks that the zip is from the same
	// release (deploy/server-go.Dockerfile: its Go's lib/time/update.bash DATA=).
	Tzdb string
	// Zones is how many zone and link names the zip serves for LoadZone (all of them, or CheckZoneinfo fails).
	Zones int
	// SHA256 is the zip's digest, for the record.
	SHA256 string
}

// CheckZoneinfo checks that the zip at path (the production image's $ZONEINFO, Go's own lib/time/zoneinfo.zip, ADR 0042)
// serves every name LoadZone accepts. time.LoadLocation tries $ZONEINFO first and passes over a source that lacks a name,
// or holds it in a form it cannot read (a compressed entry, data that is not TZif), going on to the system's tzdb and then
// the embedded copy: such a zip would quietly mix tzdb releases. So each name must be a stored entry whose bytes
// time.LoadLocationFromTZData takes, as Go's loadTzinfoFromZip reads it.
func CheckZoneinfo(path string) (ZoneinfoReport, error) {
	if path == "" {
		return ZoneinfoReport{}, errors.New("ZONEINFO is not set")
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		return ZoneinfoReport{}, fmt.Errorf("ZONEINFO %s: %w", path, err)
	}
	sum := sha256.Sum256(raw)
	r, err := zip.OpenReader(path)
	if err != nil {
		return ZoneinfoReport{}, fmt.Errorf("ZONEINFO %s is not a zip: %w", path, err)
	}
	defer r.Close()
	entries := make(map[string]*zip.File, len(r.File))
	for _, f := range r.File {
		entries[f.Name] = f
	}
	names := make([]string, 0, len(zoneNames))
	for name := range zoneNames {
		names = append(names, name)
	}
	sort.Strings(names)
	for _, name := range names {
		f, ok := entries[name]
		if !ok {
			return ZoneinfoReport{}, fmt.Errorf("ZONEINFO %s has no %s (tzdb %s lists it)", path, name, zoneNamesTzdb)
		}
		if f.Method != zip.Store {
			return ZoneinfoReport{}, fmt.Errorf("ZONEINFO %s: entry %s is compressed (method %d); Go reads only stored entries", path, name, f.Method)
		}
		rc, err := f.Open()
		if err != nil {
			return ZoneinfoReport{}, fmt.Errorf("ZONEINFO %s: entry %s: %w", path, name, err)
		}
		data, err := io.ReadAll(rc)
		rc.Close()
		if err != nil {
			return ZoneinfoReport{}, fmt.Errorf("ZONEINFO %s: entry %s: %w", path, name, err)
		}
		if _, err := time.LoadLocationFromTZData(name, data); err != nil {
			return ZoneinfoReport{}, fmt.Errorf("ZONEINFO %s: entry %s is not zone data Go reads: %w", path, name, err)
		}
	}
	return ZoneinfoReport{Tzdb: zoneNamesTzdb, Zones: len(names), SHA256: hex.EncodeToString(sum[:])}, nil
}
