#!/usr/bin/env bash
# The CJK font the shared UI's language sheets measure Japanese with (LanguageSheets cut and orphan checks, ui-contract/README):
# Noto Sans JP, the same file as the dev LXC's ~/.local/share/fonts/larmu-cjk (google/fonts, OFL), pinned by commit and hash.
# Without it the runner draws Japanese with another font or none, and the checks measure other widths.
set -euo pipefail
commit=66a36c8c94b1a5d992ee4e7f392fccfe4945767c
sha256=c2f3b4d463500a2ddcd3849cded1fceeb9fd6d1c32e6cbecd568453ba50fc68f
echo "fonts for ja before: $(fc-list :lang=ja family | sort -u | paste -sd '|' -)"
dir=~/.local/share/fonts/larmu-cjk
mkdir -p "$dir"
curl -fsSL -o "$dir/NotoSansJP.ttf" "https://raw.githubusercontent.com/google/fonts/$commit/ofl/notosansjp/NotoSansJP%5Bwght%5D.ttf"
echo "$sha256  $dir/NotoSansJP.ttf" | sha256sum -c -
fc-cache -f "$dir" > /dev/null
echo "sans-serif for ja: $(fc-match -s 'sans-serif:lang=ja' | head -3 | paste -sd '|' -)"
