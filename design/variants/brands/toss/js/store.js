/* 상태 · 시드 · 시연용 계산(다음 울림, 남은 시간, 문구).
   실제 계획·회차 계산은 shared 모듈이 한다. 여기서는 시안 표시용 단순 계산(DST 판정 없음). */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const KEY = 'letsalarm-brand-toss-v1';
  const WD = ['일', '월', '화', '수', '목', '금', '토'];
  const WD_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  const DAY_ORDER = [1, 2, 3, 4, 5, 6, 0]; // 요일 선택은 월요일부터
  const AV = ['#2F7D5F', '#9A5B13', '#4F5FB0', '#A3445C', '#5B6B2E', '#6A4FA0', '#286F86'];

  const MIN = 60000, HOUR = 60 * MIN, DAY = 24 * HOUR;

  function dayAt(offsetDays, h, m) {
    const d = new Date();
    d.setHours(h, m, 0, 0);
    d.setDate(d.getDate() + offsetDays);
    return d.getTime();
  }

  function demo() {
    return {
      v: 1,
      signedIn: true,
      displayName: '하늘',
      h12: false,
      online: true,
      lock: false,
      perms: { exact: true, notif: true, fullScreen: false, volume: true, battery: false },
      devices: [
        { id: 'd1', name: '이 기기 · Galaxy S24', kind: 'phone', receive: true, rev: 12, last: '방금' },
        { id: 'd2', name: 'Galaxy Tab S9', kind: 'phone', receive: false, rev: 11, last: '어제 22:10' },
        { id: 'd3', name: 'Chrome · 웹', kind: 'web', receive: false, rev: null, last: '오늘 08:12' }
      ],
      alarms: [
        { id: 'a1', kind: 'personal', h: 7, m: 0, days: [1, 2, 3, 4, 5], name: '출근', enabled: true, sound: '새벽 종소리', vibrate: true, snoozeMin: 5, snoozeUsed: 0, snoozedUntil: null, sync: 'synced' },
        { id: 'a2', kind: 'personal', h: 9, m: 30, days: [0, 6], name: '주말 늦잠 끝', enabled: false, sound: '새소리', vibrate: true, snoozeMin: 10, snoozeUsed: 0, snoozedUntil: null, sync: 'synced' },
        { id: 'a3', kind: 'group', groupId: 'g1', h: 6, m: 30, days: [1, 3, 5], name: '한강 러닝', joined: true, sound: '경쾌한 벨', vibrate: true, snoozeMin: 5, snoozeUsed: 0, snoozedUntil: null,
          dismissScope: 'self', snoozeScope: 'group', allowRemoteDismiss: false, allowRemoteSnooze: true, sync: 'synced', rev: 12, remoteUnverified: false },
        { id: 'a5', kind: 'group', groupId: 'g1', h: 7, m: 0, days: [6], name: '토요일 장거리', joined: true, sound: '경쾌한 벨', vibrate: true, snoozeMin: 5, snoozeUsed: 0, snoozedUntil: null,
          dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false, sync: 'synced', rev: 4, remoteUnverified: false },
        { id: 'a4', kind: 'group', groupId: 'g2', h: 7, m: 20, days: [0, 1, 2, 3, 4, 5, 6], name: '다 같이 아침', joined: false, sound: '새벽 종소리', vibrate: true, snoozeMin: 5, snoozeUsed: 0, snoozedUntil: null,
          dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false, sync: 'synced', rev: 7, remoteUnverified: false }
      ],
      groups: [
        { id: 'g1', name: '아침 러닝 크루', av: AV[0], role: 'admin', shareMine: true, updated: '06:36',
          members: [
            { id: 'me', name: '하늘', me: true, role: 'admin', share: true },
            { id: 'm1', name: '민준', role: 'owner', share: true, allowRemote: true },
            { id: 'm2', name: '서연', role: 'member', share: true, allowRemote: true },
            { id: 'm3', name: '도윤', role: 'member', share: false },
            { id: 'm4', name: '하린', role: 'member', share: false }
          ],
          occ: { alarmId: 'a3', label: '오늘 06:30' },
          responses: { m1: { type: 'dismiss', at: '06:31' }, m2: { type: 'snooze', count: 1, at: '06:35' } } },
        { id: 'g2', name: '우리 집', av: AV[1], role: 'member', shareMine: false, updated: '07:25',
          members: [
            { id: 'me', name: '하늘', me: true, role: 'member', share: false },
            { id: 'f1', name: '엄마', role: 'owner', share: true },
            { id: 'f2', name: '아빠', role: 'admin', share: false },
            { id: 'f3', name: '동생', role: 'member', share: true }
          ],
          occ: { alarmId: 'a4', label: '오늘 07:20' },
          responses: { f1: { type: 'dismiss', at: '07:21' }, f3: { type: 'applied', by: '엄마', at: '07:24' } } }
      ],
      invites: [{ id: 'i1', groupName: '스터디 모닝콜', inviter: '지우', members: 3, av: AV[2],
        alarms: [{ id: 'x1', h: 6, m: 50, days: [1, 2, 3, 4, 5], name: '도서관 오픈런' }, { id: 'x2', h: 8, m: 0, days: [0, 6], name: '주말 스터디' }] }],
      history: [
        { id: 'h1', ts: dayAt(-1, 7, 6), name: '토요일 장거리', kind: 'group', type: 'dismiss', scope: 'self', source: '이 기기' },
        { id: 'h2', ts: dayAt(-1, 7, 0), name: '토요일 장거리', kind: 'group', type: 'snooze', n: 1, scope: 'self', source: '이 기기' },
        { id: 'h3', ts: dayAt(-2, 7, 1), name: '출근', kind: 'personal', type: 'dismiss', scope: 'self', source: '이 기기' },
        { id: 'h4', ts: dayAt(-2, 6, 33), name: '한강 러닝', kind: 'group', type: 'applied', by: '민준', source: '이 기기' },
        { id: 'h5', ts: dayAt(-3, 7, 10), name: '출근', kind: 'personal', type: 'timeout', source: '이 기기' },
        { id: 'h6', ts: dayAt(-4, 7, 0), name: '출근', kind: 'personal', type: 'unknown', source: 'Galaxy Tab S9' },
        { id: 'h7', ts: dayAt(-4, 6, 32), name: '한강 러닝', kind: 'group', type: 'dismiss', scope: 'group', source: '이 기기' },
        { id: 'h8', ts: dayAt(-5, 21, 4), name: '시험 울림', kind: 'personal', type: 'test', heard: true, source: '이 기기' }
      ]
    };
  }

  function first() {
    const s = demo();
    s.signedIn = false;
    s.alarms = [];
    s.groups = [];
    s.history = [];
    s.devices = s.devices.slice(0, 1);
    s.perms = { exact: true, notif: false, fullScreen: false, volume: true, battery: false };
    return s;
  }

  let state = load() || demo();
  function load() {
    try { const raw = localStorage.getItem(KEY); if (!raw) return null; const s = JSON.parse(raw); return s && s.v === 1 ? s : null; } catch (e) { return null; }
  }
  function save() { try { localStorage.setItem(KEY, JSON.stringify(state)); } catch (e) { /* file:// 등 */ } }
  function reset(kind) { state = kind === 'first' ? first() : demo(); save(); return state; }

  /* ── 계산 ── */
  const isActive = a => a.kind === 'personal' ? a.enabled : a.joined;

  function nextRing(a, now = Date.now()) {
    if (a.snoozedUntil && a.snoozedUntil > now) return a.snoozedUntil;
    for (let off = 0; off <= 7; off++) {
      const d = new Date(now);
      d.setHours(a.h, a.m, 0, 0);
      d.setDate(d.getDate() + off);
      if (d.getTime() <= now) continue;
      if (!a.days.length || a.days.includes(d.getDay())) return d.getTime();
    }
    return null;
  }

  function upcoming(now = Date.now()) {
    return state.alarms.filter(isActive)
      .map(a => ({ a, t: nextRing(a, now) }))
      .filter(x => x.t)
      .sort((x, y) => x.t - y.t);
  }

  function pad(n) { return String(n).padStart(2, '0'); }
  function hm(h, m) {
    if (!state.h12) return pad(h) + ':' + pad(m);
    const hh = h % 12 === 0 ? 12 : h % 12;
    return hh + ':' + pad(m);
  }
  function ampm(h) { return h < 12 ? '오전' : '오후'; }
  function spoken(h, m) { // 오전 7시 30분
    const hh = h % 12 === 0 ? 12 : h % 12;
    return ampm(h) + ' ' + hh + '시' + (m ? ' ' + m + '분' : '');
  }
  function timeLabel(h, m) { return state.h12 ? ampm(h) + ' ' + hm(h, m) : hm(h, m); }

  function daysLabel(days) {
    const s = [...days].sort();
    if (!s.length) return '한 번만';
    if (s.length === 7) return '매일';
    if (s.join() === '1,2,3,4,5') return '평일';
    if (s.join() === '0,6') return '주말';
    return DAY_ORDER.filter(d => s.includes(d)).map(d => WD[d]).join('·');
  }

  function remain(t, now = Date.now()) {
    const diff = Math.max(0, t - now);
    const d = Math.floor(diff / DAY), hh = Math.floor((diff % DAY) / HOUR), mm = Math.floor((diff % HOUR) / MIN);
    if (diff < MIN) return '1분 안에';
    if (d) return d + '일 ' + hh + '시간 뒤';
    if (hh) return hh + '시간 ' + mm + '분 뒤';
    return mm + '분 뒤';
  }

  function whenLabel(t, now = Date.now()) {
    const a = new Date(now), b = new Date(t);
    const da = new Date(a.getFullYear(), a.getMonth(), a.getDate());
    const db = new Date(b.getFullYear(), b.getMonth(), b.getDate());
    const diff = Math.round((db - da) / DAY);
    const word = diff === 0 ? '오늘' : diff === 1 ? '내일' : diff === 2 ? '모레' : WD_FULL[b.getDay()];
    return word;
  }

  function dateHead(ts, now = Date.now()) {
    const b = new Date(ts);
    const diff = Math.round((new Date(b.getFullYear(), b.getMonth(), b.getDate()) - new Date(new Date(now).setHours(0, 0, 0, 0))) / DAY);
    const base = (b.getMonth() + 1) + '월 ' + b.getDate() + '일 ' + WD_FULL[b.getDay()];
    return diff === 0 ? '오늘 · ' + base : diff === -1 ? '어제 · ' + base : base;
  }

  function mmss(ms) {
    const s = Math.max(0, Math.ceil(ms / 1000));
    return Math.floor(s / 60) + ':' + pad(s % 60);
  }

  const alarm = id => state.alarms.find(a => a.id === id);
  const group = id => state.groups.find(g => g.id === id);
  const SCOPE = { self: '내 기기만', group: '그룹 전체(동의한 멤버)' };
  const uid = p => p + Math.random().toString(36).slice(2, 8);

  LA.store = {
    get s() { return state; },
    save, reset, isActive, nextRing, upcoming, hm, ampm, spoken, timeLabel, daysLabel, remain, whenLabel, dateHead, mmss, pad,
    alarm, group, uid, WD, WD_FULL, DAY_ORDER, AV, SCOPE, MIN
  };
})(window.LA);
