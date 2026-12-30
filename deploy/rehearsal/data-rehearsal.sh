#!/usr/bin/env bash
# G8 production data rehearsal (docs/server-go-plan.md 4.2 2·3·4·5·6, deploy/README "G8 운영 데이터 리허설").
# Runs on oracle-test3 as the deploy user, from the directory deploy/rehearsal/send-go-image.sh unpacked:
#   ./data-rehearsal.sh <go image tag> <go image id>     the rehearsal (about 10 minutes)
#   ./data-rehearsal.sh --cleanup                        remove what an interrupted run left (containers, database, work dirs)
#
# What it does, in order (each step prints counts and verdicts only; no secret, token, user value or zone of a person):
#   1. preflight: our project's containers, the two images, free memory and disk, nothing left from a previous run; records
#      the production containers (ID, start, restarts) and the production database's Flyway history to compare at the end
#   2. restore: the newest daily dump (sha256 checked inside the backup container) into a new database alarm_rehearsal in
#      our postgres container, piped from the backup container (no copy of the dump on the host); Flyway V13 checked
#   3. 4.2 4: the distinct stored zone names, judged by the Go image's check-zone-names (its own zoneinfo.zip)
#   4. 4.2 5: SNOOZED own states without a snooze end
#   5. 4.2 2: Kotlin (the image production runs) and Go as one-off containers on alarm_rehearsal, no published port, push and
#      worker off, dev-insecure sign-in in the copy only; compare_reads.py compares their reads for every active user
#   6. 4.2 3: memory of the two rehearsal servers after the reads, and of the production server (read only)
#   7. 4.2 6: the Go image with DEPLOY_ENV=production and the worker on, on alarm_rehearsal, until housekeeping has run twice
#   8. the Firebase credential's JSON `type` (only that value) from firebase.env
#   9. cleanup (also on failure, Ctrl-C, kill or a dropped ssh: INT, TERM, HUP; do not press Ctrl-C while it runs): the
#      containers, alarm_rehearsal, the work dir; then checks they are gone (a failed check counts as left) and that the
#      production containers and the production database's Flyway history did not change
#
# Production is never written: the production server, its database `alarm` and the compose project are only read (docker
# inspect/stats, SELECT). Containers are started with `docker run` and a label, not `docker compose run`, so compose never
# recreates a service and none of the production env (Firebase, FCM, the master key) reaches the rehearsal servers.
set -Eeuo pipefail
umask 077

here=$(cd "$(dirname "$0")" && pwd)
base=${REHEARSAL_BASE:-$HOME/letsalarm}
project=${REHEARSAL_PROJECT:-letsalarm}
network=${REHEARSAL_NETWORK:-${project}_default}
db=alarm_rehearsal
label=larmu.rehearsal=g8
window_days=${REHEARSAL_WINDOW_DAYS:-2}
housekeeping_wait=${REHEARSAL_HOUSEKEEPING_SECONDS:-200}
housekeeping_runs=${REHEARSAL_HOUSEKEEPING_RUNS:-2}  # 4.2 6: every minute, so two runs (the CI trial waits for one)
min_mem_kib=$((3 * 1024 * 1024))
# CPU: the VM is shared and our app's limits already add up to 1.35 of its 2 cores (deploy/README "검증·자원 예산"), so the
# rehearsal servers get 0.5 together; the memory limits are production's (Kotlin 2g with its JAVA_OPTS, Go 512m, S9).
kotlin_cpus=0.3
go_cpus=0.2
min_disk_kib=$((${REHEARSAL_MIN_DISK_GIB:-5} * 1024 * 1024))

say() { printf '%s %s\n' "$(date -u +%H:%M:%S)" "$*"; }
die() { say "STOP: $*" >&2; exit 1; }

# env_get KEY FILE: the last KEY=value of an env file, without running it (quotes around the value are removed). Never printed.
env_get() {
  local v
  v=$(sed -n "s/^$1=//p" "$2" | tail -n 1)
  v=${v%$'\r'}
  case $v in \"*\") v=${v#\"}; v=${v%\"} ;; \'*\') v=${v#\'}; v=${v%\'} ;; esac
  printf '%s' "$v"
}

# service_container NAME: the one running container of our compose project's service.
service_container() {
  local ids
  ids=$(docker ps -q --filter "label=com.docker.compose.project=$project" --filter "label=com.docker.compose.service=$1")
  [ "$(printf '%s\n' "$ids" | grep -c .)" = 1 ] || die "expected one running $project $1 container"
  printf '%s' "$ids"
}

psql_q() { # psql_q DATABASE SQL: one value per line, unaligned, from our postgres container (local socket)
  docker exec "$pg" psql -XAt -v ON_ERROR_STOP=1 -U "$db_user" -d "$1" -c "$2" </dev/null
}

[ "${1-}" = --cleanup ] && mode=cleanup || mode=run
if [ "$mode" = run ]; then
  [ $# = 2 ] || die "usage: $0 <go image tag> <go image id> | $0 --cleanup"
  go_image=$1 go_image_id=$2
  [[ $go_image =~ ^letsalarm-server-go:[0-9a-f]{12}$ ]] || die "the Go image tag must be letsalarm-server-go:<12 hex>"
  [[ $go_image_id =~ ^sha256:[0-9a-f]{64}$ ]] || die "the Go image ID must be sha256:<64 hex>"
fi

env_file=$base/.env
[ -r "$env_file" ] || die "$env_file is not readable"
db_user=$(env_get DB_USER "$env_file"); db_user=${db_user:-alarm}
db_name=$(env_get DB_NAME "$env_file"); db_name=${db_name:-alarm}
[[ $db_user =~ ^[a-z_][a-z0-9_]{0,40}$ ]] || die "DB_USER in .env is not a plain role name"
[ "$db_name" != "$db" ] || die "the production database is named $db: refusing"
# Compose interpolates `$` in an unquoted or double-quoted .env value (`$$` is one `$`); env_get reads it as written, so
# such a password would differ here. Stop before anything is made rather than fail to connect later (the value is not printed;
# --cleanup does not use it).
if [ "$mode" = run ]; then
  case $(sed -n 's/^DB_PASSWORD=//p' "$env_file" | tail -n 1) in
    \'*\') ;;
    *\$*) die "DB_PASSWORD in .env has a \$ that compose would interpolate and this script would not: not supported" ;;
  esac
fi
pg=$(service_container postgres)

work=
created_db=0

cleanup() {
  local rc=$? left=0
  # This function runs to its end: a second Ctrl-C (or the HUP of a dropped ssh) does not stop it, nor does a log pipe that
  # is gone (SIGPIPE would end bash at its first line). Its child processes inherit the ignored signals, but the docker CLI
  # takes SIGINT back (Go's signal.Notify), so a Ctrl-C now can still cut a `docker rm`, the `dropdb` or a check short:
  # deploy/README says not to press it during the cleanup, and a check that fails counts as left below.
  trap '' INT TERM HUP PIPE
  trap - EXIT
  set +e
  say "cleanup"
  local ids
  ids=$(docker ps -aq --filter "label=$label")
  [ -n "$ids" ] && docker rm -f $ids >/dev/null
  if [ "$created_db" = 1 ] || [ "$mode" = cleanup ]; then
    docker exec "$pg" dropdb --if-exists --force -U "$db_user" "$db" </dev/null
  fi
  [ -n "$work" ] && rm -rf -- "$work"
  [ "$mode" = cleanup ] && find "$base" -maxdepth 1 -type d -name 'rehearsal-work.*' -user "$(id -u)" -exec rm -rf -- {} +
  # checks: nothing of ours left (a check that fails, e.g. cut short, is not an empty answer: it counts as left)
  local found
  if ! found=$(docker ps -aq --filter "label=$label") || [ -n "$found" ]; then
    say "LEFT: rehearsal containers (or the check failed)"; left=1
  fi
  if ! found=$(psql_q postgres "SELECT 1 FROM pg_database WHERE datname = '$db'") || [ -n "$found" ]; then
    say "LEFT: database $db (or the check failed)"; left=1
  fi
  if ! found=$(find "$base" -maxdepth 1 -type d -name 'rehearsal-work.*') || [ -n "$found" ]; then
    say "LEFT: work dir (or the check failed)"; left=1
  fi
  [ "$left" = 0 ] && say "cleanup check: no rehearsal container, no database $db, no work dir"
  # checks: production untouched (a cut command changes the record, so it shows as CHANGED)
  if [ -n "${prod_before-}" ]; then
    local after
    after=$(production_state)
    if [ "$after" = "$prod_before" ]; then
      say "production check: containers (ID, start, restarts) and the $db_name Flyway history unchanged"
    else
      say "production check: CHANGED"; diff <(printf '%s\n' "$prod_before") <(printf '%s\n' "$after"); left=1
    fi
  fi
  [ "$left" = 0 ] || rc=1
  if [ -n "${tee_pid-}" ]; then exec >&- 2>&-; wait "$tee_pid" 2>/dev/null; fi  # the log's last lines first
  exit "$rc"
}

# production_state: what must not change, one line per item (no env, no value).
production_state() {
  local c
  for c in $(docker ps -aq --filter "label=com.docker.compose.project=$project" | sort); do
    docker inspect -f '{{.Name}} {{.Id}} {{.State.StartedAt}} {{.RestartCount}} {{.State.Status}}' "$c"
  done
  printf 'flyway %s\n' "$(psql_q "$db_name" "SELECT count(*) || ' ' || coalesce(max(installed_rank), 0) || ' ' || coalesce(max(version), '') FROM flyway_schema_history")"
}

if [ "$mode" = cleanup ]; then
  trap cleanup EXIT
  exit 0
fi

log_dir=$base/rehearsal
mkdir -p "$log_dir"
log=$log_dir/$(date -u +%Y%m%dT%H%M%SZ)-g8-rehearsal.log
# The tee is in this process group: without ignoring them it would die of the Ctrl-C (or HUP) first, and cleanup would
# write into a closed pipe. It ends when this script closes its output (cleanup).
exec > >(trap '' INT TERM HUP; exec tee -a "$log") 2>&1
tee_pid=$!
say "G8 data rehearsal; log $log"

# ---------------------------------------------------------------- 1. preflight
say "1. preflight"
command -v python3 >/dev/null || die "python3 is required"
[ -r "$here/compare_reads.py" ] || die "compare_reads.py is not next to this script"
[ -n "$(docker ps -aq --filter "label=$label")" ] && die "rehearsal containers are left from a run: $0 --cleanup"
[ -n "$(psql_q postgres "SELECT 1 FROM pg_database WHERE datname = '$db'")" ] && die "database $db exists: $0 --cleanup"
server=$(service_container server)
backup=$(service_container backup)
docker network inspect "$network" >/dev/null 2>&1 || die "network $network not found"
kotlin_image=$(docker inspect -f '{{.Image}}' "$server")
say "kotlin image: the production server's ($(docker inspect -f '{{.Config.Image}}' "$server"), ${kotlin_image:7:12})"
[ "$(docker image inspect -f '{{.Id}}' "$go_image" 2>/dev/null)" = "$go_image_id" ] || die "$go_image is not loaded with ID $go_image_id"
host_arch=$(docker info -f '{{.Architecture}}')
case $host_arch in aarch64) host_arch=arm64 ;; x86_64) host_arch=amd64 ;; esac
[ "$(docker image inspect -f '{{.Architecture}}' "$go_image")" = "$host_arch" ] || die "$go_image is not $host_arch"
say "go image: $go_image (${go_image_id:7:12}, $host_arch)"
mem_kib=$(awk '/^MemAvailable:/ {print $2}' /proc/meminfo)
[ "$mem_kib" -ge "$min_mem_kib" ] || die "MemAvailable $((mem_kib / 1024)) MiB is under 3 GiB"
disk_kib=$(df -Pk "$(docker info -f '{{.DockerRootDir}}')" 2>/dev/null | awk 'NR == 2 {print $4}' || true)
[ -n "$disk_kib" ] || disk_kib=$(df -Pk / | awk 'NR == 2 {print $4}')
[ "$disk_kib" -ge "$min_disk_kib" ] || die "free disk $((disk_kib / 1024)) MiB is under $((min_disk_kib / 1048576)) GiB"
say "free: memory $((mem_kib / 1024)) MiB, disk $((disk_kib / 1024)) MiB"
prod_before=$(production_state)
say "production: $(printf '%s\n' "$prod_before" | grep -vc '^flyway') containers recorded, Flyway history recorded"
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
trap 'exit 129' HUP

# ---------------------------------------------------------------- 2. restore
say "2. restore"
dump=$(docker exec "$backup" sh -c 'cd /backups && ls -1 alarm-*.dump 2>/dev/null | sort | tail -n 1' </dev/null)
[[ $dump =~ ^alarm-[0-9]{8}T[0-9]{6}-[0-9]+\.dump$ ]] || die "no daily dump found in the backup container"
docker exec "$backup" sh -c 'cd /backups && sha256sum -c "$1.sha256" >/dev/null' sh "$dump" </dev/null || die "$dump: sha256 mismatch"
dump_bytes=$(docker exec "$backup" sh -c 'wc -c < "/backups/$1"' sh "$dump" </dev/null | tr -d ' ')
say "dump $dump ($((dump_bytes / 1024)) KiB), sha256 ok"
[ "$disk_kib" -ge $((dump_bytes / 1024 * 20)) ] || die "free disk is under 20 times the dump"
created_db=1
docker exec "$pg" createdb -U "$db_user" "$db" </dev/null
docker exec "$backup" cat "/backups/$dump" </dev/null \
  | docker exec -i "$pg" pg_restore -U "$db_user" -d "$db" --no-owner --no-acl --exit-on-error
[ "$(psql_q "$db" "SELECT count(*) FROM flyway_schema_history WHERE version = '13' AND success")" = 1 ] || die "the copy is not at V13"
[ "$(psql_q "$db" "SELECT count(*) FROM flyway_schema_history WHERE NOT success")" = 0 ] || die "the copy has a failed migration"
say "restored into $db: Flyway V13"
psql_q "$db" "SELECT 'users ' || deletion_status || ' ' || count(*) FROM users GROUP BY deletion_status ORDER BY 1" | sed 's/^/  /'
psql_q "$db" "SELECT 'alarms live ' || count(*) FILTER (WHERE deleted_at IS NULL) || ', deleted ' || count(*) FILTER (WHERE deleted_at IS NOT NULL) FROM alarms" | sed 's/^/  /'
for t in alarm_versions groups memberships devices occurrences member_states outbox sync_events; do
  if [ -n "$(psql_q "$db" "SELECT to_regclass('public.$t')")" ]; then
    printf '  %s %s\n' "$t" "$(psql_q "$db" "SELECT count(*) FROM $t")"
  fi
done

# ---------------------------------------------------------------- 3. stored zone names (4.2 4)
say "3. stored zone names (4.2 4)"
zones=$(psql_q "$db" "
  SELECT 'user', display_zone_id, count(*) FROM users GROUP BY 2
  UNION ALL SELECT 'live alarm', v.zone_id, count(*) FROM alarms a JOIN alarm_versions v ON v.alarm_id = a.id AND v.version = a.schedule_version
    WHERE a.deleted_at IS NULL GROUP BY 2
  UNION ALL SELECT 'any version', zone_id, count(*) FROM alarm_versions GROUP BY 2" | tr '|' '\t')
verdicts=$(printf '%s\n' "$zones" | cut -f2 | sort -u | grep -v '^$' \
  | docker run --rm -i --network none --label "$label" "$go_image" check-zone-names) || die "check-zone-names failed"
say "judged by $go_image check-zone-names ($(printf '%s\n' "$verdicts" | grep -c .) distinct names)"
python3 -I - "$zones" "$verdicts" <<'EOF'
import sys
rows = [l.split('\t') for l in sys.argv[1].splitlines() if l]
verdict = dict(reversed(l.split('\t', 1)) for l in sys.argv[2].splitlines() if l)
for source in ('user', 'live alarm', 'any version'):
    mine = [(z, int(n)) for s, z, n in rows if s == source]
    tally = {}
    for z, n in mine:
        tally[verdict.get(z, 'missing')] = tally.get(verdict.get(z, 'missing'), 0) + n
    print(f'  {source}: {len(mine)} names, rows by verdict ' + ', '.join(f'{k} {v}' for k, v in sorted(tally.items())))
    for z, n in sorted(mine):
        if verdict.get(z) != 'ok':
            print(f'    {verdict.get(z, "missing")}: {z!r} x{n}')
EOF

# ---------------------------------------------------------------- 4. SNOOZED without an end (4.2 5)
say "4. SNOOZED own states without a snooze end (4.2 5)"
say "  rows: $(psql_q "$db" "SELECT count(*) FROM member_states WHERE own_kind = 'SNOOZED' AND own_snooze_until IS NULL")"

# ---------------------------------------------------------------- 5. read comparison (4.2 2)
say "5. read comparison (4.2 2)"
work=$(mktemp -d "$base/rehearsal-work.XXXXXX")
key=$(python3 -I -c 'import base64, secrets; print(base64.b64encode(secrets.token_bytes(32)).decode())')
{
  printf 'DB_USER=%s\n' "$db_user"
  printf 'DB_PASSWORD=%s\n' "$(env_get DB_PASSWORD "$env_file")"
  printf 'JDBC_URL=jdbc:postgresql://postgres:5432/%s\n' "$db"
  printf 'APP_MASTER_KEY=%s\n' "$key"
  printf 'PUSH_SENDER=disabled\nSERVER_HOST=0.0.0.0\nSERVER_PORT=8080\nWEB_ORIGINS=https://rehearsal.invalid\n'
} > "$work/server.env"
unset key
[ -n "$(sed -n 's/^DB_PASSWORD=//p' "$work/server.env")" ] || die "DB_PASSWORD is empty in .env"

# run_server NAME IMAGE ARGS...: a one-off server on our network, labelled, no published port.
run_server() {
  local name=$1 image=$2; shift 2
  docker run -d --name "letsalarm-rehearsal-$name" --label "$label" --network "$network" --env-file "$work/server.env" \
    --restart no --log-driver json-file --log-opt max-size=10m --log-opt max-file=2 "$@" "$image" >/dev/null
}
# log_problems CONTAINER: the Go server's WARN and ERROR messages (the fixed msg field only), counted.
log_problems() {
  docker logs "$1" 2>&1 | grep -E '"level":"(ERROR|WARN)"' | grep -o '"msg":"[^"]*"' | sort | uniq -c \
    | sed 's/^ */    warn or error x/' || true
}
address() { docker inspect -f "{{(index .NetworkSettings.Networks \"$network\").IPAddress}}" "letsalarm-rehearsal-$1"; }
wait_ready() { # wait_ready NAME: GET /api/health/ready answers 200 within 300 s
  local url="http://$(address "$1"):8080/api/health/ready"
  python3 -I - "$url" "$1" <<'EOF' || die "$1 did not become ready"
import sys, time, urllib.request
for _ in range(300):
    try:
        with urllib.request.urlopen(sys.argv[1], timeout=2) as r:
            if r.status == 200:
                sys.exit(0)
    except Exception:
        pass
    time.sleep(1)
sys.exit(1)
EOF
}

run_server kotlin "$kotlin_image" -e DEPLOY_ENV=rehearsal -e AUTH_VERIFIER=dev-insecure -e WORKER_ENABLED=false \
  -e 'JAVA_OPTS=-Xmx1280m -XX:MaxDirectMemorySize=192m' --memory 2g --cpus "$kotlin_cpus"
run_server go "$go_image" -e DEPLOY_ENV=rehearsal -e AUTH_VERIFIER=dev-insecure -e WORKER_ENABLED=false \
  -e GOMEMLIMIT=400MiB --memory 512m --cpus "$go_cpus"
wait_ready kotlin
wait_ready go
say "both servers ready (kotlin $(address kotlin), go $(address go), no published port)"
docker logs letsalarm-rehearsal-go 2>&1 | grep -E '"msg":"(tzdb|database schema)"' | sed 's/^/  go: /' || die "the Go server did not log its tzdb"
from=$(date -u +%Y-%m-%dT%H:%M:00Z)
to=$(date -u -d "+$window_days days" +%Y-%m-%dT%H:%M:00Z)
set +e
psql_q "$db" "SELECT row_number() OVER (ORDER BY id) || E'\t' || auth_subject FROM users WHERE deletion_status = 'ACTIVE'" \
  | python3 -I "$here/compare_reads.py" --kotlin "http://$(address kotlin):8080" --go "http://$(address go):8080" \
      --from "$from" --to "$to" --rounds 2
compared=$?
set -e
say "read comparison exit $compared (0 all agree, 1 some differ, 2 could not run); plan window $from .. $to"
say "  kotlin log: $(docker logs letsalarm-rehearsal-kotlin 2>&1 | grep -cE '^ERROR| ERROR |Exception') error lines"
say "  go log: $(docker logs letsalarm-rehearsal-go 2>&1 | grep -c '"level":"ERROR"') error lines"
log_problems letsalarm-rehearsal-go

# ---------------------------------------------------------------- 6. memory (4.2 3)
say "6. memory (4.2 3)"
peak() { # the container's cgroup v2 memory.peak in MiB, or n/a
  local id f
  id=$(docker inspect -f '{{.Id}}' "$1")
  for f in "/sys/fs/cgroup/system.slice/docker-$id.scope/memory.peak" "/sys/fs/cgroup/docker/$id/memory.peak"; do
    [ -r "$f" ] && { echo "$(( $(cat "$f") / 1048576 )) MiB"; return; }
  done
  echo n/a
}
for c in letsalarm-rehearsal-kotlin letsalarm-rehearsal-go "$server"; do
  printf '  %s: now %s, peak %s\n' "$(docker inspect -f '{{.Name}}' "$c" | tr -d /)" \
    "$(docker stats --no-stream --format '{{.MemUsage}} cpu {{.CPUPerc}}' "$c")" "$(peak "$c")"
done
docker rm -f letsalarm-rehearsal-kotlin letsalarm-rehearsal-go >/dev/null

# ---------------------------------------------------------------- 7. housekeeping on the production path (4.2 6)
say "7. housekeeping (4.2 6): the Go image, DEPLOY_ENV=production, worker on, on $db"
run_server housekeeping "$go_image" -e DEPLOY_ENV=production -e AUTH_VERIFIER=disabled -e WORKER_ENABLED=true \
  -e REVOCATION_JOURNAL_DIR=/journal --tmpfs /journal:rw,size=64m,mode=0700,uid=10001,gid=10001 \
  -e GOMEMLIMIT=400MiB --memory 512m --cpus "$go_cpus"
runs=0
for _ in $(seq "$housekeeping_wait"); do
  runs=$(docker logs letsalarm-rehearsal-housekeeping 2>&1 | grep -c '"msg":"housekeeping"' || true)
  [ "$runs" -ge "$housekeeping_runs" ] && break
  [ "$(docker inspect -f '{{.State.Running}}' letsalarm-rehearsal-housekeeping)" = true ] || break
  sleep 1
done
docker logs letsalarm-rehearsal-housekeeping 2>&1 | grep -E '"msg":"(tzdb|database schema|housekeeping|housekeeping failed)"' \
  | sed 's/^/  go: /' || true
log_problems letsalarm-rehearsal-housekeeping
failed=$(docker logs letsalarm-rehearsal-housekeeping 2>&1 \
  | grep -cE '"level":"ERROR"|"msg":"(housekeeping failed|delivery pass failed|LISTEN connection lost, reconnecting)"' || true)
say "  housekeeping runs $runs (want $housekeeping_runs), error lines $failed (want 0), peak $(peak letsalarm-rehearsal-housekeeping)"
[ "$runs" -ge "$housekeeping_runs" ] && [ "$failed" = 0 ] || housekeeping_bad=1
docker rm -f letsalarm-rehearsal-housekeeping >/dev/null

# ---------------------------------------------------------------- 8. Firebase credential type
say "8. Firebase credential type"
fb=$base/firebase.env
if [ -r "$fb" ]; then
  env_get FIREBASE_CREDENTIALS_B64 "$fb" | python3 -I -c '
import base64, json, re, sys
raw = sys.stdin.read().strip()
if not raw:
    print("  FIREBASE_CREDENTIALS_B64: empty"); sys.exit()
try:
    doc = json.loads(base64.b64decode(raw, validate=True))
except Exception:
    print("  FIREBASE_CREDENTIALS_B64: not base64 JSON"); sys.exit()
t = doc.get("type") if isinstance(doc, dict) else None
shown = t if isinstance(t, str) and re.fullmatch(r"[a-z_]{1,40}", t) else "<not a plain word>"
print("  type=" + shown + "; fields present: " + ", ".join(k for k in ("project_id", "private_key", "client_email", "token_uri") if isinstance(doc, dict) and k in doc))
'
else
  say "  $fb not found"
fi

say "done; cleanup follows"
[ "$compared" = 0 ] && [ "${housekeeping_bad-0}" = 0 ] || exit 1
