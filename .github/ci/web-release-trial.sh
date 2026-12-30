#!/usr/bin/env bash
# CI trial of the web-only deploy beside the Go server (deploy/release/{make-web-release,prepare-web,up-web,check-web,
# rollback-web}.sh, deploy/README "웹 배포 (Go 서버 뒤)") on a stand-in for the VM as G8 left it, run by the smoke job (go) after
# the smoke e2e, with this commit's Go image and web build: .github/ci/web-release-trial.sh <go image> <web dist>
#   - a base dir laid out like ~/letsalarm (.env with a fresh DB password and master key, firebase.env with Firebase off) and
#     two releases: the Kotlin one (compose.oracle.kotlin.yaml as its compose, a small stand-in web) and the Go one G8 made
#     (make-go-release.sh's files, that web copied); current = the Go one. postgres, the migrate run and the Go server from the
#     Go release; caddy and backup from the Kotlin one, as on the VM (project letsalarm, service-scoped --no-deps). Caddy
#     publishes on the VM's Tailscale address, which the job adds to the runner's loopback first.
#   1. a web release with the real web build: make-web-release.sh --local, prepare-web.sh (checks, check-web.sh --before),
#      up-web.sh: Caddy serves the new files, current moves, the server and postgres containers are untouched
#   2. rollback-web.sh to the Go release by hand: the stand-in web again, current back
#   3. a deploy whose checks fail (an unreachable public URL): up-web.sh rolls back to the Go release itself
#   4. rollback-web.sh to the Kotlin release: refused (its server is not the running one), nothing changed
#   5. a prepare while .env names another Go image (the server would change): it stops without a state file, and up-web.sh
#      then refuses to start
#   6. no server container (renamed for the case, then back): prepare-web.sh and rollback-web.sh both stop, nothing changed
#   7. an untracked file under web/ in this checkout: make-web-release.sh refuses (removed again whatever happens)
# Nothing is published but on that address; everything it made is removed at the end.
set -Eeuo pipefail

go_image=${1:?usage: web-release-trial.sh <go image> <web dist>}
dist=$(cd "${2:?usage: web-release-trial.sh <go image> <web dist>}" && pwd)
here=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d)
base="$work/letsalarm"
export LARMU_BASE="$base"
tag="letsalarm-server-go:$(printf '%s' "${GITHUB_SHA:-000000000000}" | cut -c1-12)"
K=20261221T042002Z
G=20261230T103051Z
url=http://100.89.229.73:8088

fail() { echo "web release trial: $*" >&2; exit 1; }
cleanup() {
  set +e
  docker rm -fv $(docker ps -aq --filter label=com.docker.compose.project=letsalarm) >/dev/null 2>&1
  docker volume rm $(docker volume ls -q --filter label=com.docker.compose.project=letsalarm) >/dev/null 2>&1
  docker network rm letsalarm_default letsalarm_tunnel >/dev/null 2>&1
  [ "$tag" = "$go_image" ] || docker rmi "$tag" >/dev/null 2>&1
  rm -rf "$work"
  rm -f "$here/web/src/zz-web-release-trial.txt"
  docker rename letsalarm-server-trial letsalarm-server-1 >/dev/null 2>&1
}
trap cleanup EXIT
ip -o addr show | grep -q ' 100\.89\.229\.73/' || fail "add 100.89.229.73 to this host's loopback first (ci.yaml)"

docker tag "$go_image" "$tag"
mkdir -p "$base/releases" "$base/records" "$base/backups"
chmod 700 "$base" "$base/backups"
db_password=$(python3 -I -c 'import secrets; print(secrets.token_hex(16))')
master_key=$(python3 -I -c 'import base64, os; print(base64.b64encode(os.urandom(32)).decode())')
{
  echo "SERVER_IMAGE=letsalarm-server:kotlin-not-run-here"
  echo "SERVER_GO_IMAGE=$tag"
  echo "CADDY_PORT=8088"
  echo "DB_NAME=alarm"
  echo "DB_USER=alarm"
  echo "DB_PASSWORD=$db_password"
  echo "APP_MASTER_KEY=$master_key"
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

# The Kotlin release, as the VM's: the Kotlin compose, the deploy files, a small stand-in web (v1).
kr="$base/releases/$K"
mkdir -p "$kr/deploy/linux-repo" "$kr/web/dist/assets"
cp "$here/deploy/compose.oracle.kotlin.yaml" "$kr/deploy/compose.oracle.yaml"
cp -r "$here/deploy/Caddyfile" "$here/deploy/backup" "$kr/deploy/"
cp -r "$here/deploy/linux-repo/empty" "$kr/deploy/linux-repo/"
printf '<!doctype html><title>v1</title>\n' > "$kr/web/dist/index.html"
printf '<!doctype html><div id="root"></div><script type="module" src="/assets/app-v1.js"></script>\n' > "$kr/web/dist/app.html"
printf 'console.log("v1")\n' > "$kr/web/dist/assets/app-v1.js"
# The Go release G8 made: make-go-release.sh's files, prepare-go.sh's copy of the web.
"$here/deploy/release/make-go-release.sh" "$G" --local "$base" > "$work/G-make.txt" 2>&1 || { cat "$work/G-make.txt"; fail "make-go-release"; }
mkdir "$base/releases/$G"
tar -xzf "$base/releases/letsalarm-$G.tgz" -C "$base/releases/$G"
cp -a "$kr/web" "$base/releases/$G/"
ln -s "$base/releases/$G" "$base/current"
dc() { local r=$1; shift; docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$base/releases/$r/deploy/compose.oracle.yaml" "$@"; }
dc "$G" up -d --no-build --no-deps --wait postgres
dc "$G" run --rm --no-deps -T migrate > "$work/migrate.txt" 2>&1 || { cat "$work/migrate.txt"; fail "migrate"; }
dc "$G" up -d --no-build --no-deps --wait --wait-timeout 120 server
dc "$K" up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup
echo "web release trial: the stand-in runs at ${SECONDS}s"

cid() { docker inspect -f '{{.Id}} {{.State.StartedAt}}' "letsalarm-$1-1"; }
server0=$(cid server)
postgres0=$(cid postgres)
current() { basename "$(readlink -f "$base/current")"; }
expect() { grep -qF -- "$2" "$1" || { cat "$1"; fail "$(basename "$1"): no \"$2\""; }; }
served() {  # served <path> <file>: Caddy serves that file at that path
  curl -sS --max-time 10 "$url$1" | cmp -s - "$2" || fail "$url$1 is not $2"
}
mount() { docker inspect -f "{{range .Mounts}}{{if eq .Destination \"$2\"}}{{.Source}}{{end}}{{end}}" "letsalarm-$1-1"; }
untouched() {
  [ "$(cid server)" = "$server0" ] || fail "the server container changed ($1)"
  [ "$(cid postgres)" = "$postgres0" ] || fail "the postgres container changed ($1)"
}
served /login "$kr/web/dist/app.html"

mkrel() {  # mkrel <ID>: make-web-release.sh --local with the real web build
  "$here/deploy/release/make-web-release.sh" "$1" --dist "$dist" --local "$base" > "$work/$1-make.txt" 2>&1 \
    || { cat "$work/$1-make.txt"; fail "make-web-release $1"; }
}
prepare() {  # prepare <ID>: rc in $rc, output in $work/<ID>-prepare.txt
  rc=0
  WEB_PUBLIC_URLS=$url "$base/records/$1-prepare-web.sh" "$1" > "$work/$1-prepare.txt" 2>&1 || rc=$?
}
up() {  # up <ID> [public urls]: rc in $rc, output in $work/<ID>-up.txt
  rc=0
  STY=web-release-trial WEB_ANY_TIME=1 WEB_PUBLIC_URLS=${2:-$url} \
    "$base/releases/$1/deploy/release/up-web.sh" "$1" > "$work/$1-up.txt" 2>&1 || rc=$?
}

# 1. a web release with the real build
W1=20261231T010000Z
mkrel "$W1"
expect "$work/$W1-make.txt" "written to $base"
prepare "$W1"
[ "$rc" = 0 ] || { cat "$work/$W1-prepare.txt"; fail "prepare-web $W1 ($rc)"; }
for want in "migrations (" "compose.oracle.kotlin.yaml as in $G" "Caddyfile same" "backup/ same" ".env same as .env.bak-$W1" \
  "postgres: running = the new compose's" "server: running = the new compose's" "cloudflared: no container" \
  "caddy: runs from $K, the same as the current release gives (apart from the folder)" \
  "backup: runs from $K, the same as the current release gives (apart from the folder)" \
  "dry-run: only letsalarm-caddy-1 and letsalarm-backup-1" "ok   $url/login 200 (the web app)" \
  "check-web.sh --before: all passed" "prepare-web.sh finished"; do
  expect "$work/$W1-prepare.txt" "$want"
done
up "$W1"
[ "$rc" = 0 ] || { cat "$work/$W1-up.txt"; fail "up-web $W1 ($rc)"; }
for want in "ok   caddy running, restarts 0" "ok   backup running healthy, restarts 0" \
  "ok   caddy /srv from releases/$W1" "ok   server untouched" "ok   postgres untouched" \
  "ok   $url/ is the release's index.html" "ok   $url/login is the release's app.html" "ok   $url/assets/" \
  "ok   $url/api/health/ready ready" "ok   backup's first dump alarm-" "check-web.sh: all passed" "up-web.sh finished"; do
  expect "$work/$W1-up.txt" "$want"
done
[ "$(current)" = "$W1" ] || fail "current is $(current) after the deploy"
served /login "$dist/app.html"
served / "$dist/index.html"
[ "$(mount caddy /srv)" = "$base/releases/$W1/web/dist" ] || fail "caddy serves $(mount caddy /srv)"
untouched "the deploy"
expect "$base/records/$W1-up-web.txt" "up-web.sh finished"
echo "web release trial: the deploy ok at ${SECONDS}s"

# 2. the rollback by hand
"$base/releases/$W1/deploy/release/rollback-web.sh" "$G" > "$work/rollback.txt" 2>&1 || { cat "$work/rollback.txt"; fail "rollback-web.sh"; }
expect "$work/rollback.txt" "rollback-web.sh finished"
[ "$(current)" = "$G" ] || fail "current is $(current) after the rollback"
served /login "$kr/web/dist/app.html"
[ "$(mount caddy /srv)" = "$base/releases/$G/web/dist" ] || fail "caddy serves $(mount caddy /srv) after the rollback"
[ "$(mount backup /scripts)" = "$base/releases/$G/deploy/backup" ] || fail "backup runs $(mount backup /scripts) after the rollback"
untouched "the rollback"
echo "web release trial: the rollback ok at ${SECONDS}s"

# 3. a deploy whose checks fail, rolled back by up-web.sh
W2=20261231T020000Z
mkrel "$W2"
prepare "$W2"
[ "$rc" = 0 ] || { cat "$work/$W2-prepare.txt"; fail "prepare-web $W2 ($rc)"; }
expect "$work/$W2-prepare.txt" "caddy: runs from $G, the same as the current release gives"
up "$W2" "$url http://127.0.0.1:9"
[ "$rc" = 1 ] || { cat "$work/$W2-up.txt"; fail "a failed check: rc $rc, want 1"; }
for want in "FAIL http://127.0.0.1:9/login" "FAILED (switch): check-web.sh failed" "rollback-web.sh finished" "ROLLED BACK"; do
  expect "$work/$W2-up.txt" "$want"
done
[ "$(current)" = "$G" ] || fail "current is $(current) after the failed deploy"
served /login "$kr/web/dist/app.html"
untouched "the failed deploy"
echo "web release trial: the failed deploy rolled back at ${SECONDS}s"

# 4. a rollback to the Kotlin release: refused
caddy0=$(cid caddy)
rc=0
"$base/releases/$G/deploy/release/rollback-web.sh" "$K" > "$work/rollback-k.txt" 2>&1 || rc=$?
[ "$rc" != 0 ] || { cat "$work/rollback-k.txt"; fail "the rollback to the Kotlin release was not refused"; }
expect "$work/rollback-k.txt" "server: the running container is not $K's compose"
[ "$(cid caddy)" = "$caddy0" ] && [ "$(current)" = "$G" ] || fail "the refused rollback changed something"
untouched "the refused rollback"

# 5. a prepare that would change the server: stops without a state file
W3=20261231T030000Z
mkrel "$W3"
cp -p "$base/.env" "$work/env.keep"
sed -i "s/^SERVER_GO_IMAGE=.*/SERVER_GO_IMAGE=letsalarm-server-go:000000000000/" "$base/.env"
prepare "$W3"
cp -p "$work/env.keep" "$base/.env"
[ "$rc" != 0 ] || { cat "$work/$W3-prepare.txt"; fail "prepare-web passed with another server image"; }
expect "$work/$W3-prepare.txt" "server: the running container is not the new compose's"
[ ! -e "$base/records/$W3-web.state" ] || fail "a failed prepare left a state file"
up "$W3"
[ "$rc" = 2 ] || { cat "$work/$W3-up.txt"; fail "up-web without a state: rc $rc, want 2"; }
untouched "the failed prepare"

# 6. no server container: prepare and rollback stop (only cloudflared may be missing, its profile)
W4=20261231T040000Z
mkrel "$W4"
caddy0=$(cid caddy)
docker rename letsalarm-server-1 letsalarm-server-trial
prepare "$W4"
rc_prepare=$rc
rc=0
"$base/releases/$G/deploy/release/rollback-web.sh" "$G" > "$work/rollback-noserver.txt" 2>&1 || rc=$?
docker rename letsalarm-server-trial letsalarm-server-1
[ "$rc_prepare" != 0 ] || { cat "$work/$W4-prepare.txt"; fail "prepare-web passed with no server container"; }
expect "$work/$W4-prepare.txt" "server: no container: a web deploy needs the server side running"
[ ! -e "$base/records/$W4-web.state" ] || fail "a prepare with no server left a state file"
[ "$rc" != 0 ] || { cat "$work/rollback-noserver.txt"; fail "rollback-web passed with no server container"; }
expect "$work/rollback-noserver.txt" "server: no container: refused"
[ "$(cid caddy)" = "$caddy0" ] && [ "$(current)" = "$G" ] || fail "the stopped prepare or rollback changed something"
untouched "no server container"

# 7. an untracked file under web/: make-web-release refuses (the web is built from the working tree)
echo trial > "$here/web/src/zz-web-release-trial.txt"
rc=0
"$here/deploy/release/make-web-release.sh" 20261231T050000Z --dist "$dist" --local "$base" > "$work/make-untracked.txt" 2>&1 || rc=$?
rm -f "$here/web/src/zz-web-release-trial.txt"
[ "$rc" != 0 ] || { cat "$work/make-untracked.txt"; fail "make-web-release passed with an untracked file under web/"; }
expect "$work/make-untracked.txt" "uncommitted changes or untracked files under web"
[ ! -e "$base/releases/letsalarm-20261231T050000Z.tgz" ] || fail "a refused make-web-release left a release"

# No secret in what the scripts printed or recorded.
if grep -rlF -e "$db_password" -e "$master_key" "$work"/*.txt "$base/records" 2>/dev/null; then
  fail "a secret is in the output above"
fi
echo "web release trial: ok (${SECONDS}s)"
