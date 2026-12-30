#!/usr/bin/env bash
# rollback-go.sh <release ID> [<compose file>]: brings the Kotlin server back (docs/server-go-plan.md 4.3 step 5, deploy/README
# "Go 서버 전환 런북"). cutover-go.sh runs it on any failure after the switch began; by hand it is
#   ~/letsalarm/releases/<Go release>/deploy/release/rollback-go.sh <Kotlin release, e.g. 20261221T042002Z>
# The compose is that release's deploy/compose.oracle.yaml, or the given file: any release's compose.oracle.kotlin.yaml
# (frozen, carried by every Go release) when that release folder is gone. No database work: the schema, .env and
# flyway_schema_history are the ones the Kotlin image left (the Go server and Flyway CLI change none of them), and the Kotlin
# server's own Flyway at start validates them (nothing to apply). .env keeps SERVER_GO_IMAGE, which the Kotlin compose does
# not read. Only the server container is replaced (--no-deps); then current -> <release ID>.
# Output also in ~/letsalarm/records/<UTC>-rollback-go.txt. Prints no secret. LARMU_BASE is for the CI trial only.
set -euo pipefail
umask 077

die() { echo "rollback-go: $*" >&2; exit 1; }
target=${1:?usage: rollback-go.sh <release ID> [<compose file>]}
[[ $target =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || die "the release ID is a UTC time like 20261221T042002Z"
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
rr="$base/releases/$target"
compose=${2:-$rr/deploy/compose.oracle.yaml}
[ -d "$rr" ] || die "no release $rr"
[ -f "$compose" ] || die "no compose $compose"
[ -f "$base/firebase.env" ] || die "no $base/firebase.env: the server would come up without Firebase"
dcf() { docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$compose" "$@"; }
exec > >(trap '' INT TERM HUP; exec tee -a "$base/records/$(date -u +%Y%m%dT%H%M%SZ)-rollback-go.txt") 2>&1
tee_pid=$!
trap 'exec >&- 2>&-; wait "$tee_pid" 2>/dev/null || true' EXIT  # the log's last lines before the caller reads on

echo "## $(date -u +%FT%TZ) rollback to the Kotlin server: $compose"
dcf config --quiet || die "config failed"
# The compose must be a Kotlin one: its server runs the JVM (JAVA_OPTS) from an image that is not the Go one.
kimage=$(dcf config --format json | python3 -I -c '
import json, sys
s = json.load(sys.stdin)["services"]["server"]
if "JAVA_OPTS" not in s.get("environment", {}) or "server-go" in s.get("image", ""):
    sys.exit("not a Kotlin server compose")
print(s["image"])') || die "$compose does not run the Kotlin server"
docker image inspect -f "image $kimage {{.Id}} {{.Architecture}}" "$kimage" || die "no image $kimage on this host"
dry=$(dcf up -d --no-build --no-deps --dry-run server 2>&1) || { echo "$dry"; die "dry-run failed"; }
# (a recreate shows the old container as <id12>_letsalarm-server-1 for a moment)
others=$(grep -oE 'Container [A-Za-z0-9_.-]+' <<< "$dry" | awk '{print $2}' | sed -E 's/^[0-9a-f]{12}_//' | sort -u \
  | grep -vx 'letsalarm-server-1' || true)
[ -z "$others" ] || die "the dry-run touches other containers: $others"

since=$(date -u +%FT%TZ)
t0=$(date +%s)
dcf up -d --no-build --no-deps --wait --wait-timeout 300 server || die "the Kotlin server did not become healthy"
echo "healthy $(($(date +%s) - t0))s after up"
docker inspect -f '{{.Config.Image}} {{.State.Status}} health={{with index .State "Health"}}{{index . "Status"}}{{else}}none{{end}} restarts={{.RestartCount}} mem={{.HostConfig.Memory}}' letsalarm-server-1
[ "$(docker inspect -f '{{.Config.Image}}' letsalarm-server-1)" = "$kimage" ] || die "the server is not $kimage"
docker exec letsalarm-server-1 sh -c 'curl --fail --silent "http://localhost:${SERVER_PORT:-8080}/api/health/ready"' > /dev/null \
  || die "/api/health/ready failed"
echo "/api/health/ready ok"
mode=$(docker logs --since "$since" letsalarm-server-1 2>&1 | grep -oE 'auth=[A-Z_]+, push=[A-Z_]+' | tail -1 || true)
echo "Kotlin mode: ${mode:-not logged}"
echo "Kotlin log ERROR lines: $(docker logs --since "$since" letsalarm-server-1 2>&1 | grep -c ' ERROR ' || true)"
ln -sfn "$rr" "$base/current.new" && mv -T "$base/current.new" "$base/current"
echo "current -> $(readlink "$base/current")"
if [ "$compose" != "$rr/deploy/compose.oracle.yaml" ]; then
  # The frozen-compose path (deploy/README 롤백): that release's own compose runs Go, so nothing may `up` from current now.
  echo "NOTE: current is $target, whose compose.oracle.yaml runs Go; the Kotlin server runs from $compose"
fi
echo "rollback-go.sh finished: the Kotlin server runs ($kimage)"
