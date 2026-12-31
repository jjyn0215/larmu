#!/usr/bin/env bash
# check-web.sh <ID> <since>: the checks after a web-only deploy (deploy/README "웹 배포 (Go 서버 뒤)"); up-web.sh runs it and rolls
# back when it fails, and it can be run again any time afterwards (read-only). <since> is the up's UTC start.
#   - caddy running, not restarted; backup running and healthy, not restarted; their mounts in the release (Caddyfile, /srv =
#     web/dist, /scripts = deploy/backup)
#   - postgres, server and cloudflared untouched: the same container and start time as prepare-web.sh recorded
#   - public, at each WEB_PUBLIC_URLS (default https://larmu.app and Caddy's Tailscale http://100.89.229.73): / and /login 200
#     with the web app's root, /api/health/ready "ready"; at a plain-http URL (Caddy itself, no Cloudflare cache in between)
#     also /, /app.html and app.html's first script byte for byte the release's files
#   - caddy's log since <since>: error lines counted (info: a client's bad request logs one too)
#   - backup: its first dump since <since> ("Backup complete", waits up to 120 s) and no "backup failed"
# check-web.sh --before: prepare-web.sh runs it against the web that runs now: the public checks above without the release's
# files (they hold for any web), so a check that would fail for another reason stops the prepare instead of rolling back.
# Prints counts, fixed messages and file hashes, never a secret. Exit 1 if any fails. LARMU_BASE is for the CI trial only.
set -uo pipefail

failed=0
ok() { echo "ok   $*"; }
bad() { echo "FAIL $*"; failed=1; }
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
code() { local c; c=$(curl -sS -o "$1" -w '%{http_code}' --max-time 15 "${@:2}" 2>/dev/null) || true; echo "${c:-000}"; }
sha() { sha256sum < "$1" | cut -c1-16; }

public() {  # public [<web/dist>]: with a dist, the plain-http URLs must serve its files
  local dist=${1:-} url r js
  echo "## public"
  for url in ${WEB_PUBLIC_URLS:-https://larmu.app http://100.89.229.73}; do
    r=$(code "$tmp" "$url/")
    [ "$r" = 200 ] && ok "$url/ 200" || bad "$url/: $r"
    if [ -n "$dist" ] && [ "${url#http://}" != "$url" ]; then
      [ "$r" = 200 ] && [ "$(sha "$tmp")" = "$(sha "$dist/index.html")" ] && ok "$url/ is the release's index.html" \
        || bad "$url/ is not the release's index.html"
    fi
    r=$(code "$tmp" "$url/login")
    [ "$r" = 200 ] && grep -q '<div id="root"' "$tmp" && ok "$url/login 200 (the web app)" || bad "$url/login: $r"
    if [ -n "$dist" ] && [ "${url#http://}" != "$url" ]; then
      [ "$(sha "$tmp")" = "$(sha "$dist/app.html")" ] && ok "$url/login is the release's app.html" \
        || bad "$url/login is not the release's app.html"
      js=$(grep -oE 'src="/assets/[^"]+\.js"' "$dist/app.html" | head -1 | sed -E 's/^src="(.*)"$/\1/')
      if [ -z "$js" ]; then
        bad "the release's app.html names no /assets/*.js"
      else
        r=$(code "$tmp" "$url$js")
        [ "$r" = 200 ] && [ "$(sha "$tmp")" = "$(sha "$dist$js")" ] && ok "$url$js 200, the release's file" || bad "$url$js: $r"
      fi
    fi
    r=$(code "$tmp" "$url/api/health/ready")
    [ "$r" = 200 ] && [ "$(cat "$tmp")" = ready ] && ok "$url/api/health/ready ready" || bad "$url/api/health/ready: $r"
  done
}

if [ "${1:-}" = --before ]; then
  echo "## before the deploy: the web that runs now"
  public
  [ "$failed" = 0 ] && echo "check-web.sh --before: all passed" || echo "check-web.sh --before: FAILED"
  exit "$failed"
fi

ID=${1:?usage: check-web.sh <ID> <since> | --before}
since=${2:?usage: check-web.sh <ID> <since> | --before}
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
rel="$base/releases/$ID"
statef="$base/records/$ID-web.state"
[ -f "$statef" ] || { echo "no $statef" >&2; exit 2; }
st() { sed -n "s/^$1=//p" "$statef"; }

echo "## containers"
state() { docker inspect -f '{{.State.Status}} {{with index .State "Health"}}{{index . "Status"}}{{else}}none{{end}} {{.RestartCount}}' "$1" 2>/dev/null; }
r=$(state letsalarm-caddy-1)
[ "$r" = "running none 0" ] && ok "caddy running, restarts 0" || bad "caddy: ${r:-no container}"
r=$(state letsalarm-backup-1)
[ "$r" = "running healthy 0" ] && ok "backup running healthy, restarts 0" || bad "backup: ${r:-no container}"
mount() { docker inspect -f "{{range .Mounts}}{{if eq .Destination \"$2\"}}{{.Source}}{{end}}{{end}}" "$1" 2>/dev/null; }
for m in "caddy /etc/caddy/Caddyfile $rel/deploy/Caddyfile" "caddy /srv $rel/web/dist" "backup /scripts $rel/deploy/backup"; do
  set -- $m
  r=$(mount "letsalarm-$1-1" "$2")
  [ "$r" = "$3" ] && ok "$1 $2 from releases/$ID" || bad "$1 $2 from ${r:-nothing}, want $3"
done
for s in postgres server cloudflared; do
  r=$(docker inspect -f '{{.Id}}@{{.State.StartedAt}}' "letsalarm-$s-1" 2>/dev/null) || r=none
  if [ "$r" != "$(st "run_$s")" ]; then
    bad "$s changed since prepare-web.sh"
  elif [ "$r" = none ]; then
    ok "$s: no container, as before"
  else
    ok "$s untouched (container ${r:0:12}, started ${r#*@})"
  fi
done

public "$rel/web/dist"

echo "## caddy log since $since"
echo "info caddy error lines $(docker logs --since "$since" letsalarm-caddy-1 2>&1 | grep -c '"level":"error"' || true)"

echo "## backup"
for _ in $(seq 60); do docker logs --since "$since" letsalarm-backup-1 2>&1 | grep -q '^Backup complete: ' && break; sleep 2; done
r=$(docker logs --since "$since" letsalarm-backup-1 2>&1 | sed -n 's/^Backup complete: //p' | tail -1)
[ -n "$r" ] && ok "backup's first dump $r" || bad "no \"Backup complete\" from backup within 120 s"
n=$(docker logs --since "$since" letsalarm-backup-1 2>&1 | grep -c 'backup failed' || true)
[ "$n" = 0 ] && ok "no \"backup failed\"" || bad "backup failed $n times"

[ "$failed" = 0 ] && echo "check-web.sh: all passed" || echo "check-web.sh: FAILED"
exit "$failed"
