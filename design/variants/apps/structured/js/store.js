/* store.js — 시드 데이터·상태·저장·시연 시계·시간 계산(시안용 단순 계산, DST 판정 없음. 실제 계획은 shared가 한다). */
(function () {
  'use strict';
  const LA = window.LA;
  const KEY = 'letsalarm-app-structured-v1';

  /* 시연 날짜: 2026-10-20(화) 고정 — 스크린샷 재현성. 주간 스트립은 10/18(일)~10/24(토) */
  const TODAY = { y: 2026, mo: 10, d: 20, wd: 2 };
  const WEEK = Array.from({ length: 7 }, (_, i) => ({ d: 18 + i, wd: i, key: '2026-10-' + String(18 + i).padStart(2, '0') }));
  const WD = ['일', '월', '화', '수', '목', '금', '토'];
  const WDF = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  const todayKey = '2026-10-20';

  function demo() {
    return {
      v: 1,
      signedIn: true,
      me: { name: '지우' },
      alarms: [
        { id: 'g-study', kind: 'group', gid: 'g1', name: '새벽 공부 시작', hm: '05:50', days: [1, 2, 3, 4, 5], joined: true, icon: 'book', snooze: 5, sound: '새벽 종', vib: true, dScope: 'self', sScope: 'self', allowD: true, allowS: false },
        { id: 'p-water', kind: 'personal', name: '물 한 잔', hm: '06:00', days: [0, 1, 2, 3, 4, 5, 6], on: true, icon: 'drop', snooze: 5, sound: '맑은 종', vib: true },
        { id: 'g-run', kind: 'group', gid: 'g2', name: '아침 러닝', hm: '06:30', days: [2, 4, 6], joined: true, icon: 'run', snooze: 5, sound: '경쾌한 박자', vib: true, dScope: 'group', sScope: 'self', allowD: true, allowS: false },
        { id: 'g-stretch', kind: 'group', gid: 'g2', name: '스트레칭', hm: '06:50', days: [2, 4, 6], joined: false, icon: 'stretch', snooze: 5, sound: '맑은 종', vib: true, dScope: 'self', sScope: 'self', allowD: false, allowS: false },
        { id: 'p-work', kind: 'personal', name: '출근 준비', hm: '07:10', days: [1, 2, 3, 4, 5], on: true, icon: 'bag', snooze: 10, sound: '경쾌한 박자', vib: true },
        { id: 'p-nap', kind: 'personal', name: '낮잠 깨우기', hm: '13:20', days: [0, 1, 2, 3, 4, 5, 6], on: false, icon: 'cup', snooze: 5, sound: '맑은 종', vib: false },
        { id: 'p-bed', kind: 'personal', name: '잘 준비', hm: '22:30', days: [0, 1, 2, 3, 4, 5, 6], on: true, icon: 'moon', snooze: 5, sound: '저녁 바람', vib: false },
        { id: 'g-mock', kind: 'group', gid: 'g1', name: '주말 모의고사', hm: '08:00', days: [6], joined: true, icon: 'book', snooze: 5, sound: '새벽 종', vib: true, dScope: 'self', sScope: 'self', allowD: false, allowS: false, tz: 'America/Los_Angeles', tzNote: 'LA 기준 · 내 시간 일 00:00' },
      ],
      groups: [
        { id: 'g1', name: '새벽 스터디', hue: 'iris', role: 'Admin', myShare: true,
          members: [{ id: 'm-he', name: '하은', role: 'Owner', share: true, c: 1 }, { id: 'm-jh', name: '지후', role: 'Member', share: true, c: 2 }, { id: 'me', name: '지우', role: 'Admin', me: true, c: 0 }, { id: 'm-sa', name: '수아', role: 'Member', share: false, c: 3 }] },
        { id: 'g2', name: '아침 러닝 크루', hue: 'iris', role: 'Member', myShare: false,
          members: [{ id: 'm-mj', name: '민지', role: 'Owner', share: true, c: 4 }, { id: 'm-jn', name: '준호', role: 'Admin', share: true, c: 5 }, { id: 'me', name: '지우', role: 'Member', me: true, c: 0 }, { id: 'm-sy', name: '서연', role: 'Member', share: false, c: 3 }, { id: 'm-dy', name: '도윤', role: 'Member', share: true, c: 2 }] },
      ],
      /* 내 회차 결과(이 기기 기준) */
      occ: {
        'g-study@2026-10-20': { res: 'dismiss', at: '05:56', snoozes: [['05:50', '05:55']], scope: 'self' },
        'p-water@2026-10-20': { res: 'dismiss', at: '06:01', snoozes: [], scope: 'self' },
      },
      /* 그룹 회차 응답(공개 멤버 것만 서버가 내려준다는 가정) */
      lanes: {
        'g-study@2026-10-20': { 'm-he': { res: 'dismiss', at: '05:51', snoozes: [] }, 'm-jh': { res: 'dismiss', at: '05:57', snoozes: [['05:50', '05:55']] } },
        'g-run@2026-10-20': {},
      },
      history: [
        { id: 'h1', date: '2026-10-20', hm: '06:01', aid: 'p-water', name: '물 한 잔', kind: 'personal', res: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h2', date: '2026-10-20', hm: '05:56', aid: 'g-study', name: '새벽 공부 시작', kind: 'group', res: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h3', date: '2026-10-20', hm: '05:50', aid: 'g-study', name: '새벽 공부 시작', kind: 'group', res: 'snooze', scope: 'self', src: 'device', n: 1 },
        { id: 'h4', date: '2026-10-19', hm: '22:31', aid: 'p-bed', name: '잘 준비', kind: 'personal', res: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h5', date: '2026-10-19', hm: '21:10', aid: null, name: '시험 울림', kind: 'test', res: 'test', scope: 'self', src: 'device', heard: true },
        { id: 'h6', date: '2026-10-19', hm: '07:20', aid: 'p-work', name: '출근 준비', kind: 'personal', res: 'timeout', scope: 'self', src: 'device' },
        { id: 'h7', date: '2026-10-19', hm: '06:00', aid: 'p-water', name: '물 한 잔', kind: 'personal', res: 'unknown', scope: 'self', src: 'account' },
        { id: 'h8', date: '2026-10-19', hm: '05:51', aid: 'g-study', name: '새벽 공부 시작', kind: 'group', res: 'groupApplied', scope: 'group', src: 'device', from: '하은' },
        { id: 'h9', date: '2026-10-18', hm: '22:34', aid: 'p-bed', name: '잘 준비', kind: 'personal', res: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h10', date: '2026-10-18', hm: '06:05', aid: 'p-water', name: '물 한 잔', kind: 'personal', res: 'snooze', scope: 'self', src: 'device', n: 1 },
        { id: 'h11', date: '2026-10-18', hm: '06:00', aid: 'p-water', name: '물 한 잔', kind: 'personal', res: 'dismiss', scope: 'self', src: 'device' },
      ],
      invites: [{ id: 'inv1', gname: '주말 등산 모임', from: '은솔', members: 6, alarms: [{ name: '산행 출발', hm: '05:30', days: [6] }, { name: '정상 도착', hm: '09:00', days: [6] }, { name: '하산 시작', hm: '13:30', days: [6] }] }],
      ready: { exact: true, notif: true, full: false, volume: true, battery: false, dnd: true },
      devices: [
        { id: 'd1', name: 'Galaxy S24+', me: true, recv: true, rev: 'r42', seen: '지금' },
        { id: 'd2', name: 'Galaxy Tab A9', recv: true, rev: 'r41', seen: '어제 23:10' },
      ],
      dismissedPromo: false,
    };
  }
  function first() {
    const d = demo();
    return Object.assign(d, { signedIn: false, alarms: [], groups: [], occ: {}, lanes: {}, history: [], devices: [{ id: 'd1', name: 'Galaxy S24+', me: true, recv: true, rev: '—', seen: '지금' }], firstRun: true });
  }

  function load() {
    try { const s = JSON.parse(localStorage.getItem(KEY)); if (s && s.v === 1) return s; } catch (e) { /* 무시 */ }
    return demo();
  }
  LA.S = load();
  LA.commit = function () { try { localStorage.setItem(KEY, JSON.stringify(LA.S)); } catch (e) { /* 저장 불가 */ } };
  LA.reset = function (kind) { LA.S = kind === 'first' ? first() : demo(); LA.commit(); };

  /* ── 시연 시계: 10/20 06:05에서 시작해 실제 시간으로 흐른다. 스누즈·울림 중에는 ×20 ── */
  const clock = { base: 6 * 60 + 5, t0: performance.now(), speed: 1 };
  LA.now = () => clock.base + ((performance.now() - clock.t0) / 60000) * clock.speed;
  LA.setClock = (m) => { clock.base = m; clock.t0 = performance.now(); };
  LA.setSpeed = (k) => { clock.base = LA.now(); clock.t0 = performance.now(); clock.speed = k; };
  LA.speed = () => clock.speed;

  /* ── 시간 도우미 ── */
  const pad = (n) => String(n).padStart(2, '0');
  LA.pad = pad;
  LA.hm2m = (hm) => { const [a, b] = hm.split(':').map(Number); return a * 60 + b; };
  LA.m2hm = (m) => { m = ((Math.floor(m) % 1440) + 1440) % 1440; return pad(Math.floor(m / 60)) + ':' + pad(m % 60); };
  LA.dur = (min) => {
    min = Math.max(0, Math.round(min));
    const hh = Math.floor(min / 60), mm = min % 60;
    if (!hh) return mm + '분';
    return hh + '시간' + (mm ? ' ' + mm + '분' : '');
  };
  LA.ampm = (hm) => { const m = LA.hm2m(hm), H = Math.floor(m / 60); return (H < 12 ? '오전 ' : '오후 ') + ((H % 12) || 12) + '시' + (m % 60 ? ' ' + (m % 60) + '분' : ''); };
  LA.days = (d) => {
    const s = [...d].sort().join('');
    if (s === '0123456') return '매일';
    if (s === '12345') return '평일';
    if (s === '06') return '주말';
    if (!d.length) return '한 번';
    return [...d].sort().map((i) => WD[i]).join('·');
  };
  Object.assign(LA, { TODAY, WEEK, WD, WDF, todayKey });

  LA.active = (a) => (a.kind === 'group' ? !!a.joined : !!a.on);
  LA.group = (gid) => LA.S.groups.find((g) => g.id === gid);
  LA.alarm = (id) => LA.S.alarms.find((a) => a.id === id);
  LA.alarmsOn = (wd) => LA.S.alarms.filter((a) => a.days.includes(wd)).sort((x, y) => LA.hm2m(x.hm) - LA.hm2m(y.hm));
  LA.occ = (aid, dk) => LA.S.occ[aid + '@' + (dk || todayKey)];

  /** 다음 울림(오늘 남은 것 → 이후 요일). 이미 끝난 오늘 회차는 건너뛴다 */
  LA.next = function () {
    const now = LA.now();
    for (let off = 0; off < 8; off++) {
      const wd = (TODAY.wd + off) % 7;
      const list = LA.alarmsOn(wd).filter(LA.active);
      for (const a of list) {
        let m = LA.hm2m(a.hm), snoozed = false;
        if (off === 0) {
          const o = LA.occ(a.id);
          if (o && o.res === 'snoozed') { m = LA.hm2m(o.until); snoozed = true; }
          else if (o) continue;
          else if (m < now - 0.01) continue;
        }
        return { a, off, m, snoozed, inMin: off * 1440 + m - now };
      }
    }
    return null;
  };
  /** 편집 미리보기용 다음 3회 */
  LA.nextThree = function (a) {
    const out = [], now = LA.now();
    for (let off = 0; off < 14 && out.length < 3; off++) {
      const wd = (TODAY.wd + off) % 7;
      if (!a.days.includes(wd)) continue;
      const m = LA.hm2m(a.hm);
      if (off === 0 && m <= now) continue;
      const d = 20 + off;
      out.push({ label: off === 0 ? '오늘' : off === 1 ? '내일' : (d > 31 ? d - 31 : d) + '일', wd: WD[wd], hm: a.hm });
    }
    return out;
  };
  LA.skyOf = (m) => (m < 4 * 60 || m >= 21 * 60 ? 'night' : m < 8 * 60 ? 'dawn' : m < 17 * 60 ? 'day' : 'dusk');
  LA.uid = () => Math.random().toString(36).slice(2, 8);
})();
