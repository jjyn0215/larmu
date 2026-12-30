#!/usr/bin/env bash
# up-web.sh <ID>: a web-only deploy beside the Go server (deploy/README "웹 배포 (Go 서버 뒤)"). Run on the VM inside screen (or
# tmux), after prepare-web.sh <ID>, from the release:
#   ~/letsalarm/releases/<ID>/deploy/release/up-web.sh <ID>
#   1. guards: in screen/tmux, outside 05:00–10:00 KST (alarms: Caddy carries the phones' API too), current and the running
#      containers as prepare-web.sh left them
#   2. `up -d --no-build --no-deps --wait caddy backup`: only those two containers are replaced (the server, postgres and
#      cloudflared are not touched; check-web.sh checks it)
#   3. check-web.sh: caddy and backup, their mounts in this release, the untouched containers, the public web and API, the
#      backup's first dump
#   4. all passed: current -> this release. Any failure from step 2 on (or a Ctrl-C/HUP/TERM there): rollback-web.sh to the
#      previous release at once, and current stays where it was.
# Output also in ~/letsalarm/records/<ID>-up-web.txt. Prints no secret. Do not press Ctrl-C during a rollback (the docker CLI
# takes the signal and may stop it half done). WEB_ANY_TIME=1, WEB_WAIT_TIMEOUT and LARMU_BASE are for the CI trial only.
# (2026-12-09 (16): `{{.State.Health}}` fails on caddy, which has no healthcheck; `index` returns nothing for it instead.)
set -euo pipefail
umask 077

ID=${1:?usage: up-web.sh <ID>}
[[ $ID =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || { echo "the ID is a UTC time like 20261230T120000Z" >&2; exit 2; }
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
rel="$base/releases/$ID"
here="$rel/deploy/release"
statef="$base/records/$ID-web.state"
[ -f "$statef" ] || { echo "no $statef: run prepare-web.sh first" >&2; exit 2; }
st() { sed -n "s/^$1=//p" "$statef"; }
prev=$(st prev)
[ -n "$prev" ] && [ -n "$(st tree)" ] || { echo "$statef is incomplete" >&2; exit 2; }
dcf() { docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$rel/deploy/compose.oracle.yaml" "$@"; }

phase=guard
close_log() { if [ -n "${tee_pid-}" ]; then exec >&- 2>&-; wait "$tee_pid" 2>/dev/null || true; tee_pid=; fi; }
# Every way out but the end goes through finish: a failed check, an unexpected command failure (set -e) and a signal. From
# the `up` on (phase switch) it rolls back to the previous release before exiting.
finish() {
  local rc=$1 why=$2 was=$phase
  trap '' INT TERM HUP
  phase=failed
  echo "FAILED ($was): $why"
  if [ "$was" = switch ]; then
    echo "## rollback to $prev"
    if bash "$here/rollback-web.sh" "$prev"; then
      echo "ROLLED BACK: caddy and backup run $prev's files again; current is $(basename "$(readlink -f "$base/current")")"
    else
      echo "ROLLBACK FAILED: act now (deploy/README \"웹 배포 (Go 서버 뒤)\", 롤백 실패)"
      close_log
      exit 3
    fi
  else
    echo "nothing switched: caddy and backup run as before"
  fi
  close_log
  exit "$rc"
}
trap 'finish 130 interrupted' INT
trap 'finish 143 terminated' TERM
trap 'finish 129 hangup' HUP
trap 'rc=$?; case $phase in done | failed) ;; *) finish "$rc" "stopped unexpectedly (status $rc)" ;; esac; close_log' EXIT
exec > >(trap '' INT TERM HUP; exec tee -a "$base/records/$ID-up-web.txt") 2>&1
tee_pid=$!

echo "## $(date -u +%FT%TZ) web deploy $ID (previous $prev, web tree $(st tree))"
[ -n "${STY:-}${TMUX:-}" ] || finish 2 "run inside screen or tmux (an ssh drop must not stop it halfway)"
hour=$(TZ=Asia/Seoul date +%H)
if [ "${WEB_ANY_TIME:-}" != 1 ] && [ "$hour" -ge 5 ] && [ "$hour" -lt 10 ]; then
  finish 2 "05:00-10:00 KST is when alarms ring; wait until 10:00 KST"
fi
[ "$(readlink -f "$base/current")" = "$base/releases/$prev" ] || finish 2 "current is no longer $prev"
for s in postgres server cloudflared caddy backup; do
  # (docker inspect of a missing container prints an empty line before failing: "none" replaces its output, as prepare-web.sh)
  running=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.config-hash"}}' "letsalarm-$s-1" 2>/dev/null) || running=none
  [ "$running" = "$(st "hash_$s")" ] || finish 2 "$s changed since prepare-web.sh"
done
bash "$here/snap.sh" before > "$base/records/$ID-snap-before.txt" 2>&1 || true

phase=switch
echo "## up caddy backup"
since=$(date -u +%FT%TZ)
t0=$(date +%s)
dcf up -d --no-build --no-deps --wait --wait-timeout "${WEB_WAIT_TIMEOUT:-180}" caddy backup \
  || finish 1 "caddy and backup did not come up"
echo "up $(($(date +%s) - t0))s"
bash "$here/check-web.sh" "$ID" "$since" || finish 1 "check-web.sh failed"

phase=done
ln -sfn "$rel" "$base/current.new" && mv -T "$base/current.new" "$base/current"
echo "current -> $(readlink "$base/current")"
bash "$here/snap.sh" after > "$base/records/$ID-snap-after.txt" 2>&1 || true
echo "rollback when needed: $here/rollback-web.sh $prev"
echo "up-web.sh finished: the web of $ID is served"
