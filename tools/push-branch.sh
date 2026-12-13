#!/usr/bin/env bash
# Pushes a local branch to the public GitHub repository (github.com/jjyn0215/larmu) without presentation/ (it holds personal
# details; user decision 2026-12-09), so that GitHub Actions can verify it (tools/ci-status.sh, AGENTS.md).
#
#   tools/push-branch.sh <branch>            local <branch> → origin <branch> (a work branch; replaces a rewritten one)
#   tools/push-branch.sh --main              local master → origin main (only when the user asks; fast-forward only)
#   tools/push-branch.sh --delete <branch>   deletes origin <branch> (a work branch, after it was merged)
#   tools/push-branch.sh --list              origin's branches
#   --dry-run (with <branch> or --main)      filters and checks, pushes nothing
#
# The local repository is never rewritten: a fresh clone of the branch is filtered with git-filter-repo, which gives the same
# commit ids for the same input, so a work branch shares main's commits and main fast-forwards. Only committed work is pushed.
# Rules (user decision 2026-12-13): work branches may be pushed without asking, main only on the user's request; a force push
# or a deletion only ever touches a work branch, never main or master.
set -euo pipefail
# Read whole before it runs ({ … }): a checkout or merge while it waits must not change the running script.
{
url=https://github.com/jjyn0215/larmu.git
usage() { sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
protected() { case "$1" in main | master | HEAD | refs/*) return 0 ;; *) return 1 ;; esac; }

mode=branch dry=0 branch=
while [ $# -gt 0 ]; do
  case "$1" in
    --main) mode=main ;;
    --delete) mode=delete ;;
    --list) mode=list ;;
    --dry-run) dry=1 ;;
    -h | --help) usage ;;
    -*) echo "unknown option $1" >&2; usage ;;
    *) [ -z "$branch" ] || usage; branch=$1 ;;
  esac
  shift
done

case "$mode" in
  list)
    git ls-remote --heads "$url" | sed 's#refs/heads/##'
    exit 0 ;;
  delete)
    [ -n "$branch" ] || usage
    protected "$branch" && { echo "refusing to delete $branch (only work branches)" >&2; exit 1; }
    git push "$url" --delete "refs/heads/$branch"
    exit 0 ;;
  main)
    [ -z "$branch" ] || [ "$branch" = master ] || { echo "--main publishes master only" >&2; exit 1; }
    branch=master target=main ;;
  branch)
    [ -n "$branch" ] || usage
    protected "$branch" && { echo "refusing to push $branch as a work branch (main is published with --main, on the user's request)" >&2; exit 1; }
    target=$branch ;;
esac

here=$(cd "$(dirname "$0")" && pwd)
src=$(git -C "$here" rev-parse --path-format=absolute --git-common-dir)
local_sha=$(git -C "$src" rev-parse --verify -q "refs/heads/$branch^{commit}") || { echo "no local branch $branch" >&2; exit 1; }
# A worktree on this branch with changes not committed: they are not part of the push.
while read -r wt; do
  [ -n "$(git -C "$wt" status --porcelain --untracked-files=no 2>/dev/null)" ] && echo "note: $wt has uncommitted changes; only commits are pushed" >&2
done < <(git -C "$src" worktree list --porcelain | awk -v b="refs/heads/$branch" '/^worktree /{w=substr($0,10)} $0=="branch " b {print w}')

if ! command -v git-filter-repo >/dev/null; then
  [ -x /tmp/gfr-venv/bin/git-filter-repo ] || { echo "installing git-filter-repo into /tmp/gfr-venv" >&2
    python3 -m venv /tmp/gfr-venv && /tmp/gfr-venv/bin/pip install -q git-filter-repo; }
  PATH=/tmp/gfr-venv/bin:$PATH
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git clone -q --no-local --single-branch --branch "$branch" "$src" "$work/r"
cd "$work/r"
git-filter-repo --force --path presentation/ --invert-paths >/dev/null
# The filtered history must hold no personal detail, no presentation/ and no secret file (only .env.example is tracked).
if git log --all -p | grep -qE '<redacted>'; then echo "personal detail found, stop" >&2; exit 1; fi
paths=$(git log --all --name-only --format= | sort -u)
if grep -q '^presentation/' <<<"$paths"; then echo "presentation/ still in the history, stop" >&2; exit 1; fi
secrets=$(grep -E '(^|/)(google-services\.json|\.env[^/]*|local\.properties|[^/]*\.(jks|keystore|p12|pem|key))$' <<<"$paths" | grep -vE '(^|/)\.env\.example$' || true)
if [ -n "$secrets" ]; then echo "secret-like files in the history, stop:" >&2; echo "$secrets" >&2; exit 1; fi
sha=$(git rev-parse HEAD)

if [ "$dry" = 1 ]; then echo "dry run: $branch $local_sha → $target $sha (not pushed)"; exit 0; fi
if [ "$mode" = main ]; then
  git push "$url" "HEAD:refs/heads/main"
else
  lease=$(git ls-remote "$url" "refs/heads/$target" | cut -f1)
  git push --force-with-lease="refs/heads/$target:$lease" "$url" "HEAD:refs/heads/$target"
fi
# For tools/ci-status.sh: which local commit the pushed one is.
mkdir -p "$src/larmu-pushed/$(dirname "$target")"
echo "$local_sha $sha $(date -u +%FT%TZ)" > "$src/larmu-pushed/$target"
echo "pushed $branch $local_sha → origin $target $sha"
echo "CI: tools/ci-status.sh $target"
exit
}
