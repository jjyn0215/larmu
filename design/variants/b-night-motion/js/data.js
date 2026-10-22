/* 시안 B 상태(메모리 + localStorage 'letsalarm-variant-b'). 시드 데이터는 시연용 가상 인물이다. */
(function () {
  'use strict';
  const B = window.B;
  const KEY = 'letsalarm-variant-b-motion-v1'; /* 모션 버전: 원본 B와 저장 키 분리 */

  B.SKIES = [
    { id: 'dawn', name: '새벽빛' },
    { id: 'sunrise', name: '해돋이' },
    { id: 'dusk', name: '노을' },
    { id: 'moon', name: '달빛' }
  ];
  B.ZONES = [
    ['Asia/Seoul', '서울 (UTC+9)'],
    ['America/Los_Angeles', '로스앤젤레스 (UTC−7, 서머타임)'],
    ['Asia/Kolkata', '콜카타 (UTC+5:30)'],
    ['Europe/London', '런던 (UTC+1, 서머타임)']
  ];

  function alarm(o) {
    return Object.assign({
      id: 'a-' + B.uid(), name: '', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], tz: 'Asia/Seoul',
      kind: 'personal', groupId: null, enabled: true, joined: false, sky: 'sunrise',
      sound: 'both', snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      sync: 'synced', remoteUnconfirmed: false, revision: 1,
      occ: { state: 'idle', snoozeCount: 0, until: null }
    }, o);
  }
  B.newAlarm = alarm;

  function member(id, name, o) {
    return Object.assign({ id, name, ini: name.slice(0, 1), role: 'member', share: false, recvDismiss: false, recvSnooze: false, remoteSnoozed: 0 }, o);
  }

  function minutesAgo(m) { return Date.now() - m * 60000; }
  function daysAgoAt(d, hh, mm) {
    const n = new Date();
    return new Date(n.getFullYear(), n.getMonth(), n.getDate() - d, hh, mm).getTime();
  }

  function seedFirst() {
    return {
      v: 1, onboarded: false, loggedIn: false, age16: false, online: true, locked: false, theme: 'dark',
      user: null,
      settings: { hourCycle: '24', tz: 'Asia/Seoul' },
      alarms: [], groups: [], history: [],
      invites: [inviteSeed()],
      devices: [{ id: 'd-this', name: 'Pixel 8', kind: 'android', me: true, receive: true, rev: '—', seen: '지금' }],
      readiness: { exact: 'ok', notif: 'ask', fullscreen: 'ok', volume: 'ok', battery: 'check', dnd: 'ok' }
    };
  }

  function inviteSeed() {
    return {
      id: 'inv-hike', groupId: 'g-hike', name: '주말 등산 모임', inviter: '서연', memberCount: 5, expiresDays: 6,
      shares: ['표시 이름', '참여한 알람 목록', '응답 공개를 켠 경우에만 해제·스누즈 현황'],
      alarms: [
        { id: 'h1', name: '산행 출발 준비', hour: 5, minute: 40, days: [6], sky: 'dawn' },
        { id: 'h2', name: '하산 후 집합', hour: 14, minute: 0, days: [6], sky: 'dusk' }
      ]
    };
  }

  function seedGroups() {
    return [
      { id: 'g-study', name: '새벽 스터디', role: 'member', shareResponse: false, admin: '하린',
        members: [
          member('me', '하늘', { me: true }),
          member('s1', '하린', { role: 'owner', share: true, recvDismiss: true, recvSnooze: true }),
          member('s2', '도윤', { share: true, recvDismiss: true }),
          member('s3', '서준', { role: 'admin', share: true, recvDismiss: true, recvSnooze: true }),
          member('s4', 'Priya', {}),
          member('s5', 'Alex', { recvDismiss: true })
        ],
        round: { alarmId: 'a-study', updated: minutesAgo(3), resp: {
          s1: { type: 'dismiss', at: '06:31' },
          s2: { type: 'snooze', n: 1, at: '06:32' },
          s3: { type: 'ringing', at: '06:30' }
        } } },
      { id: 'g-home', name: '우리 집', role: 'owner', shareResponse: true, admin: '하늘',
        members: [
          member('me', '하늘', { me: true, role: 'owner', share: true }),
          member('f1', '엄마', { role: 'admin', share: true, recvDismiss: true }),
          member('f2', '아빠', {}),
          member('f3', '민호', { share: true, recvSnooze: true })
        ],
        round: { alarmId: 'a-home', updated: minutesAgo(600), resp: {
          f1: { type: 'dismiss', at: '07:41' },
          f3: { type: 'missed', at: '07:50' }
        } } }
    ];
  }

  function seedDemo() {
    const s = seedFirst();
    s.onboarded = true; s.loggedIn = true; s.age16 = true;
    s.user = { name: '하늘', email: 'ha•••@gmail.com' };
    s.readiness = { exact: 'ok', notif: 'ok', fullscreen: 'limited', volume: 'ok', battery: 'check', dnd: 'ok' };
    s.devices = [
      { id: 'd-this', name: 'Pixel 8', kind: 'android', me: true, receive: true, rev: 'r12', seen: '지금' },
      { id: 'd-tab', name: 'Galaxy Tab S9', kind: 'android', receive: true, rev: 'r12', seen: '2시간 전' },
      { id: 'd-web', name: 'Chrome (웹 관리)', kind: 'web', receive: false, rev: '—', seen: '어제' }
    ];
    s.groups = seedGroups();
    s.alarms = [
      alarm({ id: 'a-study', name: '모닝 공부 시작', hour: 6, minute: 30, days: [1, 2, 3, 4, 5, 6], kind: 'group', groupId: 'g-study',
        joined: true, sky: 'dawn', dismissScope: 'group', allowRemoteDismiss: true, revision: 7 }),
      alarm({ id: 'a-work', name: '출근 준비', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], sky: 'sunrise', revision: 12 }),
      alarm({ id: 'a-home', name: '가족 아침 식사', hour: 7, minute: 40, days: [0, 6], kind: 'group', groupId: 'g-home',
        joined: false, sky: 'dusk', revision: 3 }),
      alarm({ id: 'a-exam', name: '주말 모의고사', hour: 8, minute: 0, days: [0], kind: 'group', groupId: 'g-study',
        joined: true, sky: 'moon', remoteUnconfirmed: true, revision: 2 }),
      alarm({ id: 'a-pill', name: '영양제 챙기기', hour: 22, minute: 30, days: [0, 1, 2, 3, 4, 5, 6], sky: 'moon', sync: 'pending' }),
      alarm({ id: 'a-late', name: '주말 늦잠 끝', hour: 9, minute: 30, days: [0, 6], sky: 'sunrise', enabled: false })
    ];
    s.history = [
      { id: B.uid(), ts: daysAgoAt(0, 6, 31), alarmId: 'a-study', name: '모닝 공부 시작', group: '새벽 스터디', result: 'dismiss', scope: 'group', source: '이 기기' },
      { id: B.uid(), ts: daysAgoAt(0, 7, 5), alarmId: 'a-work', name: '출근 준비', result: 'dismiss', scope: 'self', source: '이 기기' },
      { id: B.uid(), ts: daysAgoAt(0, 7, 0), alarmId: 'a-work', name: '출근 준비', result: 'snooze', n: 1, min: 5, scope: 'self', source: '이 기기' },
      { id: B.uid(), ts: daysAgoAt(1, 22, 40), alarmId: 'a-pill', name: '영양제 챙기기', result: 'missed', source: '이 기기' },
      { id: B.uid(), ts: daysAgoAt(1, 6, 31), alarmId: 'a-study', name: '모닝 공부 시작', group: '새벽 스터디', result: 'applied', by: '하린', action: '해제', source: '이 기기' },
      { id: B.uid(), ts: daysAgoAt(2, 7, 2), alarmId: 'a-work', name: '출근 준비', result: 'dismiss', scope: 'self', source: 'Galaxy Tab S9' },
      { id: B.uid(), ts: daysAgoAt(2, 6, 30), alarmId: 'a-study', name: '모닝 공부 시작', group: '새벽 스터디', result: 'unknown', source: '계정' }
    ];
    return s;
  }

  B.seedDemo = seedDemo;
  B.seedFirst = seedFirst;
  B.load = function () {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) {
        const s = JSON.parse(raw);
        if (s && s.v === 1) return s;
      }
    } catch (e) { /* 저장소 차단(file://·사생활 모드)이면 시드로 */ }
    return seedDemo();
  };
  B.save = function () {
    try { localStorage.setItem(KEY, JSON.stringify(B.state)); } catch (e) { /* 무시 */ }
  };

  B.groupOf = (al) => B.state.groups.find(g => g.id === al.groupId) || null;
  B.alarmById = (id) => B.state.alarms.find(a => a.id === id) || null;
  B.isActive = (al) => al.kind === 'group' ? al.joined : al.enabled;
  B.canEditDef = (al) => {
    if (al.kind !== 'group') return true;
    const g = B.groupOf(al);
    return !!g && (g.role === 'owner' || g.role === 'admin');
  };
  /* 다음 울림 후보: 켜진 개인 + 참여 중인 그룹 알람. */
  B.upcoming = function () {
    const now = new Date();
    return B.state.alarms
      .filter(B.isActive)
      .map(a => ({ a, at: a.occ.state === 'snoozed' && a.occ.until ? new Date(a.occ.until) : B.nextOccurrence(a, now) }))
      .filter(x => x.at)
      .sort((x, y) => x.at - y.at);
  };
})();
