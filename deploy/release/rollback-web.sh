#!/usr/bin/env bash
# rollback-web.sh <release ID>: puts caddy and backup back on a previous Go release's web, Caddyfile and backup scripts
# (deploy/README "웹 배포 (Go 서버 뒤)"). up-web.sh runs it on any failure after the up; by hand it is
#   ~/letsalarm/releases/<any Go release>/deploy/release/rollback-web.sh <previous release, e.g. 20261230T103051Z>
# The release must keep the server side as it runs: the running postgres, server and cloudflared are its compose's (their
# config hashes; postgres and server must run, cloudflared may be absent, its profile), so only caddy and backup are replaced (--no-deps; a dry-run checks it) and current -> <release ID> stays true
# to what runs. A Kotlin-era release, or one whose server differs, is refused (the server's rollback is rollback-go.sh).
# Output also in ~/letsalarm/records/<UTC>-rollback-web.txt. Prints no secret. Do not press Ctrl-C during it (the docker CLI
# takes the signal and may stop it half done). LARMU_BASE is for the CI trial only.
set -euo pipefail
umask 077

die() { echo "rollback-web: $*" >&2; exit 1; }
target=${1:?usage: rollback-web.sh <release ID>}
[[ $target =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || die "the release ID is a UTC time like 20261230T103051Z"
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
rr="$base/releases/$target"
compose="$rr/deploy/compose.oracle.yaml"
[ -f "$compose" ] || die "no compose $compose"
[ -f "$rr/web/dist/app.html" ] || die "no web in $rr"
dcf() { docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$compose" "$@"; }
exec > >(trap '' INT TERM HUP; exec tee -a "$base/records/$(date -u +%Y%m%dT%H%M%SZ)-rollback-web.txt") 2>&1
tee_pid=$!
trap 'exec >&- 2>&-; wait "$tee_pid" 2>/dev/null || true' EXIT  # the log's last lines before the caller reads on

echo "## $(date -u +%FT%TZ) web rollback to $target"
dcf config --quiet || die "config failed"
for s in postgres server cloudflared; do
  if ! running=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.config-hash"}}' "letsalarm-$s-1" 2>/dev/null); then
    # Only cloudflared may be missing (its compose profile); without postgres or server what runs is no release's state.
    [ "$s" = cloudflared ] || die "$s: no container: refused (look at the server side first: rollback-go.sh, the runbook)"
    echo "$s: no container (its compose profile)"
    continue
  fi
  [ "$running" = "$(dcf config --hash "$s" | awk '{print $2}')" ] \
    || die "$s: the running container is not $target's compose (a Kotlin-era release, or another server): refused"
done
echo "postgres, server and cloudflared: running = $target's compose"
dry=$(dcf up -d --no-build --no-deps --dry-run caddy backup 2>&1) || { echo "$dry"; die "dry-run failed"; }
others=$(grep -oE 'Container [A-Za-z0-9_.-]+' <<< "$dry" | awk '{print $2}' | sed -E 's/^[0-9a-f]{12}_//' | sort -u \
  | grep -vx -e 'letsalarm-caddy-1' -e 'letsalarm-backup-1' || true)
[ -z "$others" ] || die "the dry-run touches other containers: $others"

t0=$(date +%s)
dcf up -d --no-build --no-deps --wait --wait-timeout "${WEB_WAIT_TIMEOUT:-180}" caddy backup \
  || die "caddy and backup did not come up"
echo "up $(($(date +%s) - t0))s"
mount() { docker inspect -f "{{range .Mounts}}{{if eq .Destination \"$2\"}}{{.Source}}{{end}}{{end}}" "$1"; }
[ "$(mount letsalarm-caddy-1 /srv)" = "$rr/web/dist" ] || die "caddy does not serve $rr/web/dist"
[ "$(mount letsalarm-caddy-1 /etc/caddy/Caddyfile)" = "$rr/deploy/Caddyfile" ] || die "caddy does not run $rr's Caddyfile"
[ "$(mount letsalarm-backup-1 /scripts)" = "$rr/deploy/backup" ] || die "backup does not run $rr's scripts"
for c in letsalarm-caddy-1 letsalarm-backup-1; do
  docker inspect -f '{{.Name}} {{.State.Status}} health={{with index .State "Health"}}{{index . "Status"}}{{else}}none{{end}} restarts={{.RestartCount}}' "$c"
done
ln -sfn "$rr" "$base/current.new" && mv -T "$base/current.new" "$base/current"
echo "current -> $(readlink "$base/current")"
echo "rollback-web.sh finished: caddy and backup run $target's files"
