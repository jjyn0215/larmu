#!/usr/bin/env bash
# Pushes a local branch to the public GitHub repository (github.com/jjyn0215/larmu) so that GitHub Actions verifies it
# (tools/ci-status.sh, AGENTS.md), never as the local history is: without presentation/ and with every private pattern replaced.
#
#   tools/push-branch.sh <branch>                 local <branch> → origin <branch> (a work branch; replaces a rewritten one)
#   tools/push-branch.sh --main                   local master → origin main (only when the user asks; fast-forward only)
#   tools/push-branch.sh --main --rewrite-main    the same, replacing origin main's history (force; only with the user's approval)
#   tools/push-branch.sh --delete <branch>        deletes origin <branch> (a work branch, after it was merged)
#   tools/push-branch.sh --list                   origin's branches
#   --dry-run                                     everything up to the push (filter, checks) or the deletion, nothing sent
#
# Private patterns: ~/.config/larmu/private-patterns (LARMU_PRIVATE_PATTERNS), outside the repository, mode 600, one Python
# regular expression per line; never printed (an error names a line number), never written into the repository (the
# temporary files are under /tmp, whatever TMPDIR says). Missing or empty: nothing is pushed.
# A fresh clone of the branch is filtered with git-filter-repo (presentation/ out, each pattern → <redacted> in files and commit
# messages) and checked by tools/push_check.py: every object reachable from it (merges included) free of the patterns (each
# field on its own: names and emails, messages, ref names, full paths, contents), of presentation/ and of secret files
# (.gitignore's secrets block, as git reads it). Any failure stops before the push. The local repository is never rewritten. The filter is
# deterministic, so the same commits give the same ids on each push (main fast-forwards) while the patterns stay the same.
# Rules (user decisions 2026-12-13): work branches may be pushed without asking, main only on the user's request, a force push
# or a deletion only ever touches a work branch; replacing main's history is the user's call.
set -euo pipefail
# Read whole before it runs ({ … }): a checkout or merge while it waits must not change the running script.
{
# git works only on what each command names (-C): nothing from the environment points it at another repository.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_OBJECT_DIRECTORY GIT_ALTERNATE_OBJECT_DIRECTORIES GIT_COMMON_DIR
url=${LARMU_PUSH_URL:-https://github.com/jjyn0215/larmu.git}
patterns=${LARMU_PRIVATE_PATTERNS:-$HOME/.config/larmu/private-patterns}
usage() { sed -n '2,14p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
protected() { case "$1" in main | master | HEAD | refs/* | -*) return 0 ;; *) return 1 ;; esac; }
# Errors are fixed messages: no ref name given, nothing git prints (it can name refs and paths).
stop() { echo "stop: $*" >&2; exit 1; }

mode= dry=0 rewrite=0 branch=
set_mode() { [ -z "$mode" ] || stop "--$mode and --$1 cannot be used together"; mode=$1; }
while [ $# -gt 0 ]; do
  case "$1" in
    --main) set_mode main ;;
    --delete) set_mode delete ;;
    --list) set_mode list ;;
    --rewrite-main) rewrite=1 ;;
    --dry-run) dry=1 ;;
    -h | --help) usage ;;
    -*) echo "unknown option" >&2; usage ;;
    *) [ -z "$branch" ] || usage; branch=$1 ;;
  esac
  shift
done
[ -n "$mode" ] || mode=branch
[ "$rewrite" = 0 ] || [ "$mode" = main ] || stop "--rewrite-main goes with --main only"

case "$mode" in
  list)
    [ -z "$branch" ] || usage
    git ls-remote --heads "$url"
    exit 0 ;;
  delete)
    [ -n "$branch" ] || usage
    protected "$branch" && stop "refusing to delete main, master or a ref path (only work branches)"
    if [ "$dry" = 1 ]; then echo "dry run: would delete origin $branch"; exit 0; fi
    git push --no-follow-tags "$url" ":refs/heads/$branch" 2> /dev/null || stop "origin did not delete the branch"
    echo "deleted origin $branch"
    exit 0 ;;
  main)
    [ -z "$branch" ] || [ "$branch" = master ] || stop "--main publishes master only"
    branch=master target=main ;;
  branch)
    [ -n "$branch" ] || usage
    protected "$branch" && stop "refusing to push main, master or a ref path as a work branch (main: --main, on the user's request)"
    target=$branch ;;
esac

here=$(cd "$(dirname "$0")" && pwd)
src=${LARMU_PUSH_SOURCE:-$(git -C "$here" rev-parse --path-format=absolute --git-common-dir)}
python3 -I "$here/push_check.py" patterns "$patterns" || stop "no usable private patterns file"
local_sha=$(git -C "$src" rev-parse --verify -q "refs/heads/$branch^{commit}") || stop "no such local branch"
# A worktree on this branch with changes not committed: they are not part of the push.
worktrees=$(git -C "$src" worktree list --porcelain)
while read -r line; do
  case "$line" in
    "worktree "*) wt=${line#worktree } ;;
    "branch refs/heads/$branch")
      if [ -n "$(git -C "$wt" status --porcelain --untracked-files=no)" ]; then echo "note: $wt has uncommitted changes; only commits are pushed" >&2; fi ;;
  esac
done <<<"$worktrees"

if ! command -v git-filter-repo >/dev/null; then
  if [ ! -x /tmp/gfr-venv/bin/git-filter-repo ]; then
    echo "installing git-filter-repo into /tmp/gfr-venv" >&2
    # The version the published ids were made with: another one may filter to other ids.
    python3 -m venv /tmp/gfr-venv && /tmp/gfr-venv/bin/pip install -q git-filter-repo==2.47.0
  fi
  PATH=/tmp/gfr-venv/bin:$PATH
fi

umask 077
# The clone and the replacement expressions in a folder of their own (mode 700) under /tmp, gone on exit: not under TMPDIR,
# which may point into a work tree. The checks' own temporary files go there too.
work=$(mktemp -d /tmp/larmu-push.XXXXXXXX)
trap 'rm -rf "$work"' EXIT
[ "$(git -C "$work" rev-parse --is-inside-work-tree 2> /dev/null)" != true ] || stop "$work is inside a git work tree"
export TMPDIR=$work
# The filter, the check and the push all name this clone.
clone=$work/r
git clone -q --no-local --no-tags --single-branch --branch "$branch" "$src" "$clone" 2> /dev/null || stop "could not clone the branch"
python3 -I "$here/push_check.py" replacements "$patterns" > "$work/replace" || stop "replacements"
git -C "$clone" filter-repo --force --path presentation/ --invert-paths \
  --replace-text "$work/replace" --replace-message "$work/replace" > /dev/null 2>&1 || stop "git-filter-repo failed"
rm -f "$work/replace"
sha=$(git -C "$clone" rev-parse --verify -q "HEAD^{commit}") || stop "the filtered clone has no commit"
# Only what this check passes is pushed: every ref, commit (message included), tree and blob of the filtered clone, and the
# commit pushed (sha) among those it read.
python3 -I "$here/push_check.py" verify "$patterns" "$clone" "$sha" || stop "the filtered history did not pass the checks; nothing pushed"

if [ "$mode" = main ]; then
  remote=$(git ls-remote "$url" refs/heads/main 2> /dev/null) || stop "could not read origin main"
  lease=${remote%%$'\t'*}
  if [ "$dry" = 1 ]; then echo "dry run: master $local_sha → main $sha (origin main ${lease:-absent}; not pushed)"; exit 0; fi
  if [ "$rewrite" = 1 ]; then
    git -C "$clone" push --no-follow-tags --force-with-lease="refs/heads/main:$lease" "$url" "$sha:refs/heads/main" 2> /dev/null ||
      stop "origin main was not replaced (it changed since it was read, or no access)"
  else
    git -C "$clone" push --no-follow-tags "$url" "$sha:refs/heads/main" 2> /dev/null ||
      stop "origin main did not take a fast-forward (or no access); replacing its history (--rewrite-main) is the user's decision"
  fi
else
  remote=$(git ls-remote "$url" "refs/heads/$target" 2> /dev/null) || stop "could not read the branch on origin"
  lease=${remote%%$'\t'*}
  if [ "$dry" = 1 ]; then echo "dry run: $branch $local_sha → $target $sha (origin ${lease:-absent}; not pushed)"; exit 0; fi
  git -C "$clone" push --no-follow-tags --force-with-lease="refs/heads/$target:$lease" "$url" "$sha:refs/heads/$target" 2> /dev/null ||
    stop "origin did not take the branch (it changed since it was read, or no access)"
fi
# For tools/ci-status.sh: which local commit the pushed one is.
mkdir -p "$src/larmu-pushed/$(dirname "$target")"
echo "$local_sha $sha $(date -u +%FT%TZ)" > "$src/larmu-pushed/$target"
echo "pushed $branch $local_sha → origin $target $sha"
echo "CI: tools/ci-status.sh $target"
exit 0
}
