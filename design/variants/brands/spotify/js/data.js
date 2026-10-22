/* data.js — 시드·상태·저장. 실제 계획/회차 계산은 shared가 한다(시안은 단순 계산, DST 판정 없음). */
'use strict';
(function () {
  const KEY = 'letsalarm-brand-spotify-v1';
  const DAY = 86400000;

  function ago(days, h, m) {
    const d = new Date();
    d.setDate(d.getDate() - days);
    d.setHours(h, m, 0, 0);
    return d.getTime();
  }

  function demo() {
    return {
      v: 1,
      signedIn: true,
      ageOk: true,
      me: { id: 'me', name: '지우' },
      alarms: [
        { id: 'a-wake', kind: 'personal', name: '평일 기상', h: 7, m: 0, days: [1, 2, 3, 4, 5], enabled: true, cover: 1, snoozeMin: 5, sound: true, vibrate: true, createdAt: 5 },
        { id: 'g-run', kind: 'group', groupId: 'grp-run', author: 'm-minji', name: '아침 러닝', h: 6, m: 30, days: [2, 4, 6], joined: true, cover: 2, snoozeMin: 5, sound: true, vibrate: true,
          dismissScope: 'group', snoozeScope: 'self', allowRemoteDismiss: true, allowRemoteSnooze: false, remoteUnconfirmed: true, createdAt: 4 },
        { id: 'a-pill', kind: 'personal', name: '약 먹기', h: 22, m: 0, days: [0, 1, 2, 3, 4, 5, 6], enabled: true, syncPending: true, cover: 4, snoozeMin: 10, sound: true, vibrate: false, createdAt: 3 },
        { id: 'g-study', kind: 'group', groupId: 'grp-study', author: 'me', name: '스터디 출석', h: 8, m: 50, days: [1, 2, 3, 4, 5], joined: false, cover: 0, snoozeMin: 5, sound: true, vibrate: true,
          dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false, tzNote: '하린: 로스앤젤레스 전날 16:50', createdAt: 2 },
        { id: 'a-weekend', kind: 'personal', name: '주말 늦잠', h: 9, m: 30, days: [0, 6], enabled: false, cover: 5, snoozeMin: 15, sound: true, vibrate: true, createdAt: 1 },
        { id: 'g-hike', kind: 'group', groupId: 'grp-run', author: 'm-junho', name: '토요일 등산', h: 5, m: 40, days: [6], joined: false, cover: 7, snoozeMin: 5, sound: true, vibrate: true,
          dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false, createdAt: 0 },
      ],
      groups: [
        { id: 'grp-run', name: '아침 러닝 크루', cover: 2, role: 'member', shareMine: false, updated: '06:33',
          members: [
            { id: 'm-minji', name: '민지', role: 'Owner', share: true, state: 'dismissed', at: '06:31' },
            { id: 'm-junho', name: '준호', role: 'Admin', share: true, state: 'snoozed', at: '06:30', count: 1 },
            { id: 'me', name: '지우', role: 'Member', share: false, state: 'self' },
            { id: 'm-seoyeon', name: '서연', role: 'Member', share: false },
            { id: 'm-doyun', name: '도윤', role: 'Member', share: false },
          ] },
        { id: 'grp-study', name: '새벽 스터디', cover: 0, role: 'owner', shareMine: true, updated: '어제 08:52',
          members: [
            { id: 'me', name: '지우', role: 'Owner', share: true, state: 'self' },
            { id: 'm-harin', name: '하린', role: 'Member', share: true, state: 'dismissed', at: '08:51', tz: '로스앤젤레스' },
            { id: 'm-taeo', name: '태오', role: 'Member', share: false },
          ] },
      ],
      invites: [{ id: 'inv-family', group: '가족 아침', inviter: '하린', members: 4, cover: 3, alarms: [{ name: '등교 준비', h: 7, m: 20, days: [1, 2, 3, 4, 5] }, { name: '주말 아침', h: 8, m: 30, days: [0, 6] }] }],
      history: [
        { id: 'h1', ts: ago(0, 6, 31), alarm: '아침 러닝', alarmId: 'g-run', type: 'dismiss', source: 'device', scope: 'group' },
        { id: 'h2', ts: ago(0, 6, 30), alarm: '아침 러닝', alarmId: 'g-run', type: 'snooze', source: 'device', scope: 'self' },
        { id: 'h3', ts: ago(1, 7, 6), alarm: '평일 기상', alarmId: 'a-wake', type: 'dismiss', source: 'device', scope: 'self' },
        { id: 'h4', ts: ago(1, 7, 0), alarm: '평일 기상', alarmId: 'a-wake', type: 'snooze', source: 'device', scope: 'self' },
        { id: 'h5', ts: ago(1, 22, 1), alarm: '약 먹기', alarmId: 'a-pill', type: 'dismiss', source: 'device', scope: 'self' },
        { id: 'h6', ts: ago(2, 7, 2), alarm: '평일 기상', alarmId: 'a-wake', type: 'dismiss', source: 'device', scope: 'self' },
        { id: 'h7', ts: ago(2, 6, 34), alarm: '아침 러닝', alarmId: 'g-run', type: 'groupApplied', source: 'account', by: '민지' },
        { id: 'h8', ts: ago(3, 7, 10), alarm: '평일 기상', alarmId: 'a-wake', type: 'timeout', source: 'device' },
        { id: 'h9', ts: ago(3, 22, 0), alarm: '약 먹기', alarmId: 'a-pill', type: 'unknown', source: 'account' },
        { id: 'h10', ts: ago(4, 7, 1), alarm: '평일 기상', alarmId: 'a-wake', type: 'dismiss', source: 'device', scope: 'self' },
        { id: 'h11', ts: ago(4, 6, 36), alarm: '아침 러닝', alarmId: 'g-run', type: 'dismiss', source: 'device', scope: 'self' },
        { id: 'h12', ts: ago(5, 21, 40), alarm: '시험 울림', type: 'test', source: 'device' },
      ],
      devices: [
        { id: 'd-pixel', name: 'Pixel 8', current: true, receive: true, rev: 13, seen: '방금' },
        { id: 'd-tab', name: 'Galaxy Tab S9', receive: false, rev: 12, seen: '2일 전' },
        { id: 'd-web', name: 'Chrome 브라우저', web: true, seen: '어제' },
      ],
      readiness: { exact: true, notif: true, fullscreen: true, volume: true, battery: false, dnd: true },
      prefs: { sort: 'next', view: 'list', filter: 'all', hfilter: 'all', gfilter: 'all' },
    };
  }

  function first() {
    const d = demo();
    return Object.assign(d, {
      signedIn: false, ageOk: false, alarms: [], groups: [], invites: [{ id: 'inv-run', group: '아침 러닝 크루', inviter: '민지', members: 5, cover: 2,
        alarms: [{ name: '아침 러닝', h: 6, m: 30, days: [2, 4, 6] }, { name: '토요일 등산', h: 5, m: 40, days: [6] }] }],
      history: [], devices: [d.devices[0]], firstRun: true,
      readiness: { exact: true, notif: false, fullscreen: true, volume: true, battery: false, dnd: true },
    });
  }

  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) return s; }
    } catch (e) { /* 저장소 접근 불가: 메모리만 사용 */ }
    return demo();
  }

  LA.data = {
    demo, first, load, DAY,
    save(s) { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch (e) { /* noop */ } },
    reset(kind) { try { localStorage.removeItem(KEY); } catch (e) { /* noop */ } return kind === 'first' ? first() : demo(); },
  };

  /* 파생 값 */
  LA.isOn = (a) => (a.kind === 'group' ? a.joined : a.enabled);
  LA.groupOf = (s, a) => s.groups.find((g) => g.id === a.groupId);
  LA.memberName = (s, g, id) => { if (id === 'me') return s.me.name; const m = g && g.members.find((x) => x.id === id); return m ? m.name : '멤버'; };
  LA.nextRing = function (s, now = new Date()) {
    let best = null;
    for (const a of s.alarms) {
      if (!LA.isOn(a)) continue;
      const d = LA.nextOccurrence(a, now);
      if (d && (!best || d < best.at)) best = { alarm: a, at: d };
    }
    return best;
  };
  LA.readinessIssues = (s) => Object.entries(s.readiness).filter(([, ok]) => !ok).map(([k]) => k);
})();
