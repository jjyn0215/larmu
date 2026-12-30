#!/usr/bin/env bash
# cutover-go.sh <ID>: switches the production server from Kotlin to Go (G8, docs/server-go-plan.md 4.3, deploy/README "Go 서버
# 전환 런북"). Run on the VM inside screen (or tmux), after prepare-go.sh <ID>, from the release:
#   ~/letsalarm/releases/<ID>/deploy/release/cutover-go.sh <ID>
#   1. guards: in screen/tmux, outside 05:00–10:00 KST (alarms), current and the running server as prepare-go.sh left them
#   2. a manual dump by the backup container's own script (pg_dump, pg_restore --list), then its sha256 checked here
#   3. `run --rm --no-deps migrate` (Flyway CLI): must end "No migration necessary" with flyway_schema_history unchanged; if
#      not, it stops here and the Kotlin server keeps running
#   4. `up -d --no-build --no-deps --wait server`: the Go server replaces the Kotlin one (only that container)
#   5. check-go.sh: the container, its logs (tzdb, schema, Firebase, no ERROR, a housekeeping pass), the worker's queue,
#      memory and the public API and web
#   6. all passed: current -> this release. Any failure from step 4 on (or a Ctrl-C/HUP/TERM there): rollback-go.sh to the
#      previous (Kotlin) release at once, and current stays where it was.
# Output also in ~/letsalarm/records/<ID>-cutover.txt. Prints no secret. Do not press Ctrl-C during a rollback (the docker CLI
# takes the signal and may stop it half done). CUTOVER_ANY_TIME=1, CUTOVER_WAIT_TIMEOUT and LARMU_BASE are for the CI trial only.
set -euo pipefail
umask 077

ID=${1:?usage: cutover-go.sh <ID>}
[[ $ID =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || { echo "the ID is a UTC time like 20261230T120000Z" >&2; exit 2; }
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
rel="$base/releases/$ID"
here="$rel/deploy/release"
statef="$base/records/$ID-go.state"
[ -f "$statef" ] || { echo "no $statef: run prepare-go.sh first" >&2; exit 2; }
st() { sed -n "s/^$1=//p" "$statef"; }
prev=$(st prev)
tag=$(st tag)
id=$(st id)
[ -n "$prev" ] && [ -n "$tag" ] && [ -n "$id" ] || { echo "$statef is incomplete" >&2; exit 2; }
dcf() { local f=$1; shift; docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$f" "$@"; }
pg() { docker exec letsalarm-postgres-1 sh -c 'psql -XAtq -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$1"' sh "$1"; }
flyway_state() {
  local rows
  rows=$(pg "SELECT installed_rank, coalesce(version, ''), checksum, success FROM flyway_schema_history ORDER BY installed_rank")
  echo "$(printf '%s\n' "$rows" | wc -l):$(printf '%s\n' "$rows" | sha256sum | cut -c1-16)"
}

phase=guard
# The log's last lines first: the tee (a process substitution) is waited for before any exit.
close_log() { if [ -n "${tee_pid-}" ]; then exec >&- 2>&-; wait "$tee_pid" 2>/dev/null || true; tee_pid=; fi; }
# Every way out but the end goes through finish: a failed check, an unexpected command failure (set -e) and a signal. From
# the `up` on (phase switch) it rolls back to the Kotlin release before exiting.
finish() {
  local rc=$1 why=$2 was=$phase
  trap '' INT TERM HUP
  phase=failed
  echo "FAILED ($was): $why"
  if [ "$was" = switch ]; then
    echo "## rollback to $prev (Kotlin)"
    if bash "$here/rollback-go.sh" "$prev"; then
      echo "ROLLED BACK: the Kotlin server of $prev runs again; current is $(basename "$(readlink -f "$base/current")")"
    else
      echo "ROLLBACK FAILED: act now (deploy/README \"Go 서버 전환 런북\", 롤백 실패)"
      close_log
      exit 3
    fi
  else
    echo "nothing switched: the Kotlin server keeps running"
  fi
  close_log
  exit "$rc"
}
trap 'finish 130 interrupted' INT
trap 'finish 143 terminated' TERM
trap 'finish 129 hangup' HUP
trap 'rc=$?; case $phase in done | failed) ;; *) finish "$rc" "stopped unexpectedly (status $rc)" ;; esac; close_log' EXIT
exec > >(trap '' INT TERM HUP; exec tee -a "$base/records/$ID-cutover.txt") 2>&1
tee_pid=$!

echo "## $(date -u +%FT%TZ) cutover $ID: $prev (Kotlin) -> $tag"
[ -n "${STY:-}${TMUX:-}" ] || finish 2 "run inside screen or tmux (an ssh drop must not stop it halfway)"
hour=$(TZ=Asia/Seoul date +%H)
if [ "${CUTOVER_ANY_TIME:-}" != 1 ] && [ "$hour" -ge 5 ] && [ "$hour" -lt 10 ]; then
  finish 2 "05:00-10:00 KST is when alarms ring; wait until 10:00 KST"
fi
[ "$(readlink -f "$base/current")" = "$base/releases/$prev" ] || finish 2 "current is no longer $prev"
running=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.config-hash"}}' letsalarm-server-1)
[ "$running" = "$(st kotlin_hash)" ] || finish 2 "the running server changed since prepare-go.sh"
[ "$(grep -c "^SERVER_GO_IMAGE=$tag\$" "$base/.env")" = 1 ] || finish 2 ".env has no SERVER_GO_IMAGE=$tag"
[ "$(docker image inspect -f '{{.Id}}' "$tag")" = "$id" ] || finish 2 "$tag is not ${id:7:12} any more"
bash "$here/snap.sh" before > "$base/records/$ID-snap-before.txt" 2>&1 || true

phase=dump
echo "## dump"
out=$(docker exec letsalarm-backup-1 /bin/sh /scripts/backup-once.sh 2>&1) || { echo "$out"; finish 1 "the manual dump failed"; }
echo "$out"
dump=$(printf '%s\n' "$out" | sed -n 's/^Backup complete: //p')
[[ $dump =~ ^alarm-[0-9]{8}T[0-9]{6}-[0-9]+\.dump$ ]] || finish 1 "no dump name in the backup's output"
backups=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/backups"}}{{.Source}}{{end}}{{end}}' letsalarm-backup-1)
(cd "$backups" && sha256sum -c "$dump.sha256") || finish 1 "the dump's sha256 does not match"
echo "dump $dump $(stat -c '%s B %a' "$backups/$dump") (pg_restore --list passed in the backup container)"

phase=migrate
echo "## migrate (Flyway CLI)"
before=$(flyway_state)
[ "$before" = "$(st flyway)" ] || finish 1 "flyway_schema_history changed since prepare-go.sh"
if ! out=$(dcf "$rel/deploy/compose.oracle.yaml" run --rm --no-deps -T migrate 2>&1); then
  echo "$out"
  finish 1 "flyway migrate failed"
fi
grep -vE '^\s*$' <<< "$out" | tail -8 || true
grep -q 'No migration necessary' <<< "$out" || finish 1 "flyway did not end with \"No migration necessary\""
! grep -q 'Successfully applied' <<< "$out" || finish 1 "flyway applied a migration"
after=$(flyway_state)
[ "$after" = "$before" ] || finish 1 "flyway_schema_history changed ($before -> $after)"
echo "flyway history unchanged: $after"

phase=switch
echo "## up server (Go)"
since=$(date -u +%FT%TZ)
t0=$(date +%s)
dcf "$rel/deploy/compose.oracle.yaml" up -d --no-build --no-deps --wait --wait-timeout "${CUTOVER_WAIT_TIMEOUT:-180}" server \
  || finish 1 "the Go server did not become healthy"
echo "healthy $(($(date +%s) - t0))s after up"
bash "$here/check-go.sh" "$ID" "$since" || finish 1 "check-go.sh failed"

phase=done
ln -sfn "$rel" "$base/current.new" && mv -T "$base/current.new" "$base/current"
echo "current -> $(readlink "$base/current")"
bash "$here/snap.sh" after > "$base/records/$ID-snap-after.txt" 2>&1 || true
echo "rollback when needed: $here/rollback-go.sh $prev"
echo "cutover-go.sh finished: the Go server runs ($tag); the device checks are next (deploy/README)"
