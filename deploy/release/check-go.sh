#!/usr/bin/env bash
# check-go.sh <ID> <since>: the Go server's checks after the switch (deploy/README "Go 서버 전환 런북"); cutover-go.sh runs it
# and rolls back when it fails, and it can be run again any time afterwards (read-only). <since> is the up's UTC start.
#   - the container: the image prepare-go.sh checked, healthy, not restarted, 512m / 0.55 CPU, uid 10001, GOMEMLIMIT and
#     ZONEINFO; /api/health/ready from inside (the image's own probe)
#   - its log since <since>: "tzdb" from /app/zoneinfo.zip (version printed), "database schema" 13, "listening", the Firebase
#     verifier and FCM sender when the compose turns them on, no ERROR line (WARN messages are listed), and, last, one
#     housekeeping pass (a minute after the start; waits up to 100 s, not once another check failed) and still no ERROR
#   - the worker: delivery_outbox by status, nothing due for over two minutes and no lease expired over two minutes ago (waits
#     up to 60 s); export_jobs and deletion_jobs by status (printed)
#   - memory (docker stats, the cgroup's peak)
#   - public API and web at each CUTOVER_PUBLIC_URLS (default https://larmu.app and Caddy's Tailscale http://100.89.229.73):
#     /api/health and /api/health/ready, 401 without a session, 403 ORIGIN_DENIED for another origin, and for Caddy the web's
#     /login page; with Firebase on, one made-up ID token to POST /sessions/web must get 401 INVALID_ID_TOKEN (at the first URL
#     only: it counts against that address's sign-in limit). `@server` (CI trial) is the server container itself, API only.
# check-go.sh --before <auth>: prepare-go.sh runs it against the running Kotlin server, before the switch: the public checks
# above (they hold for either server; <auth> is the compose's, lower case) and the image rule below on the Kotlin container,
# so a check that would fail for reasons other than the Go server stops the prepare instead of rolling a good switch back.
# Prints counts, fixed messages and the values named above, never a body with personal data or a secret. Exit 1 if any fails.
set -uo pipefail

c=letsalarm-server-1
failed=0
ok() { echo "ok   $*"; }
bad() { echo "FAIL $*"; failed=1; }
pg() { docker exec letsalarm-postgres-1 sh -c 'psql -XAtq -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$1"' sh "$1"; }
logs() { docker logs --since "$since" "$c" 2>&1; }
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT

# A container's image against an image ID. The classic image store gives a container its image's ID; the containerd one (the
# VM's, Docker 29) may give it another digest of the same image (send-go-image.sh: the config or the manifest digest), so a
# digest that differs counts when Docker resolves it to that image ID. --before runs the same rule on the Kotlin container.
same_image() {  # same_image <container's .Image> <image ID>: prints how they match
  [ -n "$2" ] || return 1
  if [ "$1" = "$2" ]; then
    echo "the container names that ID"
  elif [ "$(docker image inspect -f '{{.Id}}' "$1" 2>/dev/null)" = "$2" ]; then
    echo "the container's digest ${1:7:12} resolves to it"
  else
    return 1
  fi
}

public() {
  echo "## public"
  local url web r first=1
  code() { curl -sS -o "$1" -w '%{http_code}' --max-time 15 "${@:2}" 2>/dev/null || echo 000; }
  json_code() { python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1])).get("code", ""))' "$1" 2>/dev/null || true; }
  for url in ${CUTOVER_PUBLIC_URLS:-https://larmu.app http://100.89.229.73}; do
    web=1
    if [ "$url" = @server ]; then
      url="http://$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' "$c" | awk '{print $1}'):8080"
      web=0
    fi
    [ "$(code "$tmp" "$url/api/health")" = 200 ] && ok "$url/api/health 200" || bad "$url/api/health"
    [ "$(code "$tmp" "$url/api/health/ready")" = 200 ] && [ "$(cat "$tmp")" = ready ] && ok "$url/api/health/ready ready" \
      || bad "$url/api/health/ready"
    for p in ring-plan groups account/profile; do
      [ "$(code "$tmp" "$url/api/v1/$p")" = 401 ] && ok "$url/api/v1/$p 401 without a session" || bad "$url/api/v1/$p not 401"
    done
    r=$(code "$tmp" -X POST -H 'Origin: https://example.invalid' -H 'Content-Type: application/json' --data '{}' "$url/api/v1/pairings/web")
    [ "$r $(json_code "$tmp")" = "403 ORIGIN_DENIED" ] && ok "$url pairings/web from another origin 403 ORIGIN_DENIED" \
      || bad "$url pairings/web from another origin: $r $(json_code "$tmp")"
    if [ "$web" = 1 ]; then
      r=$(code "$tmp" "$url/login")
      [ "$r" = 200 ] && grep -q '<div id="root"' "$tmp" && ok "$url/login 200 (the web app)" || bad "$url/login: $r"
    fi
    if [ "$first" = 1 ] && [ "$auth" = firebase ]; then
      r=$(code "$tmp" -X POST -H 'Origin: https://larmu.app' -H 'Content-Type: application/json' \
        --data '{"idToken":"not-a-firebase-id-token"}' "$url/api/v1/sessions/web")
      [ "$r $(json_code "$tmp")" = "401 INVALID_ID_TOKEN" ] && ok "$url sessions/web with a made-up ID token 401 INVALID_ID_TOKEN" \
        || bad "$url sessions/web with a made-up ID token: $r $(json_code "$tmp")"
    fi
    first=0
  done
}

if [ "${1:-}" = --before ]; then
  auth=${2:?usage: check-go.sh --before <auth>}
  echo "## before the switch: the running server $(docker inspect -f '{{.Config.Image}}' "$c")"
  read -r image image_id < <(docker inspect -f '{{.Config.Image}} {{.Image}}' "$c")
  want=$(docker image inspect -f '{{.Id}}' "$image" 2>/dev/null || true)
  how=$(same_image "$image_id" "$want") && ok "image rule: $image ${want:7:12} ($how)" \
    || bad "image rule: the container's image ${image_id:7:12} is not $image's ID ${want:7:12} (the check after the switch would fail)"
  public
  [ "$failed" = 0 ] && echo "check-go.sh --before: all passed" || echo "check-go.sh --before: FAILED"
  exit "$failed"
fi

ID=${1:?usage: check-go.sh <ID> <since> | --before <auth>}
since=${2:?usage: check-go.sh <ID> <since> | --before <auth>}
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
statef="$base/records/$ID-go.state"
[ -f "$statef" ] || { echo "no $statef" >&2; exit 2; }
st() { sed -n "s/^$1=//p" "$statef"; }
tag=$(st tag)
id=$(st id)
auth=$(st auth)
push=$(st push)

echo "## container"
read -r image image_id status health restarts mem cpus user < <(docker inspect -f \
  '{{.Config.Image}} {{.Image}} {{.State.Status}} {{with index .State "Health"}}{{index . "Status"}}{{else}}none{{end}} {{.RestartCount}} {{.HostConfig.Memory}} {{.HostConfig.NanoCpus}} {{.Config.User}}' "$c")
how=$(same_image "$image_id" "$id") && [ "$image" = "$tag" ] && ok "image $tag ${id:7:12} ($how)" \
  || bad "image is $image ${image_id:7:12}, want $tag ${id:7:12}"
[ "$status $health $restarts" = "running healthy 0" ] && ok "running healthy, restarts 0" || bad "status $status, health $health, restarts $restarts"
[ "$mem $cpus" = "536870912 550000000" ] && ok "mem_limit 512m, cpus 0.55" || bad "mem $mem cpus $cpus"
[ "$user" = 10001:10001 ] && ok "user $user" || bad "user $user"
envs=$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$c" | grep -E '^(GOMEMLIMIT|ZONEINFO|DEPLOY_ENV)=' | sort | tr '\n' ' ')
[ "$envs" = "DEPLOY_ENV=production GOMEMLIMIT=400MiB ZONEINFO=/app/zoneinfo.zip " ] && ok "$envs" || bad "env $envs"
docker exec "$c" /app/server healthcheck > /dev/null 2>&1 && ok "/api/health/ready (inside)" || bad "/api/health/ready (inside)"

echo "## log since $since"
line() { logs | grep -F "\"msg\":\"$1\"" | tail -1; }
tz=$(line tzdb)
if grep -q '"source":"/app/zoneinfo.zip"' <<< "$tz"; then
  ok "$(python3 -I -c 'import json,sys; d=json.loads(sys.argv[1]); print("tzdb", d["tzdb"], "zones", d["zones"], "sha256", d["sha256"][:16], d["go"])' "$tz")"
else
  bad "no tzdb line from /app/zoneinfo.zip"
fi
grep -q '"version":13' <<< "$(line 'database schema')" && ok "database schema 13" || bad "no \"database schema\" 13 line"
[ -n "$(line listening)" ] && ok "listening" || bad "no listening line"
if [ "$auth" = firebase ]; then
  [ -n "$(line 'firebase id token verifier ready')" ] && ok "Firebase ID token verifier ready" || bad "no Firebase verifier line"
else
  echo "info auth=$auth (no Firebase verifier expected)"
fi
if [ "$push" = fcm ]; then
  [ -n "$(line 'fcm sender ready')" ] && ok "FCM sender ready" || bad "no FCM sender line"
else
  echo "info push=$push (no FCM sender expected)"
fi
levels() { logs | python3 -I -c '
import collections, json, sys
want = sys.argv[1]
c = collections.Counter()
for l in sys.stdin:
    try:
        d = json.loads(l)
    except ValueError:
        continue
    if d.get("level") == want:
        c[d.get("msg")] += 1
print(sum(c.values()), "; ".join(f"{n}x {m}" for m, n in sorted(c.items())))' "$1"; }
read -r nerr errs < <(levels ERROR)
read -r nwarn warns < <(levels WARN)
[ "$nerr" = 0 ] && ok "ERROR lines 0" || bad "ERROR lines $nerr: $errs"
echo "info WARN lines $nwarn${warns:+: $warns}"

echo "## worker"
for _ in $(seq 12); do
  stuck=$(pg "SELECT count(*) FILTER (WHERE status IN ('pending', 'retry') AND next_attempt_at < now() - interval '2 minutes') || ' ' || count(*) FILTER (WHERE status = 'leased' AND lease_until < now() - interval '2 minutes') FROM delivery_outbox")
  [ "$stuck" = "0 0" ] && break
  sleep 5
done
echo "info delivery_outbox: $(pg "SELECT coalesce(string_agg(status || ' ' || n, ', ' ORDER BY status), 'empty') FROM (SELECT status, count(*) n FROM delivery_outbox GROUP BY status) s")"
[ "$stuck" = "0 0" ] && ok "delivery_outbox: nothing overdue, no stale lease" || bad "delivery_outbox overdue / stale leases: $stuck"
for t in "export_jobs status" "deletion_jobs status"; do  # (V1's outbox table is gone since V2; delivery_outbox is above)
  set -- $t
  echo "info $1: $(pg "SELECT coalesce(string_agg($2 || ' ' || n, ', ' ORDER BY $2), 'empty') FROM (SELECT $2, count(*) n FROM $1 GROUP BY $2) s")"
done

echo "## memory"
echo "info $(docker stats --no-stream --format '{{.MemUsage}} cpu {{.CPUPerc}}' "$c")"
cid=$(docker inspect -f '{{.Id}}' "$c")
peak=$(cat "/sys/fs/cgroup/system.slice/docker-$cid.scope/memory.peak" 2>/dev/null || true)
echo "info cgroup memory.peak ${peak:-n/a}"

public

# Last, as the first pass comes a minute after the start; not waited for once something failed (the rollback comes first).
echo "## housekeeping"
if [ "$failed" = 0 ]; then
  for _ in $(seq 50); do [ -n "$(line housekeeping)" ] && break; sleep 2; done
  hk=$(line housekeeping)
  [ -n "$hk" ] && ok "housekeeping: $(python3 -I -c 'import json,sys; d=json.loads(sys.argv[1]); print("changed", ",".join(d.get("changed") or []) or "nothing", "sse", d.get("sse"))' "$hk")" \
    || bad "no housekeeping pass within 100 s"
  read -r nerr errs < <(levels ERROR)
  [ "$nerr" = 0 ] && ok "ERROR lines still 0" || bad "ERROR lines $nerr: $errs"
else
  echo "skipped: a check already failed"
fi

[ "$failed" = 0 ] && echo "check-go.sh: all passed" || echo "check-go.sh: FAILED"
exit "$failed"
