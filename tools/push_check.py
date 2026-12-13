"""Checks for tools/push-branch.sh (run with python3 -I). Fails closed: any error is exit 2, a finding exit 1, clean exit 0.

  push_check.py patterns <file>            the private patterns file is usable (a regular file of ours, mode 600, at least
                                           one regular expression, each compiles); prints how many, never what
  push_check.py replacements <file>        git-filter-repo --replace-text/--replace-message lines: each pattern → <redacted>
  push_check.py verify <file> <repo> [<commit>]
                                           every object reachable from every ref of <repo> (commits, trees, blobs, tags):
                                           no private pattern in any field, no presentation/ at the top, no secret file in
                                           any commit's tree, merges included; <commit> (the one to push) among those read

The patterns live outside the repository (default ~/.config/larmu/private-patterns, one Python regular expression per line,
'#' lines ignored): this file and its output never contain them, and an error names a pattern by its line in the file only.
Each pattern is matched against every field on its own, so that ^ and $ anchor to the field: a ref's name (whole and without
refs/<kind>/), each header of a commit or tag (an author's, committer's or tagger's name and email apart), its message, each
tree entry's name, the full path of every file and folder, a blob's content, and every object whole. Secret files are what
.gitignore's secrets block keeps out, as git itself reads it (git check-ignore). Findings name the object kind and the field,
a path only when no pattern is in it; errors are fixed messages (git's own are not passed on).
"""
import os
import re
import stat
import subprocess
import sys
import tempfile

REDACTED = b'<redacted>'
# What never is tracked or pushed: .gitignore's secrets block (from "# >>> secrets" to "# <<< secrets"), the one list, read
# from the .gitignore beside tools/. git check-ignore reads it as .gitignore does: a * stays within its folder, a folder that
# matches keeps everything in it out, a later ! takes a path back (the example environments, the pinned public key).
GITIGNORE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), '.gitignore')
SECRETS_BEGIN, SECRETS_END = b'# >>> secrets', b'# <<< secrets'
# git works on the repository it is given, never on one the environment names.
GIT_ENV = {k: v for k, v in os.environ.items() if k not in (
    'GIT_DIR', 'GIT_WORK_TREE', 'GIT_INDEX_FILE', 'GIT_COMMON_DIR', 'GIT_OBJECT_DIRECTORY',
    'GIT_ALTERNATE_OBJECT_DIRECTORIES', 'GIT_NAMESPACE')}
# Headers a finding may name (any other is "a header": its name comes from the object).
HEADERS = {b'tree', b'parent', b'author', b'committer', b'encoding', b'gpgsig', b'gpgsig-sha256', b'mergetag', b'object',
           b'type', b'tag', b'tagger'}
IDENTITY = re.compile(rb'(.*?) ?<(.*)>(.*)', re.S)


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
    sources, compiled = [], []
    # A problem is named by the line's number only: Python's own message can quote the pattern.
    for n, source in enumerate(lines, 1):
        if not source.strip() or source.lstrip().startswith(b'#'):
            continue
        if b'==>' in source:
            raise Stop(f'line {n} has "==>" (git-filter-repo expressions use it)')
        try:
            regex = re.compile(source)
        except Exception:
            raise Stop(f'line {n} is not a valid regular expression') from None
        if regex.search(b''):
            raise Stop(f'line {n} matches empty text')
        if regex.search(REDACTED):
            raise Stop(f'line {n} matches the replacement {REDACTED.decode()}')
        sources.append(source)
        compiled.append(regex)
    if not sources:
        raise Stop(f'{path} has no pattern')
    return sources, compiled


def git(repo, *args):
    out = subprocess.run(['git', '-C', repo, *args], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=GIT_ENV)
    if out.returncode != 0:  # git's message can hold a ref's or path's name
        raise Stop(f'git {args[0]} failed (exit {out.returncode})')
    return out.stdout


def parse_tree(data):
    entries, i = [], 0
    while i < len(data):
        sp = data.index(b' ', i)
        nul = data.index(b'\0', sp)
        entries.append((data[i:sp], data[sp + 1:nul], data[nul + 1:nul + 21].hex()))
        i = nul + 21
    return entries


def fields(data):
    """A commit's or tag's fields, each to be matched on its own: (what it is, its value)."""
    head, _, message = data.partition(b'\n\n')
    headers = []
    for line in head.split(b'\n'):
        if line.startswith(b' ') and headers:  # a header's next line (a signature, a merged tag)
            headers[-1][1] += b'\n' + line[1:]
        else:
            key, _, value = line.partition(b' ')
            headers.append([key, value])
    out = [('message', message)]
    for key, value in headers:
        name = 'tag name' if key == b'tag' else key.decode() if key in HEADERS else 'header'
        out.append((name, value))
        if key in (b'author', b'committer', b'tagger'):
            m = IDENTITY.fullmatch(value)
            if m:
                out += [(f'{name} name', m.group(1)), (f'{name} email', m.group(2))]
        elif key == b'mergetag':
            out += [(f'mergetag {n}', v) for n, v in fields(value)]
    return out


def secret_rules():
    """.gitignore's secrets block, its lines as they are."""
    try:
        with open(GITIGNORE, 'rb') as f:
            lines = f.read().splitlines()
    except OSError:
        raise Stop('no .gitignore beside tools/') from None
    begins = [i for i, l in enumerate(lines) if l.startswith(SECRETS_BEGIN)]
    ends = [i for i, l in enumerate(lines) if l.startswith(SECRETS_END)]
    if len(begins) != 1 or len(ends) != 1 or begins[0] > ends[0]:
        raise Stop('.gitignore has no single secrets block ("# >>> secrets" … "# <<< secrets")')
    block = lines[begins[0] + 1:ends[0]]
    if not any(l.strip() and not l.startswith(b'#') for l in block):
        raise Stop(".gitignore's secrets block has no rule")
    return b''.join(l + b'\n' for l in block)


def secret_files(paths):
    """The paths .gitignore's secrets block keeps out, by git's own reading of it (check-ignore in an empty repository)."""
    rules_text = secret_rules()
    if not paths:
        return set()
    with tempfile.TemporaryDirectory() as d:
        rules, work = os.path.join(d, 'rules'), os.path.join(d, 'w')
        with open(rules, 'wb') as f:
            f.write(rules_text)
        if subprocess.run(['git', 'init', '-q', '--template=', work], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                          env=GIT_ENV).returncode != 0:
            raise Stop('git init failed')
        # ./ in front: no pathspec magic in a name (check-ignore takes no --literal-pathspecs); it is given back as sent.
        out = subprocess.run(['git', '-C', work, '-c', f'core.excludesFile={rules}', '-c', 'core.ignoreCase=false',
                              'check-ignore', '--no-index', '--stdin', '-z'],
                             input=b''.join(b'./' + p + b'\0' for p in paths), stdout=subprocess.PIPE,
                             stderr=subprocess.DEVNULL, env=GIT_ENV)
    if out.returncode not in (0, 1):  # 0 some ignored, 1 none
        raise Stop(f'git check-ignore failed (exit {out.returncode})')
    found = {p[2:] for p in out.stdout.split(b'\0') if p}
    if not found <= paths:
        raise Stop('git check-ignore answered with paths it was not given')
    return found


def verify(patterns_file, repo, commit=None):
    _, regexes = load_patterns(patterns_file)
    secret_rules()  # a .gitignore without its secrets block stops the check before anything is read

    def hit(data):
        return any(r.search(data) for r in regexes)

    def private(path):
        """A pattern in a path: whole, in any folder of it or in any name in it."""
        parts = path.split(b'/')
        return any(hit(p) for p in parts) or any(hit(b'/'.join(parts[:i])) for i in range(2, len(parts) + 1))

    findings = []
    refs = git(repo, 'for-each-ref', '--format=%(refname)').splitlines()
    if not refs:
        raise Stop('the repository has no ref')
    for ref in refs:
        if hit(ref) or hit(ref.split(b'/', 2)[-1]):  # whole and as the branch or tag is called
            findings.append('a ref name')
    ids = git(repo, 'rev-list', '--objects', '--no-object-names', '--all').split()
    if not ids:
        raise Stop('no object to check')
    trees, roots, commits, blob_hits = {}, set(), set(), set()
    counts = {'commit': 0, 'tree': 0, 'blob': 0, 'tag': 0}
    with tempfile.TemporaryFile() as idfile:
        idfile.write(b'\n'.join(ids) + b'\n')
        idfile.seek(0)
        proc = subprocess.Popen(['git', '-C', repo, 'cat-file', '--batch'], stdin=idfile, stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, env=GIT_ENV)
        out = proc.stdout
        seen = 0
        while True:
            header = out.readline()
            if not header:
                break
            parts = header.split()
            if len(parts) != 3:
                raise Stop('an object could not be read')
            sha, kind, size = parts[0].decode(), parts[1].decode(), int(parts[2])
            data = out.read(size)
            if len(data) != size or out.read(1) != b'\n':
                raise Stop('cat-file output ended early')
            seen += 1
            counts[kind] = counts.get(kind, 0) + 1
            if kind in ('commit', 'tag'):
                parsed = fields(data)
                where = [name for name, value in parsed if hit(value)] or (['whole object'] if hit(data) else [])
                findings += [f"a {kind}'s {name}" for name in where]
                # The first line names the tree of a commit, the object of a tag; a tag of a tree: its paths too.
                target = data.split(b'\n', 1)[0].split(b' ')[1].decode()
                if kind == 'commit' or ('type', b'tree') in parsed:
                    roots.add(target)
                if kind == 'commit':
                    commits.add(sha)
            elif kind == 'tree':
                trees[sha] = parse_tree(data)
                where = ["a tree entry's name" for _, name, _ in trees[sha] if hit(name)]
                findings += where or (['a tree'] if hit(data) else [])
            elif hit(data):
                blob_hits.add(sha)
        if proc.wait() != 0:
            raise Stop('git cat-file failed')
        if seen != len(ids):
            raise Stop(f'read {seen} of {len(ids)} objects')
    if commit is not None and commit not in commits:
        raise Stop('the commit to push is not one the check read from the refs')
    # Every path of every commit's tree (a tree reached at the same path twice is walked once).
    paths, files, blob_path, done = set(), set(), {}, set()
    stack = [(root, b'') for root in roots]
    while stack:
        tree, prefix = stack.pop()
        if (tree, prefix) in done:
            continue
        done.add((tree, prefix))
        if tree not in trees:
            raise Stop(f'tree {tree} was not read')
        for mode, name, sha in trees[tree]:
            path = prefix + name
            paths.add(path)
            if prefix == b'' and name == b'presentation':
                findings.append('presentation/ at the top of a tree')
            if mode == b'40000':
                stack.append((sha, path + b'/'))
            else:
                files.add(path)
                blob_path.setdefault(sha, path)

    def named(path):
        return path.decode(errors='replace') if not private(path) else None

    for sha in blob_hits:
        where = blob_path.get(sha)
        label = named(where) if where else None
        findings.append(f'a blob {label}' if label else 'a blob' + (' (its path has a pattern)' if where else ''))
    findings += ["a file's or folder's full path" for path in paths if hit(path)]
    for path in sorted(secret_files(files)):
        label = named(path)
        findings.append(f'secret file {label}' if label else 'a secret file (its path has a pattern)')
    summary = ', '.join(f'{v} {k}s' for k, v in counts.items() if v)
    if findings:
        print(f'checked {summary}: {len(findings)} finding(s)', file=sys.stderr)
        for f in sorted(set(findings)):
            print(f'  {f} ({findings.count(f)})', file=sys.stderr)
        return 1
    among = f', commit {commit} among them' if commit else ''
    print(f'checked {summary} and {len(paths)} paths from {len(refs)} ref(s){among}: no private pattern, no presentation/, '
          'no secret file')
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
    if len(argv) in (4, 5) and argv[1] == 'verify':
        return verify(*argv[2:])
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
