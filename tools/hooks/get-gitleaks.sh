#!/usr/bin/env bash
# Installs gitleaks for the pre-commit hook without sudo: the pinned release, its archive checked against the SHA-256 written
# here (copied from the release's gitleaks_<version>_checksums.txt and checked against it, 2026-12-21), into a folder of the
# user's (default ~/.local/bin). CI puts it in a temporary folder for tools/hooks/test.sh.
#   tools/hooks/get-gitleaks.sh [dir]
set -euo pipefail
version=8.30.1
case "$(uname -s)/$(uname -m)" in
  Linux/x86_64 | Linux/amd64) arch=x64 sha=551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb ;;
  Linux/aarch64 | Linux/arm64) arch=arm64 sha=e4a487ee7ccd7d3a7f7ec08657610aa3606637dab924210b3aee62570fb4b080 ;;
  *) echo "stop: no pinned gitleaks for $(uname -s)/$(uname -m) (the hook runs without it)" >&2; exit 1 ;;
esac
dir=${1:-$HOME/.local/bin}
if [ -x "$dir/gitleaks" ] && [ "$("$dir/gitleaks" version 2> /dev/null)" = "$version" ]; then
  echo "gitleaks $version already in $dir"
  exit 0
fi
work=$(mktemp -d /tmp/larmu-gitleaks.XXXXXXXX)
trap 'rm -rf "$work"' EXIT
curl -fsSL --proto '=https' --tlsv1.2 -o "$work/gitleaks.tar.gz" \
  "https://github.com/gitleaks/gitleaks/releases/download/v$version/gitleaks_${version}_linux_$arch.tar.gz"
echo "$sha  $work/gitleaks.tar.gz" | sha256sum -c --quiet - || { echo "stop: checksum mismatch, nothing installed" >&2; exit 1; }
tar -xzf "$work/gitleaks.tar.gz" -C "$work" gitleaks
mkdir -p "$dir"
install -m 755 "$work/gitleaks" "$dir/gitleaks"
echo "gitleaks $("$dir/gitleaks" version) in $dir"
