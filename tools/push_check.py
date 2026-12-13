"""Checks for tools/push-branch.sh (run with python3 -I). Fails closed: any error is exit 2, a finding exit 1, clean exit 0.

  push_check.py patterns <file>            the private patterns file is usable (a regular file of ours, mode 600, at least
                                           one regular expression, each compiles); prints how many, never what
  push_check.py replacements <file>        git-filter-repo --replace-text/--replace-message lines: each pattern → <redacted>
  push_check.py verify <file> <repo>       every object reachable from every ref of <repo> (commits with their messages,
                                           trees, blobs, tags): no private pattern anywhere, no presentation/ at the top,
                                           no secret file (.gitignore's secrets) in any commit's tree, merges included

The patterns live outside the repository (default ~/.config/larmu/private-patterns, one Python regular expression per line,
'#' lines ignored): this file and its output never contain them. Findings name the object kind and its path, a path itself
only when no pattern is in it.
"""
import fnmatch
import os
import re
import stat
import subprocess
import sys
import tempfile

REDACTED = b'<redacted>'
# What .gitignore keeps out as secrets (2026-12-13 review): by file name anywhere, and the signing folder by its name.
SECRET_NAMES = ['local.properties', '.env', '.env.*', '*.jks', '*.keystore', 'google-services.json', 'GoogleService-Info.plist',
                '*service-account*.json', 'firebase-admin*.json', 'firebase.env', '*.p12', '*.pk8', '*.pem', '*.key',
                'keystore.properties', '*.gpg', '*.asc']
SECRET_DIRS = ['.larmu-signing']
# Tracked on purpose: the example environments (fake values) and the repository's pinned public key.
ALLOWED = ['.env.example', '*/.env.example', 'desktopApp/packaging/linux/*.gpg', 'desktopApp/packaging/linux/*.asc']


class Stop(Exception):
    pass


def load_patterns(path):
    try:
        st = os.stat(path, follow_symlinks=False)
    except FileNotFoundError:
        raise Stop(f'no private patterns file at {path} (one regular expression per line, mode 600)')
    if not stat.S_ISREG(st.st_mode):
        raise Stop(f'{path} is not a regular file')
    if st.st_uid != os.getuid():
        raise Stop(f'{path} is not owned by this user')
    if stat.S_IMODE(st.st_mode) != 0o600:
        raise Stop(f'{path} must be mode 600 (it is {stat.S_IMODE(st.st_mode):o})')
    with open(path, 'rb') as f:
        lines = [l.rstrip(b'\r\n') for l in f]
    sources = [l for l in lines if l.strip() and not l.lstrip().startswith(b'#')]
    if not sources:
        raise Stop(f'{path} has no pattern')
    compiled = []
    for i, source in enumerate(sources, 1):
        if b'==>' in source:
            raise Stop(f'pattern {i} contains "==>" (git-filter-repo expressions use it)')
        try:
            compiled.append(re.compile(source))
        except re.error as e:
            raise Stop(f'pattern {i} does not compile: {e.msg}')
        if compiled[-1].search(b''):
            raise Stop(f'pattern {i} matches empty text')
        if compiled[-1].search(REDACTED):
            raise Stop(f'pattern {i} matches the replacement {REDACTED.decode()}')
    return sources, compiled


def hit(regexes, data):
    return any(r.search(data) for r in regexes)


def git(repo, *args, stdin=None):
    out = subprocess.run(['git', '-C', repo, *args], stdin=stdin, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if out.returncode != 0:
        raise Stop(f'git {args[0]} failed: {out.stderr.decode(errors="replace").strip()}')
    return out.stdout


def secret_path(path):
    if any(fnmatch.fnmatchcase(path, a) for a in ALLOWED):
        return False
    parts = path.split('/')
    if any(d in parts[:-1] for d in SECRET_DIRS):
        return True
    return any(fnmatch.fnmatchcase(parts[-1], n) for n in SECRET_NAMES)


def parse_tree(data):
    entries, i = [], 0
    while i < len(data):
        sp = data.index(b' ', i)
        nul = data.index(b'\0', sp)
        entries.append((data[i:sp], data[sp + 1:nul], data[nul + 1:nul + 21].hex()))
        i = nul + 21
    return entries


def verify(patterns_file, repo):
    _, regexes = load_patterns(patterns_file)
    refs = git(repo, 'for-each-ref', '--format=%(refname)').decode().split()
    if not refs:
        raise Stop('the repository has no ref')
    findings = []
    for ref in refs:
        if hit(regexes, ref.encode()):
            findings.append('a ref name')
    listing = git(repo, 'rev-list', '--objects', '--all')
    ids = [line.split(b' ', 1)[0] for line in listing.splitlines() if line]
    if not ids:
        raise Stop('no object to check')
    paths = {}
    for line in listing.splitlines():
        sha, _, path = line.partition(b' ')
        if path:
            paths[sha.decode()] = path
    trees, roots, counts = {}, set(), {'commit': 0, 'tree': 0, 'blob': 0, 'tag': 0}
    with tempfile.TemporaryFile() as idfile:
        idfile.write(b'\n'.join(ids) + b'\n')
        idfile.seek(0)
        proc = subprocess.Popen(['git', '-C', repo, 'cat-file', '--batch'], stdin=idfile, stdout=subprocess.PIPE)
        out = proc.stdout
        seen = 0
        while True:
            header = out.readline()
            if not header:
                break
            fields = header.split()
            if len(fields) != 3:
                raise Stop(f'object {fields[0].decode()} could not be read')
            sha, kind, size = fields[0].decode(), fields[1].decode(), int(fields[2])
            data = out.read(size)
            if len(data) != size or out.read(1) != b'\n':
                raise Stop('cat-file output ended early')
            seen += 1
            counts[kind] = counts.get(kind, 0) + 1
            if hit(regexes, data):
                where = paths.get(sha, b'')
                label = '' if not where or hit(regexes, where) else f' {where.decode(errors="replace")}'
                findings.append(f'a {kind}{label}' + (' (its path has a pattern)' if where and not label else ''))
            if kind == 'commit':
                roots.add(data.split(b'\n', 1)[0].split(b' ')[1].decode())
            elif kind == 'tree':
                trees[sha] = parse_tree(data)
        if proc.wait() != 0:
            raise Stop('git cat-file failed')
        if seen != len(ids):
            raise Stop(f'read {seen} of {len(ids)} objects')
    # Every path of every commit's tree (a tree reached at the same path twice is walked once).
    secrets, done = set(), set()
    stack = [(root, '') for root in roots]
    while stack:
        tree, prefix = stack.pop()
        if (tree, prefix) in done:
            continue
        done.add((tree, prefix))
        if tree not in trees:
            raise Stop(f'tree {tree} was not read')
        for mode, name, sha in trees[tree]:
            path = prefix + name.decode(errors='replace')
            if prefix == '' and name == b'presentation':
                findings.append('presentation/ at the top of a tree')
            if mode == b'40000':
                if name.decode(errors='replace') in SECRET_DIRS:
                    secrets.add(path + '/')
                stack.append((sha, path + '/'))
            elif secret_path(path):
                secrets.add(path)
    for path in sorted(secrets):
        findings.append(f'secret file {path}' if not hit(regexes, path.encode()) else 'a secret file (its path has a pattern)')
    summary = ', '.join(f'{v} {k}s' for k, v in counts.items() if v)
    if findings:
        print(f'checked {summary}: {len(findings)} finding(s)', file=sys.stderr)
        for f in sorted(set(findings)):
            print(f'  {f} ({findings.count(f)})', file=sys.stderr)
        return 1
    print(f'checked {summary} from {len(refs)} ref(s): no private pattern, no presentation/, no secret file')
    return 0


def main(argv):
    if len(argv) == 3 and argv[1] == 'patterns':
        sources, _ = load_patterns(argv[2])
        print(f'{len(sources)} private pattern(s)')
        return 0
    if len(argv) == 3 and argv[1] == 'replacements':
        sources, _ = load_patterns(argv[2])
        sys.stdout.buffer.write(b''.join(b'regex:' + s + b'==>' + REDACTED + b'\n' for s in sources))
        return 0
    if len(argv) == 4 and argv[1] == 'verify':
        return verify(argv[2], argv[3])
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == '__main__':
    try:
        sys.exit(main(sys.argv))
    except Stop as e:
        print(f'stop: {e}', file=sys.stderr)
        sys.exit(2)
    except Exception as e:  # fail closed: anything unexpected stops the push
        print(f'stop: {type(e).__name__} in the check', file=sys.stderr)
        sys.exit(2)
