#!/usr/bin/env bash
# Turns the pre-commit hook on for this repository and every worktree of it (ADR 0030): git config core.hooksPath tools/hooks,
# in the shared config. A relative path, so each worktree runs its own tools/hooks (a branch without them runs no hook).
#   tools/hooks/install.sh              the hook only
#   tools/hooks/install.sh --gitleaks   also gitleaks into ~/.local/bin (tools/hooks/get-gitleaks.sh: pinned, checksum checked)
set -euo pipefail
hooks=$(cd "$(dirname "$0")" && pwd)
gitleaks=0
case "${1:-}" in
  '') ;;
  --gitleaks) gitleaks=1 ;;
  *) sed -n '2,6p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2 ;;
esac
top=$(git -C "$hooks" rev-parse --show-toplevel)
current=$(git -C "$top" config --get core.hooksPath || true)
if [ -n "$current" ] && [ "$current" != tools/hooks ]; then
  echo "stop: core.hooksPath is already $current; unset it first (git config --unset core.hooksPath) if tools/hooks should replace it" >&2
  exit 1
fi
common=$(git -C "$top" rev-parse --path-format=absolute --git-common-dir)
for f in "$common"/hooks/*; do
  case "$f" in *.sample | */hooks/'*') continue ;; esac
  echo "note: $f will no longer run (core.hooksPath replaces .git/hooks)" >&2
done
git -C "$top" config core.hooksPath tools/hooks
echo "core.hooksPath = $(git -C "$top" config --get core.hooksPath) (all worktrees of $common)"
if [ "$gitleaks" = 1 ]; then "$hooks/get-gitleaks.sh"; fi
