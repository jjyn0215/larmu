#!/usr/bin/env bash
# CI trial of the G8 switch scripts (deploy/release/*-go.sh, deploy/README "Go 서버 전환 런북") on a stand-in for the VM, run by
# the amd64 image job after the Go smoke: .github/ci/cutover-trial.sh <go image> <kotlin image>
#   - a base dir laid out like ~/letsalarm (.env with a fresh DB password and master key, firebase.env with Firebase off, backups,
#     records) and a "previous release" whose compose is compose.oracle.kotlin.yaml and whose server/lib is the Kotlin image's
#     jars; postgres, the Kotlin server (it migrates to V13, as in production) and backup started from it as on the VM
#     (project letsalarm, service-scoped --no-deps; no caddy, whose port is the VM's Tailscale address)
#   - the switch: make-go-release.sh --local, prepare-go.sh (release checks, .env, hashes, dry-run, check-go.sh --before against
#     the Kotlin server, Flyway info/validate),
#     cutover-go.sh (dump, migrate "No migration necessary", up, check-go.sh against the server container): current moves,
#     the Go image runs, flyway_schema_history is unchanged
#   - rollback-go.sh to the previous release: the Kotlin server runs again from its compose, current moves back
#   - two failed switches, each rolled back by cutover-go.sh itself to the Kotlin server with current unchanged: an image that
#     never becomes healthy (the up fails) and a healthy one whose checks fail (an unreachable public URL)
#   - a prepare whose checks before the switch fail on the Kotlin server (that URL): it stops without a state file, and
#     cutover-go.sh then refuses to start
# Nothing is published on the host; everything it made is removed at the end.
set -Eeuo pipefail

go_image=${1:?usage: cutover-trial.sh <go image> <kotlin image>}
kotlin_image=${2:?usage: cutover-trial.sh <go image> <kotlin image>}
here=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d)
base="$work/letsalarm"
export LARMU_BASE="$base"
tag="letsalarm-server-go:$(printf '%s' "${GITHUB_SHA:-000000000000}" | cut -c1-12)"
badtag=letsalarm-server-go:badbadbadbad
P=20261221T042002Z
tzdb=$(sed -n 's/^const zoneNamesTzdb = "\(.*\)"$/\1/p' "$here/server-go/internal/domain/zonenames.go")
prev="$base/releases/$P"

fail() { echo "cutover trial: $*" >&2; exit 1; }
cleanup() {
  set +e
  docker rm -fv $(docker ps -aq --filter label=com.docker.compose.project=letsalarm) >/dev/null 2>&1
  docker volume rm $(docker volume ls -q --filter label=com.docker.compose.project=letsalarm) >/dev/null 2>&1
  docker network rm letsalarm_default >/dev/null 2>&1
  docker rmi "$badtag" >/dev/null 2>&1
  [ "$tag" = "$go_image" ] || docker rmi "$tag" >/dev/null 2>&1
  rm -rf "$work"
}
trap cleanup EXIT

docker tag "$go_image" "$tag"
id=$(docker image inspect -f '{{.Id}}' "$tag")
mkdir -p "$base/releases" "$base/records" "$base/backups"
chmod 700 "$base" "$base/backups"
{
  echo "SERVER_IMAGE=$kotlin_image"
  echo "CADDY_PORT=8088"
  echo "DB_NAME=alarm"
  echo "DB_USER=alarm"
  echo "DB_PASSWORD=$(python3 -I -c 'import secrets; print(secrets.token_hex(16))')"
  echo "APP_MASTER_KEY=$(python3 -I -c 'import base64, os; print(base64.b64encode(os.urandom(32)).decode())')"
  echo "JDBC_URL=jdbc:postgresql://postgres:5432/alarm"
  echo "BACKUP_DIR=$base/backups"
  echo "BACKUP_UID=$(id -u)"
  echo "BACKUP_GID=$(id -g)"
  echo "WEB_ORIGINS=https://larmu.app"
  echo "WEB_COOKIE_SECURE=true"
  echo "LARMU_FIREBASE_AUTH_DOMAIN=larmu.app"
  echo "LARMU_FIREBASE_AUTH_UPSTREAM=example.firebaseapp.com"
} > "$base/.env"
printf 'AUTH_VERIFIER=disabled\nPUSH_SENDER=disabled\n' > "$base/firebase.env"
chmod 600 "$base/.env" "$base/firebase.env"

# The previous release, as the VM's: the Kotlin compose, the unchanged deploy files, a web build, the Kotlin jars.
mkdir -p "$prev/deploy" "$prev/web/dist" "$prev/server"
cp "$here/deploy/compose.oracle.kotlin.yaml" "$prev/deploy/compose.oracle.yaml"
cp -r "$here/deploy/Caddyfile" "$here/deploy/backup" "$prev/deploy/"
mkdir -p "$prev/deploy/linux-repo" && cp -r "$here/deploy/linux-repo/empty" "$prev/deploy/linux-repo/"
printf '<!doctype html><div id="root"></div>\n' > "$prev/web/dist/app.html"
cid=$(docker create "$kotlin_image")
docker cp "$cid:/app/lib" "$prev/server/lib"
docker rm "$cid" >/dev/null
ln -s "$prev" "$base/current"
dk() { docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$prev/deploy/compose.oracle.yaml" "$@"; }
dk up -d --no-build --no-deps --wait postgres
dk up -d --no-build --no-deps --wait --wait-timeout 300 server
dk up -d --no-build --no-deps backup
for _ in $(seq 60); do ls "$base/backups"/alarm-*.dump >/dev/null 2>&1 && break; sleep 2; done
ls "$base/backups"/alarm-*.dump >/dev/null 2>&1 || fail "the backup container made no first dump"
pg() { docker exec letsalarm-postgres-1 sh -c 'psql -XAtq -U alarm -d alarm -c "$1"' sh "$1"; }
history() { pg "SELECT installed_rank, coalesce(version, ''), checksum, success FROM flyway_schema_history ORDER BY installed_rank" | sha256sum; }
h0=$(history)
[ "$(pg "SELECT max(version::int) FROM flyway_schema_history WHERE success")" = 13 ] || fail "the Kotlin server did not migrate to V13"
server_image() { docker inspect -f '{{.Config.Image}} {{with index .State "Health"}}{{index . "Status"}}{{end}}' letsalarm-server-1; }
current() { basename "$(readlink -f "$base/current")"; }
expect() { grep -qF -- "$2" "$1" || { cat "$1"; fail "$(basename "$1"): no \"$2\""; }; }

mkrel() { "$here/deploy/release/make-go-release.sh" "$1" --local "$base" > "$work/$1-make.txt" 2>&1 || { cat "$work/$1-make.txt"; fail "make-go-release $1"; }; }
prepare() {  # prepare <ID> <tag> <id> [public urls]: prepare-go.sh; rc in $rc, output in $work/<ID>-prepare.txt
  rc=0
  CUTOVER_PUBLIC_URLS=${4:-@server} "$base/records/$1-prepare-go.sh" "$1" "$2" "$3" > "$work/$1-prepare.txt" 2>&1 || rc=$?
}
release() {  # release <ID> <tag> <id>: make-go-release --local, then prepare-go.sh, which must pass
  mkrel "$1"
  prepare "$@"
  [ "$rc" = 0 ] || { cat "$work/$1-prepare.txt"; fail "prepare-go $1 ($rc)"; }
}
cutover() {  # cutover <ID> [public urls]: rc in $rc, output in $work/<ID>-cutover.txt
  rc=0
  STY=cutover-trial CUTOVER_ANY_TIME=1 CUTOVER_WAIT_TIMEOUT=60 CUTOVER_PUBLIC_URLS=${2:-@server} \
    "$base/releases/$1/deploy/release/cutover-go.sh" "$1" > "$work/$1-cutover.txt" 2>&1 || rc=$?
}

# 1. the switch
A=20261230T100000Z
echo "cutover trial: the stand-in runs at ${SECONDS}s"
release "$A" "$tag" "$id"
echo "cutover trial: prepare-go at ${SECONDS}s"
for want in "migrations: 12 files, byte for byte the running Kotlin jar's" "added SERVER_GO_IMAGE=$tag" \
  "server: running = compose.oracle.kotlin.yaml's" "caddy: same apart from the release path" \
  "server: changed depends_on, environment, healthcheck, image, mem_limit, pull_policy; environment +GOMEMLIMIT,ZONEINFO -JAVA_OPTS" \
  "dry-run: only letsalarm-server-1" "ok   image rule: $kotlin_image " "pairings/web from another origin 403 ORIGIN_DENIED" \
  "check-go.sh --before: all passed" "flyway info: 12 Success=12 (files 12)" "Successfully validated 12 migrations" \
  "auth=disabled push=disabled" "prepare-go.sh finished"; do
  expect "$work/$A-prepare.txt" "$want"
done
[ "$(grep -c '^SERVER_GO_IMAGE=' "$base/.env")" = 1 ] && [ -f "$base/.env.bak-$A" ] || fail ".env after prepare-go"
cutover "$A"
[ "$rc" = 0 ] || { cat "$work/$A-cutover.txt"; fail "the switch failed ($rc)"; }
for want in "Backup complete: alarm-" "No migration necessary" "flyway history unchanged" "ok   image $tag" \
  "ok   tzdb $tzdb zones" "ok   database schema 13" "ok   ERROR lines 0" "ok   housekeeping: changed" \
  "pairings/web from another origin 403 ORIGIN_DENIED" "check-go.sh: all passed" "cutover-go.sh finished"; do
  expect "$work/$A-cutover.txt" "$want"
done
[ "$(current)" = "$A" ] || fail "current is $(current) after the switch"
[ "$(server_image)" = "$tag healthy" ] || fail "the server is $(server_image) after the switch"
[ "$(history)" = "$h0" ] || fail "flyway_schema_history changed in the switch"
expect "$base/records/$A-cutover.txt" "cutover-go.sh finished"
echo "cutover trial: the switch ok at ${SECONDS}s ($(grep -m1 'healthy .*s after up' "$work/$A-cutover.txt"))"

# 2. the rollback by hand
"$base/releases/$A/deploy/release/rollback-go.sh" "$P" > "$work/rollback.txt" 2>&1 || { cat "$work/rollback.txt"; fail "rollback-go.sh"; }
expect "$work/rollback.txt" "rollback-go.sh finished"
[ "$(current)" = "$P" ] || fail "current is $(current) after the rollback"
[ "$(server_image)" = "$kotlin_image healthy" ] || fail "the server is $(server_image) after the rollback"
[ "$(history)" = "$h0" ] || fail "flyway_schema_history changed in the rollback"
echo "cutover trial: the rollback ok at ${SECONDS}s"

# 3. a switch whose up fails: rolled back by cutover-go.sh
printf 'FROM %s\nENTRYPOINT ["/app/server", "no-such-command"]\n' "$tag" | docker build -q -t "$badtag" - >/dev/null
B=20261230T110000Z
release "$B" "$badtag" "$(docker image inspect -f '{{.Id}}' "$badtag")"
cutover "$B"
[ "$rc" = 1 ] || { cat "$work/$B-cutover.txt"; fail "a switch with a broken image ended $rc, want 1"; }
expect "$work/$B-cutover.txt" "FAILED (switch): the Go server did not become healthy"
expect "$work/$B-cutover.txt" "ROLLED BACK"
[ "$(current)" = "$P" ] && [ "$(server_image)" = "$kotlin_image healthy" ] || fail "after the failed up: $(current), $(server_image)"
echo "cutover trial: a failed up rolled back at ${SECONDS}s"

# 4. a switch whose checks fail: rolled back by cutover-go.sh
C=20261230T120000Z
release "$C" "$tag" "$id"
cutover "$C" "@server http://127.0.0.1:9"
[ "$rc" = 1 ] || { cat "$work/$C-cutover.txt"; fail "a switch with a failing check ended $rc, want 1"; }
expect "$work/$C-cutover.txt" "FAIL http://127.0.0.1:9/api/health"
expect "$work/$C-cutover.txt" "FAILED (switch): check-go.sh failed"
expect "$work/$C-cutover.txt" "ROLLED BACK"
[ "$(current)" = "$P" ] && [ "$(server_image)" = "$kotlin_image healthy" ] || fail "after the failed checks: $(current), $(server_image)"
[ "$(history)" = "$h0" ] || fail "flyway_schema_history changed"
echo "cutover trial: failed checks rolled back at ${SECONDS}s"

# 5. a prepare whose checks before the switch fail on the Kotlin server: no state, so no switch
D=20261230T130000Z
mkrel "$D"
prepare "$D" "$tag" "$id" "@server http://127.0.0.1:9"
[ "$rc" = 1 ] || { cat "$work/$D-prepare.txt"; fail "a prepare with a failing check before the switch ended $rc, want 1"; }
expect "$work/$D-prepare.txt" "FAIL http://127.0.0.1:9/api/health"
expect "$work/$D-prepare.txt" "check-go.sh --before: FAILED"
[ ! -e "$base/records/$D-go.state" ] || fail "the failed prepare left a state file"
cutover "$D"
[ "$rc" = 2 ] || { cat "$work/$D-cutover.txt"; fail "cutover-go.sh after a failed prepare ended $rc, want 2"; }
expect "$work/$D-cutover.txt" "run prepare-go.sh first"
[ "$(current)" = "$P" ] && [ "$(server_image)" = "$kotlin_image healthy" ] || fail "after the failed prepare: $(current), $(server_image)"
echo "cutover trial: a failed prepare stopped at ${SECONDS}s"
ls "$base/backups"/alarm-*.dump | wc -l | xargs echo "cutover trial: dumps"
for k in DB_PASSWORD APP_MASTER_KEY; do
  ! grep -rqF -- "$(sed -n "s/^$k=//p" "$base/.env")" "$work"/*.txt "$base/records" || fail "$k is in an output"
done
echo "cutover trial: ok at ${SECONDS}s"
