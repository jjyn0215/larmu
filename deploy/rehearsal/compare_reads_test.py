#!/usr/bin/env python3
"""Tests of compare_reads.py: `python3 -I deploy/rehearsal/compare_reads_test.py` (CI checks job)."""
import http.server
import io
import json
import os
import sys
import threading
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import compare_reads as cr  # noqa: E402


class Pure(unittest.TestCase):
    def test_fold_hides_indices_and_unknown_keys(self):
        self.assertEqual(cr.fold(('alarms', 3, 'title')), '$.alarms[].title')
        self.assertEqual(cr.fold(('labels', 'Asia/Seoul', 'x')), '$.labels.<key>.x')
        self.assertEqual(cr.fold(('a@b.c',)), '$.<key>')

    def test_diff_kinds(self):
        a = {'x': 1, 'y': [1, 2], 'z': 'a', 'm': True}
        b = {'x': 2, 'y': [1], 'z': 1, 'n': None}
        got = dict(cr.diff(a, b))
        self.assertEqual(got[('x',)], 'value')
        self.assertEqual(got[('y',)], 'length')
        self.assertEqual(got[('z',)], 'type string/number')
        self.assertEqual(got[('m',)], 'missing on the right')
        self.assertEqual(got[('n',)], 'missing on the left')
        self.assertEqual(cr.diff({'a': [1, {'b': 2}]}, {'a': [1, {'b': 2}]}), [])
        # bool is not a number here: true and 1 differ in type
        self.assertEqual(cr.diff(True, 1), [((), 'type bool/number')])

    def test_compare_masks_what_kotlin_changed(self):
        k1 = {'now': 'a', 'list': [{'seen': 1, 'id': 'p'}], 'v': 1}
        k2 = {'now': 'b', 'list': [{'seen': 2, 'id': 'p'}], 'v': 1}
        g = {'now': 'c', 'list': [{'seen': 3, 'id': 'q'}], 'v': 2}
        real, unstable = cr.compare(k1, g, k2)
        self.assertEqual(sorted(p for p, _ in real), [('list', 0, 'id'), ('v',)])
        self.assertEqual(sorted(p for p, _ in unstable), [('list', 0, 'seen'), ('now',)])
        # an unstable array length masks the whole array
        real, _ = cr.compare({'l': [1]}, {'l': [9, 9]}, {'l': [1, 2]})
        self.assertEqual(real, [])

    def test_tally_status_and_codes(self):
        t = cr.Tally()
        ok = (200, {'a': 1}, b'')
        t.record('x', ok, ok, ok)
        t.record('x', ok, (500, {'code': 'INTERNAL'}, b''), ok)
        t.record('x', (404, {'code': 'NOT_FOUND'}, b''), (404, {'code': 'ALARM_NOT_FOUND'}, b''),
                 (404, {'code': 'NOT_FOUND'}, b''))
        t.record('x', (404, {'code': 'NOT_FOUND'}, b''), (404, {'code': 'NOT_FOUND'}, b''),
                 (404, {'code': 'NOT_FOUND'}, b''))
        e = t.endpoints['x']
        self.assertEqual((e['reads'], e['same'], e['differ']), (4, 2, 2))
        self.assertEqual(e['status'], {'kotlin 200 / go 500 INTERNAL': 1,
                                       'kotlin 404 NOT_FOUND / go 404 ALARM_NOT_FOUND': 1})
        self.assertTrue(t.differs())
        out = io.StringIO()
        t.report(out)
        self.assertIn('read x: 4 reads, 2 same, 2 differ', out.getvalue())

    def test_error_code_never_echoes_a_value(self):
        self.assertEqual(cr.error_code({'code': 'GROUP_FULL'}), 'GROUP_FULL')
        self.assertEqual(cr.error_code({'code': 'someone@example.com'}), '-')
        self.assertEqual(cr.error_code([1]), '-')

    def test_read_users(self):
        self.assertEqual(cr.read_users(io.StringIO('1\tabc\n\n2\tdef\n')), [(1, 'abc'), (2, 'def')])

    def test_address_of_is_distinct(self):
        self.assertEqual(len({cr.address_of(n) for n in range(1, 2000)}), 1999)


class FakeServer:
    """A fake server: answers from a function (method, path, headers, body) -> (status, json)."""

    def __init__(self, answer):
        outer = self
        self.calls = []

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _do(self):
                n = int(self.headers.get('Content-Length') or 0)
                body = json.loads(self.rfile.read(n)) if n else None
                outer.calls.append((self.command, self.path, self.headers.get('Authorization'),
                                    self.headers.get('X-Forwarded-For'), body))
                status, obj = answer(self.command, self.path, self.headers, body)
                raw = json.dumps(obj).encode()
                self.send_response(status)
                self.send_header('Content-Type', 'application/json')
                self.send_header('Content-Length', str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            do_GET = _do
            do_POST = _do

        self.httpd = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H)
        self.url = f'http://127.0.0.1:{self.httpd.server_port}'
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()

    def close(self):
        self.httpd.shutdown()
        self.httpd.server_close()


GID = '0b0c2f7e-0000-4000-8000-000000000001'
NEXT = '0b0c2f7e-0000-4000-8000-000000000002'


def server_answers(flavour):
    """Answers of a fake server; flavour 'go-bad' changes one alarm title on the second page and the group's name."""
    clock = {'n': 0}

    def answer(method, path, headers, body):
        if method == 'POST' and path == '/api/v1/devices':
            if body['idToken'] == 'dev:refused':
                return 401, {'code': 'UNAUTHENTICATED'}
            return 201, {'session': {'sessionToken': 'tok-' + body['idToken'][4:]}, 'device': {}}
        if headers.get('Authorization') is None:
            return 401, {'code': 'UNAUTHENTICATED'}
        clock['n'] += 1
        p = path.split('?')[0]
        if p == '/api/v1/alarms':
            if 'cursor=' + NEXT in path:
                return 200, {'alarms': [{'title': 'B' if flavour != 'go-bad' else 'X'}]}
            return 200, {'alarms': [{'title': 'A'}], 'nextCursor': NEXT}
        if p == '/api/v1/groups':
            return 200, {'groups': [{'groupId': GID}], 'groupLimit': 3}
        if p == '/api/v1/groups/' + GID:
            return 200, {'name': 'n' if flavour != 'go-bad' else 'm'}
        if p == '/api/v1/devices':
            return 200, {'devices': [{'lastSeenAt': clock['n']}]}  # moves on every read: masked
        return 200, {'path': p}

    return answer


class Run(unittest.TestCase):
    def go(self, flavour, users):
        k, g = FakeServer(server_answers('kotlin')), FakeServer(server_answers(flavour))
        try:
            args = type('A', (), {'kotlin': k.url, 'go': g.url, 'window_from': '2026-12-30T00:00:00Z',
                                  'window_to': '2026-12-31T00:00:00Z', 'rounds': 1})
            out = io.StringIO()
            tally = cr.run(args, users, out)
            return tally, out.getvalue(), k, g
        finally:
            k.close()
            g.close()

    def test_agreeing_servers(self):
        tally, out, k, g = self.go('kotlin', [(1, 'alice'), (2, 'refused'), (3, 'bad subject!')])
        self.assertFalse(tally.differs(), out)
        self.assertIn('users: 3 active, 1 compared', out)
        self.assertIn('skipped (sign-in 401 UNAUTHENTICATED): 1', out)
        self.assertIn('skipped (subject not a dev-insecure subject): 1', out)
        self.assertIn('read alarms: 2 reads, 2 same, 0 differ', out)  # the second page was followed
        self.assertIn('read group: 1 reads, 1 same, 0 differ', out)
        self.assertIn('read group occurrences: 1 reads, 1 same, 0 differ', out)
        self.assertIn('masked $.devices[].lastSeenAt', out)
        # sessions are made through Kotlin only; Go is only read
        self.assertEqual([c for c in g.calls if c[0] != 'GET'], [])
        self.assertTrue(all(c[2] == 'Bearer tok-alice' and c[3] == cr.address_of(1) for c in g.calls))
        self.assertNotIn('alice', out)

    def test_differing_server(self):
        tally, out, _, _ = self.go('go-bad', [(1, 'alice')])
        self.assertTrue(tally.differs())
        self.assertIn('differs $.alarms[].title (value): 1', out)
        self.assertIn('differs $.name (value): 1', out)
        self.assertNotIn("'X'", out)

    def test_pages_are_capped(self):
        def endless(method, path, headers, body):
            if method == 'POST':
                return 201, {'session': {'sessionToken': 't'}}
            if path.startswith('/api/v1/alarms'):
                return 200, {'alarms': [], 'nextCursor': NEXT}
            return 200, {}
        k, g = FakeServer(endless), FakeServer(endless)
        try:
            args = type('A', (), {'kotlin': k.url, 'go': g.url, 'window_from': 'a', 'window_to': 'b', 'rounds': 1})
            out = io.StringIO()
            tally = cr.run(args, [(1, 'alice')], out)
        finally:
            k.close()
            g.close()
        self.assertFalse(tally.differs())
        self.assertIn(f'read alarms: {cr.MAX_PAGES} reads, {cr.MAX_PAGES} same, 0 differ', out.getvalue())
        self.assertIn(f'status more than {cr.MAX_PAGES} pages (not followed): 1', out.getvalue())

    def test_main_exit_codes(self):
        k = FakeServer(server_answers('kotlin'))
        k.close()
        argv, stdin = sys.argv, sys.stdin
        try:
            sys.argv = ['compare_reads.py', '--kotlin', k.url, '--go', k.url, '--from', 'a', '--to', 'b']
            sys.stdin = io.StringIO('1\talice\n')
            err = io.StringIO()
            old = sys.stderr
            sys.stderr = err
            try:
                self.assertEqual(cr.main(), 2)  # nothing answers
            finally:
                sys.stderr = old
            self.assertIn('comparison stopped', err.getvalue())
        finally:
            sys.argv, sys.stdin = argv, stdin


if __name__ == '__main__':
    unittest.main()
