/* 상태 · 시드 데이터 · 시연용 시간 계산.
   실제 계획·회차 계산은 shared 도메인이 한다. 시안은 기기 현지 시각 기준 단순 계산(DST 판정 없음).
   웹 화면의 ‘다음 울림’도 원래는 서버 projection이며, 시안은 같은 함수로 흉내 낸다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const KEY = 'letsalarm-brand-notion-v1';
  const DAY_SHORT = ['월', '화', '수', '목', '금', '토', '일'];
  const DAY_FULL = ['월요일', '화요일', '수요일', '목요일', '금요일', '토요일', '일요일'];
  const ZONES = [
    { id: 'Asia/Seoul', label: '서울', off: 'GMT+9', diff: 0 },
    { id: 'America/Los_Angeles', label: '로스앤젤레스', off: 'GMT−7', diff: -16 },
    { id: 'Asia/Kolkata', label: '콜카타', off: 'GMT+5:30', diff: -3.5 }
  ];
  const SOUNDS = ['새벽 종소리', '맑은 실로폰', '잔잔한 파도', '진동만'];
  const wk = [true, true, true, true, true, false, false];
  const we = [false, false, false, false, false, true, true];
  const all = [true, true, true, true, true, true, true];

  let seq = 0;
  const uid = p => p + Date.now().toString(36).slice(-4) + (seq++).toString(36);

  function alarm(o) {
    return Object.assign({
      id: uid('a'), kind: 'personal', groupId: null, icon: { glyph: 'alarm', color: 'gray' },
      hour: 7, min: 0, days: wk.slice(), name: '', zone: 'Asia/Seoul',
      enabled: true, join: false, sound: SOUNDS[0], vibrate: true, snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      sync: 'synced', rev: 12, applied: 'all', snoozeUsed: 0, snoozedUntil: null, remotePending: false
    }, o);
  }

  function ago(dayOffset, hh, mm) {
    const d = new Date();
    d.setDate(d.getDate() - dayOffset);
    d.setHours(hh, mm, 0, 0);
    if (d.getTime() > Date.now()) d.setDate(d.getDate() - 1);   /* 시연 시각이 이른 새벽이어도 기록은 과거로 */
    return d.getTime();
  }

  const INVITE = {
    id: 'i1', group: '주말 등산 모임', inviter: '태오', members: 6, expires: '3일 후 만료',
    icon: { glyph: 'mountain', color: 'sage' }, cover: 'sage',
    alarms: [
      { name: '토요일 출발', hour: 5, min: 40, days: [false, false, false, false, false, true, false], icon: { glyph: 'run', color: 'sage' } },
      { name: '일요일 정리', hour: 8, min: 0, days: [false, false, false, false, false, false, true], icon: { glyph: 'home', color: 'sand' } }
    ]
  };

  function demoSeed() {
    return {
      account: { name: '나' },
      devices: [
        { id: 'd1', name: 'Pixel 9', type: 'phone', me: true, receive: true, rev: 12, seen: '지금' },
        { id: 'd2', name: 'Galaxy Tab S9', type: 'tablet', receive: true, rev: 11, seen: '2시간 전' },
        { id: 'w1', name: 'Chrome · 웹 관리', type: 'web', seen: '지금' }
      ],
      groups: [
        {
          id: 'g1', name: '스터디 모닝', icon: { glyph: 'book', color: 'sky' }, cover: 'dawn', role: 'member', share: true, created: '9월 2일',
          link: { on: true, expires: '3일' },
          members: [
            { id: 'me', name: '소은', role: 'member', me: true, share: true, joined: 1 },
            { id: 'm1', name: '지민', role: 'owner', share: true, joined: 2, status: { t: 'dismiss', at: '07:31' } },
            { id: 'm2', name: '서연', role: 'admin', share: true, joined: 2, status: { t: 'snooze', n: 1, at: '07:32' } },
            { id: 'm3', name: '하준', role: 'member', share: false, joined: 1 },
            { id: 'm4', name: '도윤', role: 'member', share: true, consent: true, joined: 1, status: { t: 'applied', by: '지민', at: '07:31' } },
            { id: 'm5', name: '유나', role: 'member', share: true, joined: 0, status: null }
          ],
          current: { alarmId: 'a3', updated: '07:34' },
          log: [
            { who: '지민', when: '어제 21:10', text: ['‘스터디 출석 전’ 시간을 ', { b: '07:40 → 07:30' }, '으로 바꿨어요.'], rev: 12, applied: true },
            { who: '서연', when: '10월 15일', text: ['‘복습 알림’을 만들었어요. 참여는 각자 켜요.'], rev: 9, applied: true },
            { who: '지민', when: '9월 2일', text: ['그룹을 만들고 ', { m: '소은' }, '님을 초대했어요.'] }
          ]
        },
        {
          id: 'g2', name: '우리 집', icon: { glyph: 'home', color: 'sand' }, cover: 'sand', role: 'owner', share: false, created: '8월 20일',
          link: { on: false, expires: '1일' },
          members: [
            { id: 'me', name: '소은', role: 'owner', me: true, share: false, joined: 1 },
            { id: 'm6', name: '수아', role: 'member', share: false, joined: 1 },
            { id: 'm7', name: '민재', role: 'admin', share: true, joined: 1, status: null }
          ],
          current: null,
          log: [{ who: '소은', when: '10월 10일', text: ['‘분리수거 날’ 요일을 ', { b: '화·금' }, '으로 정했어요.'], rev: 4, applied: true }]
        }
      ],
      alarms: [
        alarm({ id: 'a1', hour: 6, min: 50, name: '평일 기상', days: wk.slice(), icon: { glyph: 'sunrise', color: 'sand' } }),
        alarm({ id: 'a2', hour: 9, min: 30, name: '주말 늦잠', days: we.slice(), enabled: false, icon: { glyph: 'coffee', color: 'rose' } }),
        alarm({ id: 'a3', kind: 'group', groupId: 'g1', hour: 7, min: 30, name: '스터디 출석 전', days: wk.slice(), join: true, dismissScope: 'group', allowRemoteDismiss: true, icon: { glyph: 'book', color: 'sky' }, applied: 'partial' }),
        alarm({ id: 'a4', kind: 'group', groupId: 'g1', hour: 22, min: 30, name: '복습 알림', days: [true, true, true, true, false, false, true], join: false, icon: { glyph: 'moon', color: 'lilac' }, rev: 9 }),
        alarm({ id: 'a5', kind: 'group', groupId: 'g2', hour: 7, min: 0, name: '분리수거 날', days: [false, true, false, false, true, false, false], join: true, icon: { glyph: 'recycle', color: 'sage' }, rev: 4 }),
        alarm({ id: 'a6', hour: 13, min: 0, name: '약 먹기', days: all.slice(), sync: 'pending', icon: { glyph: 'pill', color: 'rose' }, applied: 'pending' })
      ],
      invites: [JSON.parse(JSON.stringify(INVITE))],
      history: [
        { id: 'h1', ts: ago(0, 6, 52), type: 'dismiss', alarm: '평일 기상', glyph: 'sunrise', source: 'this', scope: 'self' },
        { id: 'h2', ts: ago(0, 7, 31), type: 'applied', alarm: '스터디 출석 전', glyph: 'book', by: '지민', source: 'this' },
        { id: 'h3', ts: ago(1, 6, 50), type: 'snooze', alarm: '평일 기상', glyph: 'sunrise', n: 1, source: 'this', scope: 'self' },
        { id: 'h4', ts: ago(1, 6, 56), type: 'dismiss', alarm: '평일 기상', glyph: 'sunrise', source: 'account', device: 'Galaxy Tab S9', scope: 'self' },
        { id: 'h5', ts: ago(1, 13, 10), type: 'timeout', alarm: '약 먹기', glyph: 'pill', source: 'this' },
        { id: 'h6', ts: ago(2, 7, 30), type: 'unknown', alarm: '스터디 출석 전', glyph: 'book', source: 'account', device: 'Galaxy Tab S9' },
        { id: 'h7', ts: ago(2, 21, 4), type: 'test', alarm: '시험 울림', glyph: 'bell', heard: true, source: 'this' },
        { id: 'h8', ts: ago(4, 6, 51), type: 'dismiss', alarm: '평일 기상', glyph: 'sunrise', source: 'this', scope: 'self' },
        { id: 'h9', ts: ago(5, 7, 33), type: 'dismiss', alarm: '스터디 출석 전', glyph: 'book', source: 'this', scope: 'group' }
      ],
      readiness: { notif: true, exact: true, fsi: true, battery: false, volume: true, dnd: true },
      h12: false, firstSaved: true, lastSync: '07:34'
    };
  }

  function firstSeed() {
    return {
      account: null,
      devices: [{ id: 'd1', name: 'Pixel 9', type: 'phone', me: true, receive: true, rev: 0, seen: '지금' }],
      groups: [], alarms: [], history: [],
      invites: [JSON.parse(JSON.stringify(INVITE))],
      readiness: { notif: false, exact: true, fsi: true, battery: false, volume: true, dnd: true },
      h12: false, firstSaved: false, lastSync: '—', onboarded: false
    };
  }

  let state = null;
  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { state = JSON.parse(raw); if (state && state.alarms) return state; }
    } catch (e) { /* 저장소 차단 시 메모리만 */ }
    state = demoSeed();
    return state;
  }
  function save() { try { localStorage.setItem(KEY, JSON.stringify(state)); } catch (e) { /* 무시 */ } }
  function reset(kind) { state = kind === 'first' ? firstSeed() : demoSeed(); save(); return state; }

  /* ── 시간 ── */
  const dayIdx = d => (d.getDay() + 6) % 7;
  const isActive = a => (a.kind === 'personal' ? a.enabled : a.join);
  function nextRing(a, from = new Date()) {
    if (a.snoozedUntil && a.snoozedUntil > from.getTime()) return new Date(a.snoozedUntil);
    const any = a.days.some(Boolean);
    for (let i = 0; i <= 7; i++) {
      const d = new Date(from);
      d.setDate(d.getDate() + i);
      d.setHours(a.hour, a.min, 0, 0);
      if (d <= from) continue;
      if (!any || a.days[dayIdx(d)]) return d;
    }
    return null;
  }
  function nextThree(a) {
    const out = [];
    let from = new Date();
    for (let i = 0; i < 3; i++) {
      const n = nextRing(Object.assign({}, a, { snoozedUntil: null }), from);
      if (!n) break;
      out.push(n);
      if (!a.days.some(Boolean)) break;
      from = new Date(n.getTime() + 60000);
    }
    return out;
  }
  function upcoming() {
    const list = state.alarms.filter(isActive).map(a => ({ a, at: nextRing(a) })).filter(x => x.at);
    list.sort((x, y) => x.at - y.at);
    return list[0] || null;
  }

  /* ── 표시 형식 ── */
  const pad = n => String(n).padStart(2, '0');
  function timeParts(hh, mm) {
    if (!state.h12) return { main: `${pad(hh)}:${pad(mm)}`, mer: '' };
    return { main: `${hh % 12 === 0 ? 12 : hh % 12}:${pad(mm)}`, mer: hh < 12 ? '오전' : '오후' };
  }
  function fmtTime(hh, mm) { const p = timeParts(hh, mm); return p.mer ? `${p.mer} ${p.main}` : p.main; }
  function fmtTs(ts) { const d = new Date(ts); return fmtTime(d.getHours(), d.getMinutes()); }
  function fmtDate(d) { return `${d.getMonth() + 1}월 ${d.getDate()}일 ${DAY_FULL[dayIdx(d)]}`; }
  function relDay(d) {
    const t0 = new Date(); t0.setHours(0, 0, 0, 0);
    const t1 = new Date(d); t1.setHours(0, 0, 0, 0);
    const diff = Math.round((t1 - t0) / 86400000);
    if (diff === 0) return '오늘';
    if (diff === 1) return '내일';
    if (diff === -1) return '어제';
    return `${d.getMonth() + 1}월 ${d.getDate()}일 (${DAY_SHORT[dayIdx(d)]})`;
  }
  function until(d) {
    const ms = d - Date.now();
    if (ms < 60000) return '1분 이내';
    const m = Math.round(ms / 60000), hh = Math.floor(m / 60), mm = m % 60;
    if (hh >= 24) return `${Math.floor(hh / 24)}일 ${hh % 24}시간 후`;
    return hh ? `${hh}시간 ${mm}분 후` : `${mm}분 후`;
  }
  function daysLabel(days) {
    const n = days.filter(Boolean).length;
    if (n === 7) return '매일';
    if (n === 0) return '한 번';
    if (days.every((v, i) => v === wk[i])) return '주중';
    if (days.every((v, i) => v === we[i])) return '주말';
    return DAY_SHORT.filter((_, i) => days[i]).join('·');
  }
  const zoneOf = id => ZONES.find(z => z.id === id) || ZONES[0];
  const group = id => state.groups.find(g => g.id === id);
  const alarmById = id => state.alarms.find(a => a.id === id);
  function canEditSchedule(a) {
    if (a.kind === 'personal') return true;
    const g = group(a.groupId);
    return !!g && (g.role === 'owner' || g.role === 'admin');
  }
  const ROLE = { owner: 'Owner', admin: 'Admin', member: 'Member' };
  const ROLE_DESC = {
    owner: '일정·멤버·역할 관리. 소유권 이전은 상대가 동의해야 해요',
    admin: '그룹 알람 작성·수정·삭제',
    member: '알람 참여와 내 설정만'
  };
  const SCOPE = { self: '내 기기만', group: '그룹 전체(동의한 멤버)' };

  LA.store = {
    get s() { return state; }, load, save, reset, alarm, uid,
    DAY_SHORT, DAY_FULL, ZONES, SOUNDS, wk, we, all, ROLE, ROLE_DESC, SCOPE,
    isActive, nextRing, nextThree, upcoming, timeParts, fmtTime, fmtTs, fmtDate, relDay, until, daysLabel,
    zoneOf, group, alarmById, canEditSchedule, dayIdx, pad
  };
})(window.LA);
