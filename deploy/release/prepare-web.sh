#!/usr/bin/env bash
# prepare-web.sh <ID>: a web-only release on the Go server (deploy/README "웹 배포 (Go 서버 뒤)"). Run on the VM as
# ~/letsalarm/records/<ID>-prepare-web.sh (make-web-release.sh puts it there), before up-web.sh. Nothing here touches a running
# container, the database or .env's content.
#   1. releases/letsalarm-<ID>.tgz (+ .sha256): one commit's deploy files and migrations (git archive) and its web/dist, every
#      file checked against web/dist-manifest.sha256 (no file more, none less)
#   2. the current release must be a Go one (compose.oracle.kotlin.yaml beside its compose); the new release keeps the server
#      side as it is: the migrations, compose.oracle.kotlin.yaml and every service of compose.oracle.yaml but caddy and backup
#      equal the current release's (apart from the release path). The Caddyfile, backup/ and linux-repo/empty are reported
#      (same, or changed: the web release may change them)
#   3. .env backed up as .env.bak-<ID> (cp -p) and compared; its content is not changed
#   4. compose: config; the running postgres, server and cloudflared are the new compose's (their config hashes; postgres and
#      server must run, cloudflared may be absent, its profile), so up-web.sh's
#      `up --no-deps caddy backup` is all that changes; caddy and backup run what the current release's compose gives (apart
#      from the folder they were started from, e.g. the Kotlin release G8 left them in), so rollback-web.sh to the current
#      release restores them; a service-scoped dry-run touches only caddy and backup
#   5. check-web.sh --before: the public checks the deploy's check-web.sh makes, against the web that runs now (a check failing
#      for another reason stops here instead of rolling a good deploy back)
#   6. state for up-web.sh: records/<ID>-web.state (the previous release, config hashes, the server side's container IDs and
#      start times, the web's tree hash; no secret), written last: a failed prepare leaves none, and up-web.sh refuses to start
#      without it
# Prints no secret: compose's resolved config is compared in memory, never printed. A failure leaves the release folder and
# .env.bak-<ID>; run again with a new ID (a new tgz). LARMU_BASE (default ~/letsalarm) is for the CI trial only.
set -euo pipefail
umask 077

die() { echo "prepare-web: $*" >&2; exit 1; }
ID=${1:?usage: prepare-web.sh <ID>}
[[ $ID =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || die "the ID is a UTC time like 20261230T120000Z"
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
cur=$(readlink -f "$base/current")
prev=$(basename "$cur")
rel="$base/releases/$ID"
[ -f "$base/firebase.env" ] || die "no $base/firebase.env"
[ ! -e "$rel" ] || die "$rel exists (use a new ID)"
[ "$(dirname "$cur")" = "$base/releases" ] || die "current is not a release folder"
[ -f "$cur/deploy/compose.oracle.kotlin.yaml" ] \
  || die "current ($prev) is not a Go release: this script deploys the web beside the Go server only"
for t in curl python3; do command -v "$t" > /dev/null || die "this host has no $t"; done
dcf() { local f=$1; shift; docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$f" "$@"; }
running_hash() { docker inspect -f '{{index .Config.Labels "com.docker.compose.config-hash"}}' "letsalarm-$1-1" 2>/dev/null; }

echo "## $(date -u +%FT%TZ) prepare web $ID (current $prev)"
echo "## release"
(cd "$base/releases" && sha256sum -c "letsalarm-$ID.tgz.sha256")
mkdir "$rel"
chmod --reference="$cur" "$rel"
tar -xzf "$base/releases/letsalarm-$ID.tgz" -C "$rel"
cmp -s "$0" "$rel/deploy/release/prepare-web.sh" || die "this script is not the release's deploy/release/prepare-web.sh"
manifest="$rel/web/dist-manifest.sha256"
[ -f "$manifest" ] || die "the release has no web/dist-manifest.sha256"
(cd "$rel/web/dist" && sha256sum --quiet --strict -c "$manifest") || die "web/dist does not match its manifest"
files=$(find "$rel/web/dist" -type f | wc -l)
[ "$files" = "$(wc -l < "$manifest")" ] || die "web/dist has $files files, the manifest $(wc -l < "$manifest")"
for f in index.html app.html; do [ -f "$rel/web/dist/$f" ] || die "web/dist has no $f"; done
tree=$(sha256sum < "$manifest" | cut -c1-16)  # = the LC_ALL=C sorted file list's sha256, as make-web-release.sh printed it
echo "web: $files files, tree $tree (current: $(find "$cur/web/dist" -type f | wc -l) files)"
mig=server/src/main/resources/db/migration
diff -rq "$cur/$mig" "$rel/$mig" || die "the migrations differ from $prev's: a web release does not change the schema"
cmp "$cur/deploy/compose.oracle.kotlin.yaml" "$rel/deploy/compose.oracle.kotlin.yaml" \
  || die "compose.oracle.kotlin.yaml differs from $prev's (the rollback path to the Kotlin server)"
echo "migrations ($(find "$rel/$mig" -name 'V*.sql' | wc -l) files) and compose.oracle.kotlin.yaml as in $prev"
if cmp -s "$cur/deploy/Caddyfile" "$rel/deploy/Caddyfile"; then echo "Caddyfile same"; else
  echo "Caddyfile changed: $(diff "$cur/deploy/Caddyfile" "$rel/deploy/Caddyfile" | grep -c '^[<>]') lines"; fi
diff -rq "$cur/deploy/backup" "$rel/deploy/backup" > /dev/null && echo "backup/ same" || echo "backup/ changed"
diff -rq "$cur/deploy/linux-repo/empty" "$rel/deploy/linux-repo/empty" > /dev/null && echo "linux-repo/empty same" \
  || echo "linux-repo/empty changed"
echo "Caddyfile sha256 $(sha256sum < "$rel/deploy/Caddyfile" | cut -c1-16)"

echo "## .env (content unchanged)"
cp -p "$base/.env" "$base/.env.bak-$ID"
cmp "$base/.env" "$base/.env.bak-$ID" && echo ".env same as .env.bak-$ID"
stat -c '%a %U %n' "$base/.env" "$base/.env.bak-$ID"

echo "## compose"
for f in "$cur/deploy/compose.oracle.yaml" "$rel/deploy/compose.oracle.yaml"; do dcf "$f" config --quiet || die "config failed: $f"; done
echo "config ok: the current release's compose and the new one"
declare -A hash
for s in postgres server cloudflared; do
  if ! hash[$s]=$(running_hash "$s"); then
    # Only cloudflared may be missing (its compose profile, tunnel): a web deploy goes beside a running postgres and server.
    [ "$s" = cloudflared ] || die "$s: no container: a web deploy needs the server side running (look at it first)"
    hash[$s]=none
    echo "$s: no container (its compose profile)"
    continue
  fi
  [ "${hash[$s]}" = "$(dcf "$rel/deploy/compose.oracle.yaml" config --hash "$s" | awk '{print $2}')" ] \
    || die "$s: the running container is not the new compose's: this release would change it"
  echo "$s: running = the new compose's"
done
for s in caddy backup; do hash[$s]=$(running_hash "$s") || die "no running $s"; done
# The caddy and backup that run: the compose file each was started from (compose's own label), the same config as the current
# release's compose apart from the release folder, and the same files in that folder as in the current release.
python3 -I - "$base" "$cur" "$rel" <<'EOF' || die "the running caddy/backup are not what the current release gives"
import json, os, subprocess, sys
base, cur, rel = sys.argv[1:4]
def config(f):
    cmd = ['docker', 'compose', '-p', 'letsalarm', '--env-file', base + '/.env', '--env-file', base + '/firebase.env',
           '-f', f, 'config', '--format', 'json']
    return json.loads(subprocess.run(cmd, check=True, capture_output=True, text=True).stdout)['services']
def label(c, k):
    return subprocess.run(['docker', 'inspect', '-f', '{{index .Config.Labels "%s"}}' % k, c], check=True, capture_output=True,
                          text=True).stdout.strip()
def moved(svc, a, b):
    return json.loads(json.dumps(svc).replace(json.dumps(a)[1:-1], json.dumps(b)[1:-1]))
def same_tree(a, b):
    return subprocess.run(['diff', '-rq', a, b], capture_output=True).returncode == 0
bad = []
now = config(cur + '/deploy/compose.oracle.yaml')
new = config(rel + '/deploy/compose.oracle.yaml')
for name in sorted(set(now) | set(new)):
    if name in ('caddy', 'backup'):
        continue
    if name not in now or name not in new or moved(now[name], cur, rel) != new[name]:
        bad.append(f'{name}: the new compose changes it')
for name in ('caddy', 'backup'):
    c = f'letsalarm-{name}-1'
    f = os.path.realpath(label(c, 'com.docker.compose.project.config_files'))
    src = os.path.dirname(os.path.dirname(f))
    if os.path.dirname(src) != base + '/releases' or f != src + '/deploy/compose.oracle.yaml' or not os.path.isfile(f):
        bad.append(f'{name}: started from {f}, not a release\'s deploy/compose.oracle.yaml')
        continue
    svc = config(f)[name]
    h = subprocess.run(['docker', 'compose', '-p', 'letsalarm', '--env-file', base + '/.env', '--env-file', base + '/firebase.env',
                        '-f', f, 'config', '--hash', name], check=True, capture_output=True, text=True).stdout.split()[1]
    if h != label(c, 'com.docker.compose.config-hash'):
        bad.append(f'{name}: the running container is not {os.path.basename(src)}\'s compose any more')
    if moved(svc, src, cur) != now[name]:
        bad.append(f'{name}: {os.path.basename(src)}\'s compose differs from the current release\'s')
    trees = {'caddy': ['deploy/Caddyfile', 'web/dist', 'deploy/linux-repo/empty'], 'backup': ['deploy/backup']}[name]
    differ = [t for t in trees if not same_tree(os.path.join(src, t), os.path.join(cur, t))]
    if differ:
        bad.append(f'{name}: {", ".join(differ)} in {os.path.basename(src)} differ from the current release\'s')
    print(f'{name}: runs from {os.path.basename(src)}, the same as the current release gives'
          + ('' if src == cur else ' (apart from the folder)'))
if bad:
    sys.exit('; '.join(bad))
EOF
dry=$(dcf "$rel/deploy/compose.oracle.yaml" up -d --no-build --no-deps --dry-run caddy backup 2>&1) || { echo "$dry"; die "dry-run failed"; }
grep -E 'Container ' <<< "$dry" | tail -8 || true
# (a recreate shows the old container as <id12>_letsalarm-<service>-1 for a moment)
others=$(grep -oE 'Container [A-Za-z0-9_.-]+' <<< "$dry" | awk '{print $2}' | sed -E 's/^[0-9a-f]{12}_//' | sort -u \
  | grep -vx -e 'letsalarm-caddy-1' -e 'letsalarm-backup-1' || true)
[ -z "$others" ] || die "the dry-run touches other containers: $others"
echo "dry-run: only letsalarm-caddy-1 and letsalarm-backup-1"

echo "## checks before the deploy (check-web.sh --before, against the web that runs now)"
bash "$rel/deploy/release/check-web.sh" --before \
  || die "a public check fails on the web that runs now: fix that first (after the deploy it would roll back)"

{
  echo "prev=$prev"
  for s in postgres server cloudflared caddy backup; do echo "hash_$s=${hash[$s]}"; done
  for s in postgres server cloudflared; do
    # (docker inspect of a missing container prints an empty line before failing: "none" replaces its output)
    run=$(docker inspect -f '{{.Id}}@{{.State.StartedAt}}' "letsalarm-$s-1" 2>/dev/null) || run=none
    echo "run_$s=$run"
  done
  echo "tree=$tree"
} > "$base/records/$ID-web.state"
echo "prepare-web.sh finished. In screen: $rel/deploy/release/up-web.sh $ID"
