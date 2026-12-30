#!/usr/bin/env bash
# The Go server image with the Flyway migrate service draft (deploy/compose.server-go.yaml over compose.yaml), on the runner's
# own architecture, after the image job built lets-alarm-server-go:local and lets-alarm-postgres:local:
#   1. the image runs as uid/gid 10001 and ships /var/lib/letsalarm/revocations as 10001:10001 0750 (the Kotlin image's volume);
#   2. postgres → migrate applies V1–V13 → the Go server passes its own healthcheck (/api/health/ready);
#   3. migrate again: "up to date", nothing applied (server-go-plan 4.3 step 2);
#   4. the tzdb is the image's /app/zoneinfo.zip (ADR 0042): ZONEINFO in the image, the server's "tzdb" line names it and the
#      zone list's release, check-zone-names answers from it, and a ZONEINFO that is not there stops the start;
#   5. PostgreSQL never crash-restarted meanwhile (without init: true in deploy/compose.yaml it could: the orphaned async
#      archive-push processes, exit 103 without a stanza, were reaped by the postmaster as PID 1, CI 2026-12-21).
# Placeholders come from deploy/.env.example; the master key is a fresh random one (the example's is not base64).
set -euo pipefail
# A check reads the whole stream (grep > /dev/null), never grep -q after a pipe: -q stops at the first match, the writer
# then gets SIGPIPE, and pipefail fails the check although the line was there (seen once on image arm64).
cd "$(dirname "$0")/../.."
image=lets-alarm-server-go:local

user=$(docker image inspect --format '{{.Config.User}}' "$image")
[ "$user" = "10001:10001" ] || { echo "::error::image user is '$user', want 10001:10001"; exit 1; }
cid=$(docker create "$image")
listing=$(docker export "$cid" | tar -tvf - var/lib/letsalarm/revocations app/server app/zoneinfo.zip)
docker rm "$cid" > /dev/null
echo "$listing"
echo "$listing" | grep -E '^drwxr-x--- 10001/10001 .* var/lib/letsalarm/revocations/?$' > /dev/null \
  || { echo "::error::revocations directory is not 10001:10001 0750"; exit 1; }
echo "$listing" | grep -E '^-rw-r--r-- (0/0|root/root) .* app/zoneinfo.zip$' > /dev/null \
  || { echo "::error::app/zoneinfo.zip is not a root-owned 0644 file"; exit 1; }
docker image inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$image" | grep -x 'ZONEINFO=/app/zoneinfo.zip' > /dev/null \
  || { echo "::error::the image does not set ZONEINFO=/app/zoneinfo.zip"; exit 1; }
# The release the zone list was generated from, which the image build checked the zip against.
tzdb=$(sed -n 's/^const zoneNamesTzdb = "\(.*\)"$/\1/p' server-go/internal/domain/zonenames.go)
[ -n "$tzdb" ] || { echo "::error::no zoneNamesTzdb in zonenames.go"; exit 1; }
zones=$(printf 'Asia/Seoul\nEST\nSystemV/EST5\n' | docker run --rm -i "$image" check-zone-names)
[ "$zones" = "$(printf 'ok\tAsia/Seoul\nwrite-refused\tEST\nunknown\tSystemV/EST5')" ] \
  || { echo "::error::check-zone-names in the image answered: $zones"; exit 1; }

export APP_MASTER_KEY
APP_MASTER_KEY=$(openssl rand -base64 32)
export SERVER_GO_IMAGE=$image POSTGRES_IMAGE=lets-alarm-postgres:local
compose=(docker compose -p larmu-go-smoke --env-file deploy/.env.example -f deploy/compose.yaml -f deploy/compose.server-go.yaml)
cleanup() {
  local code=$?
  if [ "$code" -ne 0 ]; then
    echo "::group::compose state and logs"
    "${compose[@]}" ps -a || true
    local pg
    pg=$("${compose[@]}" ps -aq postgres 2>/dev/null || true)
    [ -z "$pg" ] || docker inspect --format 'postgres: restarts={{.RestartCount}} oom={{.State.OOMKilled}} status={{.State.Status}}' "$pg" || true
    "${compose[@]}" logs --no-color --timestamps postgres 2>&1 | tail -n 120 || true
    "${compose[@]}" logs --no-color --timestamps migrate server 2>&1 | tail -n 150 || true
    echo "::endgroup::"
  fi
  "${compose[@]}" down -v --remove-orphans > /dev/null 2>&1 || true
  exit "$code"
}
trap cleanup EXIT

# Flyway itself on this architecture, before any database.
"${compose[@]}" run --rm --no-deps migrate version
"${compose[@]}" up -d --no-build server
status=""
for _ in $(seq 1 60); do
  status=$(docker inspect --format '{{.State.Health.Status}}' "$("${compose[@]}" ps -q server)" 2>/dev/null || true)
  [ "$status" = healthy ] && break
  sleep 3
done
"${compose[@]}" logs --no-color migrate server | tail -n 60
[ "$status" = healthy ] || { echo "::error::Go server not healthy (status '$status')"; exit 1; }
"${compose[@]}" logs --no-color migrate | grep 'now at version v13' > /dev/null \
  || { echo "::error::migrate did not bring the schema to V13"; exit 1; }
"${compose[@]}" logs --no-color server | grep '"msg":"database schema","version":13' > /dev/null \
  || { echo "::error::the server did not report schema V13"; exit 1; }
"${compose[@]}" logs --no-color server | grep "\"msg\":\"tzdb\",\"source\":\"/app/zoneinfo.zip\",\"tzdb\":\"$tzdb\"" > /dev/null \
  || { echo "::error::the server did not report the tzdb /app/zoneinfo.zip ($tzdb)"; exit 1; }
# A ZONEINFO that is not there stops the start before the database (nothing listens on the JDBC address).
if bad=$(docker run --rm -e ZONEINFO=/app/none.zip -e JDBC_URL=jdbc:postgresql://127.0.0.1:1/alarm -e DB_USER=alarm \
  -e DB_PASSWORD=unused -e APP_MASTER_KEY="$APP_MASTER_KEY" -e DEPLOY_ENV=production "$image" 2>&1); then
  echo "::error::the server started with ZONEINFO=/app/none.zip"; exit 1
fi
echo "$bad" | grep 'tzdb: ZONEINFO /app/none.zip' > /dev/null \
  || { echo "::error::a missing ZONEINFO did not stop the start with a tzdb error: $bad"; exit 1; }

again=$("${compose[@]}" run --rm --no-deps migrate 2>&1)
echo "$again" | tail -n 5
echo "$again" | grep 'is up to date. No migration necessary' > /dev/null \
  || { echo "::error::a second migrate was not 'up to date'"; exit 1; }
if "${compose[@]}" logs --no-color postgres | grep -E 'terminating any other active server processes|all server processes terminated; reinitializing'; then
  echo "::error::PostgreSQL crash-restarted during the smoke"; exit 1
fi
echo "Go server image and migrate draft: ok"
