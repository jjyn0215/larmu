#!/usr/bin/env bash
# Tests the pre-commit hook (tools/hooks/pre-commit, precommit.py, install.sh) with real commits in a temporary repository: the
# hook files, the push check, .gitignore, the gitleaks and GitGuardian configs and what the contract checks read are copied in
# from this tree; a made-up private pattern stands in for the real file (never read). gitleaks cases run when gitleaks is
# found (LARMU_GITLEAKS, PATH or ~/.local/bin; CI pins it with tools/hooks/get-gitleaks.sh), and must when LARMU_GITLEAKS is set.
#   tools/hooks/test.sh
set -euo pipefail
hooks=$(cd "$(dirname "$0")" && pwd)
src=$(cd "$hooks/../.." && pwd)
t=$(mktemp -d /tmp/larmu-hook-test.XXXXXXXX)
trap 'rm -rf "$t"' EXIT
pass=0
ok() { echo "ok - $*"; pass=$((pass + 1)); }
fail() { echo "FAIL: $*" >&2; exit 1; }
# commit_expect <exit code> <description> <git commit args...>: the commit's output (the hook's) goes to $t/out.
commit_expect() {
  local want=$1 what=$2 got=0; shift 2
  git commit -q "$@" > "$t/out" 2>&1 || got=$?
  cat "$t/out" >> "$t/all"
  [ "$got" = "$want" ] || { cat "$t/out" >&2; fail "$what: exit $got, expected $want"; }
  ok "$what"
}
says() { grep -qF -- "$1" "$t/out" || { cat "$t/out" >&2; fail "the hook's output lacks: $1"; }; }
never_says() { if grep -qF -- "$1" "$t/out"; then cat "$t/out" >&2; fail "the hook's output has: $1"; fi; }
# Nothing from the user's git or environment: a temporary repository, a made-up identity, no global config.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_COMMON_DIR GIT_OBJECT_DIRECTORY
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.invalid GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.invalid
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1

if [ -n "${LARMU_GITLEAKS+set}" ]; then
  [ -x "$LARMU_GITLEAKS" ] || fail "LARMU_GITLEAKS is set but is not an executable"
  leaks=$LARMU_GITLEAKS
else
  leaks=$(command -v gitleaks || true)
  [ -n "$leaks" ] || { [ -x "$HOME/.local/bin/gitleaks" ] && leaks=$HOME/.local/bin/gitleaks; } || true
fi
export LARMU_GITLEAKS=${leaks:-none}
fake='FAKEID-[0-9]{4}'
pat="$t/patterns"
(umask 077; printf '# test patterns\n%s\n^ANCHOR-[0-9]{3}$\n' "$fake" > "$pat")
export LARMU_PRIVATE_PATTERNS=$pat

# The repository: what the hook and its checks read, as this tree has it.
r="$t/r"
git init -q -b master "$r"
(cd "$src" && git ls-files -z --cached --others --exclude-standard -- tools/push_check.py tools/hooks .gitignore .gitleaks.toml .gitguardian.yaml ui-contract/i18n \
  ui-contract/scripts ui-contract/tokens.json ui-contract/b2-tokens.json design/final/js design/final/css design/web-v4/b2 \
  web/src/theme/lang.css web/scripts/lint-b2.mjs ':(glob)web/src/**/*.css' shared/fixtures |
  xargs -0 cp --parents -t "$r")
mkdir -p "$r/tools/hooks"
cp "$hooks"/* "$r/tools/hooks/"  # this tree's hook files, committed or not
cd "$r"
mkdir -p docs deploy
echo "# notes" > docs/notes.md
echo "id FAKEID-1000 already here" > docs/old.md
echo "API_KEY=fake" > deploy/.env.example
git add -A
git commit -q -m base

# install.sh: core.hooksPath in the shared config, so worktrees run their own tools/hooks.
tools/hooks/install.sh > "$t/out" 2>&1 || { cat "$t/out" >&2; fail "install.sh"; }
[ "$(git config --get core.hooksPath)" = tools/hooks ] || fail "core.hooksPath is not tools/hooks"
ok "install.sh sets core.hooksPath=tools/hooks"
git config core.hooksPath elsewhere
if tools/hooks/install.sh > "$t/out" 2>&1; then fail "install.sh replaced another core.hooksPath"; fi
git config core.hooksPath tools/hooks
ok "install.sh does not replace another core.hooksPath"

# 1. Unrelated files only: the every-commit checks, no contract check.
echo "a line" >> docs/notes.md
git add docs/notes.md
commit_expect 0 "an unrelated change passes" -m "notes"
says "pre-commit: ok (private patterns, secret files, syntax"
never_says strings
never_says tokens
ok "no contract check for unrelated files ($(grep -o '[0-9.]*s$' "$t/out"))"

# 2. Strings: a broken strings.json is stopped; the staged content counts, not the work tree.
cp ui-contract/i18n/strings.json "$t/strings.good"
sed -i '2s/"ko": "/"ko": "·/' ui-contract/i18n/strings.json
git add ui-contract/i18n/strings.json
commit_expect 1 "a broken strings.json is stopped" -m "strings"
says "strings: node ui-contract/scripts/strings.mjs --check"
says "middle dot"
git checkout -q HEAD -- ui-contract/i18n/strings.json
sed -i '2s/"ko": "/"ko": "FAKEID-1357 ·/' ui-contract/i18n/strings.json
git add ui-contract/i18n/strings.json
commit_expect 1 "a check's output line with a private pattern is not shown" -m "strings"
says "(a line with a private pattern, not shown)"
sed -i '2s/"ko": "FAKEID-1357 /"ko": "/' ui-contract/i18n/strings.json
git add ui-contract/i18n/strings.json
cp "$t/strings.good" ui-contract/i18n/strings.json  # fixed in the work tree, still broken in the index
commit_expect 1 "the staged strings.json is checked, not the work tree's" -m "strings"
git add ui-contract/i18n/strings.json
echo >> ui-contract/i18n/glossary.json
git add ui-contract/i18n/glossary.json  # calls for the strings check
echo "broken" >> ui-contract/i18n/strings.json  # broken in the work tree only
commit_expect 0 "the strings check reads the staged strings.json, not the broken one in the work tree" -m "glossary"
says "strings"
git checkout -q HEAD -- ui-contract/i18n/strings.json

# 3. Tokens, B2 CSS and fixtures run when their files are staged.
sed -i 's/"s1": "#060A1E"/"s1": "#123456"/' ui-contract/tokens.json
git add ui-contract/tokens.json
commit_expect 1 "a token that no longer matches its design source is stopped" -m "tokens"
says "tokens: node ui-contract/scripts/check-tokens.mjs"
git checkout -q HEAD -- ui-contract/tokens.json
css=$(git ls-files 'web/src/ds/*.css' | head -1)
[ -n "$css" ] || fail "no web/src/ds stylesheet copied"
printf '.hook-test { color: #ff0000; }\n' >> "$css"
git add "$css"
commit_expect 1 "a raw colour in a B2 stylesheet is stopped" -m "css"
says "B2 CSS: node web/scripts/lint-b2.mjs"
git checkout -q HEAD -- "$css"
fixture=shared/fixtures/sha1.json
python3 -I - "$fixture" << 'EOF'
import re, sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
open(p, 'w', encoding='utf-8').write(re.sub(r'[0-9a-f]{40}', '0' * 40, s, count=1))
EOF
git add "$fixture"
commit_expect 1 "a fixture the reference disagrees with is stopped" -m "fixtures"
says "fixtures: the staged expectations differ"
git checkout -q HEAD -- "$fixture"

# 4. Private patterns: an added line, a new path, a partial commit (git's own temporary index); never the text or the pattern.
printf 'contact FAKEID-1234 here\n' >> docs/notes.md
git add docs/notes.md
commit_expect 1 "a line with a private pattern is stopped" -m "leak"
says "private pattern in docs/notes.md: line 3"
never_says FAKEID
git checkout -q HEAD -- docs/notes.md
printf 'ANCHOR-123\nlast\n' >> docs/notes.md
git add docs/notes.md
commit_expect 1 "a pattern anchored to a line's ends is found on a line inside the file" -m "anchored"
says "private pattern in docs/notes.md: line 3"
git checkout -q HEAD -- docs/notes.md
echo "other line" >> docs/old.md  # the file has the pattern already; only added lines count
git add docs/old.md
commit_expect 0 "a pattern already committed does not stop a change elsewhere in the file" -m "old"
echo x > "docs/FAKEID-9999.txt"
git add docs
commit_expect 1 "a new path with a private pattern is stopped" -m "path"
says "private pattern in 1 new path(s) (not named here)"
never_says FAKEID
git rm -q --cached "docs/FAKEID-9999.txt"
rm "docs/FAKEID-9999.txt"
printf 'contact FAKEID-4321 here\n' >> docs/notes.md
commit_expect 1 "a partial commit (git commit <path>) is checked on git's temporary index" -m "partial" -- docs/notes.md
says "private pattern in docs/notes.md"
git checkout -q HEAD -- docs/notes.md
echo "author" >> docs/notes.md
git add docs/notes.md
GIT_AUTHOR_NAME="FAKEID-2468" commit_expect 1 "an author name with a private pattern is stopped" -m "author"
says "private pattern in the commit's author name or email"
never_says FAKEID

# 5. Secret files: a forced add is stopped, the example environment taken back by ! is not.
echo "sdk.dir=/x" > local.properties
git add -f local.properties
commit_expect 1 "a secret file added with git add -f is stopped" -m "secret"
says "secret file staged: local.properties"
git rm -q --cached local.properties
echo "OTHER=fake" >> deploy/.env.example
git add deploy/.env.example
commit_expect 0 "deploy/.env.example (taken back in the secrets block) passes" -m "example env"

# 6. Syntax and conflict markers.
echo '{"a": }' > docs/data.json
printf 'def broken(:\n' > docs/x.py
printf 'if then\n' > docs/x.sh
printf 'a\n<<<<<<< HEAD\nb\n=======\nc\n>>>>>>> side\n' > docs/merge.md
git add docs
commit_expect 1 "broken JSON, Python, shell and a leftover conflict are stopped" -m "syntax"
says "docs/data.json:1: not valid JSON"
says "docs/x.py:1: Python syntax error"
says "docs/x.sh:1: bash syntax error"
says "conflict marker in docs/merge.md: line 2, 6"
git rm -q --cached docs/data.json docs/x.py docs/x.sh docs/merge.md
rm docs/data.json docs/x.py docs/x.sh docs/merge.md

# 7. The patterns file: missing is a warning only, one the push tool could not use is a problem.
printf 'contact FAKEID-5555 here\n' >> docs/notes.md
git add docs/notes.md
LARMU_PRIVATE_PATTERNS="$t/missing" commit_expect 0 "no patterns file: a warning, the commit passes" -m "no patterns"
says "pre-commit: warning: no private patterns file"
echo "more" >> docs/notes.md
git add docs/notes.md
chmod 644 "$pat"
commit_expect 1 "a patterns file the push tool would refuse (mode 644) is a problem" -m "mode"
says "must be mode 600"
chmod 600 "$pat"
git reset -q --hard HEAD~1

# 8. A worktree runs its own tools/hooks with the shared core.hooksPath.
git worktree add -q -b side "$t/wt"
cd "$t/wt"
printf 'contact FAKEID-7777 here\n' >> docs/notes.md
git add docs/notes.md
commit_expect 1 "a worktree runs its tools/hooks (core.hooksPath shared)" -m "worktree leak"
says "private pattern in docs/notes.md"
cd "$r"

# 9. gitleaks: a made-up token (built here, so this file holds none) is stopped, under an ignored path it is not.
if [ "$LARMU_GITLEAKS" != none ]; then
  token="gh""p_$(printf 'larmu-hook-test' | sha256sum | cut -c1-36)"
  printf 'const t = "%s";\n' "$token" > docs/token.ts
  git add docs/token.ts
  commit_expect 1 "gitleaks stops a token" -m "token"
  says "gitleaks github-pat: docs/token.ts:1"
  never_says "$token"
  git rm -q --cached docs/token.ts
  mkdir -p web/src/dev
  mv docs/token.ts web/src/dev/token.ts
  git add web/src/dev/token.ts
  commit_expect 0 "gitleaks ignores what .gitguardian.yaml ignores (web/src/dev)" -m "dev token"
  says "gitleaks"
else
  echo "skip - gitleaks not found: its cases did not run"
fi

# 10. .gitleaks.toml's paths are .gitguardian.yaml's ignored_paths, each glob as its regular expression.
python3 -I - "$src/.gitguardian.yaml" "$src/.gitleaks.toml" << 'EOF' || fail ".gitleaks.toml and .gitguardian.yaml ignore different paths"
import re, sys, tomllib
globs = re.findall(r'^\s+- "([^"]+)"$', open(sys.argv[1], encoding='utf-8').read(), re.M)
def regex(glob):
    out, i = '^', 0
    while i < len(glob):
        if glob.startswith('**/', i):
            out, i = out + '(?:.*/)?', i + 3
        elif glob.startswith('/**', i) and i + 3 == len(glob):
            out, i = out + '/.*', i + 3
        elif glob[i] == '*':
            out, i = out + '[^/]*', i + 1
        else:
            out, i = out + re.escape(glob[i]), i + 1
    return out + '$'
with open(sys.argv[2], 'rb') as f:
    paths = tomllib.load(f)['allowlists'][0]['paths']
want = [regex(g) for g in globs]
if not globs or sorted(want) != sorted(paths):
    print('.gitguardian.yaml as regular expressions:', *want, '.gitleaks.toml:', *paths, sep='\n  ', file=sys.stderr)
    sys.exit(1)
EOF
ok ".gitleaks.toml ignores the paths .gitguardian.yaml ignores"

grep -qE 'FAKEID|ANCHOR' "$t/all" && fail "a hook output had the private pattern or its text"
grep -q no-verify "$t/all" && fail "a hook output points at --no-verify"
ok "no hook output had the pattern, its text or --no-verify"
echo "all $pass checks passed"
