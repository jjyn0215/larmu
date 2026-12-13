#!/usr/bin/env bash
# Waits for the GitHub Actions runs of a pushed branch (tools/push-branch.sh) and summarizes them: each workflow and job with
# its time, and for a failed job the failed steps, the failure lines of its log (Gradle prints a failed test's message in CI)
# and the log's tail, plus the run's artifacts (test reports, Playwright traces) and how to download them.
#
#   tools/ci-status.sh <branch> [--sha <sha>] [--no-wait] [--timeout <minutes>] [--tail <lines>]
#
# The commit is origin <branch>'s head unless --sha names one (the filtered id push-branch.sh prints). Exit 0: every run
# succeeded; 1: a run failed or was cancelled; 2: still running (--no-wait) or the timeout passed; 3: no run for the commit.
set -euo pipefail
# Read whole before it runs ({ … }): a checkout or merge while it waits must not change the running script.
{
repo=jjyn0215/larmu
branch= sha= wait=1 timeout=90 tail=80
while [ $# -gt 0 ]; do
  case "$1" in
    --sha) sha=$2; shift ;;
    --no-wait) wait=0 ;;
    --timeout) timeout=$2; shift ;;
    --tail) tail=$2; shift ;;
    -h | --help) sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    -*) echo "unknown option $1" >&2; exit 2 ;;
    *) branch=$1 ;;
  esac
  shift
done
[ -n "$branch" ] || [ -n "$sha" ] || { echo "usage: tools/ci-status.sh <branch> [--sha <sha>] [--no-wait] [--timeout <minutes>] [--tail <lines>]" >&2; exit 2; }
[ -n "$sha" ] || sha=$(gh api "repos/$repo/branches/$branch" --jq .commit.sha)

# Whether the local branch has moved on since the push (push-branch.sh records which local commit it pushed).
here=$(cd "$(dirname "$0")" && pwd)
src=$(git -C "$here" rev-parse --path-format=absolute --git-common-dir 2>/dev/null || true)
if [ -n "$branch" ] && [ -n "$src" ] && [ -f "$src/larmu-pushed/$branch" ]; then
  read -r pushed_local pushed_sha _ < "$src/larmu-pushed/$branch"
  now=$(git -C "$src" rev-parse -q --verify "refs/heads/$branch" 2>/dev/null || true)
  [ "$pushed_sha" = "$sha" ] || echo "note: origin $branch is ${sha:0:10}, the last push from here was ${pushed_sha:0:10}"
  [ -z "$now" ] || [ "$now" = "$pushed_local" ] || echo "note: local $branch (${now:0:10}) has commits after the pushed one (${pushed_local:0:10}); push again to verify them"
fi
echo "commit ${sha:0:10}${branch:+ (origin $branch)}"

# The newest run of each workflow for the commit (a manual run after a push one replaces it; the API lists newest first).
runs() { gh api "repos/$repo/actions/runs?head_sha=$sha&per_page=100" --jq '.workflow_runs[] | [.id, .name, .status, (.conclusion // "-"), .run_number, .html_url] | @tsv' | awk -F'\t' '!seen[$2]++'; }
deadline=$(( $(date +%s) + timeout * 60 ))
appear=$(( $(date +%s) + 180 ))
last=
while :; do
  # A failed API call (network, rate limit) is retried, not taken for "no run".
  list=$(runs) || { echo "$(date +%H:%M:%S) GitHub API call failed, retrying" >&2; sleep 30; continue; }
  if [ -z "$list" ]; then
    if [ "$wait" = 0 ] || [ "$(date +%s)" -ge "$appear" ]; then echo "no workflow run for ${sha:0:10}"; exit 3; fi
    sleep 15; continue
  fi
  pending=$(awk -F'\t' '$3 != "completed"' <<<"$list" | wc -l)
  [ "$pending" = 0 ] && break
  if [ "$wait" = 0 ]; then break; fi
  if [ "$(date +%s)" -ge "$deadline" ]; then echo "timeout after $timeout minutes"; break; fi
  # One line when something changed: each run's jobs done/total.
  line=$(while IFS=$'\t' read -r id name status _; do
    gh api "repos/$repo/actions/runs/$id/jobs?per_page=100" --jq "\"$name \" + ([.jobs[] | select(.status == \"completed\")] | length | tostring) + \"/\" + (.jobs | length | tostring)" || true
  done <<<"$list" | paste -sd ' ' -)
  [ "$line" = "$last" ] || { echo "$(date +%H:%M:%S) waiting: $line"; last=$line; }
  sleep 30
done

failed=0 running=0
while IFS=$'\t' read -r id name status conclusion number url; do
  echo
  echo "== $name #$number: ${conclusion/-/$status} $url"
  [ "$status" = completed ] || running=1
  [ "$status" != completed ] || [ "$conclusion" = success ] || [ "$conclusion" = skipped ] || failed=1
  gh api "repos/$repo/actions/runs/$id/jobs?per_page=100" --jq '.jobs[] | [.id, .name, .status, (.conclusion // "-"),
      (if .completed_at and .started_at then ((.completed_at | fromdateiso8601) - (.started_at | fromdateiso8601)) else -1 end),
      ([.steps[]? | select(.conclusion == "failure") | .name] | join("; "))] | @tsv' |
  while IFS=$'\t' read -r jid jname jstatus jconclusion secs steps; do
    if [ "$secs" -ge 0 ]; then t="$((secs / 60))m$((secs % 60))s"; else t="…"; fi
    case "$jconclusion" in success) mark=ok ;; skipped) mark=skip ;; cancelled) mark=CANCEL ;; -) mark=$jstatus ;; *) mark=FAIL ;; esac
    printf '  %-5s %-42s %8s %s\n' "$mark" "$jname" "$t" "${steps:+— step: $steps}"
    if [ "$mark" = FAIL ]; then
      # Up to the first error mark: the failed step's output, not the post-job cleanup after it.
      log=$(gh api "repos/$repo/actions/jobs/$jid/logs" 2>/dev/null | sed -E 's/^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z ?//' |
        awk '{print} /^##\[error\]/{exit}' || true)
      echo "    --- failure lines"
      grep -E '(FAILED|AssertionError|Exception:|^e: |error:|Error:|✘|\[error\]|expect\(|Expected:|Received:|What went wrong)' <<<"$log" | grep -vE '^##\[group\]|Post job' | head -60 | sed 's/^/    /' || true
      echo "    --- last $tail lines"
      tail -n "$tail" <<<"$log" | sed 's/^/    /'
    fi
  done
  arts=$(gh api "repos/$repo/actions/runs/$id/artifacts" --jq '.artifacts[] | "\(.name) (\(.size_in_bytes / 1048576 | floor) MB)"' 2>/dev/null || true)
  [ -z "$arts" ] || { echo "  artifacts (gh run download $id -R $repo -n <name> -D <dir>):"; sed 's/^/    /' <<<"$arts"; }
done <<<"$list"

echo
if [ "$failed" = 1 ]; then echo "result: FAILED"; exit 1; fi
if [ "$running" = 1 ]; then echo "result: still running"; exit 2; fi
echo "result: all green"
exit
}
