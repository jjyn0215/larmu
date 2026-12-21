#!/usr/bin/env bash
# The Hangul font the web e2e draws Korean with: Noto Sans KR (google/fonts, OFL), pinned by commit and hash, as for Japanese in
# install-cjk-font.sh. The runner has no Hangul font, so its first paint showed boxes until the web font came and the Korean
# lines wrapped again, moving the landing's hero (e2e/landing.spec.ts layout-shift checks); a Korean visitor's system, like
# the dev LXC, has one. Release 0.2.4, user decision 2026-12-21.
set -euo pipefail
commit=66a36c8c94b1a5d992ee4e7f392fccfe4945767c
sha256=194018e6b2b293a7964f037b25c0249ce1418bc9ab3c971060a03aa57861e252
echo "fonts for ko before: $(fc-list :lang=ko family | sort -u | paste -sd '|' -)"
dir=~/.local/share/fonts/larmu-ko
mkdir -p "$dir"
curl -fsSL -o "$dir/NotoSansKR.ttf" "https://raw.githubusercontent.com/google/fonts/$commit/ofl/notosanskr/NotoSansKR%5Bwght%5D.ttf"
echo "$sha256  $dir/NotoSansKR.ttf" | sha256sum -c -
fc-cache -f "$dir" > /dev/null
echo "sans-serif for ko: $(fc-match -s 'sans-serif:lang=ko' | head -3 | paste -sd '|' -)"
