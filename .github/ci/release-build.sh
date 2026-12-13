#!/usr/bin/env bash
# The web's release build (pnpm -C web build:release, LARMU_RELEASE=1) as a deploy runs it, without the deploy's settings.
# 1. As the tree is: it passes, or fails only on the policy guard (web/scripts/legal.mjs: an effective date still open or not
#    after the previous version; docs/legal/effective.json is written just before a release, so between releases this guard
#    stops the build on purpose). That is a warning here, anything else fails.
# 2. With a made-up effective date after every previous version (docs/legal/effective.json in this checkout only): it must pass,
#    so the rest of the release build (strings --release, the policy pages, other placeholders) is checked on every push.
set -euo pipefail
cd "$(dirname "$0")/../.."
log=$(mktemp)
if NO_COLOR=1 pnpm -C web build:release > "$log" 2>&1; then
  echo "release build passes as the tree is"
else
  if ! grep -q 'the terms or privacy policy are not ready to publish' "$log"; then
    cat "$log"; echo "::error::release build failed, and not on the policy date guard"; exit 1
  fi
  # Only date problems may stop it: an open decision placeholder is a real failure.
  if grep -E '^docs/legal/' "$log" | grep -v '{EFFECTIVE_DATE} is still open' | grep -qv 'is not after the previous version'; then
    cat "$log"; echo "::error::release build: an open placeholder in the policies"; exit 1
  fi
  grep -E '^docs/legal/' "$log" | sed -E 's/\x1b\[[0-9;]*m//g; s/^/::warning title=release guard (expected between releases)::/'
fi
cp docs/legal/effective.json "$log.effective"
trap 'cp "$log.effective" docs/legal/effective.json' EXIT
node -e 'const fs = require("fs"), f = "docs/legal/effective.json", j = JSON.parse(fs.readFileSync(f, "utf8"));
  for (const k of Object.keys(j)) j[k] = "2099-12-31"; fs.writeFileSync(f, JSON.stringify(j) + "\n");'
pnpm -C web build:release
echo "release build passes with a made-up effective date"
