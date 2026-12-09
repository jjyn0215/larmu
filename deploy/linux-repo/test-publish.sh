#!/usr/bin/env bash
# Tests publish.sh (docs/m10-linux-plan.md 6.1) with small stand-in packages and a throwaway key, in a temporary directory:
# keeping the newest 3, the same file twice, other content under a published version, a signing key that is not the pinned one
# (the folder is left as it was), the signatures and listings as a client checks them. No containers, no network.
#   deploy/linux-repo/test-publish.sh        (needs what publish.sh needs, and rpmbuild)
set -euo pipefail
umask 022
here=$(cd "$(dirname "$0")" && pwd)
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
fail() { echo "FAIL: $*" >&2; exit 1; }
ok() { echo "ok - $*"; }

# A throwaway signing home and its pinned key, as ~/.larmu-signing and desktopApp/packaging/linux are laid out.
key() { # <dir> <name>
    mkdir -p -m 700 "$1/gnupg"
    GNUPGHOME="$1/gnupg" gpg --batch --pinentry-mode loopback --passphrase '' --quick-generate-key "$2 <test@larmu.invalid>" rsa2048 sign,cert never 2>/dev/null
    GNUPGHOME="$1/gnupg" gpg --list-keys --with-colons 2>/dev/null | awk -F: '/^fpr/{print $10; exit}' > "$1/fingerprint"
}
key "$t/signing" "Larmu test"
key "$t/other" "Someone else"
mkdir "$t/keys"
GNUPGHOME="$t/signing/gnupg" gpg --export > "$t/keys/larmu.gpg"
GNUPGHOME="$t/signing/gnupg" gpg --export --armor > "$t/keys/larmu.asc"
cp "$t/signing/fingerprint" "$t/keys/fingerprint"
export LARMU_SIGNING_HOME="$t/signing" LARMU_REPO_KEYS="$t/keys"

# Stand-ins named and versioned like the real ones.
mkdir -p "$t/pkgs"
deb() { # <version> [content]
    local d="$t/deb-$1"; mkdir -p "$d/DEBIAN" "$d/opt/larmu"
    printf 'Package: larmu\nVersion: %s-1\nArchitecture: amd64\nMaintainer: Larmu <noreply@larmu.app>\nDescription: Larmu alarms\n' "$1" > "$d/DEBIAN/control"
    echo "${2:-$1}" > "$d/opt/larmu/version"
    dpkg-deb --root-owner-group -b "$d" "$t/pkgs/larmu_$1-1_amd64.deb" >/dev/null
}
rpmpkg() { # <version> [content]
    local d="$t/rpm-$1"; mkdir -p "$d"
    cat > "$d/larmu.spec" <<EOF
Name: larmu
Version: $1
Release: 1
Summary: Larmu alarms
License: LicenseRef-Larmu
BuildArch: x86_64
%description
Stand-in.
%install
mkdir -p %{buildroot}/opt/larmu && echo '${2:-$1}' > %{buildroot}/opt/larmu/version
%files
/opt/larmu/version
EOF
    rpmbuild -bb --quiet --define "_topdir $d/top" --define "_rpmdir $t/pkgs" \
        --define '_build_name_fmt %%{NAME}-%%{VERSION}-%%{RELEASE}.%%{ARCH}.rpm' "$d/larmu.spec" >/dev/null 2>&1 || fail "rpmbuild $1"
}
for v in 0.0.1 0.0.2 0.0.3 0.0.4; do deb $v; rpmpkg $v; done
repo="$t/repo"
pub() { "$here/publish.sh" "$@" > "$t/out" 2>&1; }

pub "$repo" "$t/pkgs/larmu_0.0.1-1_amd64.deb" "$t/pkgs/larmu-0.0.1-1.x86_64.rpm" || { cat "$t/out"; fail "first publish"; }
[ "$(cat "$repo/updates/linux.json")" = '{"version":"0.0.1"}' ] || fail "linux.json after the first"
ok "first publish: one version in each format, updates/linux.json 0.0.1"

for v in 0.0.2 0.0.3 0.0.4; do pub "$repo" "$t/pkgs/larmu_$v-1_amd64.deb" "$t/pkgs/larmu-$v-1.x86_64.rpm" || { cat "$t/out"; fail "publish $v"; }; done
[ "$(ls "$repo/apt/pool/main/l/larmu" | tr '\n' ' ')" = "larmu_0.0.2-1_amd64.deb larmu_0.0.3-1_amd64.deb larmu_0.0.4-1_amd64.deb " ] || fail "apt keeps 3: $(ls "$repo/apt/pool/main/l/larmu")"
[ "$(ls "$repo/rpm/packages" | tr '\n' ' ')" = "larmu-0.0.2-1.x86_64.rpm larmu-0.0.3-1.x86_64.rpm larmu-0.0.4-1.x86_64.rpm " ] || fail "rpm keeps 3: $(ls "$repo/rpm/packages")"
[ "$(grep -c '^Version: ' "$repo/apt/dists/stable/main/binary-amd64/Packages")" = 3 ] || fail "Packages lists 3"
primary=$(sed -n 's/.*href="\(repodata\/[^"]*primary.xml.gz\)".*/\1/p' "$repo/rpm/repodata/repomd.xml")
[ "$(zcat "$repo/rpm/$primary" | grep -c '<package type="rpm">')" = 3 ] || fail "primary.xml lists 3"
[[ "$primary" =~ ^repodata/[0-9a-f]{64}-primary.xml.gz$ ]] || fail "unique metadata names: $primary"
[ "$(cat "$repo/updates/linux.json")" = '{"version":"0.0.4"}' ] || fail "linux.json 0.0.4"
grep -q '^Acquire-By-Hash: yes$' "$repo/apt/dists/stable/Release" || fail "by-hash"
sha=$(sed -n '/^SHA256:/,$p' "$repo/apt/dists/stable/Release" | awk '$3 == "main/binary-amd64/Packages.gz" {print $1; exit}')
cmp -s "$repo/apt/dists/stable/main/binary-amd64/by-hash/SHA256/$sha" "$repo/apt/dists/stable/main/binary-amd64/Packages.gz" || fail "by-hash copy of Packages.gz"
if grep -q '^MD5Sum:\|^SHA1:' "$repo/apt/dists/stable/Release"; then fail "no MD5/SHA1 in Release"; fi
ok "four versions: the newest 3 kept in pool, Packages, packages/ and primary.xml; by-hash; linux.json 0.0.4"

mkdir -m 700 "$t/gpgv"
gpgv --homedir "$t/gpgv" --keyring "$t/keys/larmu.gpg" "$repo/apt/dists/stable/InRelease" 2>/dev/null || fail "InRelease"
gpgv --homedir "$t/gpgv" --keyring "$t/keys/larmu.gpg" "$repo/rpm/repodata/repomd.xml.asc" "$repo/rpm/repodata/repomd.xml" 2>/dev/null || fail "repomd.xml.asc"
GNUPGHOME="$t/other/gnupg" gpg --export > "$t/other.gpg"
if gpgv --homedir "$t/gpgv" --keyring "$t/other.gpg" "$repo/apt/dists/stable/InRelease" 2>/dev/null; then fail "InRelease verified with another key"; fi
mkdir -p "$t/rpmdb" && rpmkeys --dbpath "$t/rpmdb" --import "$t/keys/larmu.asc"
for f in "$repo"/rpm/packages/*.rpm; do LC_ALL=C rpmkeys --dbpath "$t/rpmdb" --checksig "$f" | grep -q 'digests signatures OK' || fail "rpm signature $f"; done
for f in larmu.gpg larmu.asc; do cmp -s "$repo/apt/$f" "$t/keys/$f" || fail "apt/$f"; done
cmp -s "$repo/rpm/larmu.asc" "$t/keys/larmu.asc" || fail "rpm/larmu.asc"
grep -q '^repo_gpgcheck=1$' "$repo/rpm/larmu.repo" || fail "larmu.repo"
[ -z "$(find "$repo" -type f ! -perm 0644)" ] && [ -z "$(find "$repo" -type d ! -perm 0755)" ] || fail "modes 644/755"
ok "signatures verify with the pinned public key alone, not with another key; rpms signed; keys and larmu.repo; modes"

pkgsums() { (cd "$repo" && sha256sum apt/pool/main/l/larmu/* rpm/packages/*); }
before=$(pkgsums)
pub "$repo" "$t/pkgs/larmu_0.0.4-1_amd64.deb" "$t/pkgs/larmu-0.0.4-1.x86_64.rpm" || { cat "$t/out"; fail "the same files again"; }
grep -q 'already there' "$t/out" || fail "said already there"
[ "$before" = "$(pkgsums)" ] || fail "the packages changed"
ok "the same packages again: no change to the packages"

deb 0.0.4 other-content; rpmpkg 0.0.4 other-content
before=$(cd "$repo" && find . -type f -exec sha256sum {} + | sort)
if pub "$repo" "$t/pkgs/larmu_0.0.4-1_amd64.deb"; then fail "other .deb content under 0.0.4 accepted"; fi
grep -q 'bump the version' "$t/out" || fail "said bump"
if pub "$repo" "$t/pkgs/larmu-0.0.4-1.x86_64.rpm"; then fail "other .rpm content under 0.0.4 accepted"; fi
[ "$before" = "$(cd "$repo" && find . -type f -exec sha256sum {} + | sort)" ] || fail "a failed run changed the folder"
[ ! -e "$repo.new" ] || fail "the failed run left $repo.new"
ok "other content under a published version is refused; the folder is left as it was"

deb 0.0.5
if LARMU_SIGNING_HOME="$t/other" pub "$repo" "$t/pkgs/larmu_0.0.5-1_amd64.deb"; then fail "signed with a key that is not pinned"; fi
grep -q 'not the pinned one' "$t/out" || fail "said not pinned"
[ "$before" = "$(cd "$repo" && find . -type f -exec sha256sum {} + | sort)" ] || fail "the refused key changed the folder"
ok "a signing key that is not the pinned one is refused before anything is written"

# A fingerprint file that is empty or not 40 hex digits never passes (two empty files would compare equal).
mkdir "$t/badkeys"; cp "$t/keys/larmu.gpg" "$t/keys/larmu.asc" "$t/badkeys/"; : > "$t/badkeys/fingerprint"
mkdir "$t/badsigning"; cp -a "$t/signing/gnupg" "$t/badsigning/"; : > "$t/badsigning/fingerprint"
if LARMU_REPO_KEYS="$t/badkeys" LARMU_SIGNING_HOME="$t/badsigning" pub "$repo" "$t/pkgs/larmu_0.0.5-1_amd64.deb"; then fail "empty fingerprints accepted"; fi
grep -q 'no fingerprint' "$t/out" || { cat "$t/out"; fail "said no fingerprint"; }
echo "not-a-fingerprint" > "$t/badkeys/fingerprint"
if LARMU_REPO_KEYS="$t/badkeys" pub "$repo" "$t/pkgs/larmu_0.0.5-1_amd64.deb"; then fail "an odd fingerprint accepted"; fi
[ "$before" = "$(cd "$repo" && find . -type f -exec sha256sum {} + | sort)" ] || fail "a refused fingerprint changed the folder"
ok "an empty or malformed fingerprint file is refused, even when both are empty"

echo "all publish.sh tests passed"
