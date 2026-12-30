#!/usr/bin/env bash
# prepare-go.sh <ID> <image tag> <image ID>: the release that switches the server to Go (G8, deploy/README "Go 서버 전환 런북").
# Run on the VM as ~/letsalarm/records/<ID>-prepare-go.sh (make-go-release.sh puts it there), before cutover-go.sh. The Kotlin
# server keeps running: nothing here touches a running container or the database's rows.
#   1. releases/letsalarm-<ID>.tgz (+ .sha256): the deploy files and the Flyway migrations of one commit (git archive); web/dist
#      is the current release's (no web change). Caddyfile, backup/ and linux-repo/empty must equal the current release's.
#   2. the migrations byte for byte against the running Kotlin jar's (the files Flyway checksummed), when the current release
#      has that jar
#   3. the Go image (docker-loaded by send-go-image.sh): its ID, architecture, ZONEINFO and user
#   4. .env: backed up as .env.bak-<ID> (cp -p), then one line SERVER_GO_IMAGE=<tag> (the only key added; SERVER_IMAGE stays the
#      Kotlin image for the rollback). No value of it is printed but that tag.
#   5. compose: the running containers' config hashes equal the current release's compose (with the new .env), and its
#      server's equals compose.oracle.kotlin.yaml's (both rollback paths give the running Kotlin config back); the new compose
#      differs only in the server (and the new migrate service), with the expected keys; a service-scoped dry-run touches
#      only the server
#   6. check-go.sh --before against the running Kotlin server: the public checks the switch's check-go.sh makes (they hold for
#      either server: health, 401s, ORIGIN_DENIED, /login, a made-up ID token's 401) and its image-ID rule, so that one failing
#      for another reason (Caddy, Cloudflare, the image store) stops here instead of rolling a good switch back
#   7. the Flyway image pulled by digest, then Flyway's own read-only `info` and `validate` on the database: every migration
#      applied and its checksum the file's, nothing pending (so cutover-go.sh's migrate has nothing to apply)
#   8. state for cutover-go.sh: records/<ID>-go.state (the previous release, the tag and ID, hashes; no secret), written last:
#      a failed prepare leaves none, and cutover-go.sh refuses to start without it
# Prints no secret: compose's resolved config is compared in memory, never printed. A failure leaves the release folder and
# .env.bak-<ID>; run again with a new ID (a new tgz). LARMU_BASE (default ~/letsalarm) is for the CI trial only.
set -euo pipefail
umask 077

die() { echo "prepare-go: $*" >&2; exit 1; }
ID=${1:?usage: prepare-go.sh <ID> <image tag> <image ID>}
tag=${2:?usage: prepare-go.sh <ID> <image tag> <image ID>}
id=${3:?usage: prepare-go.sh <ID> <image tag> <image ID>}
[[ $ID =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || die "the ID is a UTC time like 20261230T120000Z"
[[ $tag =~ ^letsalarm-server-go:[0-9a-f]{12}$ ]] || die "the tag is letsalarm-server-go:<commit12> (send-go-image.sh)"
[[ $id =~ ^sha256:[0-9a-f]{64}$ ]] || die "the image ID is sha256:<64 hex> (send-go-image.sh prints the VM's)"
base=$(cd "${LARMU_BASE:-$HOME/letsalarm}" && pwd -P)
cur=$(readlink -f "$base/current")
prev=$(basename "$cur")
rel="$base/releases/$ID"
[ -f "$base/firebase.env" ] || die "no $base/firebase.env: the server would come up without Firebase"
[ ! -e "$rel" ] || die "$rel exists (use a new ID)"
[ "$(dirname "$cur")" = "$base/releases" ] || die "current is not a release folder"
dcf() { local f=$1; shift; docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$f" "$@"; }
pg() { docker exec letsalarm-postgres-1 sh -c 'psql -XAtq -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$1"' sh "$1"; }
flyway_state() {  # rows:sha256 of flyway_schema_history (cutover-go.sh compares it before and after migrate)
  local rows
  rows=$(pg "SELECT installed_rank, coalesce(version, ''), checksum, success FROM flyway_schema_history ORDER BY installed_rank")
  echo "$(printf '%s\n' "$rows" | wc -l):$(printf '%s\n' "$rows" | sha256sum | cut -c1-16)"
}
for t in curl python3; do  # check-go.sh's HTTP checks, the scripts' parsing: missing, the switch would fail after the up
  command -v "$t" > /dev/null || die "this host has no $t (the switch scripts need it)"
done
case $(uname -m) in aarch64 | arm64) arch=arm64 ;; x86_64 | amd64) arch=amd64 ;; *) die "unknown machine $(uname -m)" ;; esac

echo "## $(date -u +%FT%TZ) prepare $ID (current $prev)"
echo "## release"
(cd "$base/releases" && sha256sum -c "letsalarm-$ID.tgz.sha256")
mkdir "$rel"
chmod --reference="$cur" "$rel"
tar -xzf "$base/releases/letsalarm-$ID.tgz" -C "$rel"
cp -a "$cur/web" "$rel/"
cmp -s "$0" "$rel/deploy/release/prepare-go.sh" || die "this script is not the release's deploy/release/prepare-go.sh"
cmp "$cur/deploy/Caddyfile" "$rel/deploy/Caddyfile" || die "the Caddyfile changed: this release changes only the server"
diff -rq "$cur/deploy/backup" "$rel/deploy/backup" || die "deploy/backup changed: this release changes only the server"
diff -rq "$cur/deploy/linux-repo/empty" "$rel/deploy/linux-repo/empty" || die "linux-repo/empty changed"
echo "Caddyfile, backup/, linux-repo/empty and web/dist as in $prev"
mig="$rel/server/src/main/resources/db/migration"
python3 -I - "$cur" "$mig" <<'EOF'
import glob, os, sys, zipfile
cur, mig = sys.argv[1:3]
files = {f: open(os.path.join(mig, f), 'rb').read() for f in os.listdir(mig) if f.endswith('.sql')}
jar = {}
for j in sorted(glob.glob(os.path.join(cur, 'server', 'lib', '*.jar'))):
    with zipfile.ZipFile(j) as z:
        for n in z.namelist():
            if n.startswith('db/migration/') and n.endswith('.sql'):
                jar[os.path.basename(n)] = z.read(n)
if not jar:
    print(f'migrations: {len(files)} files (no Kotlin jar with migrations in the current release: not compared)')
    sys.exit(0)
if files != jar:
    names = sorted(set(files) ^ set(jar)) + sorted(n for n in set(files) & set(jar) if files[n] != jar[n])
    sys.exit('migrations differ from the running Kotlin jar\'s: ' + ', '.join(names))
print(f'migrations: {len(files)} files, byte for byte the running Kotlin jar\'s')
EOF

echo "## image"
loaded=$(docker image inspect -f '{{.Id}} {{.Architecture}}' "$tag") || die "no image $tag (send-go-image.sh --image-only first)"
[ "$loaded" = "$id $arch" ] || die "$tag is '$loaded', want '$id $arch'"
user=$(docker image inspect -f '{{.Config.User}}' "$tag")
zoneinfo=$(docker image inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$tag" | grep -x 'ZONEINFO=/app/zoneinfo.zip') \
  || die "the image does not set ZONEINFO=/app/zoneinfo.zip"
[ "$user" = 10001:10001 ] || die "the image's user is '$user', want 10001:10001 (the revocations volume's owner)"
echo "$tag ${id:7:12} $arch user $user $zoneinfo"

echo "## .env"
cp -p "$base/.env" "$base/.env.bak-$ID"
{ grep -v '^SERVER_GO_IMAGE=' "$base/.env.bak-$ID" || true; printf 'SERVER_GO_IMAGE=%s\n' "$tag"; } > "$base/.env.new"
chmod --reference="$base/.env.bak-$ID" "$base/.env.new"
mv -f "$base/.env.new" "$base/.env"
keys() { cut -d= -f1 "$1" | grep -v -e '^SERVER_GO_IMAGE$' -e '^[[:space:]]*#' -e '^[[:space:]]*$' | sort; }
[ "$(keys "$base/.env.bak-$ID")" = "$(keys "$base/.env")" ] || die ".env keys changed beyond SERVER_GO_IMAGE"
[ "$(grep -c '^SERVER_GO_IMAGE=' "$base/.env")" = 1 ] || die "want one SERVER_GO_IMAGE line"
echo "backed up as .env.bak-$ID; added SERVER_GO_IMAGE=$tag (other keys and lines as before)"
stat -c '%a %U %n' "$base/.env" "$base/.env.bak-$ID"

echo "## compose"
for f in "$cur/deploy/compose.oracle.yaml" "$rel/deploy/compose.oracle.yaml" "$rel/deploy/compose.oracle.kotlin.yaml"; do
  dcf "$f" config --quiet || die "config failed: $f"
done
echo "config ok: the current release's compose, the new one, compose.oracle.kotlin.yaml"
hash_of() { dcf "$1" config --hash "$2" | awk '{print $2}'; }
for s in postgres server caddy backup cloudflared; do
  if ! running=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.config-hash"}}' "letsalarm-$s-1" 2>/dev/null); then
    echo "$s: no container"
    continue
  fi
  [ "$running" = "$(hash_of "$cur/deploy/compose.oracle.yaml" "$s")" ] \
    || die "$s: the running container is not the current release's compose (with the new .env)"
  echo "$s: running = $prev's compose"
done
kotlin_hash=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.config-hash"}}' letsalarm-server-1)
[ "$kotlin_hash" = "$(hash_of "$rel/deploy/compose.oracle.kotlin.yaml" server)" ] \
  || die "compose.oracle.kotlin.yaml's server is not the running Kotlin server's config"
echo "server: running = compose.oracle.kotlin.yaml's (the rollback paths give this config back)"
state=$(python3 -I - "$base" "$cur" "$rel" "$tag" <<'EOF'
import json, subprocess, sys
base, cur, rel, tag = sys.argv[1:5]
def config(f):
    cmd = ['docker', 'compose', '-p', 'letsalarm', '--env-file', base + '/.env', '--env-file', base + '/firebase.env',
           '-f', f, 'config', '--format', 'json']
    return json.loads(subprocess.run(cmd, check=True, capture_output=True, text=True).stdout)['services']
old = config(cur + '/deploy/compose.oracle.yaml')
new = config(rel + '/deploy/compose.oracle.yaml')
frozen = config(rel + '/deploy/compose.oracle.kotlin.yaml')
def moved(svc):  # the current release's paths as the new release's
    return json.loads(json.dumps(svc).replace(json.dumps(cur)[1:-1], json.dumps(rel)[1:-1]))
bad = []
for name in sorted(set(old) | set(new) | set(frozen)):
    if name in old and moved(old[name]) != frozen.get(name):
        bad.append(f'{name}: compose.oracle.kotlin.yaml differs from the current release\'s compose')
    if name in ('server', 'migrate'):
        continue
    if name not in old or name not in new:
        bad.append(f'{name}: only in one compose')
    elif moved(old[name]) != new[name]:
        bad.append(f'{name}: the new compose changes it')
    else:
        print(f'{name}: same apart from the release path', file=sys.stderr)
o, n = old['server'], new['server']
keys = sorted(k for k in set(o) | set(n) if o.get(k) != n.get(k))
oe, ne = o.get('environment', {}), n.get('environment', {})
added, removed = sorted(set(ne) - set(oe)), sorted(set(oe) - set(ne))
changed = sorted(k for k in set(oe) & set(ne) if oe[k] != ne[k])
print(f'server: changed {", ".join(keys)}; environment +{",".join(added)} -{",".join(removed)}', file=sys.stderr)
if not set(keys) <= {'image', 'pull_policy', 'mem_limit', 'environment', 'depends_on', 'healthcheck'}:
    bad.append('server: unexpected keys changed')
if added != ['GOMEMLIMIT', 'ZONEINFO'] or removed != ['JAVA_OPTS'] or changed:
    bad.append('server: unexpected environment change')
if n.get('image') != tag:
    bad.append('server: the new compose does not run ' + tag)
if ne.get('GOMEMLIMIT') != '400MiB' or ne.get('ZONEINFO') != '/app/zoneinfo.zip' or str(n.get('mem_limit')) != '536870912':
    bad.append('server: want mem_limit 512m, GOMEMLIMIT 400MiB, ZONEINFO /app/zoneinfo.zip')
vols = new.get('migrate', {}).get('volumes', [])
if [v.get('source') for v in vols] != [rel + '/server/src/main/resources/db/migration']:
    bad.append('migrate: not the release\'s migrations')
print(f'server: {n.get("image")} mem_limit {n.get("mem_limit")} cpus {n.get("cpus")} '
      f'GOMEMLIMIT {ne.get("GOMEMLIMIT")} ZONEINFO {ne.get("ZONEINFO")}', file=sys.stderr)
auth, push = ne.get('AUTH_VERIFIER', ''), ne.get('PUSH_SENDER', '')
print(f'auth={auth.lower()} push={push.lower()}')
if bad:
    sys.exit('; '.join(bad))
EOF
) || die "the compose comparison failed"
echo "$state"
dry=$(dcf "$rel/deploy/compose.oracle.yaml" up -d --no-build --no-deps --dry-run server 2>&1) || { echo "$dry"; die "dry-run failed"; }
grep -E 'Container ' <<< "$dry" | tail -5 || true
# (a recreate shows the old container as <id12>_letsalarm-server-1 for a moment)
others=$(grep -oE 'Container [A-Za-z0-9_.-]+' <<< "$dry" | awk '{print $2}' | sed -E 's/^[0-9a-f]{12}_//' | sort -u \
  | grep -vx 'letsalarm-server-1' || true)
[ -z "$others" ] || die "the dry-run touches other containers: $others"
echo "dry-run: only letsalarm-server-1"

echo "## checks before the switch (check-go.sh --before, against the running Kotlin server)"
auth=${state#auth=}
auth=${auth%% *}
bash "$rel/deploy/release/check-go.sh" --before "$auth" \
  || die "a check that holds for either server fails on the Kotlin one: fix that first (after the switch it would roll back)"

echo "## flyway (read-only)"
dcf "$rel/deploy/compose.oracle.yaml" pull --quiet migrate
docker image inspect -f 'migrate image {{.Id}} {{.Architecture}}' \
  flyway/flyway:11.8.1-alpine@sha256:e5c941be8cda7f641cdd80f267bc45297fb6d04ea9275f60d408cd4ba4f52354
nfiles=$(find "$mig" -maxdepth 1 -name 'V*.sql' | wc -l)
info=$(dcf "$rel/deploy/compose.oracle.yaml" run --rm --no-deps -T migrate info 2>&1) || { echo "$info"; die "flyway info failed"; }
grep -vE '^\s*$' <<< "$info" | tail -20 || true
# Flyway's table: count the rows by their State column (the header names it).
summary=$(printf '%s\n' "$info" | awk -F'|' '
  /^\|/ { for (i = 2; i < NF; i++) { c = $i; gsub(/^ +| +$/, "", c); f[i] = c }
          if (!st) { for (i = 2; i < NF; i++) if (f[i] == "State") st = i; next }
          if (f[st] == "State") next
          n++; s[f[st]]++ }
  END { printf "%d", n; for (k in s) printf " %s=%d", k, s[k]; print "" }')
echo "flyway info: $summary (files $nfiles)"
[ "$summary" = "$nfiles Success=$nfiles" ] || die "flyway info: not every migration is applied with success"
validate=$(dcf "$rel/deploy/compose.oracle.yaml" run --rm --no-deps -T migrate validate 2>&1) \
  || { echo "$validate"; die "flyway validate failed"; }
grep -E 'Successfully validated' <<< "$validate" || { echo "$validate"; die "flyway validate did not validate"; }
flyway=$(flyway_state)

{
  echo "prev=$prev"
  echo "tag=$tag"
  echo "id=$id"
  echo "kotlin_hash=$kotlin_hash"
  echo "flyway=$flyway"
  echo "$state" | tr ' ' '\n'
} > "$base/records/$ID-go.state"
echo "flyway history (rows:sha256): $flyway"
echo "prepare-go.sh finished. In screen: $rel/deploy/release/cutover-go.sh $ID"
