#!/usr/bin/env bash
# make-go-release.sh <ID> [--local <base dir>]: the release that switches the server to Go (G8, deploy/README "Go 서버 전환
# 런북"). Run on the LXC in a worktree of the commit CI built the image from (git archive of HEAD: uncommitted edits are not in
# it). It holds only what the switch reads, at the repository's paths:
#   deploy/compose.oracle.yaml (Go server, migrate), deploy/compose.oracle.kotlin.yaml (the frozen rollback path),
#   deploy/Caddyfile, deploy/backup/, deploy/linux-repo/empty/ (the current release's, unchanged), deploy/release/ (these
#   scripts), server/src/main/resources/db/migration/ (the Flyway files, the Kotlin jar's)
# No web build (prepare-go.sh copies the current release's web/dist), no Kotlin jar, no .env or secret.
# Then it sends releases/letsalarm-<ID>.tgz (+ .sha256) and records/<ID>-prepare-go.sh (the tgz's own copy) to the VM's
# ~/letsalarm and checks the sha256 there; it changes nothing else on the VM. The Go image goes separately:
# deploy/rehearsal/send-go-image.sh --image-only <CI run id>. --local <dir> writes into <dir>/releases and <dir>/records
# instead (the CI trial).
set -Eeuo pipefail
umask 077

die() { echo "make-go-release: $*" >&2; exit 1; }
ID=${1:?usage: make-go-release.sh <ID> [--local <base dir>]}
[[ $ID =~ ^[0-9]{8}T[0-9]{6}Z$ ]] || die "the ID is a UTC time like $(date -u +%Y%m%dT%H%M%SZ)"
local_base=
if [ "${2:-}" = --local ]; then local_base=${3:?--local needs a directory}; elif [ -n "${2:-}" ]; then die "unknown option $2"; fi
vm=${RELEASE_VM:-ubuntu@100.89.229.73}
root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel)
commit=$(git -C "$root" rev-parse HEAD)
paths=(deploy/compose.oracle.yaml deploy/compose.oracle.kotlin.yaml deploy/Caddyfile deploy/backup deploy/linux-repo/empty
  deploy/release server/src/main/resources/db/migration)
ssh_vm() { ssh -o BatchMode=yes -o ConnectTimeout=15 "$vm" "$@"; }

out=$(mktemp -d)
trap 'rm -rf -- "$out"' EXIT
tgz="letsalarm-$ID.tgz"
git -C "$root" archive --format=tar "$commit" -- "${paths[@]}" | gzip -n > "$out/$tgz"
(cd "$out" && sha256sum "$tgz" > "$tgz.sha256")
mkdir "$out/x"
tar -xzf "$out/$tgz" -C "$out/x"
[ -x "$out/x/deploy/release/prepare-go.sh" ] || die "the archive has no executable deploy/release/prepare-go.sh"
echo "release $ID: commit $commit, $(find "$out/x" -type f | wc -l) files, $(find "$out/x/server" -name 'V*.sql' | wc -l) migrations"
echo "sha256 $(cut -c1-16 "$out/$tgz.sha256")"

if [ -n "$local_base" ]; then
  [ ! -e "$local_base/releases/$tgz" ] || die "$local_base/releases/$tgz exists"
  mkdir -p "$local_base/releases" "$local_base/records"
  cp "$out/$tgz" "$out/$tgz.sha256" "$local_base/releases/"
  install -m 0700 "$out/x/deploy/release/prepare-go.sh" "$local_base/records/$ID-prepare-go.sh"
  echo "written to $local_base"
  exit 0
fi
ssh_vm "test ! -e ~/letsalarm/releases/$tgz && test ! -e ~/letsalarm/releases/$ID && test ! -e ~/letsalarm/records/$ID-prepare-go.sh" \
  || die "the VM already has release $ID"
ssh_vm "cat > ~/letsalarm/releases/$tgz" < "$out/$tgz"
ssh_vm "cat > ~/letsalarm/releases/$tgz.sha256" < "$out/$tgz.sha256"
ssh_vm "cat > ~/letsalarm/records/$ID-prepare-go.sh && chmod 0700 ~/letsalarm/records/$ID-prepare-go.sh" \
  < "$out/x/deploy/release/prepare-go.sh"
ssh_vm "cd ~/letsalarm/releases && sha256sum -c $tgz.sha256"
echo "on the VM: ~/letsalarm/releases/$tgz and ~/letsalarm/records/$ID-prepare-go.sh"
echo "next: deploy/rehearsal/send-go-image.sh --image-only <CI run id>, then on the VM (in screen):"
echo "  ~/letsalarm/records/$ID-prepare-go.sh $ID <image tag> <the VM's image ID>"
