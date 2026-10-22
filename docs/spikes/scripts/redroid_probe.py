#!/usr/bin/env python3
"""M0 redroid alarm spike driver (PRD 6.3, 9.1, 10).

Only this project's debug packages are installed, granted, revoked, stopped or uninstalled.
Global state (time zone, auto time zone, deviceidle, screen) is captured first and restored in
`finally`. The system clock is never set: redroid shares the host kernel clock, so
`cmd alarm set-time` would move the Proxmox host clock. Scheduling/FGS rows are not evidence of
audible sound or physical vibration.

usage: redroid_probe.py <out-dir> <apk-dir> [followup|audio]   (apk-dir holds use-exact.apk, schedule-exact.apk)
"""
import json
import re
import subprocess
import sys
import time
import traceback
from pathlib import Path

ADB = '/home/devuser/android-sdk/platform-tools/adb'
SERIAL = '10.0.11.3:5555'
EXACT = 'app.larmu.debug'
SCHED = 'app.larmu.schedule.debug'
OURS = (EXACT, SCHED)
ACTIVITY = 'app.larmu.AlarmSpikeActivity'
SYSTEM_EXEMPTED, MEDIA = 0x400, 0x2


def now_ms():
    return int(time.time() * 1000)


class Probe:
    def __init__(self, out: Path, apks: Path):
        self.out, self.apks = out, apks
        out.mkdir(parents=True, exist_ok=True)
        self.events, self.results = [], []
        self.started = now_ms()

    # ---- adb plumbing -------------------------------------------------------------------
    def adb(self, *args, timeout=90, binary=False):
        result = subprocess.run([ADB, '-s', SERIAL, *args], capture_output=True, timeout=timeout, text=not binary)
        with (self.out / 'commands.jsonl').open('a') as f:
            out = '<binary>' if binary else result.stdout[:1500]
            err = '<binary>' if binary else result.stderr[:500]
            f.write(json.dumps({'t': now_ms(), 'args': list(args), 'code': result.returncode, 'stdout': out, 'stderr': err}, ensure_ascii=False) + '\n')
        return result

    def sh(self, command, timeout=90):
        return self.adb('shell', command, timeout=timeout).stdout.strip()

    def ours(self, pkg):
        assert pkg in OURS, pkg
        return pkg

    def launch(self, pkg, op=None, **extras):
        args = ['am', 'start', '-W', '-n', f'{self.ours(pkg)}/{ACTIVITY}']
        if op:
            args += ['--es', 'op', op]
        for key, value in extras.items():
            args += ['--el' if isinstance(value, int) else '--es', key, str(value)]
        return self.sh(' '.join(args))

    def key(self, name):
        self.sh(f'input keyevent {name}')

    # ---- evidence -----------------------------------------------------------------------
    def collect(self):
        text = self.adb('logcat', '-d', '-v', 'raw', '-s', 'AlarmSpike:I', timeout=30).stdout
        known = {(r['wallMs'], r['elapsedMs'], r['event']) for r in self.events}
        for line in text.splitlines():
            try:
                row = json.loads(line)
            except ValueError:
                continue
            if isinstance(row, dict) and 'event' in row and (row['wallMs'], row['elapsedMs'], row['event']) not in known:
                self.events.append(row)
                known.add((row['wallMs'], row['elapsedMs'], row['event']))
        return self.events

    def rows(self, t0, event=None, case=None):
        return [r for r in self.collect() if r['wallMs'] >= t0 and (event is None or r['event'] == event) and (case is None or r.get('case') == case)]

    def wait(self, t0, event, case=None, timeout=40, where=lambda row: True):
        """First matching row at or after t0 (event may be a tuple of names)."""
        names = event if isinstance(event, tuple) else (event,)
        until = time.monotonic() + timeout
        while time.monotonic() < until:
            found = [r for r in self.rows(t0, None, case) if r['event'] in names and where(r)]
            if found:
                return found[0]
            time.sleep(0.5)
        return None

    @staticmethod
    def section(lines, start, stop=lambda line: not line.strip()):
        """Lines from the first line matching start until stop (exclusive)."""
        out, inside = [], False
        for line in lines:
            if not inside and start(line):
                inside = True
            elif inside and stop(line):
                break
            if inside:
                out.append(line)
        return out

    def save(self, name, text):
        (self.out / name).write_text(text if text.endswith('\n') else text + '\n')

    def capture(self, name, pkg, *kinds):
        if 'alarm' in kinds:
            lines = self.sh('dumpsys alarm').splitlines()
            keep = []
            for i, line in enumerate(lines):
                if pkg in line and 'Alarm{' in line:
                    keep += lines[i:i + 10] + ['--']
                elif 'nextAlarmClock' in line or 'mNextAlarmClockForUser' in line:
                    keep.append(line)
            self.save(f'{name}-alarm.txt', '\n'.join(keep) or '(no alarm for package)')
        if 'services' in kinds:
            self.save(f'{name}-services.txt', self.sh(f'dumpsys activity services {pkg}'))
        if 'power' in kinds:
            # Only the live "Wake Locks" table; the Wake Lock Log history also lists released tags.
            power = self.sh('dumpsys power').splitlines()
            live = self.section(power, lambda l: l.startswith('Wake Locks: size='))
            self.save(f'{name}-power.txt', '\n'.join([l for l in power if 'mWakefulness=' in l] + live))
        if 'focus' in kinds:
            window = self.sh('dumpsys window').splitlines()
            self.save(f'{name}-focus.txt', '\n'.join(l for l in window if 'mCurrentFocus=' in l or 'mFocusedApp=' in l))
        if 'notification' in kinds:
            lines = self.sh('dumpsys notification --noredact').splitlines()
            keep = []
            for i, line in enumerate(lines):
                if 'NotificationRecord' in line and f'pkg={pkg}' in line:
                    keep += lines[i:i + 30] + ['--']
            self.save(f'{name}-notification.txt', '\n'.join(keep) or '(no notification record for package)')
        if 'audio' in kinds:
            uid = re.search(r'uid:(\d+)', self.sh(f'pm list packages -U {pkg}'))
            # Current players and focus stack only, not the playback/focus event history.
            lines = self.sh('dumpsys audio').splitlines()
            players = self.section(lines, lambda l: l.strip() == 'players:', lambda l: 'ducked players' in l)
            focus = self.section(lines, lambda l: l.startswith('Audio Focus stack entries'))
            mine = [l.strip() for l in players if uid and f'u/pid:{uid.group(1)}/' in l]
            stack = [l.strip() for l in focus if pkg in l]
            self.save(f'{name}-audio.txt', '\n'.join(['# players'] + (mine or ['(none for package uid)']) + ['# focus stack'] + (stack or ['(none for package)'])))
        if 'screen' in kinds:
            png = self.adb('exec-out', 'screencap', '-p', binary=True).stdout
            (self.out / f'{name}.png').write_bytes(png)

    def crashes(self, name):
        text = self.adb('logcat', '-d', '-b', 'crash', '-v', 'time', timeout=30).stdout
        mine = [l for l in text.splitlines() if any(p in l for p in OURS)]
        if mine:
            self.save(f'{name}-crash.txt', '\n'.join(mine))
        return mine

    def state(self):
        idle = self.sh('dumpsys deviceidle')
        power = self.sh('dumpsys power')
        return {
            'timezone': self.sh('getprop persist.sys.timezone'),
            'autoTimeZone': self.sh('settings get global auto_time_zone'),
            'autoTime': self.sh('settings get global auto_time'),
            'deepEnabled': re.search(r'mDeepEnabled=(\w+)', idle).group(1),
            'lightEnabled': re.search(r'mLightEnabled=(\w+)', idle).group(1),
            'forceIdle': re.search(r'mForceIdle=(\w+)', idle).group(1),
            'deepState': self.sh('dumpsys deviceidle get deep'),
            'lightState': self.sh('dumpsys deviceidle get light'),
            'wakefulness': re.search(r'mWakefulness=(\w+)', power).group(1),
            # 구 패키지(dev.letsalarm.*)가 시험 기기에 남아 있으면 함께 감지하기 위함
            'ourPackages': sorted(l for l in self.sh('pm list packages').splitlines() if 'larmu' in l or 'letsalarm' in l),
        }

    def installed(self, pkg):
        return f'package:{pkg}' in self.sh(f'pm list packages {pkg}').splitlines()

    def restore(self, base):
        for pkg in OURS:
            if self.installed(pkg):
                self.sh(f'am force-stop {pkg}')
                self.adb('uninstall', pkg)
        self.sh('dumpsys deviceidle unforce')
        for kind in ('deep', 'light'):
            self.sh(f"dumpsys deviceidle {'enable' if base[kind + 'Enabled'] == 'true' else 'disable'} {kind}")
        if self.sh('getprop persist.sys.timezone') != base['timezone']:
            self.sh(f"cmd alarm set-timezone {base['timezone']}")
        if self.sh('settings get global auto_time_zone') != base['autoTimeZone']:
            self.sh(f"settings put global auto_time_zone {base['autoTimeZone']}")
        if base['wakefulness'] == 'Awake':
            self.key('KEYCODE_WAKEUP')
        time.sleep(2)
        after = self.state()
        diff = {k: [base[k], after[k]] for k in base if base[k] != after[k]}
        self.save('restore.json', json.dumps({'baseline': base, 'after': after, 'diff': diff}, indent=2))
        return diff

    # ---- case helpers -------------------------------------------------------------------
    def record(self, name, checks, metrics=None, observe=False, note=''):
        verdict = 'OBSERVED' if observe else ('PASS' if all(ok for _, ok in checks) else 'FAIL')
        result = {'case': name, 'verdict': verdict, 'checks': [{'check': c, 'ok': bool(ok)} for c, ok in checks], 'metrics': metrics or {}, 'note': note}
        self.results.append(result)
        print(json.dumps(result, ensure_ascii=False), flush=True)
        return result

    def reset(self, pkg):
        self.key('KEYCODE_WAKEUP')
        self.launch(pkg, 'stop')
        time.sleep(1)

    def schedule(self, pkg, case, delay=9000, duration=4000, mode='VIBRATE_ONLY', zone='Asia/Seoul'):
        t0 = now_ms() - 50
        self.launch(pkg, 'schedule', case=case, delayMs=delay, durationMs=duration, mode=mode, zone=zone)
        scheduled = self.wait(t0, ('SCHEDULED', 'INEXACT_FALLBACK'), case, 10)
        return t0, scheduled

    def ring_cycle(self, pkg, case, t0, duration_ms, fire_timeout=40):
        fired = self.wait(t0, 'FIRED', case, fire_timeout)
        started = self.wait(t0, 'FGS_STARTED', case, 10) if fired else None
        return fired, started

    # ---- cases --------------------------------------------------------------------------
    def setup(self, pkg, apk):
        if self.installed(pkg):
            self.adb('uninstall', pkg)
        r = self.adb('install', '-g', str(self.apks / apk), timeout=180)
        t0 = now_ms() - 50
        self.launch(pkg, 'status')
        # Only rows from this launch; logcat may still hold rows from earlier runs.
        status = self.wait(t0, 'STATUS', timeout=10, where=lambda row: row.get('package') == pkg)
        self.save(f'setup-{pkg}-appops.txt', self.sh(f'appops get {pkg}'))
        perms = self.sh(f'dumpsys package {pkg}').splitlines()
        self.save(f'setup-{pkg}-permissions.txt', '\n'.join(l.strip() for l in perms if 'granted=' in l or 'EXACT' in l))
        return r.returncode == 0, status

    def exact(self, background, index):
        name = f"exact-{'background' if background else 'foreground'}-{index}"
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=9000, duration=5000)
        self.capture(name + '-scheduled', EXACT, 'alarm')
        if background:
            self.key('KEYCODE_HOME')
        fired, started = self.ring_cycle(EXACT, name, t0, 5000)
        time.sleep(1)
        self.capture(name, EXACT, 'services', 'power', 'focus', 'notification', *(['screen'] if index == 1 else []))
        ui = self.wait(t0, 'ALARM_UI', name, 3)
        back = None
        if not background and index == 1 and ui:
            self.key('KEYCODE_BACK')
            back = self.wait(t0, 'BACK_CONSUMED', timeout=3)
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 15)
        time.sleep(1)
        self.capture(name + '-after', EXACT, 'services', 'power')
        checks = [('setAlarmClock used', bool(scheduled) and scheduled.get('api') == 'setAlarmClock'),
                  ('fired', bool(fired)), ('FGS systemExempted 0x400', bool(started) and started.get('actualType') == SYSTEM_EXEMPTED),
                  ('cleanup by TIMEOUT', bool(cleanup) and cleanup.get('reason') == 'TIMEOUT'),
                  ('wake lock released', ':spike' not in (self.out / f'{name}-after-power.txt').read_text())]
        if background:
            checks.append(('no activity launched while unlocked+screen on (heads-up only)', ui is None))
        else:
            checks.append(('foreground in-app UI dispatch', bool(ui) and ui.get('source') == 'foreground'))
        if back is not None or (not background and index == 1):
            checks.append(('back consumed, still ringing until timeout', bool(back) and bool(cleanup) and cleanup.get('reason') == 'TIMEOUT'))
        return self.record(name, checks, {'fireDelayMs': fired and fired['delayMs'], 'fgsStartAfterPlanMs': started and fired and started['wallMs'] - fired['plannedMs'],
                                          'ringingMs': cleanup and cleanup.get('ringingMs')})

    def sound_dismiss(self):
        name = 'sound-foreground-dismiss'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=9000, duration=60000, mode='SOUND')
        fired, started = self.ring_cycle(EXACT, name, t0, 60000)
        audio = self.wait(t0, 'AUDIO_STARTED', name, 5)
        time.sleep(2)
        self.capture(name, EXACT, 'services', 'power', 'audio', 'focus')
        self.launch(EXACT, 'dismiss')
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 10)
        time.sleep(1)
        self.capture(name + '-after', EXACT, 'services', 'power', 'audio')
        released = (cleanup or {}).get('released') or {}
        return self.record(name, [
            ('fired', bool(fired)), ('FGS systemExempted|mediaPlayback 0x402', bool(started) and started.get('actualType') == SYSTEM_EXEMPTED | MEDIA),
            ('audio focus granted + MediaPlayer playing (not audible proof)', bool(audio) and audio.get('playing') is True),
            ('playback config USAGE_ALARM started', 'USAGE_ALARM' in (self.out / f'{name}-audio.txt').read_text()),
            ('dismiss cleanup', bool(cleanup) and cleanup.get('reason') == 'DISMISS'),
            ('audio/focus/vibration/wake lock were held and released', all(released.get(k) for k in ('audio', 'focus', 'vibration', 'wakeLock'))),
            ('no wake lock after', ':spike' not in (self.out / f'{name}-after-power.txt').read_text()),
            ('no active player after', 'state:started' not in (self.out / f'{name}-after-audio.txt').read_text()),
        ], {'fireDelayMs': fired and fired['delayMs']})

    def screen_off(self, name, fsi_allowed):
        self.reset(EXACT)
        self.sh(f"appops set {EXACT} USE_FULL_SCREEN_INTENT {'allow' if fsi_allowed else 'deny'}")
        t0, scheduled = self.schedule(EXACT, name, delay=12000, duration=6000)
        status = self.rows(t0, 'STATUS')
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.key('KEYCODE_SLEEP')
        time.sleep(2)
        asleep = re.search(r'mWakefulness=(\w+)', self.sh('dumpsys power')).group(1)
        fired, started = self.ring_cycle(EXACT, name, t0, 6000)
        ui = self.wait(t0, 'ALARM_UI', name, 4)
        time.sleep(1)
        self.capture(name, EXACT, 'services', 'power', 'focus', 'notification', 'screen')
        wake_after = re.search(r'mWakefulness=(\w+)', (self.out / f'{name}-power.txt').read_text()).group(1)
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 15)
        self.key('KEYCODE_WAKEUP')
        checks = [('screen asleep before trigger', asleep == 'Asleep'), ('fired', bool(fired)), ('FGS started', bool(started)),
                  ('fsi capability as configured', bool(started) and started.get('fsi') is fsi_allowed), ('cleanup', bool(cleanup))]
        if fsi_allowed:
            checks += [('FSI launched alarm activity', bool(ui) and ui.get('source') == 'notification'), ('screen turned on', wake_after == 'Awake')]
        else:
            checks += [('no full-screen activity when FSI denied', ui is None)]
        return self.record(name, checks, {'fireDelayMs': fired and fired['delayMs'], 'wakefulnessAfterTrigger': wake_after, 'uiInteractive': ui and ui.get('interactive')})

    def fsi_denied_foreground(self):
        name = 'fsi-denied-foreground'
        self.reset(EXACT)
        self.sh(f'appops set {EXACT} USE_FULL_SCREEN_INTENT deny')
        t0, scheduled = self.schedule(EXACT, name, delay=9000, duration=4000)
        fired, started = self.ring_cycle(EXACT, name, t0, 4000)
        ui = self.wait(t0, 'ALARM_UI', name, 4)
        self.capture(name, EXACT, 'focus')
        self.wait(t0, 'FGS_CLEANUP', name, 15)
        return self.record(name, [('fired', bool(fired)), ('fsi=false reported', bool(started) and started.get('fsi') is False),
                                  ('in-app transition still shows ringing UI', bool(ui) and ui.get('source') == 'foreground')])

    def notifications_denied(self):
        name = 'notifications-denied-background'
        self.reset(EXACT)
        self.sh(f'appops set {EXACT} USE_FULL_SCREEN_INTENT allow')
        self.sh(f'pm revoke {EXACT} android.permission.POST_NOTIFICATIONS')
        time.sleep(1)
        t0, scheduled = self.schedule(EXACT, name, delay=9000, duration=5000)
        self.key('KEYCODE_HOME')
        fired, started = self.ring_cycle(EXACT, name, t0, 5000)
        time.sleep(1)
        self.capture(name, EXACT, 'services', 'notification', 'focus')
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 15)
        self.sh(f'pm grant {EXACT} android.permission.POST_NOTIFICATIONS')
        services = (self.out / f'{name}-services.txt').read_text()
        return self.record(name, [('notifications=false reported', bool(started) and started.get('notifications') is False),
                                  ('FGS still started', bool(started) and 'isForeground=true' in services), ('cleanup', bool(cleanup))],
                           {'fireDelayMs': fired and fired['delayMs']},
                           note='Notification visibility with POST_NOTIFICATIONS denied: see -notification.txt; the FGS runs without a visible alarm notification/FSI.')

    def doze(self):
        name = 'doze-force-idle'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=45000, duration=4000)
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.key('KEYCODE_SLEEP')
        time.sleep(2)
        self.sh('dumpsys deviceidle enable deep')
        forced = self.sh('dumpsys deviceidle force-idle deep')
        state = self.sh('dumpsys deviceidle get deep')
        self.save(f'{name}-before.txt', f'force-idle: {forced}\nget deep: {state}')
        fired, started = self.ring_cycle(EXACT, name, t0, 4000, fire_timeout=70)
        after = self.sh('dumpsys deviceidle get deep')
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 15)
        self.sh('dumpsys deviceidle unforce')
        self.sh('dumpsys deviceidle disable deep')
        self.key('KEYCODE_WAKEUP')
        return self.record(name, [('deep IDLE before trigger', state == 'IDLE'), ('fired', bool(fired)),
                                  ('fired within 5s', bool(fired) and fired['delayMs'] <= 5000), ('FGS systemExempted', bool(started) and started.get('actualType') == SYSTEM_EXEMPTED),
                                  ('cleanup', bool(cleanup))],
                           {'fireDelayMs': fired and fired['delayMs'], 'idleFlagAtFire': fired and fired.get('idle'), 'deepStateAfterFire': after})

    def timezone(self):
        name = 'timezone-change'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=40000, duration=4000)
        planned = scheduled and scheduled['plannedMs']
        self.key('KEYCODE_HOME')
        self.sh('cmd alarm set-timezone America/Los_Angeles')
        changed = self.wait(t0, 'RECOVERY_RECEIVED', timeout=15, where=lambda r: r.get('action') == 'android.intent.action.TIMEZONE_CHANGED')
        resched = [r for r in self.rows(t0, 'SCHEDULED', name) if r.get('reason') == 'android.intent.action.TIMEZONE_CHANGED']
        denied = self.adb('shell', f'am broadcast -a android.intent.action.TIME_SET -p {EXACT}')
        self.save(f'{name}-time-set-broadcast.txt', denied.stdout + denied.stderr)
        self.launch(EXACT, 'reconcile', reason='DEBUG_SIMULATED_TIME_SET')
        self.key('KEYCODE_HOME')
        sim = [r for r in self.rows(t0, 'SCHEDULED', name) if r.get('reason') == 'DEBUG_SIMULATED_TIME_SET']
        self.capture(name + '-la', EXACT, 'alarm')
        fired, started = self.ring_cycle(EXACT, name, t0, 4000, fire_timeout=60)
        self.sh('cmd alarm set-timezone Asia/Seoul')
        self.wait(t0, 'FGS_CLEANUP', name, 15)
        restored = self.sh('getprop persist.sys.timezone')
        return self.record(name, [
            ('TIMEZONE_CHANGED delivered to exported=false receiver', bool(changed) and changed.get('action') == 'android.intent.action.TIMEZONE_CHANGED'),
            ('rescheduled with identical UTC', bool(resched) and resched[-1]['plannedMs'] == planned and resched[-1]['systemZone'] == 'America/Los_Angeles'),
            ('shell cannot send TIME_SET (protected)', 'Permission Denial' in denied.stdout + denied.stderr or 'SecurityException' in denied.stdout + denied.stderr),
            ('simulated TIME_SET reconcile keeps UTC', bool(sim) and sim[-1]['plannedMs'] == planned),
            ('fired at fixed-zone instant while system zone is LA', bool(fired) and fired['delayMs'] <= 5000 and fired.get('systemZone') == 'America/Los_Angeles'),
            ('zone restored', restored == 'Asia/Seoul')], {'fireDelayMs': fired and fired['delayMs']},
            note='Real TIME_SET/manual clock change not exercised: shell is not system and setting the clock would move the host clock.')

    def package_replaced(self):
        name = 'package-replaced'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=40000, duration=4000)
        self.key('KEYCODE_HOME')
        r = self.adb('install', '-r', '-g', str(self.apks / 'use-exact.apk'), timeout=180)
        replaced = self.wait(t0, 'RECOVERY_RECEIVED', timeout=20, where=lambda r: r.get('action') == 'android.intent.action.MY_PACKAGE_REPLACED')
        time.sleep(1)
        self.capture(name, EXACT, 'alarm')
        # dumpsys repeats an alarm clock under "Next wake from idle"; count distinct records.
        alarm_count = len(set(re.findall(r'Alarm\{(\w+) ', (self.out / f'{name}-alarm.txt').read_text())))
        fired, started = self.ring_cycle(EXACT, name, t0, 4000, fire_timeout=60)
        self.wait(t0, 'FGS_CLEANUP', name, 15)
        time.sleep(3)
        fires = self.rows(t0, 'FIRED', name)
        return self.record(name, [('reinstall ok', r.returncode == 0),
                                  ('MY_PACKAGE_REPLACED delivered', bool(replaced) and replaced.get('action') == 'android.intent.action.MY_PACKAGE_REPLACED'),
                                  ('one OS alarm after re-register', alarm_count == 1), ('fired once', len(fires) == 1)],
                           {'fireDelayMs': fired and fired['delayMs'], 'osAlarmEntries': alarm_count})

    def stop_app(self):
        name = 'stop-app-process-kill'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=20000, duration=4000)
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.sh(f'am stop-app {EXACT}')
        time.sleep(1)
        pid = self.sh(f'pidof {EXACT}')
        self.capture(name, EXACT, 'alarm')
        fired, started = self.ring_cycle(EXACT, name, t0, 4000, fire_timeout=40)
        self.wait(t0, 'FGS_CLEANUP', name, 15)
        return self.record(name, [('process gone after stop-app', pid == ''), ('alarm kept', 'Alarm{' in (self.out / f'{name}-alarm.txt').read_text()),
                                  ('fired after process stop', bool(fired)), ('FGS started', bool(started))], {'fireDelayMs': fired and fired['delayMs']},
                           note='am stop-app approximates OS process death; real LMK/recents swipe on OEM devices is not covered.')

    def force_stop(self):
        name = 'force-stop'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=12000, duration=4000)
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.sh(f'am force-stop {EXACT}')
        time.sleep(1)
        self.capture(name + '-stopped', EXACT, 'alarm')
        time.sleep(20)
        missed_fire = self.rows(t0, 'FIRED', name)
        t1 = now_ms()
        self.launch(EXACT)
        late = self.wait(t1, 'SCHEDULED', name, 10, where=lambda r: r.get('late') is True)
        fired, started = self.ring_cycle(EXACT, name, t1, 4000, fire_timeout=30)
        self.wait(t1, 'FGS_CLEANUP', name, 15)
        boots = [r['action'] for r in self.rows(t1, 'RECOVERY_RECEIVED')]
        return self.record(name, [('alarm removed by force-stop', 'Alarm{' not in (self.out / f'{name}-stopped-alarm.txt').read_text()),
                                  ('no ring while force-stopped', not missed_fire),
                                  ('relaunch reconcile schedules one late ring within 10 min', bool(late) and late.get('late') is True),
                                  ('late ring fired once', len(self.rows(t1, 'FIRED', name)) == 1)],
                           {'lateFireDelayMs': fired and fired['delayMs'], 'recoveryBroadcastsAfterRelaunch': boots},
                           note='Force-stop is an expected no-ring condition (PRD 6.3.10); late ring happens only after the user relaunches.')

    def schedule_variant(self):
        ok, status = self.setup(SCHED, 'schedule-exact.apk')
        initial = self.sh(f'appops get {SCHED} SCHEDULE_EXACT_ALARM')
        self.save('sched-initial-appop.txt', initial)
        self.sh(f'appops set {SCHED} SCHEDULE_EXACT_ALARM deny')
        time.sleep(1)
        out = []
        # a. vibration-only without exact permission
        name = 'sched-denied-vibrate'
        self.reset(SCHED)
        t0, scheduled = self.schedule(SCHED, name, delay=9000, duration=4000)
        self.key('KEYCODE_HOME')
        fired = self.wait(t0, 'FIRED', name, 90)
        limited = self.wait(t0, 'LIMITED_NO_FGS', name, 5)
        time.sleep(1)
        self.capture(name, SCHED, 'services', 'notification')
        out.append(self.record(name, [('exact=false', bool(scheduled) and scheduled['event'] == 'INEXACT_FALLBACK'), ('inexact fired', bool(fired)),
                                      ('no systemExempted FGS, limited notification only', bool(limited) and not self.rows(t0, 'FGS_STARTED', name))],
                               {'fireDelayMs': fired and fired['delayMs']}))
        # b. sound without exact permission: mediaPlayback-only from an inexact alarm
        name = 'sched-denied-sound'
        self.reset(SCHED)
        t0, scheduled = self.schedule(SCHED, name, delay=9000, duration=4000, mode='SOUND')
        self.key('KEYCODE_HOME')
        fired = self.wait(t0, 'FIRED', name, 90)
        time.sleep(2)
        result = (self.rows(t0, 'FGS_STARTED', name) or self.rows(t0, 'FGS_START_NOT_ALLOWED', name) or self.rows(t0, 'FGS_START_REJECTED', name) or [{}])[-1]
        self.capture(name, SCHED, 'services')
        self.wait(t0, 'FGS_CLEANUP', name, 10)
        out.append(self.record(name, [('inexact fired', bool(fired))], {'fireDelayMs': fired and fired['delayMs'], 'fgsResult': result}, observe=True,
                               note='Observation of mediaPlayback-only background start after an inexact alarm.'))
        # c. forced systemExempted while ineligible (foreground startService, no crash obligation)
        name = 'sched-denied-forced-system-exempted'
        self.reset(SCHED)
        t0 = now_ms() - 50
        self.launch(SCHED, 'start', case=name, mode='VIBRATE_ONLY', durationMs=3000, type=SYSTEM_EXEMPTED)
        rejected = self.wait(t0, 'FGS_START_REJECTED', name, 8)
        started = self.rows(t0, 'FGS_STARTED', name)
        out.append(self.record(name, [('systemExempted rejected without exact permission', bool(rejected) and not started)],
                               {'error': rejected and rejected.get('error'), 'detail': rejected and (rejected.get('detail') or '')[:300]}))
        # d. grant while an inexact probe is pending -> state-changed broadcast -> exact re-registration
        name = 'sched-grant'
        self.reset(SCHED)
        t0, scheduled = self.schedule(SCHED, name, delay=45000, duration=4000)
        self.key('KEYCODE_HOME')
        self.sh(f'appops set {SCHED} SCHEDULE_EXACT_ALARM allow')
        changed = self.wait(t0, 'RECOVERY_RECEIVED', timeout=15, where=lambda r: 'SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED' in (r.get('action') or ''))
        exact = self.wait(t0, 'SCHEDULED', name, 10)
        fired, started = self.ring_cycle(SCHED, name, t0, 4000, fire_timeout=60)
        self.wait(t0, 'FGS_CLEANUP', name, 15)
        out.append(self.record(name, [('initially inexact', bool(scheduled) and scheduled['event'] == 'INEXACT_FALLBACK'),
                                      ('SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED delivered', bool(changed) and 'SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED' in changed.get('action', '')),
                                      ('re-registered with setAlarmClock', bool(exact) and exact.get('api') == 'setAlarmClock'),
                                      ('fired within 5s', bool(fired) and fired['delayMs'] <= 5000), ('systemExempted FGS', bool(started) and started.get('actualType') == SYSTEM_EXEMPTED)],
                               {'fireDelayMs': fired and fired['delayMs']}))
        # e. revoke while an exact alarm is pending
        name = 'sched-revoke-pending'
        self.reset(SCHED)
        t0, scheduled = self.schedule(SCHED, name, delay=20000, duration=4000)
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.sh(f'appops set {SCHED} SCHEDULE_EXACT_ALARM deny')
        time.sleep(2)
        pid = self.sh(f'pidof {SCHED}')
        self.capture(name + '-revoked', SCHED, 'alarm')
        time.sleep(25)
        ghost = self.rows(t0, 'FIRED', name)
        t1 = now_ms()
        self.launch(SCHED)
        late = self.wait(t1, 'INEXACT_FALLBACK', name, 10, where=lambda r: r.get('late') is True)
        fired = self.wait(t1, 'FIRED', name, 90)
        limited = self.wait(t1, 'LIMITED_NO_FGS', name, 5)
        out.append(self.record(name, [('exact alarm scheduled before revoke', bool(scheduled) and scheduled.get('api') == 'setAlarmClock'),
                                      ('relaunch reconcile falls back to inexact late ring', bool(late) and late.get('late') is True),
                                      ('fallback rings as limited (no systemExempted)', bool(fired) and bool(limited))],
                               {'processAfterRevoke': pid or 'gone', 'firedWhileRevoked': len(ghost), 'osAlarmAfterRevoke': 'Alarm{' in (self.out / f'{name}-revoked-alarm.txt').read_text(),
                                'lateFireDelayMs': fired and fired['delayMs']}))
        # f. leave a pending probe force-stopped for the >10 min MISSED check
        self.reset(SCHED)
        t_missed, scheduled = self.schedule(SCHED, 'sched-missed', delay=9000, duration=4000)
        self.key('KEYCODE_HOME')
        self.sh(f'am force-stop {SCHED}')
        return out, t_missed

    def timeout_10min(self):
        name = 'timeout-10min'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=9000, duration=600000)
        self.key('KEYCODE_HOME')
        fired, started = self.ring_cycle(EXACT, name, t0, 600000)
        time.sleep(60)
        self.capture(name + '-1min', EXACT, 'services', 'power', 'notification')
        timeout = self.wait(t0, 'TIMEOUT', name, 600)
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 15)
        time.sleep(2)
        self.capture(name + '-after', EXACT, 'services', 'power', 'notification')
        return self.record(name, [('FGS running at 1 min', 'isForeground=true' in (self.out / f'{name}-1min-services.txt').read_text()),
                                  ('wake lock held while ringing', ':spike' in (self.out / f'{name}-1min-power.txt').read_text()),
                                  ('TIMEOUT at ~10 min', bool(timeout) and 595000 <= timeout['ringingMs'] <= 610000),
                                  ('cleanup reason TIMEOUT', bool(cleanup) and cleanup.get('reason') == 'TIMEOUT'),
                                  ('service gone after', 'SpikeRingingService' not in (self.out / f'{name}-after-services.txt').read_text()),
                                  ('wake lock released', ':spike' not in (self.out / f'{name}-after-power.txt').read_text()),
                                  ('notification removed', 'no notification record' in (self.out / f'{name}-after-notification.txt').read_text())],
                           {'ringingMs': timeout and timeout['ringingMs']})

    def missed(self, t_missed):
        name = 'sched-missed'
        # planned = t_missed + 9 s; stay clearly beyond the 10 min late-ring window.
        while now_ms() < t_missed + 9000 + 660000:
            time.sleep(5)
        t1 = now_ms()
        self.launch(SCHED)
        missed = self.wait(t1, 'MISSED', name, 15)
        rang = self.rows(t1, 'FIRED', name)
        return self.record(name, [('reconcile records MISSED after >10 min', bool(missed) and missed['lateMs'] > 600000), ('no late ring', not rang)],
                           {'lateMs': missed and missed['lateMs'], 'scheduledAt': t_missed})


    def fsi_diagnostic(self):
        """canUseFullScreenIntent() vs raw appop mode after `appops deny`, in a live and a fresh process."""
        name = 'fsi-appop-diagnostic'
        self.reset(EXACT)
        t0 = now_ms() - 50
        self.sh(f'appops set {EXACT} USE_FULL_SCREEN_INTENT deny')
        self.launch(EXACT, 'status')
        live = self.wait(t0, 'STATUS', timeout=10, where=lambda r: r.get('reason') == 'status')
        self.sh(f'am force-stop {EXACT}')
        t1 = now_ms() - 50
        self.launch(EXACT, 'status')
        fresh = self.wait(t1, 'STATUS', timeout=10, where=lambda r: r.get('reason') == 'status')
        appop = self.sh(f'appops get {EXACT} USE_FULL_SCREEN_INTENT')
        self.save(f'{name}-appop.txt', appop)
        self.sh(f'appops set {EXACT} USE_FULL_SCREEN_INTENT allow')
        t2 = now_ms() - 50
        self.launch(EXACT, 'status')
        allowed = self.wait(t2, 'STATUS', timeout=10, where=lambda r: r.get('reason') == 'status')
        pick = lambda r: r and {k: r.get(k) for k in ('fsi', 'fsiAppOpMode')}
        return self.record(name, [('appop deny reflected in raw mode', bool(fresh) and fresh.get('fsiAppOpMode') not in (0, None))],
                           {'deniedLiveProcess': pick(live), 'deniedFreshProcess': pick(fresh), 'allowed': pick(allowed), 'shellAppop': appop},
                           observe=True, note='Observation: does canUseFullScreenIntent() follow the appop the Settings toggle changes?')

    def doze_idle_first(self):
        """Enter deep IDLE with no pending alarm, then schedule. (An alarm clock within
        min_time_to_alarm=1h makes force-idle stop at INACTIVE, see doze-force-idle.)"""
        name = 'doze-idle-then-schedule'
        self.reset(EXACT)
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.key('KEYCODE_SLEEP')
        time.sleep(2)
        try:
            self.sh('dumpsys deviceidle enable deep')
            forced = self.sh('dumpsys deviceidle force-idle deep')
            before = self.sh('dumpsys deviceidle get deep')
            t0, scheduled = self.schedule(EXACT, name, delay=30000, duration=4000)
            after_schedule = self.sh('dumpsys deviceidle get deep')
            self.save(f'{name}-states.txt', f'force-idle: {forced}\nbefore schedule: {before}\nafter schedule: {after_schedule}')
            fired, started = self.ring_cycle(EXACT, name, t0, 4000, fire_timeout=60)
            after_fire = self.sh('dumpsys deviceidle get deep')
            cleanup = self.wait(t0, 'FGS_CLEANUP', name, 15)
        finally:
            self.sh('dumpsys deviceidle unforce')
            self.sh('dumpsys deviceidle disable deep')
            self.key('KEYCODE_WAKEUP')
        return self.record(name, [('deep IDLE before scheduling', before == 'IDLE'), ('still IDLE right after scheduling', after_schedule == 'IDLE'),
                                  ('setAlarmClock', bool(scheduled) and scheduled.get('api') == 'setAlarmClock'),
                                  ('fired within 5s', bool(fired) and fired['delayMs'] <= 5000),
                                  ('FGS systemExempted', bool(started) and started.get('actualType') == SYSTEM_EXEMPTED), ('cleanup', bool(cleanup))],
                           {'fireDelayMs': fired and fired['delayMs'], 'idleFlagAtFire': fired and fired.get('idle'), 'deepAfterFire': after_fire})

    def sound_background_screen_off(self):
        """Real-audio mode started from an exact alarm while the app is backgrounded and the screen is off."""
        name = 'sound-background-screen-off'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=12000, duration=5000, mode='SOUND')
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.key('KEYCODE_SLEEP')
        fired, started = self.ring_cycle(EXACT, name, t0, 5000)
        audio = self.wait(t0, 'AUDIO_STARTED', name, 5)
        focus = self.wait(t0, ('AUDIO_FOCUS_GRANTED', 'AUDIO_FOCUS_DENIED'), name, 3)
        time.sleep(1)
        self.capture(name, EXACT, 'services', 'audio', 'focus')
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 15)
        self.key('KEYCODE_WAKEUP')
        return self.record(name, [('fired', bool(fired)), ('background FGS systemExempted|mediaPlayback 0x402', bool(started) and started.get('actualType') == SYSTEM_EXEMPTED | MEDIA),
                                  ('MediaPlayer playing (not audible proof)', bool(audio) and audio.get('playing') is True),
                                  ('cleanup released audio', bool(cleanup) and (cleanup.get('released') or {}).get('audio') is True)],
                           {'fireDelayMs': fired and fired['delayMs'], 'focus': focus and {k: focus.get(k) for k in ('event', 'attempts', 'afterStartMs')},
                            'audioStartAfterPlanMs': audio and fired and audio['wallMs'] - fired['plannedMs']})

    def policy_label(self):
        """Alarm-triggered start must carry the policy limitation (null with exact permission), not FORCED_TYPE."""
        name = 'policy-label-background'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=9000, duration=3000)
        self.key('KEYCODE_HOME')
        fired, started = self.ring_cycle(EXACT, name, t0, 3000)
        self.wait(t0, 'FGS_CLEANUP', name, 15)
        return self.record(name, [('fired', bool(fired)), ('systemExempted', bool(started) and started.get('actualType') == SYSTEM_EXEMPTED),
                                  ('limitation null (policy path)', bool(started) and started.get('limitation') is None)],
                           {'fireDelayMs': fired and fired['delayMs']})


def sched_sound_limited(probe):
    """Revised policy: without exact permission SOUND mode is limited too (no rejected FGS start)."""
    ok, status = probe.setup(SCHED, 'schedule-exact.apk')
    probe.sh(f'appops set {SCHED} SCHEDULE_EXACT_ALARM deny')
    name = 'sched-denied-sound-policy'
    probe.reset(SCHED)
    t0, scheduled = probe.schedule(SCHED, name, delay=9000, duration=4000, mode='SOUND')
    probe.key('KEYCODE_HOME')
    fired = probe.wait(t0, 'FIRED', name, 90)
    limited = probe.wait(t0, 'LIMITED_NO_FGS', name, 5)
    time.sleep(1)
    rejected = probe.rows(t0, 'FGS_START_NOT_ALLOWED', name)
    probe.capture(name, SCHED, 'notification')
    return probe.record(name, [('inexact fallback', bool(scheduled) and scheduled['event'] == 'INEXACT_FALLBACK'), ('fired', bool(fired)),
                               ('limited notification, no FGS start attempt', bool(limited) and not rejected and not probe.rows(t0, 'FGS_STARTED', name))],
                        {'fireDelayMs': fired and fired['delayMs']})


def followup(probe):
    ok, status = probe.setup(EXACT, 'use-exact.apk')
    probe.record('followup-setup', [('installed', ok), ('exact=true', bool(status) and status.get('exact') is True)], {'status': status})
    probe.fsi_diagnostic()
    probe.policy_label()
    probe.sound_background_screen_off()
    probe.doze_idle_first()
    sched_sound_limited(probe)


def audio_retry(probe):
    ok, status = probe.setup(EXACT, 'use-exact.apk')
    for index in (1, 2, 3):
        probe.sound_background_screen_off()


def main():
    out, apks = Path(sys.argv[1]), Path(sys.argv[2])
    if len(sys.argv) > 3 and sys.argv[3] in ('followup', 'audio'):
        probe = Probe(out, apks)
        base = probe.state()
        probe.save('baseline.json', json.dumps(base, indent=2))
        assert not base['ourPackages'], 'our packages must be absent before the run'
        try:
            followup(probe) if sys.argv[3] == 'followup' else audio_retry(probe)
        finally:
            diff = probe.restore(base)
            probe.save('events.jsonl', ''.join(json.dumps(r, ensure_ascii=False) + '\n' for r in probe.collect() if r['wallMs'] >= probe.started))
            probe.save('results.json', json.dumps(probe.results, indent=2, ensure_ascii=False))
            print('RESTORE DIFF', diff, flush=True)
        return
    probe = Probe(out, apks)
    base = probe.state()
    probe.save('baseline.json', json.dumps(base, indent=2))
    probe.save('device.txt', probe.sh('getprop ro.build.fingerprint; getprop ro.build.version.release; getprop ro.build.version.sdk; getprop ro.product.cpu.abi'))
    assert not base['ourPackages'], 'our packages must be absent before the run'
    try:
        ok, status = probe.setup(EXACT, 'use-exact.apk')
        probe.record('setup-use-exact', [('installed', ok), ('USE_EXACT_ALARM -> exact=true', bool(status) and status.get('exact') is True)], {'status': status})
        for index in (1, 2, 3):
            probe.exact(False, index)
        for index in (1, 2, 3):
            probe.exact(True, index)
        steps = [probe.sound_dismiss, lambda: probe.screen_off('screen-off-fsi-allowed', True), lambda: probe.screen_off('screen-off-fsi-denied', False),
                 probe.fsi_denied_foreground, probe.notifications_denied, probe.doze, probe.timezone, probe.package_replaced, probe.stop_app, probe.force_stop]
        for step in steps:
            try:
                step()
            except Exception:
                probe.record(getattr(step, '__name__', 'step'), [('no exception', False)], note=traceback.format_exc()[-800:])
        probe.sh(f'appops set {EXACT} USE_FULL_SCREEN_INTENT allow')
        t_missed = None
        try:
            _, t_missed = probe.schedule_variant()
        except Exception:
            probe.record('schedule-variant', [('no exception', False)], note=traceback.format_exc()[-800:])
        probe.timeout_10min()
        if t_missed:
            probe.missed(t_missed)
        probe.crashes('final')
    finally:
        diff = probe.restore(base)
        probe.collect()
        probe.save('events.jsonl', ''.join(json.dumps(r, ensure_ascii=False) + '\n' for r in probe.events if r['wallMs'] >= probe.started))
        probe.save('results.json', json.dumps(probe.results, indent=2, ensure_ascii=False))
        print('RESTORE DIFF', diff, flush=True)


if __name__ == '__main__':
    main()
