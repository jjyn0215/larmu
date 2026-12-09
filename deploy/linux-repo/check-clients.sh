#!/usr/bin/env bash
# Checks the repositories as real clients use them (docs/m10-linux-verification.md, LXC): publishes two versions with the
# signing key into a temporary folder, serves it on 127.0.0.1 with copies signed by another key (badsig) and with a changed index
# or a package signed by another key (tampered), and runs clients/deb.sh in debian:12 and ubuntu:24.04 and clients/rpm.sh in
# fedora:41 (docker, host network; the distributions' own mirrors for the dependencies). Run it through larmu-heavy.
#   deploy/linux-repo/check-clients.sh <old.deb> <new.deb> <old.rpm> <new.rpm> [image...]
# The images it pulls are removed at the end unless they were there before; nothing else of Docker is touched.
set -euo pipefail
umask 022
here=$(cd "$(dirname "$0")" && pwd)
[ $# -ge 4 ] || { echo "usage: check-clients.sh <old.deb> <new.deb> <old.rpm> <new.rpm> [image...]" >&2; exit 2; }
old_deb=$1 new_deb=$2 old_rpm=$3 new_rpm=$4; shift 4
images=("$@"); [ ${#images[@]} -gt 0 ] || images=(debian:12 ubuntu:24.04 fedora:41)
port=${LARMU_REPO_PORT:-18080}
t=$(mktemp -d)
server=
pulled=()
cleanup() {
    [ -n "$server" ] && kill "$server" 2>/dev/null || true
    for image in ${pulled[@]+"${pulled[@]}"}; do docker image rm "$image" > /dev/null 2>&1 || true; done
    rm -rf "$t"
}
trap cleanup EXIT

mkdir -p "$t/pkgs" "$t/www"
cp "$old_deb" "$t/pkgs/old.deb"; cp "$new_deb" "$t/pkgs/new.deb"; cp "$old_rpm" "$t/pkgs/old.rpm"; cp "$new_rpm" "$t/pkgs/new.rpm"
chmod -R a+rX "$t/pkgs"

# The repository as it would be after two releases: 0.1.0, then 0.1.1.
"$here/publish.sh" "$t/www/good" "$t/pkgs/old.deb" "$t/pkgs/old.rpm"
"$here/publish.sh" "$t/www/good" "$t/pkgs/new.deb" "$t/pkgs/new.rpm"

# Another key, as someone without ours would sign.
mkdir -m 700 "$t/other"
GNUPGHOME="$t/other" gpg --batch --pinentry-mode loopback --passphrase '' --quick-generate-key 'Not Larmu <x@larmu.invalid>' rsa3072 sign,cert never 2>/dev/null
other=$(GNUPGHOME="$t/other" gpg --list-keys --with-colons 2>/dev/null | awk -F: '/^fpr/{print $10; exit}')
osign() { GNUPGHOME="$t/other" gpg --batch --yes --local-user "$other" "$@"; }

# badsig: the same files, the signatures made by the other key.
cp -a "$t/www/good" "$t/www/badsig"
(cd "$t/www/badsig/apt/dists/stable" && osign --clearsign -o InRelease Release && osign --detach-sign --armor -o Release.gpg Release)
(cd "$t/www/badsig/rpm/repodata" && osign --detach-sign --armor -o repomd.xml.asc repomd.xml)

# tampered: apt's index changed under the good InRelease (every copy apt may fetch: the plain files and their by-hash copies
# under SHA256 and SHA512, apt takes the strongest); the rpm 0.1.1 signed by the other key, with metadata made and signed with
# our key (only the package's own signature stands between it and the system).
cp -a "$t/www/good" "$t/www/tampered"
bin="$t/www/tampered/apt/dists/stable/main/binary-amd64"
good="$t/www/good/apt/dists/stable/main/binary-amd64"
sed -i 's/^Version: 0.1.1-1$/Version: 0.1.9-1/' "$bin/Packages"
gzip -9n -c "$bin/Packages" > "$bin/Packages.gz"
for f in "$bin"/by-hash/*/*; do
    if cmp -s "$f" "$good/Packages.gz"; then cp "$bin/Packages.gz" "$f"; elif cmp -s "$f" "$good/Packages"; then cp "$bin/Packages" "$f"; fi
done
if grep -rq 'Version: 0.1.1-1' "$bin" || zcat "$bin"/Packages.gz | grep -q 'Version: 0.1.1-1'; then echo "tampering missed a copy" >&2; exit 1; fi
tampered_rpm="$t/www/tampered/rpm/packages/larmu-0.1.1-1.x86_64.rpm"
rm -f "$tampered_rpm"; cp "$t/pkgs/new.rpm" "$tampered_rpm"
rpmsign --addsign --define "__gpg $(command -v gpg)" --define "_gpg_path $t/other" --define "_gpg_name $other" \
    --define "_gpg_digest_algo sha256" --define "_gpg_sign_cmd_extra_args --batch" "$tampered_rpm" < /dev/null > /dev/null 2>&1
(cd "$t/www/tampered/rpm" && rm -rf repodata && createrepo_c --quiet --unique-md-filenames --checksum sha256 . \
    && GNUPGHOME="${LARMU_SIGNING_HOME:-$HOME/.larmu-signing}/gnupg" gpg --batch --yes --local-user "$(tr -d ' \n' < "${LARMU_SIGNING_HOME:-$HOME/.larmu-signing}/fingerprint")" \
        --detach-sign --armor -o repodata/repomd.xml.asc repodata/repomd.xml)
chmod -R a+rX "$t/www"

python3 -m http.server --bind 127.0.0.1 --directory "$t/www" "$port" > "$t/http.log" 2>&1 &
server=$!
for _ in $(seq 50); do curl -fsS -o /dev/null "http://127.0.0.1:$port/good/updates/linux.json" 2>/dev/null && break; sleep 0.2; done
echo "serving good, badsig and tampered on 127.0.0.1:$port; updates/linux.json: $(cat "$t/www/good/updates/linux.json")"

status=0
for image in "${images[@]}"; do
    if ! docker image inspect "$image" > /dev/null 2>&1; then docker pull -q "$image" > /dev/null; pulled+=("$image"); fi
    case "$image" in fedora*|*rhel*|*rocky*|*alma*) script=rpm.sh ;; *) script=deb.sh ;; esac
    echo "### $image ($script)"
    if ! docker run --rm --network host -v "$t/pkgs:/pkgs:ro" -v "$here/clients:/check:ro" "$image" sh "/check/$script" "http://127.0.0.1:$port"; then
        echo "### $image FAILED"; status=1
    fi
done
exit $status
