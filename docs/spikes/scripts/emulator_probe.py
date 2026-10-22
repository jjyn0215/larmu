#!/usr/bin/env python3
"""M2 pre-evidence on the official Android Emulator (container on 10.0.11.3, adb relay :5557).

Reuses redroid_probe.Probe. Cases: boot time, adb, API FGS-type policy, PIN lock + screen off FSI /
showWhenLocked, reboot with PIN -> LOCKED_BOOT_COMPLETED reschedule from DE -> ring while locked ->
unlock (BOOT_COMPLETED, no duplicate ring). Scheduling/FGS rows are not proof of audible sound or
vibration. Only this project's debug package is installed/uninstalled on the emulator.

usage: emulator_probe.py <out-dir> <apk-dir> <api> <container-start-epoch-ms> [variants=on,off]
"""
import json
import re
import subprocess
import sys
import time
import traceback
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import redroid_probe as rp  # noqa: E402

SERIAL = '10.0.11.3:5557'
RING_MS = 60000     # long enough for slow SystemUI/FSI on the nested guest
UI_WAIT_S = 40
PIN = '1234'
EXACT = rp.EXACT
OFFSET = {'ms': 0}

rp.SERIAL = SERIAL
# Guest clock differs from this host; events are filtered on the guest clock with a safety margin.
rp.now_ms = lambda: int(time.time() * 1000) + OFFSET['ms'] - 1500


def quiet(*args, timeout=20):
    try:
        return subprocess.run([rp.ADB, *args], capture_output=True, text=True, timeout=timeout).stdout.strip()
    except subprocess.TimeoutExpired:
        return ''


def wait_boot(since_ms, timeout=900):
    """Seconds from since_ms (host clock) until sys.boot_completed=1 over the LAN adb relay."""
    until = time.monotonic() + timeout
    while time.monotonic() < until:
        quiet('connect', SERIAL, timeout=10)
        if quiet('-s', SERIAL, 'shell', 'getprop sys.boot_completed') == '1':
            return round((time.time() * 1000 - since_ms) / 1000, 1)
        time.sleep(3)
    return None


def sync_clock():
    before = time.time() * 1000
    guest = quiet('-s', SERIAL, 'shell', 'date +%s')
    after = time.time() * 1000
    OFFSET['ms'] = int(guest) * 1000 + 500 - int((before + after) / 2)
    return OFFSET['ms']


def expected_type(sdk, sound):
    if sdk >= 34:
        return 0x402 if sound else 0x400
    return 0x2 if sound else 0


class EmuProbe(rp.Probe):
    def collect(self):
        # logcat over the LAN relay is slow once the guest buffer grows to 2M; never lose the run on it.
        try:
            text = self.adb('logcat', '-d', '-v', 'raw', '-s', 'AlarmSpike:I', timeout=120).stdout
        except subprocess.TimeoutExpired:
            return self.events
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

    def user_state(self):
        match = re.search(r'State: (\w+)', self.sh('dumpsys user'))
        return match.group(1) if match else 'unknown'

    def keyguard(self, name):
        lines = [l.strip() for l in self.sh('dumpsys window').splitlines()
                 if re.search(r'(?i)keyguardshowing|keyguardoccluded|showinglockscreen|occluded=|mCurrentFocus=|mFocusedApp=', l)]
        self.save(f'{name}-keyguard.txt', '\n'.join(lines) or '(none)')
        text = '\n'.join(lines)
        showing = bool(re.search(r'(?i)(keyguardshowing|showinglockscreen)[=:]\s*true', text))
        return showing, text

    def wakefulness(self):
        return re.search(r'mWakefulness=(\w+)', self.sh('dumpsys power')).group(1)

    def wait_locked_asleep(self, name, timeout=25):
        """Nested-KVM guests apply SLEEP/keyguard with a delay; poll instead of a fixed sleep."""
        until = time.monotonic() + timeout
        while True:
            asleep = self.wakefulness()
            showing, _ = self.keyguard(name)
            if (asleep == 'Asleep' and showing) or time.monotonic() > until:
                return showing, asleep
            time.sleep(1)

    def fsi_log(self, name):
        text = self.adb('logcat', '-d', '-v', 'time', timeout=30).stdout
        lines = [l for l in text.splitlines() if re.search(r'(?i)fullscreen|full_screen|FullScreenIntent|app\.larmu', l) and 'AlarmSpike' not in l]
        self.save(f'{name}-system-log.txt', '\n'.join(lines[-60:]) or '(none)')

    def props(self):
        keys = ['ro.build.version.sdk', 'ro.build.version.release', 'ro.build.fingerprint', 'ro.crypto.type', 'ro.crypto.state', 'ro.product.cpu.abi']
        return {k: self.sh(f'getprop {k}') for k in keys}

    def policy(self, sdk, sound):
        name = 'policy-sound-foreground' if sound else 'policy-vibrate-background'
        self.reset(EXACT)
        t0, scheduled = self.schedule(EXACT, name, delay=12000, duration=6000 if sound else 4000, mode='SOUND' if sound else 'VIBRATE_ONLY')
        if not sound:
            self.key('KEYCODE_HOME')
        fired, started = self.ring_cycle(EXACT, name, t0, 0, fire_timeout=60)
        focus = self.wait(t0, ('AUDIO_FOCUS_GRANTED', 'AUDIO_FOCUS_DENIED'), name, 5) if sound else None
        ui = self.wait(t0, 'ALARM_UI', name, 4)
        time.sleep(1)
        self.capture(name, EXACT, 'services', *(['audio'] if sound else []))
        if sound:
            self.launch(EXACT, 'dismiss')
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, 20)
        want = expected_type(sdk, sound)
        checks = [('setAlarmClock', bool(scheduled) and scheduled.get('api') == 'setAlarmClock'), ('fired', bool(fired)),
                  (f'FGS type {hex(want)} (API {sdk})', bool(started) and started.get('actualType') == want),
                  ('cleanup', bool(cleanup))]
        if sound:
            checks += [('audio focus granted', bool(focus) and focus['event'] == 'AUDIO_FOCUS_GRANTED'),
                       ('foreground in-app UI', bool(ui) and ui.get('source') == 'foreground')]
        return self.record(name, checks, {'fireDelayMs': fired and fired['delayMs'], 'requestedType': started and started.get('requestedType'),
                                          'actualType': started and started.get('actualType'), 'focus': focus and {k: focus.get(k) for k in ('event', 'attempts', 'afterStartMs')}})

    def lock_screen_off(self, sdk):
        name = 'lock-screen-off-fsi'
        self.reset(EXACT)
        # 60s ring: SystemUI on a nested-KVM guest can take many seconds to post FSI and draw.
        t0, scheduled = self.schedule(EXACT, name, delay=20000, duration=RING_MS)
        self.key('KEYCODE_HOME')
        time.sleep(1)
        self.key('KEYCODE_SLEEP')
        showing, asleep = self.wait_locked_asleep(name + '-before')
        fired, started = self.ring_cycle(EXACT, name, t0, 0, fire_timeout=60)
        shown_after, during, text = self.wait_alarm_over_keyguard(name + '-during', timeout=UI_WAIT_S)
        self.capture(name, EXACT, 'notification')
        ui = self.wait(t0, 'ALARM_UI', name, 2)
        self.capture(name, EXACT, 'power', 'screen')
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, RING_MS / 1000 + 20)
        self.key('KEYCODE_WAKEUP')
        return self.record(name, [('PIN keyguard showing before', showing), ('screen asleep before', asleep == 'Asleep'), ('fired', bool(fired)),
                                  ('FSI launched alarm activity', bool(ui) and ui.get('source') == 'notification'),
                                  ('alarm activity focused over keyguard (showWhenLocked)', shown_after is not None),
                                  ('notification posted during ring', 'no notification record' not in (self.out / f'{name}-notification.txt').read_text()),
                                  ('cleanup', bool(cleanup))],
                           {'fireDelayMs': fired and fired['delayMs'], 'secondsToFocusOverKeyguard': shown_after, 'keyguardShowingDuringRing': during,
                            'uiInteractive': ui and ui.get('interactive'), 'actualType': started and started.get('actualType')})

    def wait_alarm_over_keyguard(self, name, timeout):
        """Seconds until the alarm activity holds focus (slow nested guests draw late), else None."""
        start = time.monotonic()
        while True:
            showing, text = self.keyguard(name)
            if re.search(r'mCurrentFocus=.*SpikeAlarmActivity', text):
                return round(time.monotonic() - start, 1), showing, text
            if time.monotonic() - start > timeout:
                return None, showing, text
            time.sleep(1)

    def direct_boot(self, sdk, boot_s, screen_off):
        """Reboot with a PIN, never unlock, and let the alarm fire before the first unlock."""
        name = 'direct-boot-screen-off' if screen_off else 'direct-boot-screen-on'
        self.reset(EXACT)
        delay = int(max(120, (boot_s or 90) * 1.3 + 60) * 1000)
        t0, scheduled = self.schedule(EXACT, name, delay=delay, duration=RING_MS)
        planned = scheduled and scheduled['plannedMs']
        self.key('KEYCODE_HOME')
        self.adb('reboot', timeout=30)
        t_reboot = time.time() * 1000
        time.sleep(10)
        reboot_s = wait_boot(t_reboot)
        sync_clock()
        state_after_boot = self.user_state()
        locked_boot = self.wait(t0, 'RECOVERY_RECEIVED', timeout=90, where=lambda r: r.get('action') == 'android.intent.action.LOCKED_BOOT_COMPLETED')
        resched = self.wait(t0, 'SCHEDULED', name, 20, where=lambda r: r.get('reason') == 'android.intent.action.LOCKED_BOOT_COMPLETED')
        if screen_off:
            self.key('KEYCODE_SLEEP')
            showing, asleep = self.wait_locked_asleep(name + '-before')
        else:
            showing, asleep = self.keyguard(name + '-after-boot')[0], self.wakefulness()
        self.capture(name + '-after-boot', EXACT, 'alarm')
        fired = self.wait(t0, 'FIRED', name, max(60, (planned - rp.now_ms()) / 1000 + 120) if planned else 300)
        started = self.wait(t0, 'FGS_STARTED', name, 10)
        shown_after, during, text = self.wait_alarm_over_keyguard(name + '-during', timeout=UI_WAIT_S)
        self.capture(name, EXACT, 'services', 'notification')
        ui = self.wait(t0, 'ALARM_UI', name, 2)
        state_during = self.user_state()
        wake_during = self.wakefulness()
        self.capture(name, EXACT, 'screen')
        self.fsi_log(name)
        cleanup = self.wait(t0, 'FGS_CLEANUP', name, RING_MS / 1000 + 20)
        rows = self.rows(t0)
        early_boot = [r for r in rows if r['event'] == 'RECOVERY_RECEIVED' and r.get('action') == 'android.intent.action.BOOT_COMPLETED']
        fgs_before_fire = [r for r in rows if r['event'] == 'FGS_STARTED' and r.get('case') == name and fired and r['wallMs'] < fired['wallMs']]
        notified = 'no notification record' not in (self.out / f'{name}-notification.txt').read_text()
        return self.record(name, [
            ('rebooted', reboot_s is not None), ('user RUNNING_LOCKED after boot', state_after_boot == 'RUNNING_LOCKED'),
            ('LOCKED_BOOT_COMPLETED delivered while locked', bool(locked_boot)), ('BOOT_COMPLETED not delivered before unlock', not early_boot),
            ('rescheduled from DE with same UTC', bool(resched) and resched['plannedMs'] == planned),
            ('fired while still locked', bool(fired) and state_during == 'RUNNING_LOCKED'),
            ('FGS started by alarm trigger only', bool(started) and started.get('source') == 'ALARM' and not fgs_before_fire),
            (f'FGS type {hex(expected_type(sdk, False))}', bool(started) and started.get('actualType') == expected_type(sdk, False)),
            ('cleanup', bool(cleanup))],
            {'rebootBootSeconds': reboot_s, 'fireDelayMs': fired and fired['delayMs'], 'userStateAfterBoot': state_after_boot,
             'userStateDuringRing': state_during, 'screenBeforeFire': asleep, 'keyguardShowingBeforeFire': showing,
             'secondsToFocusOverKeyguard': shown_after, 'uiSource': ui and ui.get('source'),
             'wakefulnessDuringRing': wake_during, 'notificationRecordDuringRing': notified})

    def unlock(self, suffix):
        name = 'unlock-after-' + suffix
        t0 = rp.now_ms()
        for attempt in range(3):
            self.key('KEYCODE_WAKEUP')
            time.sleep(1)
            self.sh('wm dismiss-keyguard')
            time.sleep(2)
            self.sh(f'input text {PIN}')
            self.key('KEYCODE_ENTER')
            time.sleep(4)
            if self.user_state() == 'RUNNING_UNLOCKED':
                break
        boot = self.wait(t0, 'RECOVERY_RECEIVED', timeout=30, where=lambda r: r.get('action') == 'android.intent.action.BOOT_COMPLETED')
        time.sleep(2)
        after = [r['event'] for r in self.rows(t0) if r.get('reason') == 'android.intent.action.BOOT_COMPLETED' or r['event'] == 'FIRED']
        return self.record(name, [('user RUNNING_UNLOCKED', self.user_state() == 'RUNNING_UNLOCKED'), ('BOOT_COMPLETED after unlock', bool(boot)),
                                  ('no duplicate ring after unlock', 'FIRED' not in after)],
                           {'attempts': attempt + 1, 'eventsAfterUnlock': after})


def main():
    out, apks, api, started = Path(sys.argv[1]), Path(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
    variants = (sys.argv[5] if len(sys.argv) > 5 else 'on,off').split(',')  # 'lock' = setup + lock case only
    probe = EmuProbe(out, apks)
    boot_s = wait_boot(started)
    probe.save('boot.json', json.dumps({'api': api, 'firstBootSeconds': boot_s}))
    if boot_s is None:
        probe.record('boot', [('boot_completed', False)])
        return
    sync_clock()
    probe.started = rp.now_ms()
    try:
        props = probe.props()
        sdk = int(props['ro.build.version.sdk'])
        ok, status = probe.setup(EXACT, 'use-exact.apk')
        probe.record('setup', [('adb over LAN relay + install', ok), ('sdk matches', sdk == api), ('FBE ro.crypto.type=file', props['ro.crypto.type'] == 'file')],
                     {'firstBootSeconds': boot_s, 'props': props, 'status': status and {k: status.get(k) for k in ('sdk', 'exact', 'fsi', 'notifications', 'useExact', 'scheduleExact')}})
        for step in (() if 'lock' in variants else (lambda: probe.policy(sdk, False), lambda: probe.policy(sdk, True))):
            try:
                step()
            except Exception:
                probe.record('policy', [('no exception', False)], note=traceback.format_exc()[-600:])
        # Some images (API29) ship with the lock screen disabled; a PIN alone then shows no keyguard.
        pin = probe.sh('locksettings set-disabled false') + '\n' + probe.sh(f'locksettings set-pin {PIN}')
        probe.save('pin-set.txt', pin)
        steps = [lambda: probe.lock_screen_off(sdk)]
        for variant in (v for v in variants if v in ('on', 'off')):
            off = variant == 'off'
            steps += [lambda off=off: probe.direct_boot(sdk, boot_s, off), lambda off=off: probe.unlock('direct-boot-screen-' + ('off' if off else 'on'))]
        for step in steps:
            try:
                step()
            except Exception:
                probe.record(getattr(step, '__name__', 'step'), [('no exception', False)], note=traceback.format_exc()[-600:])
    finally:
        try:
            probe.save('pin-clear.txt', probe.sh(f'locksettings clear --old {PIN}') + '\n' + probe.sh('locksettings get-disabled'))
        except Exception:
            probe.save('pin-clear.txt', 'device unreachable')
        probe.collect()
        probe.save('events.jsonl', ''.join(json.dumps(r, ensure_ascii=False) + '\n' for r in probe.events if r['wallMs'] >= probe.started - 600000))
        probe.save('results.json', json.dumps(probe.results, indent=2, ensure_ascii=False))
        probe.adb('uninstall', EXACT)
        quiet('disconnect', SERIAL)


if __name__ == '__main__':
    main()
