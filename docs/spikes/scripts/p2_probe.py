#!/usr/bin/env python3
"""P2 (compile/targetSdk 37) emulator regression: the M2 engine cases plus the targetSdk 36/37 behaviour checks.

Reuses m2_probe.M2Probe (same evidence format, same restore). Added cases:
  sound_background_hardening   Android 17 background audio hardening: a background-started ringing FGS must still get
                               focus and play USAGE_ALARM audio (exact-alarm exemption); no AudioHardening entry for us.
  hardening_enforced_control   API37+ negative control: `cmd audio set-enable-hardening enable` removes the alarm
                               exemption, so the same flow must now show up as hardened (proves the check above is not
                               vacuous). OBSERVED only; run it last (it changes a global audio setting of the disposable
                               emulator).
  landscape_two_rings          two rings in landscape (targetSdk 36+ cannot restrict orientation on large screens): both
                               rings' buttons stay reachable (scroll), the first without scrolling.
The predictive back check lives in the instrumented EngineDeviceTest (backKeyKeepsTheRingingScreenAndTheRing).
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
    m = re.search(r'uid:(\d+)', self.sh(f'pm list packages -U {self.pkg}'))
    return m.group(1) if m else None


def _hardening_rows(self, uid):
    """AudioHardening rows of dumpsys audio and logcat that name our package or uid."""
    dump = [l.strip() for l in self.sh('dumpsys audio').splitlines() if 'hardening' in l.lower()]
    log = [l for l in self.adb('logcat', '-d', '-v', 'time', timeout=60, log=False).stdout.splitlines() if 'AudioHardening' in l]
    mine = [l for l in dump + log if self.pkg in l or (uid and re.search(rf'\b{uid}\b', l))]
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
    uid = _uid(self)
    dump, log, mine = _hardening_rows(self, uid)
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
                background=background, ack=ack, cleanup=cleanup)


def sound_background_hardening(self):
    name = 'sound-background-hardening'
    r = _background_sound(self, name)
    return self.record(name, [
        ('ring via FGS', bool(r['ring']) and r['ring'].get('result') == 'FOREGROUND_SERVICE'),
        (f'FGS type {hex(self.expected_type(True))}', bool(r['fgs']) and r['fgs'].get('actualType') == self.expected_type(True)),
        ('app stayed in background (no activity of ours focused)', r['background']),
        ('audio focus granted', bool(r['focus']) and r['focus']['event'] == 'AUDIO_FOCUS_GRANTED'),
        ('player started', bool(r['audio']) and r['audio']['event'] == 'AUDIO_STARTED'),
        ('dumpsys: our USAGE_ALARM player started', r['player']), ('dumpsys: our focus in the stack', r['in_stack']),
        ('no AudioHardening entry for our package/uid', not r['mine']),
        ('dismiss applied', r['ack'].get('applied') == 'DISMISS'),
        ('cleanup released audio+focus+wake lock', bool(r['cleanup']) and r['cleanup'].get('released_audio') and r['cleanup'].get('released_wakeLock'))],
        {'focus': r['focus'] and {k: r['focus'].get(k) for k in ('event', 'attempts')}, 'audioSource': r['audio'] and r['audio'].get('source'),
         'lateMs': r['trigger'] and r['trigger'].get('lateMs')})


def hardening_enforced_control(self):
    name = 'hardening-enforced-control'
    if self.sdk < 37:
        return self.record(name, [], observe=True, note=f'skipped: API {self.sdk} has no audio hardening')
    out = self.sh('cmd audio set-enable-hardening enable')
    try:
        r = _background_sound(self, name)
    finally:
        self.save(f'{name}-command.txt', out)
    hardened = bool(r['mine']) or not r['player'] or (bool(r['focus']) and r['focus']['event'] == 'AUDIO_FOCUS_DENIED')
    return self.record(name, [('enforcement without the alarm exemption is visible (focus denied, no started player or AudioHardening row)', hardened)],
                       {'command': out[:200], 'focus': r['focus'] and r['focus'].get('event'), 'player': r['player'], 'ours': r['mine'][:5]},
                       observe=True, note='global audio hardening left enabled on this disposable emulator')


def _ui(self, tag):
    self.sh('uiautomator dump /sdcard/p2-ui.xml', timeout=60)
    xml = self.sh('cat /sdcard/p2-ui.xml')
    self.save(f'{tag}-ui.xml', xml)
    rot = re.search(r'<hierarchy rotation="(\d)"', xml)
    nodes = [{'text': m.group(1), 'scrollable': m.group(2) == 'true', 'b': tuple(int(m.group(i)) for i in range(3, 7))}
             for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?scrollable="(\w+)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)]
    screen = (max((n['b'][2] for n in nodes), default=0), max((n['b'][3] for n in nodes), default=0))
    return (int(rot.group(1)) if rot else None), nodes, screen


def _inside(node, screen):
    x0, y0, x1, y1 = node['b']
    return x1 > x0 and y1 > y0 and x1 <= screen[0] and y1 <= screen[1]


def landscape_two_rings(self):
    name = 'landscape-two-rings'
    accel, user = self.sh('settings get system accelerometer_rotation'), self.sh('settings get system user_rotation')
    self.key('KEYCODE_WAKEUP')
    self.sh(f'am start -W -n {self.pkg}/{m2.MAIN}')
    self.align(25, margin=10)
    t0 = self.mark()
    created = [self.probe('create', inSec=25, mode='VIBRATE_ONLY', weekdays=0, zone='Asia/Seoul', title=t) for t in TITLES]
    occs = [min(self.open_for(c['alarmId']), key=lambda o: o['plannedMs'])['occurrenceId'] for c in created]
    rings = [self.wait_ring(t0, occ, c.get('plannedMs'))[0] for occ, c in zip(occs, created)]
    ui = self.wait(t0, 'ALARM_UI', 30)
    try:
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
        snooze_end = [n for n in after if re.search(r'^(Snooze|\d+분 스누즈)', n['text']) and _inside(n, screen)]
        seen_titles = {n['text'] for n in before + after if n['text'] in TITLES}
        fits = len([n for n in before if re.search(r'^(Snooze|\d+분 스누즈)', n['text']) and _inside(n, screen)]) == 2
    finally:
        self.sh(f'settings put system user_rotation {user if user.isdigit() else 0}')
        self.sh(f'settings put system accelerometer_rotation {accel if accel.isdigit() else 1}')
        for occ in occs:
            self.probe('dismiss', occ=occ)
        for c in created:
            self.probe('delete', alarm=c['alarmId'])
        time.sleep(2)
    return self.record(name, [
        ('both rang', all(rings)), ('ringing UI shown', bool(ui) and 'AlarmActivity' in focus), ('landscape applied', rot in (1, 3)),
        ('first ring Dismiss visible without scrolling', bool(dismiss0)),
        ('content fits or scrolls', fits or scrollable),
        ('last ring Snooze reachable after scrolling', bool(snooze_end)), ('both ring titles seen', seen_titles == set(TITLES))],
        {'screen': screen, 'fitsWithoutScroll': fits, 'scrollable': scrollable, 'rotation': rot})


m2.M2Probe.sound_background_hardening = sound_background_hardening
m2.M2Probe.hardening_enforced_control = hardening_enforced_control
m2.M2Probe.landscape_two_rings = landscape_two_rings
m2.CASES = ['instrumented', 'vibrate_background', 'sound_foreground_ui', 'sound_background_hardening', 'landscape_two_rings',
            'screen_off_fsi', 'snooze_rering', 'lock_screen_fsi', 'direct_boot', 'hardening_enforced_control']

if __name__ == '__main__':
    m2.main()
