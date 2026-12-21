// Package server wires the routes. G1 has the process health routes only; the /api/v1 product routes come in G3–G6
// (docs/server-go-plan.md 5).
package server

import (
	"context"
	"log/slog"
	"net/http"
	"time"

	"larmu.app/server/internal/httpx"
)

// Deps is what the routes need from the process.
type Deps struct {
	Log *slog.Logger
	// PingDB checks the database for readiness (db.Ping).
	PingDB func(context.Context) error
	// Ready is the background part of readiness: Routes.kt answers ready only when the worker is off or its LISTEN connection
	// is up. Nil counts as ready; the LISTEN connection arrives with the worker (G5).
	Ready func() bool
}

// readyTimeout bounds the database check below the Compose healthcheck's 5 s timeout.
const readyTimeout = 4 * time.Second

// Handler returns the router with every route (Routes.kt apiRoutes).
func Handler(d Deps) http.Handler {
	rt := httpx.NewRouter(d.Log)
	// Process health only (Application.kt healthModule, Routes.kt): always "ok" while the process serves.
	rt.Handle("GET /api/health", func(w http.ResponseWriter, r *http.Request) error {
		httpx.WriteText(w, http.StatusOK, "ok")
		return nil
	})
	// Readiness (the Compose healthcheck): SELECT 1 in a read-only transaction, and the worker's LISTEN connection.
	rt.Handle("GET /api/health/ready", func(w http.ResponseWriter, r *http.Request) error {
		ctx, cancel := context.WithTimeout(r.Context(), readyTimeout)
		defer cancel()
		if d.PingDB(ctx) == nil && (d.Ready == nil || d.Ready()) {
			httpx.WriteText(w, http.StatusOK, "ready")
		} else {
			httpx.WriteText(w, http.StatusServiceUnavailable, "not ready")
		}
		return nil
	})
	return rt
}
