"""The pre-commit checks: tools/hooks/pre-commit runs this with python3 -I (ADR 0030). Seconds only, never Gradle, vitest or e2e:
CI runs those (AGENTS.md "CI 검증 흐름"). It reads the staged content (the index git gives the hook, GIT_INDEX_FILE), not the
work tree, and changes nothing in the repository.

On every commit:
  private patterns  each added line of the staged changes, each new path (whole, its folders, each name in it) and the commit's
                    author and committer, against the patterns tools/push-branch.sh reads (~/.config/larmu/private-patterns,
                    LARMU_PRIVATE_PATTERNS), loaded by tools/push_check.py's own code. A finding names a file and a line,
                    never the text or the pattern; a path with a pattern in it is not named at all. No patterns file, or no
                    pattern in it: a warning only (the push tool stops there). A file it cannot use: a problem.
  secret files      a staged path .gitignore's secrets block keeps out (added with git add -f), as push_check.py reads the block.
  gitleaks          the staged changes, with .gitleaks.toml (its default rules, the paths .gitguardian.yaml ignores), when
                    gitleaks is installed (tools/hooks/install.sh --gitleaks; LARMU_GITLEAKS names another binary, "none" skips).
  syntax            staged JSON, Python and shell files parse; no leftover conflict marker in an added line.
When a staged path (added, changed, deleted or renamed) calls for them, on the staged files exported to a folder under /tmp:
  strings   ui-contract/i18n/**, the strings scripts, the design snapshot, Android strings → ui-contract/scripts/strings.mjs --check
  tokens    ui-contract/tokens.json, b2-tokens.json, their scripts and design sources → check-tokens.mjs and check-b2-tokens.mjs
  B2 CSS    web/src/**/*.css, b2-tokens.json, the lint itself → web/scripts/lint-b2.mjs
  fixtures  shared/fixtures/** → shared/fixtures/tools/reference.py leaves every fixture as staged
Exit 0 pass (one line), 1 problems (each with what to fix). Messages are fixed text, file names and line numbers.
"""
import ast
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

HOOKS = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HOOKS))
sys.path.insert(0, os.path.join(ROOT, 'tools'))
import push_check  # noqa: E402  (the push tool's own pattern loading and secrets block reading)

PATTERNS = os.environ.get('LARMU_PRIVATE_PATTERNS') or os.path.expanduser('~/.config/larmu/private-patterns')
GITLINK, SYMLINK = '160000', '120000'
NODE_CHECKS = {
    'strings': (['ui-contract/scripts/strings.mjs', '--check'],
                'fix the strings it names in ui-contract/i18n (layout: node ui-contract/scripts/strings.mjs --format), then git add'),
    'tokens': (['ui-contract/scripts/check-tokens.mjs'],
               'make ui-contract/tokens.json match design/final (m4-m5-plan 2.3), then git add'),
    'b2 tokens': (['ui-contract/scripts/check-b2-tokens.mjs'],
                  'make ui-contract/b2-tokens.json match design/web-v4/b2/tokens.css and its rules, then git add'),
    'B2 CSS': (['web/scripts/lint-b2.mjs'],
               'take the values it names from var(--b2-…) tokens (web/AGENTS.md), then git add'),
}
# What each check reads (exported from the index) and which staged paths call for it.
READS = {
    'strings': ['ui-contract/i18n', 'ui-contract/scripts', 'design/final/js/i18n.js',
                ':(glob)androidApp/src/main/res/values*/strings.xml', 'androidApp/src/main/res/xml/locales_config.xml'],
    'tokens': ['ui-contract/tokens.json', 'ui-contract/b2-tokens.json', 'ui-contract/i18n/languages.json', 'ui-contract/scripts',
               'design/final/css', 'design/final/js', 'design/web-v4/b2', 'web/src/theme/lang.css'],
    'B2 CSS': ['ui-contract/b2-tokens.json', 'web/scripts/lint-b2.mjs', ':(glob)web/src/**/*.css'],
    'fixtures': ['shared/fixtures'],
}
READS['b2 tokens'] = READS['tokens']
TRIGGERS = {
    'strings': re.compile(r'ui-contract/i18n/|ui-contract/scripts/(strings|languages)\.mjs$|design/final/js/i18n\.js$'
                          r'|androidApp/src/main/res/(values[^/]*/strings|xml/locales_config)\.xml$'),
    'tokens': re.compile(r'ui-contract/(b2-)?tokens\.json$|ui-contract/scripts/check-(b2-)?tokens\.mjs$|design/final/css/'
                         r'|design/final/js/(motion|core)\.js$|design/web-v4/b2/|web/src/theme/lang\.css$'),
    'B2 CSS': re.compile(r'web/src/.*\.css$|ui-contract/b2-tokens\.json$|web/scripts/lint-b2\.mjs$'),
    'fixtures': re.compile(r'shared/fixtures/'),
}
TRIGGERS['b2 tokens'] = TRIGGERS['tokens']
ORDER = ['strings', 'tokens', 'b2 tokens', 'B2 CSS', 'fixtures']
CONFLICT = re.compile(rb'^(?:<{7}|>{7}|\|{7})(?: |$)', re.M)
SHEBANG_SH = re.compile(rb'^#!\s*(?:/usr)?/bin/(?:env\s+)?(sh|bash|dash)\b')
# git and the checks see only what is named: the hook's index (GIT_INDEX_FILE) for git, nothing of git for the checks.
CHECK_ENV = {k: v for k, v in os.environ.items() if not k.startswith('GIT_')}


class Problems:
    def __init__(self):
        self.items, self.warnings, self.ran, self.skipped, self.regexes = [], [], [], [], []

    def add(self, what, fix, detail=()):
        """A problem; a check's own output lines (detail) with a private pattern in them are not shown."""
        hidden = '(a line with a private pattern, not shown)'
        detail = [hidden if any(r.search(line.encode()) for r in self.regexes) else line for line in detail]
        self.items.append((what, detail, fix))


def git(*args, input=None, ok=(0,)):
    out = subprocess.run(['git', *args], input=input, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    if out.returncode not in ok:
        raise push_check.Stop(f'git {args[0]} failed (exit {out.returncode})')
    return out.stdout


def staged_entries():
    """(status, old mode, new mode, old blob, new blob, old path, new path) of every staged change, renames found."""
    against = 'HEAD' if git('rev-parse', '--verify', '-q', 'HEAD', ok=(0, 1)).strip() else git('hash-object', '-t', 'tree', '/dev/null').strip().decode()
    raw = git('diff', '--cached', '--raw', '-z', '-M', '--no-abbrev', '--no-color', '--no-ext-diff', '--no-textconv', against)
    parts, entries, i = raw.split(b'\0'), [], 0
    while i < len(parts) and parts[i]:
        old_mode, new_mode, old_sha, new_sha, status = parts[i][1:].decode().split(' ')
        if status[0] in 'RC':
            old_path, new_path, i = parts[i + 1], parts[i + 2], i + 3
        else:
            old_path = new_path = parts[i + 1]
            i += 2
        entries.append((status[0], old_mode, new_mode, old_sha, new_sha, old_path, new_path))
    return entries


def read_blobs(shas):
    shas = sorted({s for s in shas if s and set(s) != {'0'}})
    if not shas:
        return {}
    proc = subprocess.run(['git', 'cat-file', '--batch'], input=''.join(s + '\n' for s in shas).encode(),
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    if proc.returncode != 0:
        raise push_check.Stop('git cat-file failed')
    out, blobs, pos = proc.stdout, {}, 0
    for sha in shas:
        nl = out.index(b'\n', pos)
        header = out[pos:nl].split()
        if len(header) != 3 or header[1] != b'blob':
            raise push_check.Stop('a staged blob could not be read')
        size = int(header[2])
        blobs[sha] = out[nl + 1:nl + 1 + size]
        pos = nl + 2 + size
    return blobs


def added_lines(new, old, wanted):
    """Line numbers of new's lines that `wanted` picks and old does not have (the same line moved is not added)."""
    left = {}
    for line in old.split(b'\n'):
        if wanted(line):
            left[line] = left.get(line, 0) + 1
    found = []
    for n, line in enumerate(new.split(b'\n'), 1):
        if wanted(line):
            if left.get(line):
                left[line] -= 1
            else:
                found.append(n)
    return found


def lines_text(numbers):
    return ', '.join(map(str, numbers[:12])) + (f' and {len(numbers) - 12} more' if len(numbers) > 12 else '')


def check_staged(entries, blobs, sources, regexes, p):
    """Private patterns (when there are any), secret files and syntax over the staged changes."""
    def hit(data):
        return any(r.search(data) for r in regexes)

    # A file worth reading line by line: ^ and $ at every line's ends find whatever a line on its own or the whole file would.
    by_line = [re.compile(source, re.M) for source in sources]

    def may_hit(data):
        return any(r.search(data) for r in by_line)

    def path_hit(path):  # as push_check.py looks at a path: whole, each folder of it, each name in it
        parts = path.split(b'/')
        return any(hit(x) for x in parts) or any(hit(b'/'.join(parts[:i])) for i in range(2, len(parts) + 1))

    def name(path):
        return path.decode(errors='replace') if not (regexes and path_hit(path)) else '(a file whose path has a private pattern)'

    fix_line = 'take the personal detail out of that line (patterns: LARMU_PRIVATE_PATTERNS or ~/.config/larmu/private-patterns), then git add'
    if regexes:
        for who in ('AUTHOR', 'COMMITTER'):  # no identity: git commit itself stops
            m = push_check.IDENTITY.fullmatch(git('var', f'GIT_{who}_IDENT', ok=(0, 128)).rstrip(b'\n'))
            if m and (hit(m.group(1)) or hit(m.group(2))):
                p.add(f"private pattern in the commit's {who.lower()} name or email",
                      'set user.name and user.email (or --author) to the public identity')
        new_paths = [e[6] for e in entries if e[0] in 'ACR']
        hidden = sum(1 for path in new_paths if path_hit(path))
        if hidden:
            p.add(f'private pattern in {hidden} new path(s) (not named here)',
                  'rename them: git diff --cached --name-only --diff-filter=ACR lists the new paths')

    present = [e for e in entries if e[0] != 'D']
    for path in sorted(push_check.secret_files({e[6] for e in present})):
        p.add(f'secret file staged: {name(path)}', 'unstage it (git rm --cached -- <file>): secrets stay out of the repository')

    for status, old_mode, new_mode, old_sha, new_sha, old_path, new_path in present:
        if new_mode == GITLINK:
            continue
        new = blobs.get(new_sha, b'')
        old = blobs.get(old_sha, b'') if status in 'MRTC' and old_mode not in (GITLINK,) else b''
        shown = name(new_path)
        binary = b'\0' in new[:8000]
        if regexes and may_hit(new):
            if binary:
                if any(r.search(new) and not r.search(old) for r in regexes):
                    p.add(f'private pattern in {shown} (binary)', 'take the personal detail out of the file, then git add')
            else:
                numbers = added_lines(new, old, hit)
                if numbers:
                    p.add(f'private pattern in {shown}: line {lines_text(numbers)}', fix_line)
                elif hit(new) and not hit(old):  # across lines only (the whole file, as push_check.py reads it)
                    p.add(f'private pattern in {shown} (across lines)', fix_line)
        if binary or new_mode == SYMLINK:
            continue
        if CONFLICT.search(new):
            numbers = added_lines(new, old, lambda line: CONFLICT.match(line) is not None)
            if numbers:
                p.add(f'conflict marker in {shown}: line {lines_text(numbers)}', 'finish the merge in that file, then git add')
        syntax(new_path, shown, new, p)


def syntax(path, shown, data, p):
    lower = path.lower()
    if lower.endswith(b'.json'):
        import json
        try:
            json.loads(data.decode('utf-8'))
        except UnicodeDecodeError:
            p.add(f'{shown}: not UTF-8', 'save it as UTF-8, then git add')
        except ValueError as e:
            p.add(f'{shown}:{getattr(e, "lineno", "?")}: not valid JSON', 'fix the JSON there, then git add')
    elif lower.endswith(b'.py'):
        try:
            compile(data, shown, 'exec', flags=ast.PyCF_ONLY_AST, dont_inherit=True)
        except SyntaxError as e:
            p.add(f'{shown}:{e.lineno or "?"}: Python syntax error', 'fix the syntax there, then git add')
        except ValueError:
            p.add(f'{shown}: not Python source (NUL byte)', 'fix the file, then git add')
    else:
        m = SHEBANG_SH.match(data)
        if not (m or lower.endswith(b'.sh')):
            return
        shell = 'sh' if m and m.group(1) in (b'sh', b'dash') else 'bash'
        out = subprocess.run([shell, '-n'], input=data, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, env=CHECK_ENV)
        if out.returncode != 0:
            line = re.search(rb'line (\d+)', out.stderr)
            p.add(f'{shown}:{line.group(1).decode() if line else "?"}: {shell} syntax error', 'fix the syntax there, then git add')


def gitleaks(p, regexes, tmp):
    chosen = os.environ.get('LARMU_GITLEAKS')
    if chosen is not None and chosen in ('', 'none'):
        p.skipped.append('gitleaks (LARMU_GITLEAKS=none)')
        return
    binary = chosen or shutil.which('gitleaks') or os.path.expanduser('~/.local/bin/gitleaks')
    if not os.access(binary, os.X_OK):
        if chosen:
            p.add('gitleaks not found at LARMU_GITLEAKS', 'point LARMU_GITLEAKS at the binary (or "none")')
        else:
            p.skipped.append('gitleaks (not installed: tools/hooks/install.sh --gitleaks)')
        return
    report = os.path.join(tmp, 'gitleaks.json')
    config = os.path.join(ROOT, '.gitleaks.toml')
    args = [binary, 'git', '--pre-commit', '--staged', '--no-banner', '--no-color', '--log-level', 'error', '--redact',
            '--report-format', 'json', '--report-path', report, '--exit-code', '3']
    if os.path.exists(config):
        args += ['--config', config]
    out = subprocess.run(args + ['.'], stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    p.ran.append('gitleaks')
    if out.returncode not in (0, 3):
        p.add(f'gitleaks failed (exit {out.returncode})', 'check that gitleaks runs (gitleaks version; tools/hooks/install.sh --gitleaks)')
        return
    import json
    try:
        with open(report, encoding='utf-8') as f:
            findings = json.load(f)
    except (OSError, ValueError):
        findings = None
    if findings is None or (out.returncode == 3 and not findings):
        p.add('gitleaks gave no readable report', 'check that gitleaks runs (gitleaks version)')
        return
    for f in findings:
        path = str(f.get('File', '')).encode()
        shown = path.decode() if not (regexes and any(r.search(path) for r in regexes)) else '(a file whose path has a private pattern)'
        p.add(f"gitleaks {f.get('RuleID', '?')}: {shown}:{f.get('StartLine', '?')}",
              'take the credential out (keep real ones in an ignored file); a fake one goes under a path .gitguardian.yaml and .gitleaks.toml ignore')


def contract_checks(entries, p, tmp):
    paths = {e[5].decode(errors='replace') for e in entries} | {e[6].decode(errors='replace') for e in entries}
    wanted = [c for c in ORDER if any(TRIGGERS[c].match(x) for x in paths)]
    if not wanted:
        return
    node = shutil.which('node')
    if not node and any(c in NODE_CHECKS for c in wanted):
        p.warnings.append('node not found: ' + ', '.join(c for c in wanted if c in NODE_CHECKS) + ' not checked here (CI checks them)')
        wanted = [c for c in wanted if c not in NODE_CHECKS]
        if not wanted:
            return
    tree = os.path.join(tmp, 'tree') + os.sep
    specs = sorted({s for c in wanted for s in READS[c]})
    files = git('ls-files', '-z', '--cached', '--', *specs)
    if files:
        git('checkout-index', '-z', '--stdin', f'--prefix={tree}', input=files)
    os.makedirs(tree, exist_ok=True)
    for c in wanted:
        p.ran.append(c)
        if c == 'fixtures':
            fixtures(tree, p)
            continue
        args, fix = NODE_CHECKS[c]
        script = os.path.join(tree, args[0])
        if not os.path.exists(script):
            p.add(f'{c}: {args[0]} is not staged', 'restore it (git checkout -- ' + args[0] + '), then git add')
            continue
        out = subprocess.run([node, script, *args[1:]], cwd=tree, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env=CHECK_ENV,
                             timeout=60)
        if out.returncode != 0:
            text = out.stdout.decode(errors='replace').replace(tree, '').splitlines()
            lines = [line for line in text if line.strip() and not line.startswith('warning:')]
            p.add(f'{c}: node {" ".join(args)}', fix, lines[-20:])


def fixtures(tree, p):
    base = os.path.join(tree, 'shared', 'fixtures')
    script = os.path.join(base, 'tools', 'reference.py')
    if not os.path.exists(script):
        return

    def digest():
        found = {}
        for d, _, names in os.walk(base):
            for n in names:
                with open(os.path.join(d, n), 'rb') as f:
                    found[os.path.relpath(os.path.join(d, n), tree)] = hashlib.sha256(f.read()).hexdigest()
        return found

    before = digest()
    out = subprocess.run([sys.executable, '-I', script], cwd=tree, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env=CHECK_ENV,
                         timeout=60)
    after = digest()
    fix = 'run python3 -I shared/fixtures/tools/reference.py, look at what it changed, then git add shared/fixtures'
    if out.returncode != 0:
        p.add('fixtures: shared/fixtures/tools/reference.py failed', fix, out.stdout.decode(errors='replace').splitlines()[-10:])
    changed = sorted(k for k in after if before.get(k) != after[k])
    if changed:
        p.add('fixtures: the staged expectations differ from the independent reference', fix, changed[:10])


def main():
    start = time.monotonic()
    p = Problems()
    entries = staged_entries()
    if not entries:
        return 0
    sources, regexes = [], []
    if not os.path.lexists(PATTERNS):
        p.warnings.append('no private patterns file (LARMU_PRIVATE_PATTERNS or ~/.config/larmu/private-patterns): '
                          'personal details not checked here; tools/push-branch.sh will not push without it')
    else:
        try:
            sources, regexes = push_check.load_patterns(PATTERNS)
            p.regexes = regexes
        except push_check.Stop as e:
            if str(e).endswith('has no pattern'):
                p.warnings.append('the private patterns file has no pattern: personal details not checked here')
            else:
                p.add(f'private patterns file: {e}', 'fix the file (one regular expression per line, mode 600); its lines are never printed')
    p.ran += ['private patterns', 'secret files'] if regexes else ['secret files']
    blobs = read_blobs([e[4] for e in entries if e[0] != 'D' and e[2] != GITLINK]
                       + [e[3] for e in entries if e[0] in 'MRTC' and e[1] != GITLINK])
    tmp = tempfile.mkdtemp(prefix='larmu-hook.', dir='/tmp')  # never under TMPDIR, which may point into a work tree
    try:
        check_staged(entries, blobs, sources, regexes, p)
        p.ran.append('syntax')
        gitleaks(p, regexes, tmp)
        contract_checks(entries, p, tmp)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    took = f'{time.monotonic() - start:.1f}s'
    for w in p.warnings:
        print(f'pre-commit: warning: {w}', file=sys.stderr)
    if p.items:
        print(f'pre-commit: {len(p.items)} problem(s), nothing committed ({took})', file=sys.stderr)
        for what, detail, fix in p.items:
            print(f'  ✗ {what}', file=sys.stderr)
            for line in detail:
                print(f'      {line}', file=sys.stderr)
            print(f'    → {fix}', file=sys.stderr)
        return 1
    skipped = f'; skipped: {", ".join(p.skipped)}' if p.skipped else ''
    print(f'pre-commit: ok ({", ".join(p.ran)}{skipped}) {took}', file=sys.stderr)
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except push_check.Stop as e:
        print(f'pre-commit: stop: {e}', file=sys.stderr)
        sys.exit(1)
    except subprocess.TimeoutExpired:
        print('pre-commit: stop: a check ran over 60 s', file=sys.stderr)
        sys.exit(1)
