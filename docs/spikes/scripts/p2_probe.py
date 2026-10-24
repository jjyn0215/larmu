#!/usr/bin/env python3
"""P2 (compile/targetSdk 37) emulator regression: the M2 engine cases plus the targetSdk 36/37 behaviour checks.

Reuses m2_probe.M2Probe (same evidence format, same restore). Added cases:
  sound_background_hardening   Android 17 background audio hardening: a background-started ringing FGS must still get
                               focus and play USAGE_ALARM audio (exact-alarm exemption); no AudioHardening entry for us.
  hardening_enforced_control   API37+ negative control: `cmd audio set-enable-hardening enable` removes the alarm
                               exemption, so the same flow must now show up as hardened (proves the check above is not
                               vacuous). OBSERVED only. Reverted with `set-enable-hardening disable` in finally; that
                               switches all hardening off, which is not the factory default, so keep this case last (the
                               emulator is deleted after the run).
  landscape_two_rings          two rings in landscape (targetSdk 36+ cannot restrict orientation on large screens): both
                               rings' buttons stay reachable (scroll), the first without scrolling.
  landscape_two_rings_sw600    the same on a large-screen configuration: `wm density` lowered until sw >= 600dp, then
                               `wm density reset`.
  gesture_back_ringing         gesture navigation, Back swiped from the left edge while the ringing screen is shown: the
                               screen and the ring stay; the original navigation overlay is restored.
The key-event Back check lives in the instrumented EngineDeviceTest (backKeyKeepsTheRingingScreenAndTheRing).
Emulator results are not real-device results (no audible sound/felt vibration evidence).

usage: p2_probe.py <out-dir> <apk-dir> <serial> <case,case,...|all> [--api N] [--boot-started-ms MS]
"""
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m2_probe as m2  # noqa: E402

TITLES = ('ring-a', 'ring-b')


def _uid(self):
    # Exact package: `pm list packages -U <pkg>` also lists <pkg>.test (the instrumentation APK, another uid).
    m = re.search(rf'^package:{re.escape(self.pkg)} uid:(\d+)', self.sh(f'pm list packages -U {self.pkg}'), re.M)
    return m.group(1) if m else None


def _hardening_rows(self, uid, audio_dump):
    """Audio hardening rows that name our package or uid: the dumpsys "Hardening enforcement" event log (API35 logs
    'Focus request DENIED for uid:N', API36+ 'AudioHardening ... level: partial|full') and the logcat lines."""
    lines = audio_dump.splitlines()
    start = next((i for i, l in enumerate(lines) if 'hardening' in l.lower() and 'events log' in l.lower()), None)
    dump = [l.strip() for l in lines if 'hardening' in l.lower()]
    if start is not None:
        dump += [l.strip() for l in lines[start + 1:start + 200] if l.strip() and not l.lower().startswith('events log')]
    log = [l for l in self.adb('logcat', '-d', '-v', 'time', timeout=60, log=False).stdout.splitlines()
           if re.search(r'AudioHardening|HardeningEnforcer|blocked by hardening', l)]
    mine = [l for l in dict.fromkeys(dump + log) if self.pkg in l or (uid and re.search(rf'uid:{uid}\b|\({uid}\)', l))]
    return dump, log, mine


def _background_sound(self, name):
    self.key('KEYCODE_WAKEUP')
    self.key('KEYCODE_HOME')
    t0 = self.mark()
    alarm, planned, occ, _ = self.create(20, 'SOUND')
    ring, trigger, fgs = self.wait_ring(t0, occ, planned)
    focus = self.wait(t0, ('AUDIO_FOCUS_GRANTED', 'AUDIO_FOCUS_DENIED'), 15)
    audio = self.wait(t0, ('AUDIO_STARTED', 'AUDIO_FAILED'), 10)
    time.sleep(3)
    self.capture(name, 'audio', 'services', 'focus', 'screen')
    audio_dump = self.sh('dumpsys audio')
    self.save(f'{name}-dumpsys-audio.txt', audio_dump)
    uid = _uid(self)
    dump, log, mine = _hardening_rows(self, uid, audio_dump)
    self.save(f'{name}-hardening.txt', '\n'.join(['# dumpsys audio (hardening rows)'] + (dump or ['(none)']) +
                                                  ['# logcat AudioHardening'] + (log or ['(none)']) + ['# ours'] + (mine or ['(none)'])))
    audio_txt = (self.out / f'{name}-audio.txt').read_text()
    player = any('USAGE_ALARM' in l and 'state:started' in l for l in audio_txt.splitlines() if l.startswith('AudioPlaybackConfiguration'))
    in_stack = self.pkg in audio_txt.split('# focus stack', 1)[-1]
    background = 'AlarmActivity' not in self.focus() and 'MainActivity' not in self.focus()
    ack = self.probe('dismiss', occ=occ)
    cleanup = self.cleanup_after(occ, t0=t0)
    self.probe('delete', alarm=alarm)
    return dict(ring=ring, trigger=trigger, fgs=fgs, focus=focus, audio=audio, player=player, in_stack=in_stack, mine=mine,
                background=background, ack=ack, cleanup=cleanup, uid=uid)


def sound_background_hardening(self):
    """All APIs: the background-started ringing FGS plays its USAGE_ALARM sound. API37+ (bg-audio hardening, targetSdk 37):
    focus must be granted and nothing of ours hardened (exact-alarm + USAGE_ALARM exemption). API35/36: AOSP
    HardeningEnforcer already denies focus to targetSdk >= 35 callers without the TAKE_AUDIO_FOCUS app-op (a background
    FGS has none); the engine then plays without focus after its retry window. That focus result is recorded, not judged
    (it is the same for the pre-P2 targetSdk 35 build, see the targetsdk35 control run)."""
    name = 'sound-background-hardening'
    r = _background_sound(self, name)
    granted = bool(r['focus']) and r['focus']['event'] == 'AUDIO_FOCUS_GRANTED'
    checks = [
        ('ring via FGS', bool(r['ring']) and r['ring'].get('result') == 'FOREGROUND_SERVICE'),
        (f'FGS type {hex(self.expected_type(True))}', bool(r['fgs']) and r['fgs'].get('actualType') == self.expected_type(True)),
        ('app stayed in background (no activity of ours focused)', r['background']),
        ('focus result recorded', bool(r['focus'])),
        ('player started', bool(r['audio']) and r['audio']['event'] == 'AUDIO_STARTED'),
        ('dumpsys: our USAGE_ALARM player started', r['player']),
        ('dismiss applied', r['ack'].get('applied') == 'DISMISS'),
        ('cleanup released audio+wake lock', bool(r['cleanup']) and r['cleanup'].get('released_audio') and r['cleanup'].get('released_wakeLock'))]
    if self.sdk >= 37:
        checks += [('API37: audio focus granted (exact-alarm + USAGE_ALARM exemption)', granted), ('API37: our focus in the stack', r['in_stack']),
                   ('API37: no audio hardening entry for our package/uid', not r['mine'])]
    return self.record(name, checks,
        {'focus': r['focus'] and {k: r['focus'].get(k) for k in ('event', 'attempts')}, 'focusInStack': r['in_stack'], 'uid': r['uid'],
         'hardeningOurs': r['mine'][:4], 'audioSource': r['audio'] and r['audio'].get('source'), 'lateMs': r['trigger'] and r['trigger'].get('lateMs')})


def hardening_enforced_control(self):
    name = 'hardening-enforced-control'
    if self.sdk < 37:
        return self.record(name, [], observe=True, note=f'skipped: API {self.sdk} has no audio hardening')
    out = self.sh('cmd audio set-enable-hardening enable')
    try:
        r = _background_sound(self, name)
    finally:
        reverted = self.sh('cmd audio set-enable-hardening disable')
        self.save(f'{name}-command.txt', f'# enable\n{out}\n# disable (finally)\n{reverted}')
    hardened = bool(r['mine']) or not r['player'] or (bool(r['focus']) and r['focus']['event'] == 'AUDIO_FOCUS_DENIED')
    return self.record(name, [('enforcement without the alarm exemption is visible (focus denied, no started player or AudioHardening row)', hardened)],
                       {'command': out[:200], 'reverted': reverted[:200], 'focus': r['focus'] and r['focus'].get('event'), 'player': r['player'],
                        'ours': r['mine'][:5]},
                       observe=True, note='reverted with set-enable-hardening disable (all hardening off, not the factory default): keep this case last')


def _ui(self, tag):
    self.sh('uiautomator dump /sdcard/p2-ui.xml', timeout=60)
    xml = self.sh('cat /sdcard/p2-ui.xml')
    self.save(f'{tag}-ui.xml', xml)
    rot = re.search(r'<hierarchy rotation="(\d)"', xml)
    # The A5 ringing screen names its buttons by content description: either attribute is the node's label.
    nodes = [{'text': m.group(1) or m.group(2), 'scrollable': m.group(3) == 'true', 'b': tuple(int(m.group(i)) for i in range(4, 8))}
             for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?scrollable="(\w+)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)]
    screen = (max((n['b'][2] for n in nodes), default=0), max((n['b'][3] for n in nodes), default=0))
    return (int(rot.group(1)) if rot else None), nodes, screen


def _inside(node, screen):
    x0, y0, x1, y1 = node['b']
    return x1 > x0 and y1 > y0 and x1 <= screen[0] and y1 <= screen[1]


def _smallest_width(self):
    m = re.search(r'\bsw(\d+)dp\b', self.sh('am get-config'))
    return int(m.group(1)) if m else None


def landscape_two_rings(self):
    return _landscape_two_rings(self, 'landscape-two-rings')


def landscape_two_rings_sw600(self):
    """Large-screen configuration on the phone emulator: density lowered so that sw >= 600dp (no extra image needed)."""
    size = re.search(r'(\d+)x(\d+)', self.sh('wm size').splitlines()[0])
    density = min(int(size.group(1)), int(size.group(2))) * 160 // 600 if size else 192
    return _landscape_two_rings(self, 'landscape-two-rings-sw600', density)


def _landscape_two_rings(self, name, density=None):
    accel, user = self.sh('settings get system accelerometer_rotation'), self.sh('settings get system user_rotation')
    overridden = self.sh(f'wm density {density}') if density else None
    occs, created = [], []
    try:
        if density:
            time.sleep(6)
        sw = _smallest_width(self)
        self.key('KEYCODE_WAKEUP')
        self.sh(f'am start -W -n {self.pkg}/{m2.MAIN}')
        self.align(25, margin=10)
        t0 = self.mark()
        created = [self.probe('create', inSec=25, mode='VIBRATE_ONLY', weekdays=0, zone='Asia/Seoul', title=t) for t in TITLES]
        occs = [min(self.open_for(c['alarmId']), key=lambda o: o['plannedMs'])['occurrenceId'] for c in created]
        rings = [self.wait_ring(t0, occ, c.get('plannedMs'))[0] for occ, c in zip(occs, created)]
        ui = self.wait(t0, 'ALARM_UI', 30)
        self.sh('settings put system accelerometer_rotation 0')
        self.sh('settings put system user_rotation 1')
        time.sleep(4)
        rot, before, screen = _ui(self, f'{name}-before')
        self.capture(f'{name}-before', 'screen', 'focus')
        focus = self.focus()
        dismiss0 = [n for n in before if re.search(r'^(Dismiss|해제)', n['text']) and _inside(n, screen)]
        scrollable = any(n['scrollable'] for n in before)
        for _ in range(3):
            self.sh(f'input swipe {screen[0] // 2} {screen[1] * 4 // 5} {screen[0] // 2} {screen[1] // 5} 400')
            time.sleep(1)
        _, after, _ = _ui(self, f'{name}-after-scroll')
        self.capture(f'{name}-after-scroll', 'screen')
        # A5: the ring on top has the buttons, the other one is listed (같이 울리는 알람) — one snooze button, both titles.
        snooze_end = [n for n in after if re.search(r'^(Snooze|스누즈 \d+분)', n['text']) and _inside(n, screen)]
        seen_titles = {n['text'] for n in before + after if n['text'] in TITLES}
        fits = any(re.search(r'^(Snooze|스누즈 \d+분)', n['text']) and _inside(n, screen) for n in before)
    finally:
        self.sh(f'settings put system user_rotation {user if user.isdigit() else 0}')
        self.sh(f'settings put system accelerometer_rotation {accel if accel.isdigit() else 1}')
        if density:
            self.sh('wm density reset')
        for occ in occs:
            self.probe('dismiss', occ=occ)
        for c in created:
            self.probe('delete', alarm=c['alarmId'])
        time.sleep(2)
    checks = [
        ('both rang', all(rings)), ('ringing UI shown', bool(ui) and 'AlarmActivity' in focus), ('landscape applied', rot in (1, 3)),
        ('first ring Dismiss visible without scrolling', bool(dismiss0)),
        ('content fits or scrolls', fits or scrollable),
        ('Snooze reachable after scrolling', bool(snooze_end)), ('both ring titles seen', seen_titles == set(TITLES))]
    if density:
        checks.insert(0, ('large-screen configuration (sw >= 600dp)', (sw or 0) >= 600))
    return self.record(name, checks, {'screen': screen, 'fitsWithoutScroll': fits, 'scrollable': scrollable, 'rotation': rot,
                                      'smallestWidthDp': sw, 'density': density, 'densityCommand': overridden})


GESTURAL = 'com.android.internal.systemui.navbar.gestural'


def _nav_overlay(self):
    """Enabled navigation-bar overlay (gestural / threebutton / twobutton), None if none is listed as enabled."""
    for line in self.sh('cmd overlay list').splitlines():
        m = re.match(r'\s*\[x\]\s+(com\.android\.internal\.systemui\.navbar\.\S+)', line)
        if m:
            return m.group(1)
    return None


def gesture_back_ringing(self):
    name = 'gesture-back-ringing'
    original = _nav_overlay(self)
    alarm = occ = None
    try:
        switched = self.sh(f'cmd overlay enable-exclusive --category {GESTURAL}')
        time.sleep(5)
        nav = _nav_overlay(self)
        self.key('KEYCODE_WAKEUP')
        self.sh(f'am start -W -n {self.pkg}/{m2.MAIN}')
        t0 = self.mark()
        alarm, planned, occ, _ = self.create(20, 'VIBRATE_ONLY')
        ring, _, _ = self.wait_ring(t0, occ, planned)
        ui = self.wait(t0, 'ALARM_UI', 30)
        time.sleep(2)
        size = re.search(r'(\d+)x(\d+)', self.sh('wm size').splitlines()[-1])
        w, h = (int(size.group(1)), int(size.group(2))) if size else (720, 1280)
        before = self.focus()
        self.sh(f'input swipe 1 {h // 2} {w * 3 // 5} {h // 2} 300')
        time.sleep(3)
        self.capture(name, 'screen', 'focus')
        after = self.focus()
        stopped = self.rows(t0, 'RING_STOPPED', where=lambda r: r.get('occurrenceId') == occ)
        still = [o for o in self.status().get('open', []) if o['occurrenceId'] == occ]
    finally:
        if occ:
            self.probe('dismiss', occ=occ)
        if alarm:
            self.probe('delete', alarm=alarm)
        if original and original != GESTURAL:
            self.sh(f'cmd overlay enable-exclusive --category {original}')
        elif not original:
            self.sh(f'cmd overlay disable {GESTURAL}')
        time.sleep(3)
    return self.record(name, [
        ('gesture navigation active', nav == GESTURAL), ('ring + ringing UI', bool(ring) and bool(ui) and 'AlarmActivity' in before),
        ('edge-swipe Back keeps the ringing screen', 'AlarmActivity' in after), ('ring not stopped by Back', not stopped),
        ('occurrence still RINGING', bool(still) and still[0]['status'] == 'RINGING'),
        ('navigation overlay restored', _nav_overlay(self) == original)],
        {'originalNav': original, 'switch': switched[:200]})


m2.M2Probe.sound_background_hardening = sound_background_hardening
m2.M2Probe.hardening_enforced_control = hardening_enforced_control
m2.M2Probe.landscape_two_rings = landscape_two_rings
m2.M2Probe.landscape_two_rings_sw600 = landscape_two_rings_sw600
m2.M2Probe.gesture_back_ringing = gesture_back_ringing
m2.CASES = ['instrumented', 'vibrate_background', 'sound_foreground_ui', 'sound_background_hardening', 'landscape_two_rings',
            'landscape_two_rings_sw600', 'gesture_back_ringing', 'screen_off_fsi', 'snooze_rering', 'lock_screen_fsi', 'direct_boot',
            'hardening_enforced_control']

if __name__ == '__main__':
    m2.main()
