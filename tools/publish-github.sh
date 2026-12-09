#!/usr/bin/env bash
# Publishes master to the public GitHub repository (github.com/jjyn0215/larmu, branch main) without presentation/
# (it holds personal details; user decision 2026-12-09). The local repository is never rewritten: a fresh clone is
# filtered with git-filter-repo, which gives the same commit ids for the same input, so each publish fast-forwards.
# Run only when the user asks for a push.
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
command -v git-filter-repo >/dev/null || { echo "git-filter-repo is needed (pip install git-filter-repo in a venv)"; exit 1; }
git clone -q --no-local --single-branch --branch master "$repo" "$work/r"
cd "$work/r"
git-filter-repo --force --path presentation/ --invert-paths >/dev/null
if git log -p --all | grep -qE '<redacted>'; then echo "personal detail found, stop"; exit 1; fi
git remote add origin https://github.com/jjyn0215/larmu.git
git push origin master:main
