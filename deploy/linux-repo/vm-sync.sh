#!/bin/bash
# VM side of a repository release (deploy/README “Linux 저장소”): the VM has no rsync and gets no host package, so publish.sh's
# folder comes as a tar into ~/letsalarm/linux-repo.in and this script brings ~/letsalarm/linux-repo up to it in place (Caddy has
# that folder bind-mounted: it is never renamed or replaced, or the container would keep the old one).
#   tar -C ~/larmu-linux-repo -cf - . | ssh ubuntu@100.89.229.73 \
#       'rm -rf ~/letsalarm/linux-repo.in && mkdir -m 755 ~/letsalarm/linux-repo.in && tar -xf - -C ~/letsalarm/linux-repo.in --no-same-owner'
#   ssh ubuntu@100.89.229.73 'bash -s' < deploy/linux-repo/vm-sync.sh
# Order as rsync --delay-updates would give: files named by their content or version first (never rewritten: one already there
# is the same file), then the entry points that name them (InRelease, Release, Packages, repomd.xml, signatures, keys,
# linux.json) each by a rename, and what the new folder no longer has last.
set -euo pipefail
d=${1:-$HOME/letsalarm/linux-repo}; in=${2:-$HOME/letsalarm/linux-repo.in}
[ -d "$d" ] && [ -d "$in" ] || { echo "vm-sync: needs $d and $in" >&2; exit 1; }
[ -f "$in/apt/dists/stable/InRelease" ] && [ -f "$in/updates/linux.json" ] || { echo "vm-sync: $in is not a repository folder" >&2; exit 1; }
imm='^\./(apt/pool/.+|apt/dists/.+/by-hash/.+|rpm/packages/.+|rpm/repodata/[0-9a-f]{64}-.+)$'
# The VM's ssh umask is 077: what Caddy serves is 755/644, as publish.sh made it.
find "$in" -type d -exec chmod 0755 {} +
find "$in" -type f -exec chmod 0644 {} +
cd "$in"
find . -mindepth 1 -type d | while read -r x; do mkdir -p -m 755 "$d/$x"; done
find . -type f | { grep -E "$imm" || true; } | while read -r f; do
    [ -e "$d/$f" ] || { cp -p "$f" "$d/$f.part" && mv "$d/$f.part" "$d/$f"; }
done
find . -type f | { grep -vE "$imm" || true; } | sort -r | while read -r f; do cp -p "$f" "$d/$f.part" && mv -f "$d/$f.part" "$d/$f"; done
(cd "$d" && find . -type f) | while read -r f; do [ -e "$in/$f" ] || rm -f "$d/$f"; done
find "$d" -mindepth 1 -type d -empty -delete
cd / && rm -rf "$in"
echo "vm-sync: $d has $(find "$d" -type f | wc -l) files, updates/linux.json $(cat "$d/updates/linux.json")"
