#!/bin/sh
# swap-app.sh <site dir> prod|webcheck — which app page Caddy serves (no restart: Caddy reads it on every request).
set -eu
cp "$1/app.$2.html" "$1/app.html" && echo "app.html = $2"
