#!/usr/bin/env python3
"""
The read comparison of the G8 data rehearsal (docs/server-go-plan.md 4.2 2, deploy/rehearsal/data-rehearsal.sh):
`python3 -I compare_reads.py --kotlin <url> --go <url> --from <instant> --to <instant> < users`.

Both servers run on the same restored copy of the production database (alarm_rehearsal), with AUTH_VERIFIER=dev-insecure and
a master key made for the run. stdin has one line per active user, "<n>\t<auth subject>". For each user a native session is made
once, through the Kotlin server (POST /devices as an ANDROID device that does not receive alarms, so no device limit applies),
in the copy only; both servers then read with it: profile, alarm list (every page), sync snapshot, the first sync page, plan
and ring-plan (the given window), groups and each group with its occurrences (every page), devices, today, history (every
page). Each read goes Kotlin, Go, Kotlin again: what the two Kotlin answers differ in (a clock, a
last-seen time) is masked, and the Go answer must equal the first Kotlin one everywhere else, status included.

Nothing personal is printed or written: users are numbered, a difference is a JSON path with array indices and unknown keys
folded (`$.alarms[].title`) and a kind (value, type, missing, length), counted over users. Tokens stay in memory.
Exit 0 when every read agrees, 1 when one differs, 2 when the comparison could not run.
"""
import argparse
import json
import re
import sys
import urllib.error
import urllib.request
import uuid

SUBJECT = re.compile(r'^[A-Za-z0-9_-]{1,64}$')  # the dev-insecure verifier's subject shape (auth.go devSubject)
SAFE_KEY = re.compile(r'^[A-Za-z][A-Za-z0-9_]{0,40}$')
GROUP_ID = re.compile(r'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$')


class Stop(Exception):
    """The comparison cannot go on (a server down, an answer that is not HTTP)."""


def request(base, method, path, token=None, body=None, address=None, timeout=30):
    """One request; (status, parsed JSON or None, raw bytes). Transport failures raise Stop."""
    headers = {'Accept': 'application/json'}
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        headers['Content-Type'] = 'application/json'
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if address:
        headers['X-Forwarded-For'] = address  # the rate limits key on the last entry (httpx/client.go, Routes.kt clientAddress)
    req = urllib.request.Request(base + '/api/v1' + path, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read()
            status = resp.status
    except urllib.error.HTTPError as e:
        raw = e.read()
        status = e.code
    except (urllib.error.URLError, OSError) as e:
        raise Stop(f'{method} {path.split("?")[0]} on {base}: {type(e).__name__}') from None
    try:
        parsed = json.loads(raw) if raw else None
    except ValueError:
        parsed = None
    return status, parsed, raw


def error_code(parsed):
    """The error body's code (Http.kt ApiError), or '-'."""
    if isinstance(parsed, dict):
        for k in ('code', 'error'):
            v = parsed.get(k)
            if isinstance(v, str) and SAFE_KEY.match(v.replace('-', '_')):
                return v
            if isinstance(v, dict) and isinstance(v.get('code'), str):
                return v['code']
    return '-'


def fold(path):
    """A path with its array indices and unknown keys folded, so it names a field, not a user's value."""
    out = []
    for part in path:
        if isinstance(part, int):
            out.append('[]')
        elif SAFE_KEY.match(part):
            out.append('.' + part)
        else:
            out.append('.<key>')
    return '$' + ''.join(out)


def kind_of(v):
    if v is None:
        return 'null'
    if isinstance(v, bool):
        return 'bool'
    if isinstance(v, (int, float)):
        return 'number'
    if isinstance(v, str):
        return 'string'
    if isinstance(v, list):
        return 'array'
    return 'object'


def diff(a, b, path=()):
    """Every place a and b differ: (path tuple, kind). Arrays compare element by element, their lengths too."""
    if isinstance(a, dict) and isinstance(b, dict):
        out = []
        for k in sorted(set(a) | set(b)):
            if k not in b:
                out.append((path + (k,), 'missing on the right'))
            elif k not in a:
                out.append((path + (k,), 'missing on the left'))
            else:
                out.extend(diff(a[k], b[k], path + (k,)))
        return out
    if isinstance(a, list) and isinstance(b, list):
        out = []
        if len(a) != len(b):
            out.append((path, 'length'))
        for i in range(min(len(a), len(b))):
            out.extend(diff(a[i], b[i], path + (i,)))
        return out
    if kind_of(a) != kind_of(b):
        return [(path, f'type {kind_of(a)}/{kind_of(b)}')]
    if a != b:
        return [(path, 'value')]
    return []


def covered(path, unstable):
    """Whether path is at or under a path in unstable."""
    return any(path[:len(u)] == u for u in unstable)


def compare(k1, g, k2):
    """The differences of g from k1 that k1 and k2 agree on: (real, unstable), each a list of (path, kind)."""
    unstable = [p for p, _ in diff(k1, k2)]
    real = [(p, kind) for p, kind in diff(k1, g) if not covered(p, unstable)]
    return real, [(p, 'unstable') for p in unstable]


class Tally:
    """Counts over users, by endpoint: agreements, differences by folded path and kind, masked paths, status pairs."""

    def __init__(self):
        self.endpoints = {}

    def ep(self, name):
        return self.endpoints.setdefault(name, {'reads': 0, 'same': 0, 'differ': 0, 'paths': {}, 'unstable': {},
                                                'status': {}})

    def record(self, name, k1, g, k2):
        e = self.ep(name)
        e['reads'] += 1
        (ks, kj, _), (gs, gj, _), (k2s, k2j, _) = k1, g, k2
        if ks != gs or (ks >= 400 and error_code(kj) != error_code(gj)):
            left = f'kotlin {ks} {error_code(kj) if ks >= 400 else ""}'.strip()
            right = f'go {gs} {error_code(gj) if gs >= 400 else ""}'.strip()
            key = left + ' / ' + right
            e['status'][key] = e['status'].get(key, 0) + 1
            e['differ'] += 1
            return
        if ks != k2s:
            key = f'kotlin {ks} then {k2s} (unstable)'
            e['status'][key] = e['status'].get(key, 0) + 1
        real, unstable = compare(kj, gj, k2j)
        for p, _ in unstable:
            f = fold(p)
            e['unstable'][f] = e['unstable'].get(f, 0) + 1
        if real:
            e['differ'] += 1
            seen = set()
            for p, kind in real:
                key = (fold(p), kind)
                if key not in seen:
                    seen.add(key)
                    e['paths'][key] = e['paths'].get(key, 0) + 1
        else:
            e['same'] += 1

    def differs(self):
        return any(e['differ'] for e in self.endpoints.values())

    def report(self, out):
        for name in sorted(self.endpoints):
            e = self.endpoints[name]
            out.write(f'read {name}: {e["reads"]} reads, {e["same"]} same, {e["differ"]} differ\n')
            for key, n in sorted(e['status'].items()):
                out.write(f'  status {key}: {n}\n')
            for (path, kind), n in sorted(e['paths'].items()):
                out.write(f'  differs {path} ({kind}): {n}\n')
            for path, n in sorted(e['unstable'].items()):
                out.write(f'  masked {path} (Kotlin twice differed): {n}\n')


def address_of(n):
    return f'10.98.{n // 250 % 250}.{n % 250 + 1}'


def sign_in(kotlin, subject, n):
    """A native session in the copy, through the Kotlin server: (token, None) or (None, reason)."""
    body = {'idToken': 'dev:' + subject, 'installationId': 'rehearsal-' + uuid.uuid4().hex[:20], 'platform': 'ANDROID',
            'alarmEnabled': False, 'capabilities': [], 'planAlgorithmVersion': 1, 'schemaVersion': 1, 'displayName': 'rehearsal'}
    status, parsed, _ = request(kotlin, 'POST', '/devices', body=body, address=address_of(n))
    if status != 201:
        return None, f'sign-in {status} {error_code(parsed)}'
    try:
        return parsed['session']['sessionToken'], None
    except (KeyError, TypeError):
        return None, 'sign-in answer without a session'


PAGE_LIMIT = 100  # Routes.kt limit() and pageLimit: at most 100
MAX_PAGES = 50
CURSOR = re.compile(r'^[0-9A-Za-z-]{1,64}$')


def reads(window):
    """(name, path, paged): paged reads follow the first Kotlin answer's nextCursor."""
    q = 'from=' + window[0] + '&to=' + window[1]
    return [('profile', '/account/profile', False), ('alarms', f'/alarms?limit={PAGE_LIMIT}', True),
            ('sync snapshot', '/sync/snapshot', False), ('sync page', f'/sync?limit={PAGE_LIMIT}', False),
            ('plan', '/plan?' + q, False), ('ring-plan', '/ring-plan?' + q, False), ('groups', '/groups', False),
            ('devices', '/devices', False), ('today', '/today', False),
            ('history', f'/history/me?limit={PAGE_LIMIT}', True)]


def next_cursor(answer):
    """The nextCursor of a 200 page (an alarm ID or an offset), or None."""
    status, parsed, _ = answer
    if status != 200 or not isinstance(parsed, dict):
        return None
    c = parsed.get('nextCursor')
    return c if isinstance(c, str) and CURSOR.match(c) else None


def read_all(args, tally, name, path, paged, token, addr):
    """One read compared, and when paged its further pages (the first Kotlin answer's nextCursor); the first triple's
    first Kotlin answer."""
    first = k1 = None
    pages = 0
    cursor = None
    while True:
        k1, g, k2 = triple(args, path if cursor is None else path + '&cursor=' + cursor, token, addr)
        tally.record(name, k1, g, k2)
        first = first or k1
        pages += 1
        cursor = next_cursor(k1) if paged else None
        if cursor is None:
            return first
        if pages >= MAX_PAGES:
            key = f'more than {MAX_PAGES} pages (not followed)'
            tally.ep(name)['status'][key] = tally.ep(name)['status'].get(key, 0) + 1
            return first


def triple(args, path, token, addr):
    """Kotlin, Go, Kotlin again."""
    return (request(args.kotlin, 'GET', path, token, address=addr), request(args.go, 'GET', path, token, address=addr),
            request(args.kotlin, 'GET', path, token, address=addr))


def run(args, users, out):
    tally = Tally()
    skipped = {}
    compared = 0
    for n, subject in users:
        if not SUBJECT.match(subject):
            skipped['subject not a dev-insecure subject'] = skipped.get('subject not a dev-insecure subject', 0) + 1
            continue
        token, why = sign_in(args.kotlin, subject, n)
        if token is None:
            skipped[why] = skipped.get(why, 0) + 1
            continue
        compared += 1
        addr = address_of(n)
        for _ in range(args.rounds):
            groups = []
            for name, path, paged in reads((args.window_from, args.window_to)):
                k1 = read_all(args, tally, name, path, paged, token, addr)
                if name == 'groups' and k1[0] == 200 and isinstance(k1[1], dict):
                    groups = [x.get('groupId') for x in k1[1].get('groups', []) if isinstance(x, dict)]
            for gid in groups:
                if isinstance(gid, str) and GROUP_ID.match(gid):
                    read_all(args, tally, 'group', '/groups/' + gid, False, token, addr)
                    read_all(args, tally, 'group occurrences', f'/groups/{gid}/occurrences?limit={PAGE_LIMIT}', True, token,
                             addr)
    out.write(f'users: {len(users)} active, {compared} compared\n')
    for why, n in sorted(skipped.items()):
        out.write(f'  skipped ({why}): {n}\n')
    tally.report(out)
    return tally


def read_users(stream):
    users = []
    for line in stream:
        line = line.rstrip('\n')
        if not line:
            continue
        n, _, subject = line.partition('\t')
        users.append((int(n), subject))
    return users


def main():
    p = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    p.add_argument('--kotlin', required=True)
    p.add_argument('--go', required=True)
    p.add_argument('--from', dest='window_from', required=True)
    p.add_argument('--to', dest='window_to', required=True)
    p.add_argument('--rounds', type=int, default=1)
    args = p.parse_args()
    try:
        users = read_users(sys.stdin)
        tally = run(args, users, sys.stdout)
    except Stop as e:
        print(f'comparison stopped: {e}', file=sys.stderr)
        return 2
    if not users or not any(e['reads'] for e in tally.endpoints.values()):
        print('comparison: nothing was compared', file=sys.stderr)
        return 2
    return 1 if tally.differs() else 0


if __name__ == '__main__':
    sys.exit(main())
