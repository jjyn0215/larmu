#!/bin/sh
# Builds the production web (pnpm build) and the web check's app page, then lays them out in $1 (Caddy's /srv):
#   app.html       the web check entry (dev token source), app.prod.html the production page (swap with `swap-app.sh prod`).
set -eu
out=${1:?site dir}
web=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
cd "$web"
VITE_FIREBASE_AUTH_DOMAIN=${VITE_FIREBASE_AUTH_DOMAIN:-larmu.app} pnpm build
WEBCHECK_OUT="$tmp" pnpm exec vite build --config webcheck/vite.harness.config.ts
rm -rf "$out"; mkdir -p "$out"
cp -a dist/. "$out/"
cp "$out/app.html" "$out/app.prod.html"
cp -an "$tmp/assets/." "$out/assets/"
cp "$tmp/app.html" "$out/app.webcheck.html"
cp "$tmp/app.html" "$out/app.html"
rm -rf "$tmp"
echo "assembled $out"
