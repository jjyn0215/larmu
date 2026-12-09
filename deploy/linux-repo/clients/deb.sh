#!/bin/sh
# Inside a debian/ubuntu container (check-clients.sh): the first .deb from a file adds the repository, apt refuses a repository
# signed by another key or with a changed index, takes the next version from the signed one, and the package's rules for the
# source on reinstall, remove and purge. $1: the local server with good/, badsig/ and tampered/ copies of the repository.
set -eu
B=$1
export DEBIAN_FRONTEND=noninteractive
S=/etc/apt/sources.list.d/larmu.sources
fail() { echo "FAIL: $*"; exit 1; }
ok() { echo "ok - $*"; }
version() { dpkg-query -W -f '${Version}' larmu 2>/dev/null || true; }
point() { sed -i "s|^URIs: .*|URIs: $B/$1/apt|" "$S"; rm -rf /var/lib/apt/lists/127.0.0.1_*; }
. /etc/os-release
echo "== $PRETTY_NAME, apt $(dpkg-query -W -f '${Version}' apt)"

apt-get update -qq
apt-get install -y -qq --no-install-recommends /pkgs/old.deb > /tmp/install.log 2>&1 || { tail -30 /tmp/install.log; fail "install"; }
[ "$(version)" = 0.1.0-1 ] || fail "installed $(version)"
[ -f "$S" ] || fail "no $S"
grep -qx 'URIs: https://larmu.app/apt' "$S" && grep -qx 'Suites: stable' "$S" && grep -qx 'Components: main' "$S" \
    && grep -qx 'Signed-By: /usr/share/keyrings/larmu.gpg' "$S" || { cat "$S"; fail "$S content"; }
[ "$(stat -c '%a %U' "$S")" = '644 root' ] && [ "$(stat -c '%a %U' /usr/share/keyrings/larmu.gpg)" = '644 root' ] || fail "modes"
dpkg -S /usr/share/keyrings/larmu.gpg | grep -q '^larmu:' || fail "the keyring is not the package's"
[ -e /var/lib/larmu/repo-added ] || fail "no mark"
ok "(a) installed 0.1.0-1 from the file: $S (deb822, Signed-By /usr/share/keyrings/larmu.gpg, 644 root) and the package's keyring"

# The production address is https://larmu.app/apt; from here on the local copies of the same repository.
point badsig
if apt-get update > /tmp/badsig.log 2>&1; then cat /tmp/badsig.log; fail "update accepted another key's signature"; fi
grep -q 'NO_PUBKEY' /tmp/badsig.log && grep -q 'is not signed' /tmp/badsig.log || { cat /tmp/badsig.log; fail "badsig message"; }
[ "$(apt-cache policy larmu | awk '/Candidate:/ {print $2}')" = 0.1.0-1 ] || fail "0.1.1 offered from badsig"
ok "(c) InRelease signed by another key: apt update fails (NO_PUBKEY, not signed), 0.1.1-1 not offered"

point tampered
if apt-get update > /tmp/tampered.log 2>&1; then cat /tmp/tampered.log; fail "update accepted a changed Packages"; fi
grep -qi 'hash sum mismatch\|unexpected size' /tmp/tampered.log || { cat /tmp/tampered.log; fail "tampered message"; }
[ "$(apt-cache policy larmu | awk '/Candidate:/ {print $2}')" = 0.1.0-1 ] || fail "0.1.1 offered from tampered"
ok "(c) Packages changed under a good InRelease: apt update fails (Hash Sum mismatch), 0.1.1-1 not offered"

point good
apt-get update > /tmp/good.log 2>&1 || { cat /tmp/good.log; fail "update"; }
if grep -E '^(W|E):' /tmp/good.log; then fail "warnings on the signed repository"; fi
[ "$(apt-cache policy larmu | awk '/Candidate:/ {print $2}')" = 0.1.1-1 ] || fail "candidate"
apt-get upgrade -y -qq > /tmp/upgrade.log 2>&1 || { tail -20 /tmp/upgrade.log; fail "upgrade"; }
[ "$(version)" = 0.1.1-1 ] || fail "upgraded to $(version)"
grep -qx "URIs: $B/good/apt" "$S" || fail "the upgrade rewrote the source"
/opt/larmu/bin/larmu --self-check > /tmp/self-check.log 2>&1 || { cat /tmp/self-check.log; fail "--self-check"; }
ok "(b) apt update clean (no W/E), apt upgrade 0.1.0-1 → 0.1.1-1 from the signed repository, source untouched, --self-check passes"

rm "$S"
apt-get install -y -qq --reinstall /pkgs/new.deb > /tmp/reinstall.log 2>&1 || { tail -20 /tmp/reinstall.log; fail "reinstall"; }
[ ! -e "$S" ] || fail "the deleted source came back"
ok "the person deleted the source: reinstalling 0.1.1-1 does not add it back"

apt-get remove -y -qq larmu > /tmp/remove.log 2>&1 || fail "remove"
[ ! -e "$S" ] && [ ! -e /usr/share/keyrings/larmu.gpg ] && [ ! -e /var/lib/larmu ] || fail "left behind after remove"
apt-get update -qq > /tmp/after.log 2>&1 || { cat /tmp/after.log; fail "apt update after remove"; }
ok "remove: the source, the keyring and the mark go; apt update stays clean"

apt-get install -y -qq --no-install-recommends /pkgs/old.deb > /tmp/again.log 2>&1 || fail "install again"
[ -f "$S" ] || fail "not added on a new installation"
apt-get purge -y -qq larmu > /tmp/purge.log 2>&1 || fail "purge"
[ ! -e "$S" ] && [ ! -e /var/lib/larmu ] || fail "left behind after purge"
ok "installed again after removal: added again; purge: gone"
echo "PASS $PRETTY_NAME"
