#!/bin/bash
# prepare-web.sh <ID>: a web-only release (caddy and backup). Run on the VM.
# releases/letsalarm-<ID>.tgz (+ .sha256) holds deploy/ (git archive) and web/dist (build:release); server/ is copied from
# the running release (no server change). Then: .env backup (content unchanged), config, config hashes of the running
# containers against the new compose, and a service-scoped dry-run (caddy backup: no postgres, server or cloudflared). Prints no secret.
set -euo pipefail
ID=$1
base="$HOME/letsalarm"
cur=$(readlink -f "$base/current")
rel="$base/releases/$ID"
echo "current $cur"
[ ! -e "$rel" ] || { echo "$rel exists"; exit 1; }
(cd "$base/releases" && sha256sum -c "letsalarm-$ID.tgz.sha256")
mkdir "$rel"
chmod --reference="$cur" "$rel"
cp -a "$cur/server" "$rel/"
tar -xzf "$base/releases/letsalarm-$ID.tgz" -C "$rel"
echo "## release compare with $(basename "$cur")"
diff -rq "$cur/server" "$rel/server" && echo "server same"
diff -rq "$cur/deploy/backup" "$rel/deploy/backup" && echo "backup same"
cmp "$cur/deploy/server-runtime.Dockerfile" "$rel/deploy/server-runtime.Dockerfile" && echo "server-runtime.Dockerfile same"
cmp "$cur/deploy/compose.oracle.yaml" "$rel/deploy/compose.oracle.yaml" && echo "compose.oracle.yaml same"
diff -rq "$cur/deploy/linux-repo" "$rel/deploy/linux-repo" && echo "linux-repo/empty same"
cmp -s "$cur/deploy/Caddyfile" "$rel/deploy/Caddyfile" || echo "Caddyfile changed: $(diff "$cur/deploy/Caddyfile" "$rel/deploy/Caddyfile" | grep -c '^[<>]') lines"
sha256sum "$rel/deploy/Caddyfile" | cut -c1-16
echo "web files: old $(find "$cur/web/dist" -type f | wc -l), new $(find "$rel/web/dist" -type f | wc -l)"
(cd "$rel/web/dist" && LC_ALL=C find . -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum) | sha256sum | cut -c1-16  # LC_ALL=C: same order as the LXC check
echo "## .env (content unchanged, backup for this release)"
cp -p "$base/.env" "$base/.env.bak-$ID"
cmp "$base/.env" "$base/.env.bak-$ID" && echo ".env same as .env.bak-$ID"
grep -q '^LARMU_LINUX_REPO_DIR=' "$base/.env" && echo "LARMU_LINUX_REPO_DIR set"
stat -c '%a %U %n' "$base/.env" "$base/.env.bak-$ID"
echo "## compose"
dcn() { docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$rel/deploy/compose.oracle.yaml" "$@"; }
dcn config --quiet && echo "config ok"
dcn config --format json 2>/dev/null | python3 -c '
import json,sys
s=json.load(sys.stdin)["services"]
for n in ("caddy","backup"):
    for v in s[n]["volumes"]: print(n, v.get("type"), v.get("source"), v.get("target"), v.get("read_only", False))'
echo "## config hash (running vs new)"
for s in postgres server caddy backup cloudflared; do
  old=$(docker inspect --format '{{index .Config.Labels "com.docker.compose.config-hash"}}' "letsalarm-$s-1")
  new=$(dcn config --hash "$s" | awk '{print $2}')
  [ "$old" = "$new" ] && echo "$s same" || echo "$s changed"
done
echo "## dry-run caddy backup"
dcn up -d --no-build --no-deps --dry-run caddy backup 2>&1 | tail -20
