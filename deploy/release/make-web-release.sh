#!/usr/bin/env bash
# make-web-release.sh <ID> [--dist <dir>] [--local <base dir>]: a web-only release on the Go server (deploy/README "웹 배포
# (Go 서버 뒤)"). Run on the LXC in a clean worktree of the commit, after the release build of its web
# (`VITE_LANDING_GIS=1 pnpm -C web build:release`, deploy/README "빌드와 배포"). It holds:
#   - the deploy files of that commit (git archive of HEAD), at the repository's paths, as a Go release has them:
#     deploy/compose.oracle.yaml (the Go server; the web release must leave it as it runs), deploy/compose.oracle.kotlin.yaml,
#     deploy/Caddyfile, deploy/backup/, deploy/linux-repo/empty/, deploy/release/ (these scripts),
#     server/src/main/resources/db/migration/ (unchanged: prepare-web.sh compares them with the current release's)
#   - web/dist from <dir> (default web/dist of this worktree), with web/dist-manifest.sha256 (every file's sha256, checked on
#     the VM before anything else)
# No server image, no .env or secret. Then it sends releases/letsalarm-<ID>.tgz (+ .sha256) and records/<ID>-prepare-web.sh
# (the tgz's own copy) to the VM's ~/letsalarm and checks the sha256 there; it changes nothing else on the VM. --local <dir>
# writes into <dir>/releases and <dir>/records instead (the CI trial).
set -Eeuo pipefail
umask 077

die() { echo "make-web-release: $*" >&2; exit 1; }
usage="usage: make-web-release.sh <ID> [--dist <dir>] [--local <base dir>]"
ID=${1:?$usage}
shift
[[ $ID =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || die "the ID is a UTC time like $(date -u +%Y%m%dT%H%M%SZ)"
root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel)
dist="$root/web/dist"
local_base=
while [ $# -gt 0 ]; do
  case $1 in
    --dist) dist=${2:?--dist needs a directory}; shift 2 ;;
    --local) local_base=${2:?--local needs a directory}; shift 2 ;;
    *) die "unknown option $1 ($usage)" ;;
  esac
done
vm=${RELEASE_VM:-ubuntu@100.89.229.73}
commit=$(git -C "$root" rev-parse HEAD)
paths=(deploy/compose.oracle.yaml deploy/compose.oracle.kotlin.yaml deploy/Caddyfile deploy/backup deploy/linux-repo/empty
  deploy/release server/src/main/resources/db/migration)
ssh_vm() { ssh -o BatchMode=yes -o ConnectTimeout=15 "$vm" "$@"; }
# The web is built from the working tree: an edit not in the commit, or a new file not in git, would ship without a record of
# it. Untracked files count (not the ignored ones: node_modules, dist, the generated files).
dirty=$(git -C "$root" status --porcelain --untracked-files=all -- web ui-contract docs/legal deploy)
[ -z "$dirty" ] || die "uncommitted changes or untracked files under web, ui-contract, docs/legal or deploy: commit them (or remove them), then build again"
for f in index.html app.html; do [ -f "$dist/$f" ] || die "$dist/$f missing: build the web first"; done
[ -d "$dist/assets" ] || die "$dist/assets missing: build the web first"

out=$(mktemp -d)
trap 'rm -rf -- "$out"' EXIT
stage="$out/stage"
mkdir -p "$stage/web"
git -C "$root" archive --format=tar "$commit" -- "${paths[@]}" | tar -xf - -C "$stage"
cp -a "$dist" "$stage/web/dist"
(cd "$stage/web/dist" && LC_ALL=C find . -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum) > "$stage/web/dist-manifest.sha256"
tgz="letsalarm-$ID.tgz"
tar -C "$stage" --sort=name --owner=0 --group=0 --numeric-owner -cf - . | gzip -n > "$out/$tgz"
(cd "$out" && sha256sum "$tgz" > "$tgz.sha256")
[ -x "$stage/deploy/release/prepare-web.sh" ] || die "the archive has no executable deploy/release/prepare-web.sh"
echo "release $ID: commit $commit, web $(wc -l < "$stage/web/dist-manifest.sha256") files," \
  "tree $(sha256sum < "$stage/web/dist-manifest.sha256" | cut -c1-16), $(find "$stage/server" -name 'V*.sql' | wc -l) migrations"
echo "sha256 $(cut -c1-16 "$out/$tgz.sha256")"

if [ -n "$local_base" ]; then
  [ ! -e "$local_base/releases/$tgz" ] || die "$local_base/releases/$tgz exists"
  mkdir -p "$local_base/releases" "$local_base/records"
  cp "$out/$tgz" "$out/$tgz.sha256" "$local_base/releases/"
  install -m 0700 "$stage/deploy/release/prepare-web.sh" "$local_base/records/$ID-prepare-web.sh"
  echo "written to $local_base"
  exit 0
fi
ssh_vm "test ! -e ~/letsalarm/releases/$tgz && test ! -e ~/letsalarm/releases/$ID && test ! -e ~/letsalarm/records/$ID-prepare-web.sh" \
  || die "the VM already has release $ID"
ssh_vm "cat > ~/letsalarm/releases/$tgz" < "$out/$tgz"
ssh_vm "cat > ~/letsalarm/releases/$tgz.sha256" < "$out/$tgz.sha256"
ssh_vm "cat > ~/letsalarm/records/$ID-prepare-web.sh && chmod 0700 ~/letsalarm/records/$ID-prepare-web.sh" \
  < "$stage/deploy/release/prepare-web.sh"
ssh_vm "cd ~/letsalarm/releases && sha256sum -c $tgz.sha256"
echo "on the VM: ~/letsalarm/releases/$tgz and ~/letsalarm/records/$ID-prepare-web.sh"
echo "next, on the VM (in screen):"
echo "  ~/letsalarm/records/$ID-prepare-web.sh $ID 2>&1 | tee ~/letsalarm/records/$ID-prepare.txt"
echo "  ~/letsalarm/releases/$ID/deploy/release/up-web.sh $ID"
