#!/bin/sh
# Inside a fedora container (check-clients.sh): the first .rpm from a file adds the repository, dnf refuses metadata signed by
# another key and a package signed by another key, takes the next version from the signed repository (importing the key from
# the package's file), and the package's rules for the repository on reinstall and erase. $1: the local server.
set -eu
B=$1
R=/etc/yum.repos.d/larmu.repo
fail() { echo "FAIL: $*"; exit 1; }
ok() { echo "ok - $*"; }
version() { rpm -q --qf '%{VERSION}-%{RELEASE}' larmu 2>/dev/null || true; }
point() { sed -i "s|^baseurl=.*|baseurl=$B/$1/rpm|" "$R"; dnf -q clean all > /dev/null 2>&1 || true; }
. /etc/os-release
echo "== $PRETTY_NAME, $(rpm --version), $(dnf --version 2>/dev/null | head -1)"

dnf -y -q --setopt=install_weak_deps=False install /pkgs/old.rpm > /tmp/install.log 2>&1 || { tail -30 /tmp/install.log; fail "install"; }
[ "$(version)" = 0.1.0-1 ] || fail "installed $(version)"
[ -f "$R" ] || fail "no $R"
for line in '[larmu]' 'baseurl=https://larmu.app/rpm' 'enabled=1' 'gpgcheck=1' 'repo_gpgcheck=1' 'gpgkey=file:///etc/pki/rpm-gpg/RPM-GPG-KEY-larmu'; do
    grep -qxF "$line" "$R" || { cat "$R"; fail "$R lacks $line"; }
done
[ "$(stat -c '%a %U' "$R")" = '644 root' ] || fail "mode"
rpm -qf /etc/pki/rpm-gpg/RPM-GPG-KEY-larmu | grep -q '^larmu-' || fail "the key is not the package's"
rpm -q --recommends larmu | grep -q 'google-noto-sans-cjk-fonts' || fail "Recommends"
dnf -q repoquery --qf '%{name}\n' google-noto-sans-cjk-fonts google-noto-sans-cjk-vf-fonts 2>/dev/null | sort -u > /tmp/fonts.txt
[ -s /tmp/fonts.txt ] || fail "no CJK font package of that name in $PRETTY_NAME"
ok "(a) installed 0.1.0-1 from the file: $R (gpgcheck, repo_gpgcheck, the package's key file); Recommends resolves to $(tr '\n' ' ' < /tmp/fonts.txt)"

# Fedora's dnf sets skip_if_unavailable=1: a repository whose repomd.xml does not verify is left out (the command still ends
# 0) rather than read. So: nothing is offered from it, and with skip_if_unavailable=0 the same upgrade fails outright.
point badsig
dnf -y upgrade larmu > /tmp/badsig.log 2>&1 || true
[ "$(version)" = 0.1.0-1 ] || { cat /tmp/badsig.log; fail "upgraded from metadata signed by another key"; }
grep -q 'repomd.xml GPG signature verification error' /tmp/badsig.log || { cat /tmp/badsig.log; fail "badsig message"; }
if dnf -y --setopt=larmu.skip_if_unavailable=0 upgrade larmu > /tmp/badsig-strict.log 2>&1; then cat /tmp/badsig-strict.log; fail "metadata signed by another key accepted"; fi
grep -q 'Failed to download metadata' /tmp/badsig-strict.log || { cat /tmp/badsig-strict.log; fail "badsig strict message"; }
[ "$(version)" = 0.1.0-1 ] || fail "changed"
ok "(c) repomd.xml signed by another key: dnf leaves the repository out (repomd.xml GPG signature verification error; skip_if_unavailable=1 upgrades nothing, =0 fails: Failed to download metadata), 0.1.0-1 stays"

# Good metadata (signed with our key, so the repository loads and offers 0.1.1), the package itself signed by the other key:
# dnf downloads it and its own OpenPGP check refuses it.
point tampered
if dnf -y upgrade larmu > /tmp/tampered.log 2>&1; then cat /tmp/tampered.log; fail "a package signed by another key was installed"; fi
[ "$(version)" = 0.1.0-1 ] || fail "upgraded from tampered"
grep -q 'larmu-0:0.1.1-1' /tmp/tampered.log || { cat /tmp/tampered.log; fail "0.1.1 was not even offered (metadata not loaded)"; }
why=$(grep -v 'repomd.xml' /tmp/tampered.log | grep -i -m1 'OpenPGP check for package\|is not signed\|wrong key' || true)
[ -n "$why" ] || { cat /tmp/tampered.log; fail "tampered: no package signature refusal"; }
ok "(c) 0.1.1 signed by another key under good metadata: offered, then refused by the package check ($(echo "$why" | sed 's/^ *//' | cut -c1-160))"

point good
dnf -y upgrade larmu > /tmp/upgrade.log 2>&1 || { tail -30 /tmp/upgrade.log; fail "upgrade"; }
[ "$(version)" = 0.1.1-1 ] || fail "upgraded to $(version)"
rpm -q gpg-pubkey --qf '%{SUMMARY}\n' | grep -q 'Larmu Linux packages' || fail "key not imported"
grep -qx "baseurl=$B/good/rpm" "$R" || fail "the upgrade rewrote the repository file"
/opt/larmu/bin/larmu --self-check > /tmp/self-check.log 2>&1 || { cat /tmp/self-check.log; fail "--self-check"; }
ok "(b) dnf upgrade 0.1.0-1 → 0.1.1-1 from the signed repository (key imported from the package's file), repository file untouched, --self-check passes"

rm "$R"
dnf -y -q reinstall /pkgs/new.rpm > /tmp/reinstall.log 2>&1 || { tail -20 /tmp/reinstall.log; fail "reinstall"; }
[ ! -e "$R" ] || fail "the deleted repository came back"
ok "the person deleted the repository: reinstalling 0.1.1-1 does not add it back"

dnf -y -q remove larmu > /tmp/remove.log 2>&1 || fail "remove"
[ ! -e "$R" ] && [ ! -e /var/lib/larmu ] && [ ! -e /etc/pki/rpm-gpg/RPM-GPG-KEY-larmu ] || fail "left behind after erase"
dnf -y -q --setopt=install_weak_deps=False install /pkgs/old.rpm > /tmp/again.log 2>&1 || fail "install again"
[ -f "$R" ] || fail "not added on a new installation"
ok "erase: the repository, the key file and the mark go; installed again: added again"
echo "PASS $PRETTY_NAME"
