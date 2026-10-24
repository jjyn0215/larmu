#!/usr/bin/env python3
"""M2 Android alarm engine probe (PRD 6.3, 9.1, 9.2, 10 M2) for redroid and the official emulator.

Drives the real engine through the debug-only EngineProbeReceiver and judges LarmuEngine JSON log rows,
dumpsys extracts and screenshots. Only this project's packages are installed/uninstalled; global state (time
zone, auto time zone, deviceidle, screen) is recorded first and restored in `finally`. On redroid the clock is
never changed (it shares the host kernel clock). Schedule/FGS/vibrator rows are NOT evidence of audible sound or
felt vibration, and emulator/redroid results are not real-device results.

usage: m2_probe.py <out-dir> <apk-dir> <serial> <case,case,...|all> [--api N] [--boot-started-ms MS]
  apk-dir: app.apk (debug), app-test.apk, shared-test.apk, sched.apk (-PspikeSchedulePermission=true debug)
"""
import json
import re
import subprocess
import sys
import time
import traceback
from pathlib import Path

ADB = '/home/devuser/android-sdk/platform-tools/adb'
PKG = 'app.larmu.debug'
SCHED = 'app.larmu.schedule.debug'
TESTS = ('app.larmu.debug.test', 'app.larmu.shared.test')
OURS = (PKG, SCHED) + TESTS
RECEIVER = 'app.larmu.probe.EngineProbeReceiver'
MAIN = 'app.larmu.MainActivity'
PIN = '1234'
SYSTEM_EXEMPTED, MEDIA = 0x400, 0x2
DAILY = 127


def host_ms():
    return int(time.time() * 1000)


class Cursor:
    """Index into the collected rows (logcat order survives clock changes and reboots)."""
    def __init__(self, i):
        self.i = i


class M2Probe:
    def __init__(self, out: Path, apks: Path, serial: str, api: int | None):
        self.out, self.apks, self.serial, self.api = out, apks, serial, api
        out.mkdir(parents=True, exist_ok=True)
        self.events, self.results = [], []
        self.offset = 0
        self.pkg = PKG
        self.bounds = {}

    # ---- adb plumbing ------------------------------------------------------------------------------------
    def adb(self, *args, timeout=90, binary=False, log=True):
        try:
            r = subprocess.run([ADB, '-s', self.serial, *args], capture_output=True, timeout=timeout, text=not binary)
        except subprocess.TimeoutExpired:
            r = subprocess.CompletedProcess(args, 124, b'' if binary else '', b'' if binary else 'timeout')
        if log:
            with (self.out / 'commands.jsonl').open('a') as f:
                f.write(json.dumps({'t': host_ms(), 'args': list(args), 'code': r.returncode,
                                    'stdout': '<binary>' if binary else r.stdout[:1500], 'stderr': '<binary>' if binary else r.stderr[:400]},
                                   ensure_ascii=False) + '\n')
        return r

    def sh(self, command, timeout=90):
        return self.adb('shell', command, timeout=timeout).stdout.strip()

    def key(self, name):
        self.sh(f'input keyevent {name}')

    def now(self):
        """Guest wall clock (ms) estimated from the host clock plus the measured offset."""
        return host_ms() + self.offset

    def mark(self):
        """Log-order cursor: rows collected after this call. Wall time is not used, because cases move the guest clock."""
        return Cursor(len(self.collect()))

    def cleanup_after(self, occ, timeout=15, t0=None):
        """FGS_CLEANUP that follows the RING_STOPPED of this occurrence (cleanup rows carry no occurrence ID)."""
        stop = self.wait(t0 if t0 is not None else Cursor(0), 'RING_STOPPED', timeout, where=lambda r: r.get('occurrenceId') == occ)
        return self.wait(Cursor(self.events.index(stop)), 'FGS_CLEANUP', timeout) if stop else None

    def sync_clock(self):
        before = host_ms()
        guest = self.sh('date +%s%3N')
        after = host_ms()
        if guest.isdigit():
            self.offset = int(guest) - (before + after) // 2
        return self.offset

    def probe(self, cmd, **extras):
        args = ['am', 'broadcast', '-n', f'{self.pkg}/{RECEIVER}', '--es', 'cmd', cmd]
        for key, value in extras.items():
            if isinstance(value, bool):
                args += ['--ez', key, 'true' if value else 'false']
            elif isinstance(value, int):
                args += ['--ei', key, str(value)]
            else:
                args += ['--es', key, str(value)]
        text = self.sh(' '.join(args), timeout=60)
        match = re.search(r'data="(.*)"\s*$', text, re.S)
        try:
            return json.loads(match.group(1))['result'] if match else {'error': text[-300:]}
        except ValueError:
            return {'error': text[-300:]}

    def status(self):
        return self.probe('status')

    def open_for(self, alarm):
        return [o for o in self.status().get('open', []) if o['alarmId'] == alarm]

    # ---- evidence ----------------------------------------------------------------------------------------
    def collect(self):
        text = self.adb('logcat', '-d', '-v', 'raw', '-s', 'LarmuEngine:I', timeout=120, log=False).stdout
        known = {(r['wallMs'], r.get('elapsedMs'), r['event'], r.get('occurrenceId')) for r in self.events}
        for line in text.splitlines():
            try:
                row = json.loads(line)
            except ValueError:
                continue
            if isinstance(row, dict) and 'event' in row:
                k = (row['wallMs'], row.get('elapsedMs'), row['event'], row.get('occurrenceId'))
                if k not in known:
                    self.events.append(row)
                    known.add(k)
        return self.events

    def rows(self, t0, event=None, where=lambda r: True):
        """Rows after a Cursor (log order) or, for an int, at/after that guest wall time."""
        names = event if isinstance(event, tuple) else ((event,) if event else None)
        rows = self.collect()
        rows = rows[t0.i:] if isinstance(t0, Cursor) else [r for r in rows if r['wallMs'] >= t0]
        return [r for r in rows if (names is None or r['event'] in names) and where(r)]

    def wait(self, t0, event, timeout=40, where=lambda r: True):
        until = time.monotonic() + timeout
        while True:
            found = self.rows(t0, event, where)
            if found:
                return found[0]
            if time.monotonic() > until:
                return None
            time.sleep(1)

    def save(self, name, text):
        (self.out / name).write_text(text if text.endswith('\n') else text + '\n')

    @staticmethod
    def section(lines, start, stop=lambda line: not line.strip()):
        out, inside = [], False
        for line in lines:
            if not inside and start(line):
                inside = True
            elif inside and stop(line):
                break
            if inside:
                out.append(line)
        return out

    def our_alarms(self):
        """Distinct AlarmManager records of our package (dumpsys repeats alarm clocks under 'Next wake from idle')."""
        return self.engine_alarm_ids(self.sh('dumpsys alarm'), self.pkg)

    @staticmethod
    def engine_alarm_ids(text, pkg):
        """Engine trigger alarms only (tag ALARM_TRIGGER): below API30 WorkManager also keeps a 10-year force-stop probe alarm.
        API30+ header "Alarm{id type 0 origWhen T whenElapsed E pkg}", API29 "Alarm{id type 0 when T pkg}"."""
        header = r'Alarm\{([0-9a-f]+) type \d+ (?:origWhen|when) -?\d+(?: whenElapsed -?\d+)? ' + re.escape(pkg) + r'\}\s*\n\s*tag=([^\n]+)'
        return {m.group(1) for m in re.finditer(header, text) if 'ALARM_TRIGGER' in m.group(2)}

    def capture(self, name, *kinds):
        pkg = self.pkg
        if 'alarm' in kinds:
            lines = self.sh('dumpsys alarm').splitlines()
            keep = []
            for i, line in enumerate(lines):
                if pkg in line and 'Alarm{' in line:
                    keep += lines[i:i + 8] + ['--']
                elif 'nextAlarmClock' in line or 'mNextAlarmClockForUser' in line:
                    keep.append(line)
            self.save(f'{name}-alarm.txt', '\n'.join(keep) or '(no alarm for package)')
        if 'services' in kinds:
            self.save(f'{name}-services.txt', self.sh(f'dumpsys activity services {pkg}'))
        if 'power' in kinds:
            power = self.sh('dumpsys power').splitlines()
            live = self.section(power, lambda l: l.startswith('Wake Locks: size='))
            self.save(f'{name}-power.txt', '\n'.join([l for l in power if 'mWakefulness=' in l] + live))
        if 'notification' in kinds:
            lines = self.sh('dumpsys notification --noredact').splitlines()
            keep = []
            for i, line in enumerate(lines):
                if 'NotificationRecord' in line and f'pkg={pkg}' in line:
                    keep += lines[i:i + 30] + ['--']
            self.save(f'{name}-notification.txt', '\n'.join(keep) or '(no notification record for package)')
        if 'audio' in kinds:
            # Exact package: the filter also lists <pkg>.test (instrumentation APK, another uid).
            uid = re.search(rf'^package:{re.escape(pkg)} uid:(\d+)', self.sh(f'pm list packages -U {pkg}'), re.M)
            lines = self.sh('dumpsys audio').splitlines()
            players = self.section(lines, lambda l: l.strip() == 'players:', lambda l: 'ducked players' in l)
            focus = self.section(lines, lambda l: l.startswith('Audio Focus stack entries'))
            mine = [l.strip() for l in players if uid and f'u/pid:{uid.group(1)}/' in l]
            stack = [l.strip() for l in focus if pkg in l]
            self.save(f'{name}-audio.txt', '\n'.join(['# players'] + (mine or ['(none for package uid)']) + ['# focus stack'] + (stack or ['(none for package)'])))
        if 'focus' in kinds or 'keyguard' in kinds:
            lines = [l.strip() for l in self.sh('dumpsys window').splitlines()
                     if re.search(r'(?i)mCurrentFocus=|mFocusedApp=|keyguardshowing|showinglockscreen|occluded=', l)]
            self.save(f'{name}-window.txt', '\n'.join(lines) or '(none)')
        if 'screen' in kinds:
            png = self.adb('exec-out', 'screencap', '-p', binary=True, log=False).stdout
            if png:
                (self.out / f'{name}.png').write_bytes(png)

    def notification_record(self, name):
        path = self.out / f'{name}-notification.txt'
        return path.read_text() if path.exists() else ''

    def focus(self):
        return '\n'.join(l for l in self.sh('dumpsys window').splitlines() if 'mCurrentFocus=' in l or 'mFocusedApp=' in l)

    def keyguard_showing(self):
        text = self.sh('dumpsys window')
        return bool(re.search(r'(?i)(keyguardshowing|showinglockscreen)[=:]\s*true', text))

    def wakefulness(self):
        m = re.search(r'mWakefulness=(\w+)', self.sh('dumpsys power'))
        return m.group(1) if m else 'unknown'

    def wait_asleep(self, timeout=25):
        """Nested-KVM guests apply SLEEP late; poll instead of a fixed sleep (M0 lesson)."""
        until = time.monotonic() + timeout
        while True:
            state = self.wakefulness()
            if state == 'Asleep' or time.monotonic() > until:
                return state
            time.sleep(1)

    def user_state(self):
        m = re.search(r'State: (\w+)', self.sh('dumpsys user'))
        return m.group(1) if m else 'unknown'

    def tap_text(self, pattern, name):
        """Taps the first visible node whose text or content description matches pattern (uiautomator dump; the A5 ringing
        screen names its buttons by content description); returns the label tapped.
        Before the first unlock uiautomator cannot dump; then the bounds seen for the same label earlier are reused."""
        xml = ''
        for _ in range(4):
            self.sh('uiautomator dump /sdcard/m2-ui.xml', timeout=60)
            xml = self.sh('cat /sdcard/m2-ui.xml')
            nodes = [(m.group(1) or m.group(2), (int(m.group(3)) + int(m.group(5))) // 2, (int(m.group(4)) + int(m.group(6))) // 2)
                     for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
                     if m.group(1) or m.group(2)]
            for text, x, y in nodes:
                self.bounds[text] = (x, y)
            for text, x, y in nodes:
                if re.search(pattern, text):
                    self.sh(f'input tap {x} {y}')
                    self.save(f'{name}-ui.xml', xml)
                    return text
            time.sleep(2)
        self.save(f'{name}-ui.xml', xml or '(uiautomator dump unavailable)')
        known = [(t, xy) for t, xy in self.bounds.items() if re.search(pattern, t)]
        if known:
            text, (x, y) = known[-1]
            self.sh(f'input tap {x} {y}')
            return f'{text} @ {x},{y} (bounds from an earlier dump of the same screen)'
        return None

    def crashes(self, name):
        text = self.adb('logcat', '-d', '-b', 'crash', '-v', 'time', timeout=30).stdout
        mine = [l for l in text.splitlines() if any(p in l for p in OURS)]
        if mine:
            self.save(f'{name}-crash.txt', '\n'.join(mine))
        return mine

    # ---- global state --------------------------------------------------------------------------------------
    def state(self):
        idle = self.sh('dumpsys deviceidle')
        return {
            'timezone': self.sh('getprop persist.sys.timezone'),
            'autoTimeZone': self.sh('settings get global auto_time_zone'),
            'autoTime': self.sh('settings get global auto_time'),
            'deepEnabled': (re.search(r'mDeepEnabled=(\w+)', idle) or [None, '?'])[1],
            'lightEnabled': (re.search(r'mLightEnabled=(\w+)', idle) or [None, '?'])[1],
            'deepState': self.sh('dumpsys deviceidle get deep'),
            'wakefulness': self.wakefulness(),
            # 구 패키지(dev.letsalarm.*)가 시험 기기에 남아 있으면 함께 감지하기 위함
            'ourPackages': sorted(l for l in self.sh('pm list packages').splitlines() if 'larmu' in l or 'letsalarm' in l),
        }

    def installed(self, pkg):
        return f'package:{pkg}' in self.sh(f'pm list packages {pkg}').splitlines()

    def restore(self, base, keep_packages=False):
        if not keep_packages:
            for pkg in OURS:
                if self.installed(pkg):
                    self.sh(f'am force-stop {pkg}')
                    self.adb('uninstall', pkg, timeout=120)
        self.sh('dumpsys deviceidle unforce')
        for kind in ('deep', 'light'):
            enabled = base[kind + 'Enabled'] == 'true'
            self.sh(f"dumpsys deviceidle {'enable' if enabled else 'disable'} {kind}")
        if self.sh('getprop persist.sys.timezone') != base['timezone']:
            self.sh(f"cmd alarm set-timezone {base['timezone']}")
        if self.sh('settings get global auto_time_zone') != base['autoTimeZone']:
            self.sh(f"settings put global auto_time_zone {base['autoTimeZone']}")
        if self.sh('settings get global auto_time') != base['autoTime']:
            self.sh(f"settings put global auto_time {base['autoTime']}")
        if base['wakefulness'] == 'Awake':
            self.key('KEYCODE_WAKEUP')
        time.sleep(2)
        after = self.state()
        if keep_packages:
            after['ourPackages'] = base['ourPackages']
        diff = {k: [base[k], after[k]] for k in base if base[k] != after[k]}
        self.save('restore.json', json.dumps({'baseline': base, 'after': after, 'diff': diff}, indent=2))
        return diff

    def record(self, name, checks, metrics=None, observe=False, note=''):
        verdict = 'OBSERVED' if observe else ('PASS' if all(ok for _, ok in checks) else 'FAIL')
        crash = self.crashes(name)
        if crash:
            checks = list(checks) + [('no crash of our packages', False)]
            verdict = 'FAIL'
        result = {'case': name, 'verdict': verdict, 'checks': [{'check': c, 'ok': bool(ok)} for c, ok in checks], 'metrics': metrics or {}, 'note': note}
        self.results.append(result)
        print(json.dumps(result, ensure_ascii=False), flush=True)
        return result

    # ---- engine helpers ------------------------------------------------------------------------------------
    def create(self, in_sec=20, mode='VIBRATE_ONLY', weekdays=0, zone='Asia/Seoul'):
        created = self.probe('create', inSec=in_sec, mode=mode, weekdays=weekdays, zone=zone)
        alarm = created.get('alarmId')
        opened = self.open_for(alarm) if alarm else []
        first = min(opened, key=lambda o: o['plannedMs']) if opened else None
        return alarm, created.get('plannedMs'), first and first['occurrenceId'], opened

    def align(self, in_sec, margin=6):
        """Waits so that now+in_sec is not within `margin` s of a minute boundary (two creates land on one minute)."""
        while True:
            r = ((self.now() + in_sec * 1000) // 1000) % 60
            if margin <= r <= 60 - margin:
                return
            time.sleep(1)

    def clean(self):
        st = self.status()
        for o in st.get('open', []):
            self.probe('dismiss', occ=o['occurrenceId'])
        self.probe('delete', alarm='all')

    def wait_ring(self, t0, occ, planned_ms, slack=90):
        timeout = max(30, (planned_ms - self.now()) / 1000 + slack) if planned_ms else slack
        ring = self.wait(t0, ('RING_STARTED', 'RING_RESUMED'), timeout, where=lambda r: r.get('occurrenceId') == occ)
        trigger = self.rows(t0, 'TRIGGER', where=lambda r: r.get('occurrenceId') == occ)
        fgs = self.wait(t0, 'FGS_STARTED', 15, where=lambda r: r.get('occurrenceId') == occ) if ring and ring.get('result') == 'FOREGROUND_SERVICE' else None
        return ring, (trigger[0] if trigger else None), fgs

    def expected_type(self, sound):
        sdk = self.sdk
        if sdk >= 34:
            return SYSTEM_EXEMPTED | (MEDIA if sound else 0)
        return MEDIA if sound else 0

    # ---- cases -----------------------------------------------------------------------------------------------
    def setup(self):
        for pkg in OURS:
            if self.installed(pkg):
                self.adb('uninstall', pkg, timeout=120)
        ok = self.adb('install', '-g', str(self.apks / 'app.apk'), timeout=240).returncode == 0
        tests_ok = all(self.adb('install', '-t', str(self.apks / apk), timeout=600).returncode == 0 for apk in ('app-test.apk', 'shared-test.apk'))  # Play Protect scans can take minutes
        t0 = self.now() - 2000
        st = self.status()
        self.sdk = int(st.get('caps', {}).get('sdk', 0) or self.sh('getprop ro.build.version.sdk'))
        props = {k: self.sh(f'getprop {k}') for k in ('ro.build.version.sdk', 'ro.build.version.release', 'ro.build.fingerprint', 'ro.crypto.type', 'persist.sys.timezone')}
        tz = self.sh('cat /apex/com.android.tzdata/etc/tz/tz_version 2>/dev/null') or self.sh('cat /system/usr/share/zoneinfo/tz_version 2>/dev/null')
        self.save('setup-permissions.txt', '\n'.join(l.strip() for l in self.sh(f'dumpsys package {PKG}').splitlines() if 'granted=' in l or 'EXACT' in l))
        return self.record('setup', [('install app (-g)', ok), ('install test APKs', tests_ok), ('probe status answers', st.get('unlocked') is True),
                                     ('exact alarm allowed', st.get('caps', {}).get('exact') is True)],
                           {'props': props, 'tzdata': tz, 'caps': st.get('caps'), 'boot': self.rows(t0, 'RECONCILE')[:3] and 'reconciled'})

    def instrumented(self):
        results = {}
        for runner in TESTS[::-1]:
            text = self.adb('shell', f'am instrument -w -r {runner}/androidx.test.runner.AndroidJUnitRunner', timeout=900).stdout
            self.save(f'instrument-{runner}.txt', text)
            ok = re.search(r'OK \((\d+) tests?\)', text)
            results[runner] = int(ok.group(1)) if ok else ('FAIL: ' + (re.findall(r'Tests run: \d+,  Failures: \d+', text) or ['?'])[0])
        self.clean()
        return self.record('instrumented', [(f'{k} all passed', isinstance(v, int) and v > 0) for k, v in results.items()], {'tests': results})

    def vibrate_background(self):
        name = 'vibrate-background-daily'
        self.key('KEYCODE_WAKEUP')
        self.key('KEYCODE_HOME')
        t0 = self.mark()
        alarm, planned, occ, opened = self.create(20, 'VIBRATE_ONLY', DAILY)
        armed_before = self.our_alarms()
        api_before = [o.get('api') for o in opened]
        ring, trigger, fgs = self.wait_ring(t0, occ, planned)
        time.sleep(2)
        self.capture(name, 'services', 'power', 'notification', 'alarm', 'screen')
        after_ring = self.open_for(alarm)
        armed_after = self.our_alarms()
        ack = self.probe('dismiss', occ=occ)
        cleanup = self.cleanup_after(occ, t0=t0)
        stopped = self.rows(t0, 'RING_STOPPED', where=lambda r: r.get('occurrenceId') == occ)
        final = self.status()
        self.probe('delete', alarm=alarm)
        return self.record(name, [
            ('two occurrences armed as ALARM_CLOCK', api_before == ['ALARM_CLOCK', 'ALARM_CLOCK'] and len(armed_before) == 2),
            ('trigger decision LATE_RING (due)', bool(trigger) and trigger.get('decision') == 'LATE_RING'),
            ('ring via FGS', bool(ring) and ring.get('result') == 'FOREGROUND_SERVICE'),
            (f'FGS type {hex(self.expected_type(False))}', bool(fgs) and fgs.get('actualType') == self.expected_type(False)),
            ('replenished next two after trigger', len([o for o in after_ring if o['status'] == 'SCHEDULED']) == 2 and len(armed_after) == 2),
            ('dismiss applied', ack.get('applied') == 'DISMISS'),
            ('ring stopped DISMISS', bool(stopped) and stopped[0].get('reason') == 'DISMISS'),
            ('cleanup released vibration+wake lock', bool(cleanup) and cleanup.get('released_vibration') and cleanup.get('released_wakeLock') and not cleanup.get('wakeLockHeldAfter')),
            ('outbox holds the dismiss', final.get('pendingOutbox', 0) >= 1)],
            {'lateMs': trigger and trigger.get('lateMs'), 'ringLateMs': ring and ring.get('lateMs'), 'fgsType': fgs and fgs.get('actualType'),
             'hasVibrator': None, 'armedBefore': len(armed_before), 'armedAfter': len(armed_after)})

    def sound_foreground_ui(self):
        name = 'sound-foreground-ui-dismiss'
        self.key('KEYCODE_WAKEUP')
        self.sh(f'am start -W -n {PKG}/{MAIN}')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(20, 'SOUND')
        ring, trigger, fgs = self.wait_ring(t0, occ, planned)
        dispatch = self.wait(t0, 'FOREGROUND_UI_DISPATCH', 10)
        ui = self.wait(t0, 'ALARM_UI', 20)
        audio = self.wait(t0, ('AUDIO_STARTED', 'AUDIO_FAILED'), 10)
        focus = self.wait(t0, ('AUDIO_FOCUS_GRANTED', 'AUDIO_FOCUS_DENIED'), 5)
        time.sleep(1)
        self.capture(name, 'audio', 'focus', 'screen', 'services')
        tapped = self.tap_text(r'^(Dismiss|해제)', name)
        action = self.wait(t0, 'ACTION', 15, where=lambda r: r.get('occurrenceId') == occ)
        cleanup = self.cleanup_after(occ, t0=t0)
        time.sleep(2)
        gone = 'AlarmActivity' not in self.focus()
        self.probe('delete', alarm=alarm)
        return self.record(name, [
            ('ring via FGS', bool(ring) and ring.get('result') == 'FOREGROUND_SERVICE'),
            (f'FGS type {hex(self.expected_type(True))}', bool(fgs) and fgs.get('actualType') == self.expected_type(True)),
            ('in-app switch to ringing UI', bool(dispatch) and bool(ui)),
            ('audio focus requested and result recorded', bool(focus)),
            ('player started', bool(audio) and audio['event'] == 'AUDIO_STARTED'),
            ('UI dismiss button tapped', bool(tapped)), ('dismiss recorded', bool(action) and action.get('type') == 'DISMISS'),
            ('cleanup released audio+focus+wake lock', bool(cleanup) and cleanup.get('released_audio') and cleanup.get('released_wakeLock')),
            ('ringing UI finished', gone)],
            {'lateMs': trigger and trigger.get('lateMs'), 'focus': focus and {k: focus.get(k) for k in ('event', 'attempts')}, 'audioSource': audio and audio.get('source'),
             'tapped': tapped})

    def screen_off_fsi(self):
        name = 'screen-off-fsi'
        self.key('KEYCODE_WAKEUP')
        self.key('KEYCODE_HOME')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(25, 'VIBRATE_ONLY')
        time.sleep(3)
        self.key('KEYCODE_SLEEP')
        asleep = self.wait_asleep()
        locked_before = self.keyguard_showing()
        ring, trigger, fgs = self.wait_ring(t0, occ, planned)
        ui = self.wait(t0, 'ALARM_UI', 45)
        time.sleep(2)
        wake = self.wakefulness()
        self.capture(name, 'keyguard', 'notification', 'screen')
        focus = self.focus()
        tapped = self.tap_text(r'^(Dismiss|해제)', name)
        action = self.wait(t0, 'ACTION', 15, where=lambda r: r.get('occurrenceId') == occ)
        if not action:
            self.probe('dismiss', occ=occ)
        cleanup = self.cleanup_after(occ, 20, t0=t0)
        locked_after = self.keyguard_showing()
        self.key('KEYCODE_WAKEUP')
        self.probe('delete', alarm=alarm)
        return self.record(name + ('-pin' if locked_before else ''), [
            ('screen asleep before', asleep == 'Asleep'), ('ring via FGS', bool(ring) and ring.get('result') == 'FOREGROUND_SERVICE'),
            ('FSI launched ringing UI', bool(ui)), ('screen turned on', wake == 'Awake'),
            ('ringing UI focused (showWhenLocked if locked)', 'AlarmActivity' in focus),
            ('dismiss from the ringing UI', bool(tapped) and bool(action)), ('cleanup', bool(cleanup))] +
            # Unlock bypass only exists with a secure (PIN) keyguard; an insecure swipe keyguard (API36 image shows one
            # while asleep) may legitimately not come back after the occluding ringing UI finishes.
            ([('keyguard still locked after dismiss (no unlock bypass)', locked_after)] if locked_before and getattr(self, 'pin_set', False) else []),
            {'lateMs': trigger and trigger.get('lateMs'), 'keyguardBefore': locked_before, 'keyguardAfter': locked_after,
             'securePin': getattr(self, 'pin_set', False), 'uiLocked': ui and ui.get('locked')})

    def snooze_rering(self):
        name = 'snooze-rering'
        self.key('KEYCODE_WAKEUP')
        self.sh(f'am start -W -n {PKG}/{MAIN}')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY')
        ring, trigger, fgs = self.wait_ring(t0, occ, planned)
        self.wait(t0, 'ALARM_UI', 20)
        tapped = self.tap_text(r'^(Snooze|\d+분 스누즈)', name)
        action = self.wait(t0, 'ACTION', 15, where=lambda r: r.get('occurrenceId') == occ and r.get('type') == 'SNOOZE')
        if not action:
            self.probe('snooze', occ=occ)
            action = self.wait(t0, 'ACTION', 15, where=lambda r: r.get('occurrenceId') == occ and r.get('type') == 'SNOOZE')
        cleanup = self.cleanup_after(occ, t0=t0)
        self.key('KEYCODE_HOME')
        snoozed = [o for o in self.open_for(alarm) if o['occurrenceId'] == occ]
        self.capture(name + '-snoozed', 'alarm')
        until = action and action.get('snoozeUntilMs')
        t1 = self.mark()
        again = self.wait(t1, 'RING_STARTED', max(60, (until - self.now()) / 1000 + 90) if until else 420, where=lambda r: r.get('occurrenceId') == occ)
        trig2 = self.rows(t1, 'TRIGGER', where=lambda r: r.get('occurrenceId') == occ)
        self.probe('dismiss', occ=occ)
        cleanup2 = self.cleanup_after(occ, t0=t1)
        self.probe('delete', alarm=alarm)
        s = snoozed[0] if snoozed else {}
        return self.record(name, [
            ('first ring', bool(ring)), ('snooze from the ringing UI', bool(tapped) and bool(action)), ('outputs released on snooze', bool(cleanup)),
            ('SNOOZE_ARMED as ALARM_CLOCK at snoozeUntil', s.get('desired') == 'SNOOZE_ARMED' and s.get('api') == 'ALARM_CLOCK' and s.get('triggerMs') == until),
            ('re-rang at snoozeUntil with a new cycle', bool(again) and bool(ring) and again.get('cycleId') != ring.get('cycleId')),
            ('second trigger decision LATE_RING (snooze due)', bool(trig2) and trig2[0].get('decision') == 'LATE_RING'),
            ('cleanup after second dismiss', bool(cleanup2))],
            {'snoozeUntilMs': until, 'reRingLateMs': trig2 and trig2[0].get('lateMs'), 'tapped': tapped})

    def timeout_10min(self):
        name = 'timeout-10min'
        self.key('KEYCODE_HOME')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY')
        ring, trigger, fgs = self.wait_ring(t0, occ, planned)
        deadline = self.wait(t0, 'RING_TIMEOUT', 11 * 60, where=lambda r: r.get('occurrenceId') == occ)
        cleanup = self.cleanup_after(occ, 20, t0=t0)
        self.capture(name, 'services', 'power')
        st = self.status()
        time.sleep(30)
        rerung = self.rows(t0, ('RING_STARTED', 'RING_RESUMED'), where=lambda r: r.get('occurrenceId') == occ)
        self.probe('delete', alarm=alarm)
        ringing_ms = deadline and ring and deadline['wallMs'] - ring['wallMs']
        return self.record(name, [
            ('ring', bool(ring)), ('deadline recorded as unanswered (RingTimedOut applied)', bool(deadline) and deadline.get('outcome') == 'APPLIED'),
            ('rang ~10 min', bool(ringing_ms) and 595_000 <= ringing_ms <= 615_000), ('cleanup incl. wake lock', bool(cleanup) and cleanup.get('released_wakeLock')),
            ('occurrence closed, nothing open', not [o for o in st.get('open', []) if o['occurrenceId'] == occ]),
            ('never rings again', len(rerung) == 1), ('no outbox row for an auto stop', st.get('pendingOutbox') == self.outbox_base)],
            {'ringingMs': ringing_ms})

    def multi_same_minute(self):
        name = 'two-alarms-same-minute'
        self.key('KEYCODE_HOME')
        self.align(25, margin=10)
        t0 = self.mark()
        a, planned_a, occ_a, _ = self.create(25, 'VIBRATE_ONLY')
        b, planned_b, occ_b, _ = self.create(25, 'SOUND')
        ra, _, _ = self.wait_ring(t0, occ_a, planned_a)
        rb, _, _ = self.wait_ring(t0, occ_b, planned_b)
        time.sleep(2)
        outputs = self.rows(t0, 'RING_OUTPUTS')
        self.probe('dismiss', occ=occ_a)
        stop_a = self.wait(t0, 'RING_STOPPED', 10, where=lambda r: r.get('occurrenceId') == occ_a)
        time.sleep(2)
        still = self.status().get('rings', [])
        self.probe('dismiss', occ=occ_b)
        cleanup = self.cleanup_after(occ_b, t0=t0)
        self.probe('delete', alarm=a)
        self.probe('delete', alarm=b)
        return self.record(name, [
            ('same planned minute', planned_a == planned_b), ('both rang once', bool(ra) and bool(rb) and len(self.rows(t0, 'RING_STARTED')) == 2),
            ('one service, two active rings', any(r.get('active') == 2 for r in outputs)),
            ('dismissing one keeps the other ringing', bool(stop_a) and stop_a.get('remaining') == 1 and [r['occurrenceId'] for r in still] == [occ_b]),
            ('cleanup after the last', bool(cleanup))], {})

    def force_stop(self):
        name = 'force-stop-then-relaunch'
        self.key('KEYCODE_HOME')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(70, 'VIBRATE_ONLY')
        time.sleep(max(0, (planned - self.now()) / 1000 - 20))
        self.sh(f'am force-stop {PKG}')
        armed_after_stop = self.our_alarms()
        time.sleep(max(0, (planned - self.now()) / 1000 + 45))
        rang_while_stopped = self.rows(t0, ('RING_STARTED', 'TRIGGER'), where=lambda r: r.get('occurrenceId') == occ)
        t1 = self.mark()
        self.sh(f'am start -W -n {PKG}/{MAIN}')
        late = self.wait(t1, 'ARMED', 30, where=lambda r: r.get('occurrenceId') == occ and r.get('kind') == 'LATE')
        ring = self.wait(t1, 'RING_STARTED', 60, where=lambda r: r.get('occurrenceId') == occ)
        self.probe('dismiss', occ=occ)
        cleanup = self.cleanup_after(occ, t0=t1)
        self.probe('delete', alarm=alarm)
        return self.record(name, [
            ('force-stop removed our OS alarms (expected limitation)', not armed_after_stop), ('no ring while force-stopped', not rang_while_stopped),
            ('relaunch reconcile arms an immediate LATE trigger', bool(late)), ('late ring once after relaunch', bool(ring) and len(self.rows(t1, 'RING_STARTED')) == 1),
            ('cleanup', bool(cleanup))], {'lateMs': ring and ring.get('lateMs')})

    def stop_app_while_ringing(self):
        name = 'process-killed-while-ringing-resume'
        if self.sdk < 34:
            return self.record(name, [], observe=True, note='am stop-app needs API34+')
        self.key('KEYCODE_HOME')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY')
        ring, _, _ = self.wait_ring(t0, occ, planned)
        time.sleep(3)
        self.sh(f'am stop-app {PKG}')
        time.sleep(3)
        pid_gone = not self.sh(f'pidof {PKG}')
        armed = self.our_alarms()
        t1 = self.mark()
        self.sh(f'am start -W -n {PKG}/{MAIN}')
        resume_armed = self.wait(t1, 'ARMED', 30, where=lambda r: r.get('occurrenceId') == occ and r.get('kind') == 'RESUME')
        resumed = self.wait(t1, 'RING_RESUMED', 60, where=lambda r: r.get('occurrenceId') == occ)
        self.probe('dismiss', occ=occ)
        cleanup = self.cleanup_after(occ, t0=t1)
        self.probe('delete', alarm=alarm)
        return self.record(name, [
            ('process gone after stop-app', pid_gone), ('relaunch arms a RESUME trigger', bool(resume_armed)),
            ('resumed the same cycle with the original deadline', bool(resumed) and bool(ring) and resumed.get('cycleId') == ring.get('cycleId') and resumed.get('untilMs') == ring.get('untilMs')),
            ('cleanup', bool(cleanup))], {'alarmsAfterStopApp': len(armed)})

    def timezone_change(self):
        name = 'timezone-change-same-utc'
        alarm, planned, occ, opened = self.create(600, 'VIBRATE_ONLY', DAILY)
        before = {o['occurrenceId']: o['triggerMs'] for o in opened}
        t0 = self.mark()
        self.sh('cmd alarm set-timezone America/Los_Angeles')
        rec = self.wait(t0, 'RECONCILE', 30, where=lambda r: r.get('reason') == 'TIMEZONE_CHANGED')
        after = {o['occurrenceId']: o['triggerMs'] for o in self.open_for(alarm)}
        zone = self.status().get('systemZone')
        self.sh('cmd alarm set-timezone Asia/Seoul')
        self.wait(self.mark(), 'RECONCILE', 30, where=lambda r: r.get('reason') == 'TIMEZONE_CHANGED')
        self.probe('delete', alarm=alarm)
        return self.record(name, [('TIMEZONE_CHANGED reconcile', bool(rec)), ('device zone changed', zone == 'America/Los_Angeles'),
                                  ('same occurrence IDs and UTC triggers', before == after and len(before) == 2)], {'triggers': before})

    def package_replaced(self):
        name = 'package-replaced'
        alarm, planned, occ, opened = self.create(600, 'VIBRATE_ONLY', DAILY)
        before = self.our_alarms()
        t0 = self.mark()
        ok = self.adb('install', '-r', '-g', str(self.apks / 'app.apk'), timeout=240).returncode == 0
        rec = self.wait(t0, 'RECONCILE', 40, where=lambda r: r.get('reason') == 'MY_PACKAGE_REPLACED')
        time.sleep(2)
        after = self.our_alarms()
        same = {o['occurrenceId']: o['triggerMs'] for o in opened} == {o['occurrenceId']: o['triggerMs'] for o in self.open_for(alarm)}
        self.probe('delete', alarm=alarm)
        return self.record(name, [('reinstall', ok), ('MY_PACKAGE_REPLACED reconcile', bool(rec)), ('still exactly two OS alarms', len(before) == 2 and len(after) == 2),
                                  ('same occurrences/triggers', same)], {})

    def doze(self):
        name = 'doze-deep-idle-ring'
        self.key('KEYCODE_HOME')
        self.sh('dumpsys deviceidle enable deep')
        self.key('KEYCODE_SLEEP')
        time.sleep(2)
        states = [self.sh('dumpsys deviceidle force-idle deep') for _ in range(1)]
        deep = self.sh('dumpsys deviceidle get deep')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(40, 'VIBRATE_ONLY')
        idle_before = self.sh('dumpsys deviceidle get deep')
        ring, trigger, fgs = self.wait_ring(t0, occ, planned)
        self.probe('dismiss', occ=occ)
        self.wait(t0, 'FGS_CLEANUP', 15)
        self.sh('dumpsys deviceidle unforce')
        self.sh('dumpsys deviceidle disable deep')
        self.key('KEYCODE_WAKEUP')
        self.probe('delete', alarm=alarm)
        return self.record(name, [('deep IDLE before scheduling', deep == 'IDLE'), ('still IDLE before fire', idle_before == 'IDLE'),
                                  ('rang from IDLE', bool(ring) and ring.get('result') == 'FOREGROUND_SERVICE')],
                           {'lateMs': trigger and trigger.get('lateMs'), 'forceIdle': states})

    def notifications_denied(self):
        name = 'notifications-denied'
        if self.sdk < 33:
            return self.record(name, [], observe=True, note='POST_NOTIFICATIONS runtime permission is API33+')
        self.sh(f'pm revoke {PKG} android.permission.POST_NOTIFICATIONS')
        caps = self.status().get('caps', {})
        self.key('KEYCODE_HOME')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY')
        ring, _, fgs = self.wait_ring(t0, occ, planned)
        self.probe('dismiss', occ=occ)
        cleanup = self.cleanup_after(occ, t0=t0)
        self.sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')
        self.probe('delete', alarm=alarm)
        return self.record(name, [('readiness reports notifications off', caps.get('notifications') is False),
                                  ('ring still starts (FGS)', bool(fgs)), ('cleanup', bool(cleanup))], {})

    def exact_denied(self):
        name = 'exact-permission-denied-limited'
        if not (self.apks / 'sched.apk').exists():
            return self.record(name, [], observe=True, note='sched.apk missing')
        self.adb('install', '-g', str(self.apks / 'sched.apk'), timeout=240)
        self.pkg = SCHED
        try:
            self.sh(f'appops set {SCHED} SCHEDULE_EXACT_ALARM deny')
            time.sleep(2)
            caps = self.status().get('caps', {})
            self.key('KEYCODE_HOME')
            t0 = self.mark()
            alarm, planned, occ, opened = self.create(20, 'VIBRATE_ONLY', DAILY)
            ring = self.wait(t0, 'RING_STARTED', 12 * 60, where=lambda r: r.get('occurrenceId') == occ)
            limited = self.rows(t0, 'RING_LIMITED', where=lambda r: r.get('occurrenceId') == occ)
            time.sleep(2)
            self.capture(name, 'notification', 'services')
            fgs = self.rows(t0, 'FGS_STARTED', where=lambda r: r.get('occurrenceId') == occ)
            self.probe('dismiss', occ=occ)
            t1 = self.mark()
            self.sh(f'appops set {SCHED} SCHEDULE_EXACT_ALARM allow')
            regrant = self.wait(t1, 'RECONCILE', 40, where=lambda r: r.get('reason') == 'SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED')
            reopened = self.open_for(alarm)
            self.probe('delete', alarm=alarm)
            return self.record(name, [
                ('readiness reports exact off', caps.get('exact') is False),
                ('inexact fallback recorded (ALLOW_WHILE_IDLE)', bool(opened) and all(o.get('api') == 'ALLOW_WHILE_IDLE' for o in opened)),
                ('limited ring without FGS', bool(ring) and ring.get('result') == 'LIMITED_NOTIFICATION' and bool(limited) and not fgs),
                ('limited notification posted', 'alarm_limited_v1' in self.notification_record(name)),
                ('re-grant reconciles to ALARM_CLOCK', bool(regrant) and bool(reopened) and all(o.get('api') == 'ALARM_CLOCK' for o in reopened))],
                {'inexactLateMs': ring and ring.get('lateMs'), 'caps': caps})
        finally:
            self.pkg = PKG
            self.adb('uninstall', SCHED, timeout=120)

    # ---- emulator-only ---------------------------------------------------------------------------------------
    def set_pin(self):
        self.pin_set = True
        out = self.sh('locksettings set-disabled false') + '\n' + self.sh(f'locksettings set-pin {PIN}')
        self.save('pin-set.txt', out)

    def clear_pin(self):
        self.pin_set = False
        out = self.sh(f'locksettings clear --old {PIN}') + '\n' + self.sh('locksettings get-disabled')
        self.save('pin-clear.txt', out)
        self.key('KEYCODE_WAKEUP')
        self.sh('wm dismiss-keyguard')
        time.sleep(2)
        self.key('KEYCODE_HOME')

    def wait_boot(self, timeout=900):
        start = time.monotonic()
        while time.monotonic() - start < timeout:
            subprocess.run([ADB, 'connect', self.serial], capture_output=True, timeout=15)
            r = self.adb('shell', 'getprop sys.boot_completed', timeout=15, log=False)
            if r.stdout.strip() == '1':
                return round(time.monotonic() - start, 1)
            time.sleep(3)
        return None

    def unlock_pin(self):
        for _ in range(3):
            self.key('KEYCODE_WAKEUP')
            time.sleep(1)
            self.sh('wm dismiss-keyguard')
            time.sleep(2)
            self.sh(f'input text {PIN}')
            self.key('KEYCODE_ENTER')
            time.sleep(4)
            if self.user_state() == 'RUNNING_UNLOCKED' and not self.keyguard_showing():
                return True
        return self.user_state() == 'RUNNING_UNLOCKED'

    def direct_boot(self, action='DISMISS'):
        name = f'direct-boot-ring-{action.lower()}-before-unlock'
        self.set_pin()
        self.key('KEYCODE_HOME')
        boot_guess = getattr(self, 'boot_s', 90) or 90
        alarm, planned, occ, opened = self.create(int(max(150, boot_guess * 1.4 + 60)), 'VIBRATE_ONLY', DAILY)
        outbox0 = self.status().get('pendingOutbox')
        t0 = self.mark()
        self.adb('reboot', timeout=30)
        time.sleep(10)
        reboot_s = self.wait_boot()
        self.sync_clock()
        state_after = self.user_state()
        locked_rec = self.wait(t0, 'RECONCILE', 120, where=lambda r: r.get('storage') == 'DE' and r.get('reason') == 'LOCKED_BOOT_COMPLETED')
        armed_de = self.rows(t0, 'ARMED', where=lambda r: r.get('storage') == 'DE' and r.get('occurrenceId') == occ)
        early_ce = self.rows(t0, 'RECONCILE', where=lambda r: r.get('storage') == 'CE')
        self.key('KEYCODE_SLEEP')
        time.sleep(3)
        locked_before = self.keyguard_showing()
        ring = self.wait(t0, 'RING_STARTED', max(60, (planned - self.now()) / 1000 + 150), where=lambda r: r.get('occurrenceId') == occ)
        de_trigger = self.rows(t0, 'RECONCILE', where=lambda r: r.get('storage') == 'DE' and r.get('reason') == 'TRIGGER')
        fgs = self.wait(t0, 'FGS_STARTED', 15, where=lambda r: r.get('occurrenceId') == occ)
        ui = self.wait(t0, 'ALARM_UI', 45)
        strings = self.wait(t0, 'ALARM_UI_STRINGS', 20)
        state_during = self.user_state()
        time.sleep(3)
        self.capture(name, 'keyguard', 'notification', 'screen', 'services')
        focus = self.focus()
        label = r'^(Dismiss|해제)' if action == 'DISMISS' else r'^(Snooze|스누즈 \d+분|\d+분 스누즈)'
        tapped = self.tap_text(label, name)
        act = self.wait(t0, 'ACTION', 20, where=lambda r: r.get('occurrenceId') == occ and r.get('storage') == 'DE')
        if not act:
            self.probe(action.lower(), occ=occ)
            act = self.wait(t0, 'ACTION', 20, where=lambda r: r.get('occurrenceId') == occ and r.get('storage') == 'DE')
        cleanup = self.cleanup_after(occ, 20, t0=t0)
        de_status = self.status()
        t1 = self.mark()
        unlocked = self.unlock_pin()
        merged = self.wait(t1, 'DE_MERGE', 60, where=lambda r: r.get('applied', 0) >= 2)
        ce = self.wait(t1, 'RECONCILE', 60, where=lambda r: r.get('storage') == 'CE')
        time.sleep(5)
        final = self.status()
        rings_after = self.rows(t1, ('RING_STARTED', 'RING_RESUMED'), where=lambda r: r.get('occurrenceId') == occ)
        mine = [o for o in final.get('open', []) if o['occurrenceId'] == occ]
        ok_state = (not mine) if action == 'DISMISS' else (bool(mine) and mine[0]['status'] == 'SNOOZED')
        self.clean()
        self.clear_pin()
        return self.record(name, [
            ('rebooted', reboot_s is not None), ('user RUNNING_LOCKED after boot', state_after == 'RUNNING_LOCKED'),
            ('LOCKED_BOOT reconcile from DE only', bool(locked_rec) and not early_ce),
            ('re-armed from DE at the same UTC', bool(armed_de) and armed_de[0].get('atMs') == planned),
            ('fired before first unlock (DE trigger)', bool(ring) and bool(de_trigger) and state_during == 'RUNNING_LOCKED'),
            ('ring has no title before unlock (generic name)', bool(ui) and ui.get('locked') in (True, None)),
            (f'FGS type {hex(self.expected_type(False))}', bool(fgs) and fgs.get('actualType') == self.expected_type(False)),
            ('ringing UI over keyguard', 'AlarmActivity' in focus),
            ('ring screen reads the shared strings before the first unlock (A5)',
             bool(strings) and strings.get('sharedStrings') is True and strings.get('unlocked') is False),
            (f'{action.lower()} recorded in DE journal while locked', bool(act) and de_status.get('deJournal', 0) >= 2 and de_status.get('unlocked') is False),
            ('cleanup', bool(cleanup)), ('unlocked with PIN', unlocked),
            ('DE journal merged into CE after unlock', bool(merged) and bool(ce) and final.get('deJournal') == 0),
            ('action queued in outbox once', final.get('pendingOutbox') == (outbox0 or 0) + 1),
            ('no duplicate ring after unlock', not rings_after), ('ledger state matches the action', ok_state)],
            {'rebootSeconds': reboot_s, 'lateMs': ring and ring.get('lateMs'), 'keyguardBefore': locked_before, 'tapped': tapped,
             'deJournalBeforeUnlock': de_status.get('deJournal'), 'mergeApplied': merged and merged.get('applied')})

    def lock_screen_fsi(self):
        """Emulator: PIN keyguard + screen off, the FSI must show the ringing UI over the lock screen."""
        self.set_pin()
        try:
            return self.screen_off_fsi()
        finally:
            self.clear_pin()

    def direct_boot_snooze(self):
        return self.direct_boot('SNOOZE')

    def clock_change(self):
        """Emulator only (own guest clock): clock back after dismiss never re-rings; clock forward rings late once."""
        name = 'clock-back-and-forward'
        self.sh('settings put global auto_time 0')
        self.key('KEYCODE_HOME')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY', DAILY)
        ring, _, _ = self.wait_ring(t0, occ, planned)
        self.probe('dismiss', occ=occ)
        self.wait(t0, 'FGS_CLEANUP', 15)
        back = planned - 60_000
        t1 = self.mark()
        self.sh(f'cmd alarm set-time {back}')
        self.sync_clock()
        rec = self.wait(t1, 'RECONCILE', 40, where=lambda r: r.get('reason') == 'TIME_SET')
        armed_today = [r for r in self.rows(t1, 'ARMED') if r.get('occurrenceId') == occ]
        time.sleep(100)
        rerung = self.rows(t1, ('RING_STARTED', 'TRIGGER'), where=lambda r: r.get('occurrenceId') == occ)
        self.probe('delete', alarm=alarm)
        # Forward: an alarm 3 minutes ahead, clock jumps 5 minutes → one late ring now.
        t2 = self.mark()
        alarm2, planned2, occ2, _ = self.create(150, 'VIBRATE_ONLY')
        t3 = self.mark()
        self.sh(f'cmd alarm set-time {planned2 + 5 * 60_000}')
        self.sync_clock()
        late = self.wait(t3, 'RING_STARTED', 60, where=lambda r: r.get('occurrenceId') == occ2)
        self.probe('dismiss', occ=occ2)
        self.probe('delete', alarm=alarm2)
        restored = self.sh(f'cmd alarm set-time {host_ms()}')
        self.sync_clock()
        return self.record(name, [('ring + dismiss', bool(ring)), ('TIME_SET reconcile after clock back', bool(rec)),
                                  ('dismissed occurrence not re-armed', not armed_today), ('no re-ring after the clock moved back', not rerung),
                                  ('clock forward past planned: one late ring', bool(late) and 4 * 60_000 <= late.get('lateMs', 0) <= 6 * 60_000)],
                           {'forwardLateMs': late and late.get('lateMs'), 'restore': restored[:80]})


# ---- review (Gemini) cases ---------------------------------------------------------------------------------------
def receive_toggle(self):
    """Item 1: local receive switch OFF while snoozed closes the snooze; ON re-arms only future occurrences, never re-rings."""
    name = 'receive-off-on-while-snoozed'
    self.key('KEYCODE_HOME')
    t0 = self.mark()
    alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY', DAILY)
    ring, _, _ = self.wait_ring(t0, occ, planned)
    snooze = self.probe('snooze', occ=occ)
    until = snooze.get('snoozeUntilMs')
    off = self.probe('receive', alarm=alarm, enabled=False)
    stopped = self.rows(t0, 'RECEIVE_SWITCH', where=lambda r: r.get('enabled') is False)
    alarms_off = self.our_alarms()
    st_off = self.status()
    on = self.probe('receive', alarm=alarm, enabled=True)
    alarms_on = self.our_alarms()
    st_on = self.status()
    t1 = self.mark()
    time.sleep(max(0, (until - self.now()) / 1000 + 40) if until else 0)
    rerung = self.rows(t1, ('RING_STARTED', 'RING_RESUMED', 'TRIGGER'), where=lambda r: r.get('occurrenceId') == occ)
    opened = [o['occurrenceId'] for o in st_on.get('open', [])]
    self.probe('delete', alarm=alarm)
    return self.record(name, [
        ('rang and snoozed', bool(ring) and bool(until)), ('switch OFF closed the started occurrence', off.get('ok') and bool(stopped) and stopped[0].get('closedStarted') == 1),
        ('no OS alarm while OFF', not alarms_off and not [o for o in st_off.get('open', []) if o['alarmId'] == alarm]),
        ('ON re-arms the next two only', on.get('ok') and len(alarms_on) == 2 and occ not in opened),
        ('no re-ring of the snoozed occurrence after OFF→ON', not rerung)],
        {'snoozeUntilMs': until, 'alarmsAfterOn': len(alarms_on)})

def fgs_without_exact(self):
    """Item 5: startForegroundService then no eligible type (exact permission revoked): must not crash the app."""
    name = 'fgs-start-without-exact-permission'
    if not (self.apks / 'sched.apk').exists():
        return self.record(name, [], observe=True, note='sched.apk missing')
    self.adb('install', '-g', str(self.apks / 'sched.apk'), timeout=240)
    self.pkg = SCHED
    try:
        self.sh(f'appops set {SCHED} SCHEDULE_EXACT_ALARM deny')
        self.adb('logcat', '-b', 'crash', '-c')
        self.sh(f'am start -W -n {SCHED}/{MAIN}')
        time.sleep(2)
        t0 = self.mark()
        started = self.probe('fgs', mode='VIBRATE_ONLY')
        time.sleep(12)
        rejected = self.rows(t0, ('FGS_START_REJECTED', 'FGS_STARTED'))
        crash = [l for l in self.adb('logcat', '-d', '-b', 'crash', timeout=30).stdout.splitlines() if SCHED in l or 'did not then call' in l]
        self.save(name + '-crash.txt', '\n'.join(crash) or '(no crash)')
        alive = bool(self.sh(f'pidof {SCHED}'))
        return self.record(name, [('startForegroundService accepted (app in foreground)', started.get('started') is True),
                                  ('startForeground attempted and outcome recorded', bool(rejected)),
                                  ('no ForegroundServiceDidNotStartInTimeException', not crash), ('process alive', alive)],
                           {'outcome': rejected and {k: rejected[0].get(k) for k in ('event', 'type', 'policyType', 'error')}, 'sdk': self.sdk})
    finally:
        self.pkg = PKG
        self.sh(f'am force-stop {SCHED}')
        self.adb('uninstall', SCHED, timeout=120)

def snooze_clock(self):
    """Item 3 (emulator: own guest clock): the snooze countdown is monotonic within a boot when the clock moves back/forward."""
    name = 'snooze-monotonic-clock-change'
    self.sh('settings put global auto_time 0')
    self.key('KEYCODE_HOME')
    results = {}
    t0 = self.mark()
    alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY')
    ring, _, _ = self.wait_ring(t0, occ, planned)
    for label, shift_ms in (('back', -3 * 60_000), ('forward', 20 * 60_000)):
        t1 = self.mark()
        sn = self.probe('snooze', occ=occ)
        act = self.wait(t1, 'ACTION', 15, where=lambda r: r.get('occurrenceId') == occ and r.get('type') == 'SNOOZE')
        self.sh(f'cmd alarm set-time {self.now() + shift_ms}')
        self.sync_clock()
        rec = self.wait(t1, 'RECONCILE', 40, where=lambda r: r.get('reason') == 'TIME_SET')
        time.sleep(2)
        o = [x for x in self.open_for(alarm) if x['occurrenceId'] == occ]
        expected_trigger = act and (act['wallMs'] + 300_000 + shift_ms)
        again = self.wait(t1, 'RING_STARTED', 420, where=lambda r: r.get('occurrenceId') == occ)
        real = again and act and again['elapsedMs'] - act['elapsedMs']
        results[label] = {'snoozeUntilUtc': sn.get('snoozeUntilMs'), 'status': o and o[0]['status'], 'triggerMs': o and o[0].get('triggerMs'),
                          'expectedTriggerMs': expected_trigger, 'realMsToReRing': real, 'timeSetReconcile': bool(rec)}
    self.probe('dismiss', occ=occ)
    self.probe('delete', alarm=alarm)
    self.sh(f'cmd alarm set-time {host_ms()}')
    self.sync_clock()
    def ok(r):
        return (r['timeSetReconcile'] and r['status'] == 'SNOOZED' and r['triggerMs'] and abs(r['triggerMs'] - r['expectedTriggerMs']) < 5000
                and r['realMsToReRing'] and 295_000 <= r['realMsToReRing'] <= 330_000)
    return self.record(name, [('clock 3 min back: re-armed at now+remaining, rang 5 real minutes after the snooze', ok(results['back'])),
                              ('clock 20 min forward: not missed, rang 5 real minutes after the snooze', ok(results['forward']))], results)


M2Probe.receive_toggle = receive_toggle
M2Probe.fgs_without_exact = fgs_without_exact
M2Probe.snooze_clock = snooze_clock

CASES = ['instrumented', 'vibrate_background', 'sound_foreground_ui', 'screen_off_fsi', 'multi_same_minute', 'snooze_rering', 'timezone_change',
         'package_replaced', 'notifications_denied', 'doze', 'force_stop', 'stop_app_while_ringing', 'exact_denied', 'timeout_10min']


def main():
    out, apks, serial = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3]
    cases = CASES if sys.argv[4] == 'all' else sys.argv[4].split(',')
    api = int(sys.argv[sys.argv.index('--api') + 1]) if '--api' in sys.argv else None
    p = M2Probe(out, apks, serial, api)
    subprocess.run([ADB, 'connect', serial], capture_output=True, timeout=15)
    if '--boot-started-ms' in sys.argv:
        started = int(sys.argv[sys.argv.index('--boot-started-ms') + 1])
        p.boot_s = p.wait_boot()
        p.save('boot.json', json.dumps({'api': api, 'firstBootSecondsFromScript': p.boot_s, 'containerStartedMs': started}))
    p.sync_clock()
    p.adb('logcat', '-c')
    p.adb('logcat', '-b', 'crash', '-c')
    base = p.state()
    p.save('baseline.json', json.dumps(base, indent=2))
    started_ms = p.now()
    try:
        p.setup()
        p.outbox_base = p.status().get('pendingOutbox', 0)
        for case in cases:
            try:
                p.outbox_base = p.status().get('pendingOutbox', 0)
                getattr(p, case)()
            except Exception:
                p.record(case, [('no exception', False)], note=traceback.format_exc()[-800:])
                try:
                    p.clean()
                except Exception:
                    pass
    finally:
        p.collect()
        p.save('events.jsonl', ''.join(json.dumps(r, ensure_ascii=False) + '\n' for r in p.events))
        p.save('results.json', json.dumps(p.results, indent=2, ensure_ascii=False))
        diff = p.restore(base)
        print(json.dumps({'restoreDiff': diff}), flush=True)


if __name__ == '__main__':
    main()
