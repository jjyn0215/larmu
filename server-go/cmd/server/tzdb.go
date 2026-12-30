package main

import (
	"bufio"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"runtime"

	"larmu.app/server/internal/config"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/service"
)

// checkTzdb is the tzdb the server's zones come from (ADR 0042): the production image sets $ZONEINFO to the zip of the Go
// that built it, and serve checks, before anything else, that the zip serves every zone name LoadZone accepts, so that
// time.LoadLocation never falls through to the system's or the embedded tzdb. A $ZONEINFO that fails the check stops the
// start, and so does none in production (DEPLOY_ENV=production); elsewhere (tests, a local run) the zones come from the
// system's tzdb, then the embedded copy, as before, with a warning. The "tzdb" line records the source and its release.
func checkTzdb(log *slog.Logger, cfg *config.Config, getenv func(string) string) error {
	path := getenv("ZONEINFO")
	if path == "" {
		if cfg.IsProduction() {
			return errors.New("tzdb: ZONEINFO is not set; production reads the zones from the image's zoneinfo.zip (ADR 0042)")
		}
		log.Warn("tzdb: ZONEINFO is not set: zones come from the system's tzdb, then the copy this binary embeds")
		return nil
	}
	rep, err := domain.CheckZoneinfo(path)
	if err != nil {
		return fmt.Errorf("tzdb: %w", err)
	}
	log.Info("tzdb", "source", path, "tzdb", rep.Tzdb, "zones", rep.Zones, "sha256", rep.SHA256, "go", runtime.Version())
	return nil
}

// maxZoneNameLine bounds a line check-zone-names reads; a longer one is not a zone name.
const maxZoneNameLine = 256

// checkZoneNames is `server check-zone-names`: for each line of stdin (a stored zone name), "<verdict>\t<name>" on stdout,
// the verdict being service.ZoneNameVerdict's (ok, write-refused until S10, unknown). It needs no database or
// configuration: the G8 data rehearsal pipes the distinct stored names through the production image (server-go-plan 4.2 4).
// The zones come from $ZONEINFO as in serve, checked the same way.
func checkZoneNames(args []string, in io.Reader, stdout, stderr io.Writer, getenv func(string) string) int {
	if len(args) != 0 {
		fmt.Fprintln(stderr, "usage: check-zone-names (names on stdin, one per line)")
		return 2
	}
	if path := getenv("ZONEINFO"); path != "" {
		if _, err := domain.CheckZoneinfo(path); err != nil {
			fmt.Fprintln(stderr, "tzdb:", err)
			return 1
		}
	}
	sc := bufio.NewScanner(in)
	sc.Buffer(make([]byte, 0, 1024), 64*1024)
	w := bufio.NewWriter(stdout)
	for sc.Scan() {
		name := sc.Text()
		verdict := service.ZoneUnknown
		if len(name) <= maxZoneNameLine {
			verdict = service.ZoneNameVerdict(name)
		}
		fmt.Fprintf(w, "%s\t%s\n", verdict, name)
	}
	if err := sc.Err(); err != nil {
		fmt.Fprintln(stderr, "check-zone-names:", err)
		return 1
	}
	if err := w.Flush(); err != nil {
		return 1
	}
	return 0
}
