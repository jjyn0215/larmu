/* store.js — 시드·상태·저장·선택자·동작. 그룹 응답은 ‘서버 projection’처럼 공개 멤버 것만 보관한다.
   비공개 멤버의 응답 데이터는 이 시안의 어떤 상태에도 존재하지 않는다(그래서 위젯·목록·모션 어디서도 새지 않는다). */
'use strict';
(function () {
  const KEY = 'letsalarm-app-locket-v1';
  const DEMO = { SNOOZE_MS: 15000, AUTO_END_MS: 30000, SPEED: 20 }; // 시연 가속 ×20: 스누즈 5분=15초, 자동 종료 10분=30초
  LA.DEMO = DEMO;

  function at(dayOffset, h, m) {
    const n = new Date();
    return new Date(n.getFullYear(), n.getMonth(), n.getDate() + dayOffset, h, m, 0, 0).getTime();
  }
  /* 가장 최근에 지난 06:30(오늘 또는 어제) */
  function lastStudy() {
    const t = at(0, 6, 30);
    return t <= Date.now() ? t : at(-1, 6, 30);
  }

  function seed(opts = {}) {
    const study = lastStudy();
    const s = {
      v: 1,
      signedIn: opts.first ? false : true,
      onboarded: !opts.first,
      meId: 'me',
      people: {
        me: { id: 'me', name: '지우', tone: 'peach' },
        minji: { id: 'minji', name: '민지', tone: 'rose', share: true },
        junho: { id: 'junho', name: '준호', tone: 'sky', share: true },
        seoyeon: { id: 'seoyeon', name: '서연', tone: 'lilac', share: false },
        doyun: { id: 'doyun', name: '도윤', tone: 'mint', share: false },
        mom: { id: 'mom', name: '엄마', tone: 'butter', share: true },
        dad: { id: 'dad', name: '아빠', tone: 'sand', share: false },
        hayun: { id: 'hayun', name: '하윤', tone: 'clay', share: true },
        taeo: { id: 'taeo', name: '태오', tone: 'sky', share: false },
        rina: { id: 'rina', name: '리나', tone: 'mint', share: true }
      },
      groups: [
        { id: 'g-study', name: '새벽 스터디', role: 'admin', owner: 'minji', members: ['minji', 'junho', 'me', 'seoyeon', 'doyun'], share: false, sky: 'dawn' },
        { id: 'g-home', name: '우리 집', role: 'member', owner: 'mom', members: ['mom', 'dad', 'me'], share: false, sky: 'meadow' }
      ],
      invites: [
        { id: 'inv-run', from: 'hayun', group: { id: 'g-run', name: '주말 러닝', role: 'member', owner: 'hayun', members: ['hayun', 'taeo', 'rina'], share: false, sky: 'sea' },
          alarms: [
            { id: 'a-run1', kind: 'group', groupId: 'g-run', h: 6, m: 50, days: [6], name: '토요일 한강 러닝', sky: 'sea' },
            { id: 'a-run2', kind: 'group', groupId: 'g-run', h: 7, m: 20, days: [0], name: '일요일 회복 러닝', sky: 'meadow' }
          ] }
      ],
      alarms: [
        { id: 'a-study', kind: 'group', groupId: 'g-study', h: 6, m: 30, days: [1, 2, 3, 4, 5, 6], name: '모닝 공부 시작', sky: 'dawn', joined: true },
        { id: 'a-work', kind: 'personal', h: 7, m: 10, days: [1, 2, 3, 4, 5], name: '출근 준비', sky: 'ember', enabled: true },
        { id: 'a-exam', kind: 'group', groupId: 'g-study', h: 8, m: 0, days: [0], name: '주말 모의고사', sky: 'mist', joined: true, allowDismiss: true, dismissScope: 'group', remote: 'unconfirmed' },
        { id: 'a-home', kind: 'group', groupId: 'g-home', h: 8, m: 30, days: [0, 6], name: '주말 아침 식사', sky: 'meadow', joined: false },
        { id: 'a-gym', kind: 'personal', h: 19, m: 0, days: [1, 3, 5], name: '저녁 운동', sky: 'sea', enabled: false, sync: 'pending' }
      ],
      occ: {
        'a-study': { at: study, mine: { kind: 'dismiss', at: study + 60000, scope: 'self' },
          pub: { minji: { kind: 'dismiss', at: study + 120000 }, junho: { kind: 'snooze', at: study + 30000 } }, updated: study + 180000 }
      },
      history: [
        { id: 'h1', alarmId: 'a-study', name: '모닝 공부 시작', groupId: 'g-study', at: study + 60000, result: 'dismiss', source: 'device', scope: 'self', snoozes: 0 },
        { id: 'h2', alarmId: 'a-work', name: '출근 준비', at: at(-1, 7, 10) + 600000, result: 'dismiss', source: 'device', scope: 'self', snoozes: 2 },
        { id: 'h3', alarmId: 'a-study', name: '모닝 공부 시작', groupId: 'g-study', at: at(-1, 6, 40), result: 'timeout', source: 'device', snoozes: 0 },
        { id: 'h4', alarmId: 'a-exam', name: '주말 모의고사', groupId: 'g-study', at: at(-2, 8, 1), result: 'group', source: 'device', snoozes: 0 },
        { id: 'h5', alarmId: 'a-study', name: '모닝 공부 시작', groupId: 'g-study', at: at(-3, 6, 30), result: 'unknown', source: 'account', snoozes: 0 },
        { id: 'h6', alarmId: 'a-work', name: '출근 준비', at: at(-3, 7, 14), result: 'snooze', source: 'account', scope: 'self', snoozes: 1, note: '태블릿' },
        { id: 'h7', alarmId: null, name: '1분 시험 울림', at: at(-3, 21, 10), result: 'test', source: 'device', heard: true }
      ],
      widget: { groupId: 'g-study', showName: true, initials: true, showResponses: true, frame: 'sunrise' },
      devices: [
        { id: 'd-phone', name: '이 휴대폰', kind: 'phone', on: true, rev: 14, seen: '지금' },
        { id: 'd-tab', name: '거실 태블릿', kind: 'tablet', on: true, rev: 14, seen: '2시간 전' }
      ],
      ready: { exact: true, notif: true, fsi: false, volume: true, battery: false, dnd: true }
    };
    if (opts.first) {
      // 첫 실행: 로그인 없음 → 개인 알람 1개만, 그룹·초대·기록 없음
      s.groups = []; s.occ = {}; s.history = []; // 초대 링크(inv-run)는 ‘링크로 연 상태’ 시연용으로 남김
      s.alarms = [{ id: 'a-work', kind: 'personal', h: 7, m: 10, days: [1, 2, 3, 4, 5], name: '출근 준비', sky: 'ember', enabled: true }];
      s.devices = [s.devices[0]];
    }
    s.alarms.forEach(normalize);
    return s;
  }
  function normalize(a) {
    if (a.kind === 'group') {
      if (a.joined == null) a.joined = false;
      a.allowDismiss = !!a.allowDismiss; a.allowSnooze = !!a.allowSnooze;
      a.dismissScope = a.dismissScope || 'self'; a.snoozeScope = a.snoozeScope || 'self';
    } else if (a.enabled == null) a.enabled = true;
    a.snoozeMin = a.snoozeMin || 5;
    if (a.sound == null) a.sound = true;
    if (a.vibrate == null) a.vibrate = true;
    a.sky = a.sky || 'dawn';
    return a;
  }

  let state = load() || seed();
  const listeners = new Set();
  function load() {
    try { const raw = localStorage.getItem(KEY); if (!raw) return null; const s = JSON.parse(raw); return s && s.v === 1 ? s : null; } catch (e) { return null; }
  }
  function save() { try { localStorage.setItem(KEY, JSON.stringify(state)); } catch (e) { /* 저장 불가 환경: 메모리만 */ } }
  function emit(what) { save(); listeners.forEach((fn) => fn(what)); }

  const S = (LA.store = {
    get state() { return state; },
    on(fn) { listeners.add(fn); return () => listeners.delete(fn); },
    reset(first) { state = seed({ first }); emit('reset'); },
    me: () => state.people[state.meId],
    person: (id) => state.people[id],
    group: (id) => state.groups.find((g) => g.id === id),
    alarm: (id) => state.alarms.find((a) => a.id === id),
    members: (g) => (g ? g.members.map((id) => state.people[id]).filter(Boolean) : []),
    active: (a) => (a.kind === 'group' ? !!a.joined : !!a.enabled),
    canGroup: () => state.signedIn,

    /* 오늘 탭 카드 순서: 켜진 알람(다음 울림 순) → 꺼진 알람 */
    ordered(filter) {
      const now = new Date();
      let list = state.alarms.slice();
      if (filter === 'personal') list = list.filter((a) => a.kind === 'personal');
      else if (filter && filter.startsWith('g-')) list = list.filter((a) => a.groupId === filter);
      const key = (a) => { const d = LA.nextOcc(a, now); return (S.active(a) ? 0 : 1e15) + (d ? d.getTime() : 9e14); };
      return list.sort((x, y) => key(x) - key(y));
    },
    next() { return S.ordered().find((a) => S.active(a)) || null; },

    /* 그룹 회차 응답 projection(나에게 보이는 것) */
    responses(a) {
      if (!a || a.kind !== 'group') return [];
      const g = S.group(a.groupId);
      const o = state.occ[a.id];
      const ring = state.ring && state.ring.alarmId === a.id ? state.ring : null;
      return S.members(g).map((p) => {
        if (p.id === state.meId) {
          let st = 'none';
          if (ring) st = ring.phase === 'snoozed' ? 'snooze' : 'ringing';
          else if (o && o.mine) st = o.mine.kind === 'timeout' ? 'none' : o.mine.kind;
          return { p, st, at: o && o.mine ? o.mine.at : null, me: true, timeout: !!(o && o.mine && o.mine.kind === 'timeout') };
        }
        if (!p.share) return { p, st: 'private', at: null };     // 공개 OFF → 상태·시각 없음
        const r = o && o.pub && o.pub[p.id];
        return { p, st: r ? r.kind : 'none', at: r ? r.at : null };
      });
    },
    summary(a) {
      const rs = S.responses(a);
      const others = rs.filter((r) => !r.me);
      const pub = others.filter((r) => r.st !== 'private');
      return {
        pubTotal: pub.length,
        pubResponded: pub.filter((r) => r.st === 'dismiss' || r.st === 'snooze' || r.st === 'group').length,
        privateCount: others.length - pub.length,
        occ: state.occ[a.id] || null
      };
    },

    /* ── 동작 ── */
    patch(fn, what) { fn(state); emit(what || 'patch'); },
    toggleActive(id) {
      const a = S.alarm(id); if (!a) return;
      if (a.kind === 'group') a.joined = !a.joined; else a.enabled = !a.enabled;
      emit('alarm');
      return S.active(a);
    },
    saveAlarm(d) {
      const ex = S.alarm(d.id);
      if (ex) Object.assign(ex, d);
      else state.alarms.push(normalize(Object.assign({ id: LA.uid('a') }, d)));
      emit('alarm');
      return S.alarm(d.id) || state.alarms[state.alarms.length - 1];
    },
    deleteAlarm(id) { state.alarms = state.alarms.filter((a) => a.id !== id); delete state.occ[id]; emit('alarm'); },
    setShare(gid, on) {
      const g = S.group(gid); if (!g) return;
      g.share = !!on; state.people[state.meId].share = state.groups.some((x) => x.share);
      emit('share');
    },
    signIn() { state.signedIn = true; state.onboarded = true; emit('auth'); },
    signOut() {
      // 본인이 실행한 로그아웃: 계정 예약은 로컬에서 즉시 제거(그룹 알람 숨김), 로컬 개인 알람은 유지
      state.signedIn = false;
      state.alarms = state.alarms.filter((a) => a.kind === 'personal');
      state.groups = []; state.invites = []; state.occ = {}; state.ring = null;
      emit('auth');
    },
    acceptInvite(invId, displayName) {
      const inv = state.invites.find((i) => i.id === invId); if (!inv) return null;
      const g = JSON.parse(JSON.stringify(inv.group));
      g.members = g.members.concat(state.meId);
      g.share = false;
      state.groups.push(g);
      inv.alarms.forEach((a) => state.alarms.push(normalize(Object.assign({}, a, { joined: false }))));
      state.invites = state.invites.filter((i) => i.id !== invId);
      if (displayName) state.people[state.meId].name = displayName;
      emit('join');
      return g;
    },
    leaveGroup(gid) {
      state.groups = state.groups.filter((g) => g.id !== gid);
      state.alarms = state.alarms.filter((a) => a.groupId !== gid);
      emit('leave');
    },
    addHistory(e) { state.history.unshift(Object.assign({ id: LA.uid('h') }, e)); },

    /* ── 울림(시연) ── */
    startRing(id) {
      const a = S.alarm(id); if (!a) return;
      const now = Date.now();
      state.ring = { alarmId: id, phase: 'ringing', startedAt: now, endsAt: now + DEMO.AUTO_END_MS, snoozes: (state.ring && state.ring.alarmId === id ? state.ring.snoozes : 0), snoozeUntil: 0 };
      if (a.kind === 'group' && (!state.occ[id] || !state.ring.snoozes)) {
        state.occ[id] = { at: now, mine: null, pub: {}, updated: now };
      }
      emit('ring');
    },
    dismiss(scope) {
      const r = state.ring; if (!r) return null;
      const a = S.alarm(r.alarmId);
      const now = Date.now();
      S.addHistory({ alarmId: a.id, name: a.name, groupId: a.groupId || null, at: now, result: 'dismiss', source: 'device', scope, snoozes: r.snoozes });
      if (a.kind === 'group') {
        const o = state.occ[a.id] || (state.occ[a.id] = { at: r.startedAt, pub: {} });
        o.mine = { kind: 'dismiss', at: now, scope };
        o.updated = now;
        if (scope === 'group') o.deliver = LA.ui && LA.ui.offline ? 'waiting' : 'pending';
      }
      state.ring = null;
      emit('dismiss');
      return a;
    },
    snooze(scope) {
      const r = state.ring; if (!r || r.snoozes >= 3) return null;
      const a = S.alarm(r.alarmId);
      const now = Date.now();
      r.snoozes += 1; r.phase = 'snoozed'; r.snoozeUntil = now + DEMO.SNOOZE_MS * (a.snoozeMin / 5);
      S.addHistory({ alarmId: a.id, name: a.name, groupId: a.groupId || null, at: now, result: 'snooze', source: 'device', scope, snoozes: r.snoozes });
      if (a.kind === 'group') {
        const o = state.occ[a.id] || (state.occ[a.id] = { at: r.startedAt, pub: {} });
        o.mine = { kind: 'snooze', at: now, scope };
        o.updated = now;
      }
      emit('snooze');
      return a;
    },
    timeout() {
      const r = state.ring; if (!r) return null;
      const a = S.alarm(r.alarmId);
      S.addHistory({ alarmId: a.id, name: a.name, groupId: a.groupId || null, at: Date.now(), result: 'timeout', source: 'device', snoozes: r.snoozes });
      if (a.kind === 'group') { const o = state.occ[a.id]; if (o) { o.mine = { kind: 'timeout', at: Date.now() }; o.updated = Date.now(); } }
      state.ring = null;
      emit('timeout');
      return a;
    },
    /* 서버 projection에 공개 멤버 응답이 도착(시뮬레이션). 비공개 멤버는 호출 자체를 하지 않는다. */
    pubResponse(aid, pid, kind) {
      const p = state.people[pid];
      if (!p || !p.share) return false;
      const o = state.occ[aid]; if (!o) return false;
      o.pub = o.pub || {};
      o.pub[pid] = { kind, at: Date.now() };
      o.updated = Date.now();
      emit('pub');
      return true;
    }
  });
  if (state.ring) { state.ring = null; save(); } // 새로고침하면 울림은 이어지지 않음(시안)
})();
