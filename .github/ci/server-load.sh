#!/usr/bin/env bash
# The load test (docs/server-go-plan.md 4.2 3 and 4.4, G7 stage 4; .github/workflows/load.yaml, by hand): the server under
# the same load (server-go/cmd/loadgen) in the deploy compose stack with the production limits — the Kotlin server
# (deploy/compose.yaml: 2g, 0.55 CPU, -Xmx1280m) or the Go server (deploy/compose.server-go.yaml over it: 512m, GOMEMLIMIT
# 400MiB) — on the same PITR PostgreSQL (3g, 0.60 CPU). No Caddy: loadgen speaks to the server's own address, each person with
# its own X-Forwarded-For (cmd/loadgen client.go). The server's GC log is on (.github/ci/load/<server>.yaml).
#   .github/ci/server-load.sh kotlin|go [loadgen flags…]
# The images are made before (load.yaml). AUTH_VERIFIER=dev-insecure, PUSH_SENDER=log (each push is logged, not sent), a
# master key made here. Everything goes to $LOAD_OUT (default $RUNNER_TEMP/load-<server>): report.md and report.json
# (loadgen: the server's and PostgreSQL's cgroup figures, the requests by phase), gc.json, outbox.txt, the server's stdout
# and stderr, compose state. The stack is removed with its volumes.
set -euo pipefail
cd "$(dirname "$0")/../.."
server=${1:-}
shift || true
case "$server" in
  kotlin) files=(-f deploy/compose.yaml -f .github/ci/load/kotlin.yaml) gc=jvm ;;
  go) files=(-f deploy/compose.yaml -f deploy/compose.server-go.yaml -f .github/ci/load/go.yaml) gc=go ;;
  *) echo "usage: $0 kotlin|go [loadgen flags…]" >&2; exit 2 ;;
esac

export APP_MASTER_KEY
APP_MASTER_KEY=$(openssl rand -base64 32)
export AUTH_VERIFIER=dev-insecure PUSH_SENDER=log POSTGRES_IMAGE=lets-alarm-postgres:local
compose=(docker compose -p "larmu-load-$server" --env-file deploy/.env.example "${files[@]}")
out=${LOAD_OUT:-${RUNNER_TEMP:-/tmp}/load-$server}
bin=${RUNNER_TEMP:-/tmp}/loadgen-bin
mkdir -p "$out" "$bin"
id=""
cleanup() {
  local code=$?
  "${compose[@]}" ps -a > "$out/ps.txt" 2>&1 || true
  if [ -n "$id" ]; then
    docker logs "$id" > "$out/server-stdout.log" 2> "$out/server-stderr.log" || true
  fi
  "${compose[@]}" logs --no-color --timestamps postgres > "$out/postgres.log" 2>&1 || true
  if [ "$code" -ne 0 ]; then
    echo "::group::compose state and the server's last lines"
    cat "$out/ps.txt"
    tail -n 50 "$out/server-stdout.log" 2> /dev/null || true
    echo "::endgroup::"
  fi
  "${compose[@]}" down -v --remove-orphans > /dev/null 2>&1 || true
  exit "$code"
}
trap cleanup EXIT

(cd server-go && go build -o "$bin/loadgen" ./cmd/loadgen)

"${compose[@]}" up -d --no-build server
id=$("${compose[@]}" ps -q server)
ip=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$id")
ready=""
for _ in $(seq 1 90); do
  if curl -fsS "http://$ip:8080/api/health/ready" > /dev/null 2>&1; then ready=yes; break; fi
  sleep 2
done
[ -n "$ready" ] || { echo "::error::the $server server did not answer /api/health/ready"; exit 1; }

# The container's cgroup v2 directory (systemd driver: system.slice/docker-<id>.scope; else wherever its name is).
full=$(docker inspect -f '{{.Id}}' "$id")
cg=/sys/fs/cgroup/system.slice/docker-$full.scope
if [ ! -r "$cg/memory.current" ]; then
  cg=$(find /sys/fs/cgroup -maxdepth 4 -type d -name "*$full*" 2> /dev/null | head -n 1)
fi
[ -n "$cg" ] && [ -r "$cg/memory.current" ] || { echo "::error::no readable cgroup for the server container"; exit 1; }
pgfull=$(docker inspect -f '{{.Id}}' "$("${compose[@]}" ps -q postgres)")
pgcg=/sys/fs/cgroup/system.slice/docker-$pgfull.scope
if [ ! -r "$pgcg/memory.current" ]; then
  pgcg=$(find /sys/fs/cgroup -maxdepth 4 -type d -name "*$pgfull*" 2> /dev/null | head -n 1)
fi
[ -n "$pgcg" ] && [ -r "$pgcg/memory.current" ] || { echo "::error::no readable cgroup for the postgres container"; exit 1; }
echo "server $server at $ip, cgroup $cg, memory.max $(cat "$cg/memory.max"), cpu.max $(cat "$cg/cpu.max"); postgres cpu.max $(cat "$pgcg/cpu.max")"
"${compose[@]}" ps

status=0
"$bin/loadgen" -base "http://$ip:8080" -cgroup "$cg" -db-cgroup "$pgcg" -label "$server" -out "$out/report.json" "$@" > "$out/report.md" || status=$?

docker logs "$id" > "$out/server-stdout.log" 2> "$out/server-stderr.log" || true
"$bin/loadgen" gc -format "$gc" < "$out/server-stderr.log" > "$out/gc.json" || status=1
"${compose[@]}" exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc "SELECT status, count(*) FROM delivery_outbox GROUP BY status ORDER BY status"' \
  > "$out/outbox.txt" 2>&1 || true
{
  cat "$out/report.md"
  echo "GC ($gc):"
  echo '```json'
  cat "$out/gc.json"
  echo '```'
  echo "delivery_outbox at the end (status|rows): $(tr '\n' ' ' < "$out/outbox.txt")"
  echo
  echo "Image: $(docker inspect -f '{{.Config.Image}} {{.Image}}' "$id"); limits: memory.max $(cat "$cg/memory.max"), cpu.max $(cat "$cg/cpu.max")."
} > "$out/summary.md"
cat "$out/summary.md"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then cat "$out/summary.md" >> "$GITHUB_STEP_SUMMARY"; fi
exit "$status"
