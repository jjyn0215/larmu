"""tools/ci-status.sh <branch> [--sha <sha>] [--no-wait] [--timeout <minutes>] [--tail <lines>]

Waits for the GitHub Actions runs of a pushed branch (tools/push-branch.sh) and summarizes them: each workflow and job with its
time, and for a failed job the failed steps, the failure lines of its log (Gradle prints a failed test's message in CI) and
the log's tail, plus the run's artifacts and how to download them.

Runs are the ones for the commit on that branch (both must match; a manual run replaces the push run of the same workflow).
The commit is origin <branch>'s head unless --sha names one (the filtered id push-branch.sh prints). The workflow named CI
must be among them. Exit 0: CI ran and every run succeeded; 1: a run failed or was cancelled; 2: still running (--no-wait),
the timeout passed (each API call gets only the time left, none is made after it), or GitHub's API kept failing until then;
3: no CI run for the commit on the branch (or no such branch). Errors are fixed messages (no branch name, no gh output). A manual run (gh workflow run --ref <branch>) is of the branch's head: tools/ci-status.sh
<branch> once it is listed.
LARMU_GH_REPO and LARMU_CI_POLL (seconds between polls) are for tests.
"""
import json
import os
import re
import subprocess
import sys
import time
from datetime import datetime

REPO = os.environ.get('LARMU_GH_REPO', 'jjyn0215/larmu')
POLL = float(os.environ.get('LARMU_CI_POLL', '30'))
REQUIRED = 'CI'
FAILURE_LINE = re.compile(r'FAILED|AssertionError|Exception:|^e: |error:|Error:|✘|\[error\]|expect\(|Expected:|Received:|What went wrong')
ANSI = re.compile(r'\x1b\[[0-9;]*m')
STAMP = re.compile(r'^\d{4}-\d{2}-\d{2}T[\d:.]+Z ?')


class ApiError(Exception):
    def __init__(self, message, not_found=False):
        super().__init__(message)
        self.not_found = not_found


def gh(path, raw=False, timeout=120.0):
    try:
        out = subprocess.run(['gh', 'api', path], stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise ApiError(type(e).__name__)
    if out.returncode != 0:  # only the status: gh's message holds the path, with the branch's name
        err = out.stderr.decode(errors='replace')
        status = re.search(r'HTTP \d{3}', err)
        raise ApiError(status.group(0) if status else f'gh exit {out.returncode}', not_found='HTTP 404' in err)
    text = out.stdout.decode(errors='replace')
    if raw:
        return text
    try:
        return json.loads(text)
    except ValueError:
        raise ApiError('not JSON')


def timed_out():
    print('\nresult: timeout (still running; no GitHub API call after --timeout)')
    sys.exit(2)


def seconds(start, end):
    if not start or not end:
        return None
    parse = lambda s: datetime.fromisoformat(s.replace('Z', '+00:00'))
    return int((parse(end) - parse(start)).total_seconds())


def fmt(secs):
    return '…' if secs is None or secs < 0 else f'{secs // 60}m{secs % 60}s'


class Status:
    def __init__(self, branch, sha, wait, timeout, tail):
        self.branch, self.sha, self.wait, self.tail = branch, sha, wait, tail
        self.deadline = time.monotonic() + timeout * 60
        self.appear = min(self.deadline, time.monotonic() + max(180, 6 * POLL))

    def expired(self):
        return time.monotonic() >= self.deadline

    def api(self, path, raw=False):
        """One GitHub API call, given only the time left until --timeout (two minutes at most); none after it."""
        left = self.deadline - time.monotonic()
        if left <= 0:
            timed_out()
        return gh(path, raw, timeout=min(120.0, left))

    def pause(self, secs=POLL):
        time.sleep(max(0, min(secs, self.deadline - time.monotonic())))

    def retry(self, what):
        """Calls what() until it answers; a failure ends the run with 2 once --no-wait or the timeout says so."""
        while True:
            try:
                return what()
            except ApiError as e:
                if e.not_found:
                    raise
                if not self.wait or self.expired():
                    print(f'GitHub API failed ({e})')
                    sys.exit(2)
                print(f'{time.strftime("%H:%M:%S")} GitHub API failed, retrying', file=sys.stderr)
                self.pause()

    def runs(self):
        data = self.api(f'repos/{REPO}/actions/runs?head_sha={self.sha}&branch={self.branch}&per_page=100')
        mine = [r for r in data.get('workflow_runs', []) if r.get('head_sha') == self.sha and r.get('head_branch') == self.branch]
        mine.sort(key=lambda r: (r.get('created_at') or '', r.get('id') or 0), reverse=True)
        newest = {}
        for r in mine:
            newest.setdefault(r.get('name'), r)
        return list(newest.values())

    def jobs(self, run):
        return self.api(f'repos/{REPO}/actions/runs/{run["id"]}/jobs?per_page=100').get('jobs', [])

    def resolve(self):
        if self.sha:
            return
        try:
            self.sha = self.retry(lambda: self.api(f'repos/{REPO}/branches/{self.branch}')['commit']['sha'])
        except ApiError:
            print('no such branch on origin')
            sys.exit(3)

    def note_local(self):
        here = os.path.dirname(os.path.abspath(__file__))
        common = subprocess.run(['git', '-C', here, 'rev-parse', '--path-format=absolute', '--git-common-dir'],
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        record = os.path.join(common.stdout.decode().strip(), 'larmu-pushed', self.branch)
        if common.returncode != 0 or not os.path.isfile(record):
            return
        pushed_local, pushed_sha = open(record).read().split()[:2]
        now = subprocess.run(['git', '-C', here, 'rev-parse', '-q', '--verify', f'refs/heads/{self.branch}'],
                             stdout=subprocess.PIPE, stderr=subprocess.DEVNULL).stdout.decode().strip()
        if pushed_sha != self.sha:
            print(f'note: checking {self.sha[:10]}, the last push from here was {pushed_sha[:10]}')
        if now and now != pushed_local:
            print(f'note: local {self.branch} ({now[:10]}) has commits after the pushed one ({pushed_local[:10]}); push again to verify them')

    def watch(self):
        last = None
        while True:
            runs = self.retry(self.runs)
            if not any(r.get('name') == REQUIRED for r in runs):
                if self.wait and self.expired():
                    return runs, 'timeout'
                if not self.wait or time.monotonic() >= self.appear:
                    return runs, 'no-ci'
                self.pause(min(POLL, 15))
                continue
            if all(r.get('status') == 'completed' for r in runs) or not self.wait:
                return runs, None
            if self.expired():
                return runs, 'timeout'
            parts = []
            for r in runs:
                try:
                    jobs = self.jobs(r)
                    parts.append(f'{r.get("name")} {sum(j.get("status") == "completed" for j in jobs)}/{len(jobs)}')
                except ApiError:
                    parts.append(f'{r.get("name")} ?')
            line = ' '.join(parts)
            if line != last:
                print(f'{time.strftime("%H:%M:%S")} waiting: {line}', flush=True)
                last = line
            self.pause()

    def failed_log(self, job):
        try:
            text = self.api(f'repos/{REPO}/actions/jobs/{job["id"]}/logs', raw=True)
        except ApiError:
            print('    (log not available)')
            return
        lines = []
        for line in text.splitlines():
            line = ANSI.sub('', STAMP.sub('', line))
            lines.append(line)
            if line.startswith('##[error]'):  # the failed step's output, not the post-job cleanup after it
                break
        found = [l for l in lines if FAILURE_LINE.search(l) and not l.startswith('##[group]') and 'Post job' not in l][:60]
        print('    --- failure lines')
        for l in found:
            print(f'    {l}')
        print(f'    --- last {self.tail} lines')
        for l in lines[-self.tail:]:
            print(f'    {l}')

    def summarize(self, runs):
        failed = running = False
        for r in runs:
            status, conclusion = r.get('status'), r.get('conclusion')
            print(f'\n== {r.get("name")} #{r.get("run_number")}: {conclusion or status} {r.get("html_url")}')
            if status != 'completed':
                running = True
            elif conclusion not in ('success', 'skipped'):
                failed = True
            jobs = self.retry(lambda: self.jobs(r))
            for j in jobs:
                c = j.get('conclusion')
                mark = {'success': 'ok', 'skipped': 'skip', 'cancelled': 'CANCEL', None: j.get('status')}.get(c, 'FAIL')
                steps = '; '.join(s.get('name', '') for s in j.get('steps') or [] if s.get('conclusion') == 'failure')
                print(f'  {mark:<6}{j.get("name", ""):<46}{fmt(seconds(j.get("started_at"), j.get("completed_at"))):>8} '
                      + (f'— step: {steps}' if steps else ''))
                if mark == 'FAIL':
                    failed = True
                    self.failed_log(j)
            try:
                arts = self.api(f'repos/{REPO}/actions/runs/{r["id"]}/artifacts').get('artifacts', [])
            except ApiError:
                arts = []
            if arts:
                print(f'  artifacts (gh run download {r["id"]} -R {REPO} -n <name> -D <dir>):')
                for a in arts:
                    print(f'    {a.get("name")} ({a.get("size_in_bytes", 0) // 1048576} MB)')
        return failed, running


def main(argv):
    args = argv[1:]
    branch = sha = None
    wait, timeout, tail = True, 90.0, 80
    try:
        while args:
            a = args.pop(0)
            if a == '--sha':
                sha = args.pop(0)
            elif a == '--no-wait':
                wait = False
            elif a == '--timeout':
                timeout = float(args.pop(0))
            elif a == '--tail':
                tail = int(args.pop(0))
            elif a in ('-h', '--help'):
                print(__doc__)
                return 0
            elif a.startswith('-') or branch:
                raise ValueError(a)
            else:
                branch = a
    except (IndexError, ValueError):
        print(__doc__.splitlines()[0], file=sys.stderr)
        return 2
    if not branch:
        print(__doc__.splitlines()[0], file=sys.stderr)
        return 2
    s = Status(branch, sha, wait, timeout, tail)
    s.resolve()
    s.note_local()
    print(f'commit {s.sha[:10]} on {branch}')
    runs, why = s.watch()
    if why == 'timeout':  # the runs as last seen, no API call after --timeout
        for r in runs:
            print(f'\n== {r.get("name")} #{r.get("run_number")}: {r.get("conclusion") or r.get("status")} {r.get("html_url")}')
        timed_out()
    failed, running = s.summarize(runs) if runs else (False, False)
    print()
    if why == 'no-ci':
        print(f'result: no {REQUIRED} run for {s.sha[:10]} on {branch}')
        return 3
    if failed:
        print('result: FAILED')
        return 1
    if running:
        print('result: still running')
        return 2
    print('result: all green')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
