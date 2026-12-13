#!/usr/bin/env bash
# Tests tools/push-branch.sh, tools/push_check.py and tools/ci-status.sh with temporary repositories, a local bare "origin",
# a made-up private pattern and a fake gh (no network, no GitHub, the real patterns file untouched).
#   tools/push-tools-test.sh
set -euo pipefail
tools=$(cd "$(dirname "$0")" && pwd)
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
pass=0
ok() { echo "ok - $*"; pass=$((pass + 1)); }
fail() { echo "FAIL: $*" >&2; exit 1; }
# expect <exit code> <description> <command...>: the command's output goes to $t/out.
expect() {
  local want=$1 what=$2 got=0; shift 2
  "$@" > "$t/out" 2>&1 || got=$?
  [ "$got" = "$want" ] || { cat "$t/out" >&2; fail "$what: exit $got, expected $want"; }
  ok "$what"
}
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.invalid GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.invalid
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1

# ---------------------------------------------------------------- push-branch.sh and push_check.py
fake='FAKEID-[0-9]{4}'
secret_text=FAKEID-1234
pat="$t/patterns"
(umask 077; printf '# test pattern\n%s\n' "$fake" > "$pat")
export LARMU_PRIVATE_PATTERNS=$pat LARMU_PUSH_SOURCE="$t/src/.git" LARMU_PUSH_URL="$t/origin.git"
git init -q --bare "$t/origin.git"
git init -q -b master "$t/src"
cd "$t/src"
commit() { git add -A && git commit -q -m "$1"; }
mkdir -p presentation desktopApp/packaging/linux deploy
echo "name and student number" > presentation/slides.md
echo "API_KEY=fake" > deploy/.env.example
echo "pinned public key" > desktopApp/packaging/linux/larmu.asc
echo hello > README.md
commit base

# The checker itself on the unfiltered repository: presentation/ is found.
expect 1 "verify: presentation/ in the history is found" python3 -I "$tools/push_check.py" verify "$pat" "$t/src"
grep -q 'presentation/' "$t/out" || fail "verify names presentation/"

git checkout -q -b clean
echo "work" > work.txt
commit "work on clean"
expect 0 "dry run of a clean branch: filtered (presentation/ out) and checked" "$tools/push-branch.sh" --dry-run clean
grep -q '^dry run: clean ' "$t/out" || fail "dry run line"
[ -z "$(git --git-dir="$t/origin.git" for-each-ref)" ] || fail "a dry run pushed something"
ok "dry run sends nothing"

# One commit with the pattern in a file and in its message: the checker finds both; the push redacts them.
git checkout -q -b leak clean
echo "id $secret_text here" > notes.txt
commit "notes about $secret_text"
expect 1 "verify: one matching commit (file and message) is found" python3 -I "$tools/push_check.py" verify "$pat" "$t/src"
grep -q 'a blob notes.txt' "$t/out" || fail "verify names the blob's path"
grep -q 'a commit' "$t/out" || fail "verify finds the commit message"
grep -q "$secret_text" "$t/out" && fail "verify printed the matching text"
ok "verify does not print the matching text"
expect 0 "push of a matching commit: replaced in files and messages, then checked clean" "$tools/push-branch.sh" leak
grep -q "commit $(git --git-dir="$t/origin.git" rev-parse refs/heads/leak) among them" "$t/out" || fail "the pushed commit is not the one checked"
ok "the pushed commit is the one the check was given"
git clone -q --no-local "$t/origin.git" "$t/check-leak" --branch leak
grep -q '<redacted>' "$t/check-leak/notes.txt" || fail "the file is redacted"
git -C "$t/check-leak" log -1 --format=%B | grep -q '<redacted>' || fail "the message is redacted"
expect 0 "the pushed branch has no pattern, no presentation/, no secret" python3 -I "$tools/push_check.py" verify "$pat" "$t/check-leak"
[ -e "$t/check-leak/presentation" ] && fail "presentation/ pushed"
ok "presentation/ is not pushed"
# Given a commit, the check also answers for it: one it read from the refs, nothing else.
expect 0 "verify: the commit it checked" python3 -I "$tools/push_check.py" verify "$pat" "$t/check-leak" "$(git -C "$t/check-leak" rev-parse HEAD)"
expect 2 "verify: a commit it did not check" python3 -I "$tools/push_check.py" verify "$pat" "$t/check-leak" "$(printf '0%.0s' {1..40})"
expect 2 "verify: a tree is not a commit" python3 -I "$tools/push_check.py" verify "$pat" "$t/check-leak" "$(git -C "$t/check-leak" rev-parse 'HEAD^{tree}')"

# What a replacement cannot fix stops the push: the pattern in a path, in an author.
git checkout -q -b leak-path clean
echo x > "report-$secret_text.txt"
commit "a file named after it"
expect 1 "a pattern in a file name stops the push" "$tools/push-branch.sh" leak-path
grep -q 'nothing pushed' "$t/out" || fail "stop message"
git checkout -q -b leak-author clean
echo y > y.txt
git add -A && GIT_AUTHOR_EMAIL="$secret_text@example.invalid" git commit -q -m "authored"
expect 1 "a pattern in an author stops the push" "$tools/push-branch.sh" --dry-run leak-author
git --git-dir="$t/origin.git" rev-parse -q --verify refs/heads/leak-path > /dev/null && fail "leak-path reached origin"
ok "nothing of a stopped push reached origin"

# Each field on its own, so that ^ and $ anchor to it (2026-12-14 review): an author's or committer's name or email, a commit's
# or a tag's message, a tagger, a ref's name, the full path of a file or of a folder. Each pattern matches only that field.
(umask 077; printf '%s\n' '^Hidden Person$' '^hidden@example\.invalid$' '^Hidden message$' '^outer/inner$' 'mid/leaf\.txt' \
  '^hidden-branch$' > "$t/pfields")
author_name() { git commit -q --allow-empty -m a --author 'Hidden Person <a@example.invalid>'; }
author_email() { git commit -q --allow-empty -m a --author 'A <hidden@example.invalid>'; }
committer_name() { GIT_COMMITTER_NAME='Hidden Person' git commit -q --allow-empty -m c; }
committer_email() { GIT_COMMITTER_EMAIL=hidden@example.invalid git commit -q --allow-empty -m c; }
commit_message() { git commit -q --allow-empty -m 'Hidden message'; }
tag_message() { git tag -a v1 -m 'Hidden message'; }
tagger() { GIT_COMMITTER_NAME='Hidden Person' git tag -a v1 -m tagged; }
folder_path() { mkdir -p outer/inner && echo x > outer/inner/f.txt && git add -A && git commit -q -m folder; }
file_path() { mkdir -p x/mid && echo x > x/mid/leaf.txt && git add -A && git commit -q -m file; }
ref_name() { git branch hidden-branch; }
git init -q -b master "$t/fields"
(cd "$t/fields" && echo base > base.txt && git add -A && git commit -q -m base)
expect 0 "verify: no field pattern matches the base" python3 -I "$tools/push_check.py" verify "$t/pfields" "$t/fields"
for case in author_name author_email committer_name committer_email commit_message tag_message tagger folder_path file_path ref_name; do
  git clone -q "$t/fields" "$t/f-$case"
  (cd "$t/f-$case" && "$case")
  expect 1 "verify: a pattern matching only the $case is found" python3 -I "$tools/push_check.py" verify "$t/pfields" "$t/f-$case"
  grep -qiE 'hidden|outer|leaf' "$t/out" && fail "verify printed what matched ($case)"
done
ok "verify prints no matched field"
git checkout -q -b anchored-author clean
git commit -q --allow-empty -m authored --author 'Hidden Person <a@example.invalid>'
expect 1 "an author name only an anchored pattern matches stops the push" \
  env LARMU_PRIVATE_PATTERNS="$t/pfields" "$tools/push-branch.sh" --dry-run anchored-author

# Secret files: on a merged side branch, and only in a merge commit (in neither parent).
git checkout -q -b side clean
mkdir -p androidApp/src/release
echo '{}' > androidApp/src/release/google-services.json
commit "side adds a secret"
git checkout -q -b merged clean
echo m > m.txt
commit "main line"
git merge -q --no-edit side
expect 1 "a secret file that came in by a merge stops the push" "$tools/push-branch.sh" --dry-run merged
grep -q 'secret file androidApp/src/release/google-services.json' "$t/out" || fail "names the secret path"
git checkout -q -b side2 clean
echo s > s.txt
commit side2
git checkout -q -b evil clean
echo e > e.txt
commit "evil main line"
git merge -q --no-commit side2
echo "TOKEN=1" > .env
mkdir -p keys/.larmu-signing && echo k > keys/.larmu-signing/fingerprint
git add -A && git commit -q -m "merge side2"
git cat-file -e HEAD^1:.env 2> /dev/null && fail "setup: .env in a parent"
git cat-file -e HEAD^2:.env 2> /dev/null && fail "setup: .env in a parent"
expect 1 "a secret file only in a merge commit's tree stops the push" "$tools/push-branch.sh" --dry-run evil
grep -q 'secret file .env' "$t/out" || fail "names .env"
grep -q 'secret file keys/.larmu-signing/' "$t/out" || fail "names the signing folder"
for name in local.properties firebase-admin-x.json firebase.env app.pk8 keystore.properties upload.jks release.keystore c.p12 c.pem c.key a.gpg x-service-account-y.json GoogleService-Info.plist .env.local notes.bak notes.bak-1; do
  git checkout -q -b "s-$name" clean
  echo x > "$name"
  commit "add $name"
  expect 1 "secret file $name stops the push" "$tools/push-branch.sh" --dry-run "s-$name"
done
expect 0 ".env.example and the pinned key are allowed" python3 -I "$tools/push_check.py" verify "$pat" "$t/check-leak"
# As .gitignore reads them (git check-ignore): the pinned keys' * stays in their folder, a folder named like a secret keeps
# everything in it out.
git checkout -q -b pinned-gpg clean
echo k > desktopApp/packaging/linux/larmu.gpg
commit "the pinned key as .gpg"
expect 0 "the pinned key's folder takes a .gpg" "$tools/push-branch.sh" --dry-run pinned-gpg
for path in desktopApp/packaging/linux/sub/demo.gpg desktopApp/packaging/linux/sub/demo.asc certs.pem/notes.txt; do
  git checkout -q -b "s-${path//\//_}" clean
  mkdir -p "$(dirname "$path")" && echo x > "$path"
  commit "add $path"
  expect 1 "secret file $path stops the push" "$tools/push-branch.sh" --dry-run "s-${path//\//_}"
  grep -q "secret file $path" "$t/out" || fail "names $path"
done
# The rules are .gitignore's own secrets block (one list): a rule added there is checked, no block stops the check.
mkdir -p "$t/copy/tools"
cp "$tools/push_check.py" "$t/copy/tools/"
awk '/^# <<< secrets/ { print "*.extra-secret" } { print }' "$tools/../.gitignore" > "$t/copy/.gitignore"
git init -q -b master "$t/extra"
(cd "$t/extra" && echo x > a.extra-secret && git add -A && git commit -q -m extra)
expect 0 "verify: a file no secret rule names" python3 -I "$tools/push_check.py" verify "$pat" "$t/extra"
expect 1 "verify: the same file once .gitignore's secrets block names it" python3 -I "$t/copy/tools/push_check.py" verify "$pat" "$t/extra"
grep -q 'secret file a.extra-secret' "$t/out" || fail "names a.extra-secret"
grep -v '^# >>> secrets' "$tools/../.gitignore" > "$t/copy/.gitignore"
expect 2 "verify: no secrets block in .gitignore stops the check" python3 -I "$t/copy/tools/push_check.py" verify "$pat" "$t/extra"

# The patterns file: missing, open to others, empty, matching the replacement.
expect 1 "no patterns file: nothing pushed" env LARMU_PRIVATE_PATTERNS="$t/none" "$tools/push-branch.sh" --dry-run clean
cp "$pat" "$t/p644" && chmod 644 "$t/p644"
expect 1 "a patterns file readable by others: nothing pushed" env LARMU_PRIVATE_PATTERNS="$t/p644" "$tools/push-branch.sh" --dry-run clean
(umask 077; printf '# only a comment\n\n' > "$t/pempty")
expect 1 "an empty patterns file: nothing pushed" env LARMU_PRIVATE_PATTERNS="$t/pempty" "$tools/push-branch.sh" --dry-run clean
(umask 077; printf 'redact\n' > "$t/predact")
expect 1 "a pattern that matches <redacted>: nothing pushed" env LARMU_PRIVATE_PATTERNS="$t/predact" "$tools/push-branch.sh" --dry-run clean
# A pattern that does not compile is named by its line in the file only (Python's message can quote the pattern).
(umask 077; printf '# a comment\n\n%s\n(?P=PRIVATEGROUP)\n' "$fake" > "$t/pbad")
expect 2 "a pattern that does not compile stops the check" python3 -I "$tools/push_check.py" patterns "$t/pbad"
grep -q 'line 4' "$t/out" || fail "the error names the line"
grep -q PRIVATEGROUP "$t/out" && fail "the error quoted the pattern"
expect 1 "a pattern that does not compile: nothing pushed" env LARMU_PRIVATE_PATTERNS="$t/pbad" "$tools/push-branch.sh" --dry-run clean
grep -q PRIVATEGROUP "$t/out" && fail "push-branch.sh quoted the pattern"
ok "a pattern that does not compile is named by its line only"
# A failing check command stops it too (fail closed): git that cannot read the clone.
expect 2 "verify on a broken repository fails closed" python3 -I "$tools/push_check.py" verify "$pat" "$t/none"

# --delete, --main, --rewrite-main, the wrapper.
git --git-dir="$t/origin.git" update-ref refs/heads/old "$(git --git-dir="$t/origin.git" rev-parse refs/heads/leak)"
expect 0 "delete --dry-run" "$tools/push-branch.sh" --delete old --dry-run
git --git-dir="$t/origin.git" rev-parse -q --verify refs/heads/old > /dev/null || fail "--dry-run deleted the branch"
ok "delete --dry-run leaves the branch"
expect 0 "delete" "$tools/push-branch.sh" --delete old
git --git-dir="$t/origin.git" rev-parse -q --verify refs/heads/old > /dev/null && fail "not deleted"
ok "delete removes only that branch"
expect 1 "delete main is refused" "$tools/push-branch.sh" --delete main
expect 1 "delete master is refused" "$tools/push-branch.sh" --delete master
expect 1 "--main with --delete is refused" "$tools/push-branch.sh" --main --delete x
expect 1 "--delete with --main is refused" "$tools/push-branch.sh" --delete x --main
expect 1 "--rewrite-main without --main is refused" "$tools/push-branch.sh" --rewrite-main clean
expect 1 "a work branch named main is refused" "$tools/push-branch.sh" main
expect 2 "publish-github.sh passes nothing on" "$tools/publish-github.sh" --rewrite-main
git --git-dir="$t/origin.git" tag v-test refs/heads/leak
other=$(git --git-dir="$t/origin.git" commit-tree "$(git --git-dir="$t/origin.git" rev-parse 'refs/heads/leak^{tree}')" -m unrelated)
git --git-dir="$t/origin.git" update-ref refs/heads/main "$other"
git checkout -q master
expect 1 "--main does not replace an unrelated origin main" "$tools/push-branch.sh" --main
grep -q 'rewrite-main' "$t/out" || fail "says how"
[ "$(git --git-dir="$t/origin.git" rev-parse refs/heads/main)" = "$other" ] || fail "main changed"
expect 0 "--main --rewrite-main --dry-run" "$tools/push-branch.sh" --main --rewrite-main --dry-run
[ "$(git --git-dir="$t/origin.git" rev-parse refs/heads/main)" = "$other" ] || fail "dry run changed main"
expect 0 "--main --rewrite-main replaces it" "$tools/push-branch.sh" --main --rewrite-main
[ "$(git --git-dir="$t/origin.git" rev-parse refs/heads/main)" != "$other" ] || fail "main not replaced"
expect 0 "--main then fast-forwards" "$tools/push-branch.sh" --main
[ "$(git --git-dir="$t/origin.git" tag -l | wc -l)" = 1 ] || fail "tags pushed"
ok "no tag is pushed"

# Temporary files (the replacement expressions git-filter-repo reads among them) outside the repository even with TMPDIR in
# its work tree: in a folder only we can open, gone afterwards. A wrapper notes where git-filter-repo is given them.
real_gfr=$(command -v git-filter-repo || echo /tmp/gfr-venv/bin/git-filter-repo)
mkdir -p "$t/wrap" "$t/src/tmp-inside"
cat > "$t/wrap/git-filter-repo" <<EOF
#!/bin/sh
prev=
for a; do
  if [ "\$prev" = --replace-text ]; then d=\$(dirname "\$a"); echo "\$(cd "\$d" && pwd -P) \$(stat -c %a "\$d")" >> "$t/gfr-log"; fi
  prev=\$a
done
exec "$real_gfr" "\$@"
EOF
chmod +x "$t/wrap/git-filter-repo"
expect 0 "a dry run with TMPDIR inside the work tree" env PATH="$t/wrap:$PATH" TMPDIR="$t/src/tmp-inside" "$tools/push-branch.sh" --dry-run clean
read -r used mode < "$t/gfr-log" || fail "git-filter-repo did not run through the wrapper"
case "$used/" in "$(cd "$t/src" && pwd -P)"/*) fail "the replacement expressions were inside the repository ($used)" ;; esac
[ "$mode" = 700 ] || fail "the temporary folder is mode $mode"
[ ! -e "$used" ] || fail "the temporary folder was left behind"
[ -z "$(ls -A "$t/src/tmp-inside")" ] || fail "something was left under TMPDIR"
rm -rf "$t/src/tmp-inside"
ok "temporary files outside the repository, mode 700, removed"

# The environment cannot point git elsewhere: GIT_DIR and the like are unset first, and the filter, the check and the push
# name the temporary clone.
git init -q -b master "$t/elsewhere"
(cd "$t/elsewhere" && echo e > e.txt && git add -A && git commit -q -m elsewhere)
elsewhere=$(git -C "$t/elsewhere" for-each-ref)
e="$t/elsewhere/.git"
expect 0 "a dry run with GIT_DIR and the like naming another repository" env GIT_DIR="$e" GIT_WORK_TREE="$t/elsewhere" \
  GIT_INDEX_FILE="$e/index" GIT_OBJECT_DIRECTORY="$e/objects" GIT_ALTERNATE_OBJECT_DIRECTORIES="$e/objects" GIT_COMMON_DIR="$e" \
  "$tools/push-branch.sh" --dry-run clean
grep -q "^dry run: clean $(git rev-parse clean) " "$t/out" || fail "not a dry run of the local clean"
[ "$(git -C "$t/elsewhere" for-each-ref)" = "$elsewhere" ] || fail "the other repository changed"
ok "GIT_DIR and the like do not reach git"

# Errors are fixed messages: no ref name given, nothing git-filter-repo, git push or cat-file print.
says_nothing_of() { ! grep -q "$1" "$t/out" || fail "printed $1 ($2)"; }
expect 1 "no such local branch" "$tools/push-branch.sh" --dry-run no-such-PRIVATEREF
says_nothing_of PRIVATEREF "no such local branch"
expect 1 "deleting a ref path is refused" "$tools/push-branch.sh" --delete refs/heads/PRIVATEREF
says_nothing_of PRIVATEREF "a refused deletion"
expect 2 "an unknown option" "$tools/push-branch.sh" --PRIVATEREF
says_nothing_of PRIVATEREF "an unknown option"
mkdir -p "$t/badgfr"
printf '#!/bin/sh\necho "PRIVATEREF from git-filter-repo" >&2\nexit 1\n' > "$t/badgfr/git-filter-repo"
chmod +x "$t/badgfr/git-filter-repo"
expect 1 "git-filter-repo failing" env PATH="$t/badgfr:$PATH" "$tools/push-branch.sh" --dry-run clean
says_nothing_of PRIVATEREF "git-filter-repo's message"
git init -q --bare "$t/refuse.git"
printf '#!/bin/sh\nexit 1\n' > "$t/refuse.git/hooks/pre-receive"
chmod +x "$t/refuse.git/hooks/pre-receive"
git branch -q PRIVATEREF-push clean
expect 1 "a push origin refuses" env LARMU_PUSH_URL="$t/refuse.git" "$tools/push-branch.sh" PRIVATEREF-push
says_nothing_of PRIVATEREF "git push's message"
expect 1 "a deletion origin refuses" env LARMU_PUSH_URL="$t/refuse.git" "$tools/push-branch.sh" --delete PRIVATEREF-gone
says_nothing_of PRIVATEREF "git push's message on a deletion"
git init -q -b master "$t/corrupt"
(cd "$t/corrupt" && echo content > a.txt && git add -A && git commit -q -m base)
blob=$(git -C "$t/corrupt" rev-parse HEAD:a.txt)
chmod u+w "$t/corrupt/.git/objects/${blob:0:2}/${blob:2}"
printf garbage > "$t/corrupt/.git/objects/${blob:0:2}/${blob:2}"
expect 2 "verify: an object git cannot read" python3 -I "$tools/push_check.py" verify "$pat" "$t/corrupt"
! grep -qv '^stop: ' "$t/out" || fail "verify printed git's own message: $(cat "$t/out")"
ok "error messages are fixed"

# ---------------------------------------------------------------- ci-status.sh with a fake gh
mkdir -p "$t/bin" "$t/gh"
cat > "$t/bin/gh" <<'EOF'
#!/bin/sh
# Fake gh: `gh api <path>` answers from $FAKE_GH/<path with every other character than [A-Za-z0-9] as _>.
[ "$1" = api ] || exit 1
[ -z "${FAKE_GH_LOG:-}" ] || printf '%s\n' "$2" >> "$FAKE_GH_LOG"
key=$(printf '%s' "$2" | tr -c 'A-Za-z0-9' '_')
[ -e "$FAKE_GH/$key.fail" ] && { echo "HTTP 502: Bad Gateway" >&2; exit 1; }
[ -e "$FAKE_GH/$key.hang" ] && exec sleep 40
[ -e "$FAKE_GH/$key" ] || { echo "HTTP 404: Not Found" >&2; exit 1; }
cat "$FAKE_GH/$key"
EOF
chmod +x "$t/bin/gh"
export PATH="$t/bin:$PATH" FAKE_GH="$t/gh" LARMU_GH_REPO=o/r LARMU_CI_POLL=0.2
key() { printf '%s' "$1" | tr -c 'A-Za-z0-9' '_'; }
answer() { printf '%s' "$2" > "$FAKE_GH/$(key "$1")"; }
sha=1111111111111111111111111111111111111111
runs="repos/o/r/actions/runs?head_sha=$sha&branch=feat&per_page=100"
run() { # <id> <name> <status> <conclusion> <branch>
  printf '{"id":%s,"name":"%s","status":"%s","conclusion":%s,"run_number":1,"html_url":"u","head_sha":"%s","head_branch":"%s","created_at":"2026-12-13T00:00:0%sZ"}' \
    "$1" "$2" "$3" "$4" "$sha" "$5" "$1"
}
jobs() { # <run id> <conclusion json, null while it runs>
  local status=completed; [ "$2" != null ] || status=in_progress
  answer "repos/o/r/actions/runs/$1/jobs?per_page=100" "{\"jobs\":[{\"id\":$1$1,\"name\":\"job\",\"status\":\"$status\",\"conclusion\":$2,\"started_at\":\"2026-12-13T00:00:00Z\",\"completed_at\":\"2026-12-13T00:01:05Z\",\"steps\":[{\"name\":\"step\",\"conclusion\":$2}]}]}"
  answer "repos/o/r/actions/runs/$1/artifacts" '{"artifacts":[]}'
}
answer "repos/o/r/branches/feat" "{\"commit\":{\"sha\":\"$sha\"}}"
answer "repos/o/r/actions/jobs/22/logs" $'2026-12-13T00:00:00Z step output\n2026-12-13T00:00:01Z Test FAILED\n2026-12-13T00:00:02Z ##[error]Process completed with exit code 1.\n2026-12-13T00:00:03Z Post job cleanup.'
jobs 1 '"success"'
jobs 2 '"success"'

answer "$runs" "{\"workflow_runs\":[$(run 1 'Linux packages' completed '"success"' feat)]}"
expect 3 "ci-status: only the package run (no CI) is not green" "$tools/ci-status.sh" feat --no-wait
expect 2 "ci-status: waiting, no CI run turns up before the timeout" "$tools/ci-status.sh" feat --timeout 0.05
answer "$runs" "{\"workflow_runs\":[$(run 1 'Linux packages' completed '"success"' feat),$(run 2 CI completed '"success"' other)]}"
expect 3 "ci-status: a CI run of the same commit on another branch does not count" "$tools/ci-status.sh" feat --no-wait
answer "$runs" "{\"workflow_runs\":[$(run 1 'Linux packages' completed '"success"' feat),$(run 2 CI completed '"success"' feat)]}"
expect 0 "ci-status: CI and packages green" "$tools/ci-status.sh" feat --no-wait
expect 0 "ci-status: --sha" "$tools/ci-status.sh" feat --sha "$sha" --no-wait
# The calls AGENTS.md shows are ones it takes.
grep -o '`tools/ci-status\.sh[^`]*`' "$tools/../AGENTS.md" | tr -d '`' | sort -u > "$t/documented"
[ -s "$t/documented" ] || fail "AGENTS.md shows no tools/ci-status.sh call"
while IFS= read -r call; do
  read -ra words <<< "${call#tools/ci-status.sh}"
  args=()
  for w in "${words[@]}"; do case "$w" in '<branch>') args+=(feat) ;; '<sha>') args+=("$sha") ;; *) args+=("$w") ;; esac; done
  expect 0 "ci-status as AGENTS.md shows it: $call" "$tools/ci-status.sh" "${args[@]}" --no-wait < /dev/null
done < "$t/documented"
jobs 2 '"failure"'
answer "$runs" "{\"workflow_runs\":[$(run 2 CI completed '"failure"' feat)]}"
expect 1 "ci-status: a failed CI run" "$tools/ci-status.sh" feat --no-wait
grep -q 'Test FAILED' "$t/out" || fail "failure line shown"
grep -q 'Post job cleanup' "$t/out" && fail "log cut at the first error"
ok "the failed job's log stops at its error"
jobs 2 null
answer "$runs" "{\"workflow_runs\":[$(run 2 CI in_progress null feat)]}"
expect 2 "ci-status: still running with --no-wait" "$tools/ci-status.sh" feat --no-wait
expect 2 "ci-status: still running at the timeout" "$tools/ci-status.sh" feat --timeout 0.02
: > "$FAKE_GH/$(key "$runs").fail"
start=$(date +%s)
expect 2 "ci-status: the API failing with --no-wait" "$tools/ci-status.sh" feat --no-wait
expect 2 "ci-status: the API failing until the timeout" "$tools/ci-status.sh" feat --timeout 0.05
[ $(( $(date +%s) - start )) -lt 30 ] || fail "the timeout was not kept"
ok "a failing API keeps --no-wait and --timeout"
# A call that never answers gets only the time left (gh waits 40 s here).
rm "$FAKE_GH/$(key "$runs").fail"
: > "$FAKE_GH/$(key "$runs").hang"
start=$(date +%s)
expect 2 "ci-status: an API call that does not answer, until the timeout" "$tools/ci-status.sh" feat --timeout 0.05
[ $(( $(date +%s) - start )) -lt 15 ] || fail "a call that did not answer kept it past --timeout"
ok "an API call that does not answer keeps --timeout"
# Once --timeout has passed no API call is made: a call that does not answer is cut at the deadline and is the last one.
rm "$FAKE_GH/$(key "$runs").hang"
answer "$runs" "{\"workflow_runs\":[$(run 2 CI in_progress null feat)]}"
: > "$FAKE_GH/$(key "repos/o/r/actions/runs/2/jobs?per_page=100").hang"
: > "$t/calls"
expect 2 "ci-status: the deadline passes during a call" env FAKE_GH_LOG="$t/calls" "$tools/ci-status.sh" feat --sha "$sha" --timeout 0.05
[ "$(cat "$t/calls")" = "$runs"$'\n'"repos/o/r/actions/runs/2/jobs?per_page=100" ] || fail "API calls after --timeout: $(cat "$t/calls")"
ok "no API call after --timeout"
expect 3 "ci-status: no such branch" "$tools/ci-status.sh" no-such-PRIVATEREF --no-wait
says_nothing_of PRIVATEREF "ci-status, no such branch"

echo "all $pass passed"
