#!/usr/bin/env bash
# The real-server smoke e2e (docs/server-go-plan.md 3.4, web/smoke/server.spec.ts) on the deploy compose stack: Caddy with the
# deploy Caddyfile and the built web (web/dist), the server, PostgreSQL — the Kotlin server (deploy/compose.yaml) or the Go
# server (deploy/compose.server-go.yaml over it: its migrate service, its image, its 512m limit) — then Playwright on this
# machine's Google Chrome against Caddy's published port. The images and the web build are made before (ci.yaml `smoke`).
# AUTH_VERIFIER=dev-insecure (`dev:<subject>` ID tokens: never production, where both servers refuse it), PUSH_SENDER=disabled,
# a master key made here; the rest from deploy/.env.example's placeholders. The compose state and logs (only values the test
# made up) go to $RUNNER_TEMP/server-e2e-<server>; the stack is removed with its volumes whatever happens.
set -euo pipefail
cd "$(dirname "$0")/../.."
server=${1:-}
files=(-f deploy/compose.yaml)
case "$server" in
  kotlin) ;;
  go) files+=(-f deploy/compose.server-go.yaml) ;;
  *) echo "usage: $0 kotlin|go" >&2; exit 2 ;;
esac

# Caddy publishes 127.0.0.1:8088 only (compose.yaml), so the page's origin is that address — the one WEB_ORIGINS allows.
url=http://127.0.0.1:8088
export APP_MASTER_KEY
APP_MASTER_KEY=$(openssl rand -base64 32)
export AUTH_VERIFIER=dev-insecure PUSH_SENDER=disabled POSTGRES_IMAGE=lets-alarm-postgres:local
export CADDY_BIND_IP=127.0.0.1 CADDY_PORT=8088 WEB_ORIGINS=$url
compose=(docker compose -p "larmu-e2e-$server" --env-file deploy/.env.example "${files[@]}")
logs=${RUNNER_TEMP:-/tmp}/server-e2e-$server
mkdir -p "$logs"
cleanup() {
  local code=$?
  "${compose[@]}" ps -a > "$logs/ps.txt" 2>&1 || true
  "${compose[@]}" logs --no-color --timestamps > "$logs/compose.log" 2>&1 || true
  if [ "$code" -ne 0 ]; then
    echo "::group::compose state and logs"
    cat "$logs/ps.txt"
    tail -n 200 "$logs/compose.log"
    echo "::endgroup::"
  fi
  "${compose[@]}" down -v --remove-orphans > /dev/null 2>&1 || true
  exit "$code"
}
trap cleanup EXIT

# Caddy waits for the server's health check (compose depends_on), the Go server for its migrate service.
"${compose[@]}" up -d --no-build caddy
ready=""
for _ in $(seq 1 60); do
  if curl -fsS "$url/api/health/ready" > /dev/null 2>&1; then ready=yes; break; fi
  sleep 3
done
[ -n "$ready" ] || { echo "::error::the stack did not answer $url/api/health/ready"; exit 1; }
"${compose[@]}" ps

LARMU_SMOKE_URL=$url pnpm -C web exec playwright test -c playwright.smoke.config.ts
echo "real-server smoke ($server): ok"
