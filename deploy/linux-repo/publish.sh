#!/usr/bin/env bash
# Larmu Linux repositories (docs/m10-linux-plan.md 6.1): adds packages to the apt and rpm repository folder, keeps the newest
# versions and signs it.
#
#   deploy/linux-repo/publish.sh [--keep N] <repo-dir> <larmu_*.deb | larmu-*.rpm>...
#
# <repo-dir> is the one static folder Caddy serves at /apt, /rpm and /updates (deploy/README “Linux 저장소”): kept on the release
# machine and copied to the VM as it is. The run builds the next folder beside it (<repo-dir>.new) and swaps it in only once
# everything is signed and checked with the public key the packages carry, so a failed run leaves the folder as it was.
#
# - apt: pool/main/l/larmu/*.deb, dists/stable/main/binary-amd64/Packages(.gz) with by-hash copies, Release, InRelease and
#   Release.gpg (apt-ftparchive, gpg).
# - rpm: packages/*.rpm signed here (rpmsign), repodata/ (createrepo_c) and repodata/repomd.xml.asc.
# - updates/linux.json: {"version": "<newest>"}, what the desktop app reads once a day (“새 버전이 있어요”).
# - The public key (apt/larmu.gpg, apt/larmu.asc, rpm/larmu.asc) and rpm/larmu.repo, for setting the repository up by hand.
#
# A version once published is never replaced under the same name (caches keep pool files for a year): the same file again is
# a no-op, other content under a published version fails — bump the version. N versions are kept per format (default 3).
#
# Environment: LARMU_SIGNING_HOME (default ~/.larmu-signing: gnupg/ and fingerprint, never in git or on the VM); LARMU_REPO_KEYS
# (default desktopApp/packaging/linux: larmu.gpg, larmu.asc and fingerprint, the pinned key); tools on PATH: apt-ftparchive,
# dpkg-deb, gpg, gpgv and, for rpm, rpm, rpmsign, rpmkeys, createrepo_c.
set -euo pipefail
umask 022

die() { echo "publish: $*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || die "$1 not found${2:+ ($2)}"; }

here=$(cd "$(dirname "$0")" && pwd)
keys=${LARMU_REPO_KEYS:-$(cd "$here/../.." && pwd)/desktopApp/packaging/linux}
signing=${LARMU_SIGNING_HOME:-$HOME/.larmu-signing}
keep=3
if [ "${1:-}" = --keep ]; then keep=${2:?}; shift 2; fi
case "$keep" in ''|*[!0-9]*|0) die "--keep needs a positive number";; esac
[ $# -ge 2 ] || die "usage: publish.sh [--keep N] <repo-dir> <package>..."
repo=$1; shift

debs=(); rpms=()
for p in "$@"; do
    [ -f "$p" ] || die "no such package: $p"
    case "$p" in
        *.deb) debs+=("$(cd "$(dirname "$p")" && pwd)/$(basename "$p")") ;;
        *.rpm) rpms+=("$(cd "$(dirname "$p")" && pwd)/$(basename "$p")") ;;
        *) die "not a .deb or .rpm: $p" ;;
    esac
done
need apt-ftparchive "apt install apt-utils"; need dpkg-deb; need gpg; need gpgv
if [ ${#rpms[@]} -gt 0 ] || [ -d "$repo/rpm/packages" ]; then
    need rpm "apt install rpm"; need rpmsign "apt install rpm"; need rpmkeys "apt install rpm"; need createrepo_c "apt install createrepo-c"
fi

# The pinned key: the signing key, the public key in git (what the packages carry) and the fingerprint file must be one key.
export GNUPGHOME="$signing/gnupg"
[ -d "$GNUPGHOME" ] || die "no signing key in $GNUPGHOME"
# A fingerprint is 40 hex digits (v4 key); an empty or odd file must never compare equal to another one.
fingerprint() { [ -f "$1" ] && tr -d ' \n' < "$1" | tr 'a-f' 'A-F'; }
fpr=$(fingerprint "$keys/fingerprint" || true)
[[ "$fpr" =~ ^[0-9A-F]{40}$ ]] || die "no fingerprint in $keys/fingerprint (40 hex digits)"
[ "$(fingerprint "$signing/fingerprint" || true)" = "$fpr" ] || die "the signing key is not the pinned one ($keys/fingerprint)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
for f in larmu.gpg larmu.asc; do
    shown=$(gpg --homedir "$work" --show-keys --with-colons "$keys/$f" 2>/dev/null | awk -F: '/^fpr/{print $10}')
    [ "$shown" = "$fpr" ] || die "$keys/$f is not the pinned key alone"
done
gpg --batch --list-secret-keys "$fpr" >/dev/null 2>&1 || die "no secret key $fpr in $GNUPGHOME"
sign() { gpg --batch --yes --pinentry-mode error --local-user "$fpr" --digest-algo SHA512 "$@"; }

mkdir -p "$repo"
repo=$(cd "$repo" && pwd)
exec 9> "$repo.lock"
flock -n 9 || die "another publish is running on $repo"
stage="$repo.new"
rm -rf "$stage" "$repo.old"
trap 'rm -rf "$work" "$stage"' EXIT

# The next folder: package files as hard links (never written in place), everything else copied.
mkdir -p "$stage"
(cd "$repo" && find . -mindepth 1 -type d -print0) | (cd "$stage" && xargs -0r mkdir -p)
(cd "$repo" && find . -type f -print0) | while IFS= read -r -d '' f; do
    case "$f" in
        ./apt/pool/*|./rpm/packages/*) ln "$repo/$f" "$stage/$f" ;;
        *) cp -p "$repo/$f" "$stage/$f" ;;
    esac
done

pool="$stage/apt/pool/main/l/larmu"
mkdir -p "$pool"
for deb in ${debs[@]+"${debs[@]}"}; do
    [ "$(dpkg-deb -f "$deb" Package)" = larmu ] || die "$deb is not the larmu package"
    arch=$(dpkg-deb -f "$deb" Architecture); version=$(dpkg-deb -f "$deb" Version)
    [ "$arch" = amd64 ] || die "$deb: architecture $arch (the repository is amd64)"
    dest="$pool/larmu_${version#*:}_$arch.deb"
    if [ -e "$dest" ]; then
        cmp -s "$deb" "$dest" || die "larmu $version is already published with other content: bump the version"
        echo "apt: larmu $version already there"
    else
        cp "$deb" "$dest"; echo "apt: + larmu $version"
    fi
done

packages="$stage/rpm/packages"
# An rpm's SHA-256 header digest; an rpm without one says "(none)", which must never make two packages look the same (a failed
# substitution ends the script: set -e).
header_of() {
    local h; h=$(rpm -qp --qf '%{SHA256HEADER}' "$1" 2>/dev/null) || true
    [[ "$h" =~ ^[0-9a-f]{64}$ ]] || die "$1: no SHA-256 header digest (${h:-empty})"
    echo "$h"
}
if [ ${#rpms[@]} -gt 0 ]; then
    mkdir -p "$packages"
    gpg_bin=$(command -v gpg)
    for rpm in "${rpms[@]}"; do
        read -r name version arch < <(rpm -qp --qf '%{NAME} %{VERSION}-%{RELEASE} %{ARCH}\n' "$rpm" 2>/dev/null)
        [ "$name" = larmu ] || die "$rpm is not the larmu package"
        [ "$arch" = x86_64 ] || die "$rpm: architecture $arch (the repository is x86_64)"
        dest="$packages/larmu-$version.$arch.rpm"
        # The signature changes on every signing; the header (and the payload digest in it) does not.
        header=$(header_of "$rpm")
        if [ -e "$dest" ]; then
            existing=$(header_of "$dest")
            [ "$existing" = "$header" ] || die "larmu $version is already published with other content: bump the version"
            echo "rpm: larmu $version already there"
            continue
        fi
        cp "$rpm" "$work/sign.rpm"
        rpmsign --addsign --define "__gpg $gpg_bin" --define "_gpg_path $GNUPGHOME" --define "_gpg_name $fpr" \
            --define "_gpg_digest_algo sha256" --define "_gpg_sign_cmd_extra_args --batch --pinentry-mode error" "$work/sign.rpm" \
            < /dev/null > "$work/rpmsign.log" 2>&1 || { cat "$work/rpmsign.log" >&2; die "rpmsign failed on $rpm"; }
        mv "$work/sign.rpm" "$dest"; echo "rpm: + larmu $version (signed)"
    done
fi

# Newest N per format; the rest go (their by-hash and old metadata copies age out below).
prune() { # <dir> <ext> <version command…>
    local dir=$1 ext=$2; shift 2
    [ -d "$dir" ] || return 0
    local f
    for f in "$dir"/*."$ext"; do if [ -e "$f" ]; then printf '%s %s\n' "$("$@" "$f")" "$f"; fi; done | sort -V -k1,1 | head -n "-$keep" |
        while read -r v f; do rm -f "$f"; echo "$ext: - larmu $v"; done
}
debver() { dpkg-deb -f "$1" Version; }
rpmver() { rpm -qp --qf '%{VERSION}-%{RELEASE}' "$1" 2>/dev/null; }
prune "$pool" deb debver
prune "$packages" rpm rpmver

# apt: one suite (stable), one component (main), amd64.
cd "$stage/apt"
bin=dists/stable/main/binary-amd64
mkdir -p "$bin"
apt-ftparchive --arch amd64 packages pool/main > "$work/Packages"
mv "$work/Packages" "$bin/Packages"
gzip -9n -c "$bin/Packages" > "$work/Packages.gz" && mv "$work/Packages.gz" "$bin/Packages.gz"
rm -f dists/stable/Release dists/stable/InRelease dists/stable/Release.gpg
apt-ftparchive -o APT::FTPArchive::DoByHash=true -o APT::FTPArchive::MD5=false -o APT::FTPArchive::SHA1=false \
    -o APT::FTPArchive::Release::Origin=Larmu -o APT::FTPArchive::Release::Label=Larmu \
    -o APT::FTPArchive::Release::Suite=stable -o APT::FTPArchive::Release::Codename=stable \
    -o APT::FTPArchive::Release::Architectures=amd64 -o APT::FTPArchive::Release::Components=main \
    -o "APT::FTPArchive::Release::Description=Larmu alarms" release dists/stable > "$work/Release"
mv "$work/Release" dists/stable/Release
sign --clearsign -o dists/stable/InRelease dists/stable/Release
sign --detach-sign --armor -o dists/stable/Release.gpg dists/stable/Release
cp "$keys/larmu.gpg" "$keys/larmu.asc" .
listed=$(grep -c '^Package: larmu$' "$bin/Packages" || true)
[ "$listed" = "$(find pool -name '*.deb' | wc -l)" ] || die "Packages lists $listed of the pool's packages"

# rpm
if [ -d "$packages" ]; then
    cd "$stage/rpm"
    # Old metadata files stay two days for a client that read the previous repomd.xml.
    createrepo_c --quiet --update --unique-md-filenames --checksum sha256 --general-compress-type gz --retain-old-md-by-age 2d .
    sign --detach-sign --armor -o repodata/repomd.xml.asc repodata/repomd.xml
    cp "$keys/larmu.asc" larmu.asc
    cat > larmu.repo <<'EOF'
# The Larmu dnf repository, for setting it up by hand (the larmu package adds the same itself):
#   sudo dnf config-manager addrepo --from-repofile=https://larmu.app/rpm/larmu.repo   (dnf5; dnf4: --add-repo)
[larmu]
name=Larmu
baseurl=https://larmu.app/rpm
enabled=1
gpgcheck=1
repo_gpgcheck=1
gpgkey=https://larmu.app/rpm/larmu.asc
metadata_expire=1d
EOF
fi

# What the app compares with its own version: the newest upstream version in either format.
newest=$( { for f in "$pool"/*.deb; do if [ -e "$f" ]; then debver "$f" | sed 's/^[0-9]*://; s/-[^-]*$//'; fi; done
            if [ -d "$packages" ]; then for f in "$packages"/*.rpm; do if [ -e "$f" ]; then rpm -qp --qf '%{VERSION}\n' "$f" 2>/dev/null; fi; done; fi; } |
          sort -V | tail -n 1)
[ -n "$newest" ] || die "nothing published"
mkdir -p "$stage/updates"
printf '{"version":"%s"}\n' "$newest" > "$stage/updates/linux.json"

# Checked as a client would, with the public key alone (gpgv in an empty home: no other keyring).
cd "$stage"
mkdir -m 700 "$work/gpgv"
verify() { gpgv --homedir "$work/gpgv" --keyring "$keys/larmu.gpg" "$@" 2>/dev/null; }
verify apt/dists/stable/InRelease || die "InRelease does not verify with the pinned key"
verify apt/dists/stable/Release.gpg apt/dists/stable/Release || die "Release.gpg does not verify"
if [ -d rpm/packages ]; then
    verify rpm/repodata/repomd.xml.asc rpm/repodata/repomd.xml || die "repomd.xml.asc does not verify"
    mkdir -p "$work/rpmdb"
    rpmkeys --dbpath "$work/rpmdb" --import "$keys/larmu.asc"
    for f in rpm/packages/*.rpm; do
        out=$(LC_ALL=C rpmkeys --dbpath "$work/rpmdb" --checksig "$f") # the words matched below are rpm's English
        case "$out" in *"digests signatures OK"*) ;; *) die "$f: $out";; esac
    done
fi
find "$stage" -type d -exec chmod 0755 {} +
find "$stage" -type f -exec chmod 0644 {} +

mv "$repo" "$repo.old" && mv "$stage" "$repo" && rm -rf "$repo.old"
echo "published to $repo: apt $(ls "$repo/apt/pool/main/l/larmu" | sed -n 's/^larmu_\(.*\)_amd64\.deb$/\1/p' | sort -V | tr '\n' ' ')" \
    "rpm $( [ -d "$repo/rpm/packages" ] && ls "$repo/rpm/packages" | sed -n 's/^larmu-\(.*\)\.x86_64\.rpm$/\1/p' | sort -V | tr '\n' ' ')" \
    "newest $newest, key $fpr"
