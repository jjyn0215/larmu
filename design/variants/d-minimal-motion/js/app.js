/* 라우터·뷰어·시트·토스트·울림 시뮬레이션. 화면 렌더러는 mobile.js / web.js, 모션은 motion.js. */
(function () {
  const { h, icon, seg } = window.D;
  const store = window.store;
  const Motion = window.Motion;

  const SCREENS = [
    { id: 'welcome', label: '첫 시작', group: 'app' },
    { id: 'today', label: '오늘', group: 'app', tab: true },
    { id: 'edit', label: '알람 편집', group: 'app' },
    { id: 'ring', label: '울림 화면', group: 'app' },
    { id: 'together', label: '함께', group: 'app', tab: true },
    { id: 'group', label: '그룹 상세', group: 'app' },
    { id: 'invite', label: '초대 미리보기', group: 'app' },
    { id: 'join', label: '가입 후 참여 선택', group: 'app' },
    { id: 'history', label: '기록', group: 'app', tab: true },
    { id: 'ready', label: '준비 상태·기기', group: 'app' },
    { id: 'settings', label: '설정', group: 'app' },
    { id: 'web-schedules', label: '웹 · 일정', group: 'web' },
    { id: 'web-groups', label: '웹 · 그룹', group: 'web' },
    { id: 'web-devices', label: '웹 · 기기', group: 'web' },
    { id: 'web-account', label: '웹 · 계정·데이터', group: 'web' }
  ];

  const NOTES = {
    welcome: ['무연령 “바로 알람 만들기”가 첫 버튼.', '계정·그룹은 만 16세 이상 자기 확인 → Google 로그인(모사).', '큰 얇은 숫자 하나로 제품 성격을 보여주고 장식 일러스트는 쓰지 않음.'],
    today: ['다음 울림 카드: 시각·남은 시간·개인/그룹·적용 기기.', '스위치: 개인은 켜기, 그룹은 “내 참여”.', '배지: 꺼짐·참여 안 함·동기화 대기·원격 미확인·다른 시간대·스누즈 중.', '세그먼트(전체/개인/그룹)로 필터.'],
    edit: ['큰 얇은 시각 + ▲▼(방향키 지원).', '해제·스누즈를 각각 “수신 허용 → 내 범위” 묶음으로 분리.', '수신 허용 OFF면 해당 범위의 “그룹 전체”는 비활성.', '켤 때 위험 설명 시트에서 “이해했어요” 확인 필요.'],
    ring: ['테마와 무관하게 항상 어두운 화면.', '해제(104dp, 채움) / 스누즈(72dp, 외곽선)를 크기·모양으로 분리.', '각 버튼 아래 현재 범위, 항상 “이 기기만 해제”.', '원격 스누즈 제한·오프라인 한계를 버튼 위에 표시.'],
    together: ['밝은 회색 위 흰 inset 리스트(그룹/받은 초대 세그먼트).', '그룹마다 다음 알람과 내 참여 수.', '가입만으로 알람이 켜지지 않음을 하단에 고정.'],
    group: ['현재 회차 응답: 공개 멤버만 + “N명 현황 비공개”.', '본인 행동과 “그룹 명령 적용”을 구분.', '응답 공개 토글 기본 OFF, 켤 때 설명 시트.', '순위·미응답 비난 문구 없음.'],
    invite: ['그룹·초대자·멤버 수·공유 정보·표시 이름.', '링크만으로 가입/울림 활성화 없음.', '비로그인이면 16+ 확인 → 로그인 후 가입.'],
    join: ['가입 직후 모든 알람 OFF.', '원하는 알람만 직접 켬.'],
    history: ['날짜 헤더(“어제 / 금요일”) + inset 리스트.', '해제·스누즈·자동 종료·결과 미확인·그룹 명령 적용·시험 울림 구분.', '출처(이 기기/계정) 표시.'],
    ready: ['문제 항목만 경고색, 나머지는 조용한 “허용됨”.', '시험 울림 후 “실제로 들렸나요?”로만 성공 기록.', '기기별 수신 ON/OFF·적용 revision.'],
    settings: ['계정, 시간 형식(24/12), 화면 모드, 데이터 권리.', '운영자·문의는 출시 전 입력 자리.'],
    'web-schedules': ['상단 고정 배너: 이 브라우저는 알람 기기가 아님.', '서버 계산 다음 울림·Android 적용 상태만 표시.', '편집 서랍 저장 → 적용 대기 → 적용됨.', '해제·스누즈 UI 없음.'],
    'web-groups': ['응답은 조회만(공개 멤버만).', '참여·응답 공개 토글은 웹에서도 가능, 수신 동의는 Android에서만.'],
    'web-devices': ['웹은 알람 기기가 아님을 행으로 명시.', '알람 받을 기기 5대 제한.'],
    'web-account': ['본인 데이터 열람·JSON 내보내기·삭제 요청.']
  };

  /* 화면별 모션(README “모션 스펙” 번호) */
  const MOTION_NOTES = {
    today: ['M2 다음 알람 시각·남은 시간·켜진 개수는 바뀐 자리만 굴러감(오도미터).', 'M4 스위치: 켤 때만 Ember 빛이 차오름 · 필터 indicator 미끄러짐.', 'M7 필터를 바꾸면 행이 접히고 펼쳐짐.', 'M1 알람 행을 누르면 시각이 편집 화면의 큰 시각으로 이어짐.'],
    edit: ['M1 행 시각 ↔ 편집 시각 공유 요소(취소·저장 시 되돌아감).', 'M2 ▲▼는 해당 자리만 위/아래로 굴러감.', 'M7 다음 울림 3회 행이 바뀐 날짜만 접히고 펼쳐짐.', 'M3 위험 시트: 정밀 스프링(오버슈트 0.3%), 체크 선이 그려짐.'],
    ring: ['M5 어둠 속에서 시각이 1.8초에 걸쳐 밝아지고 버튼은 0.2초 뒤 올라옴.', '빛 호흡은 등장 뒤 시작, 화면이 안 보이면 멈춤.', 'M6 해제·스누즈 → 울림이 어둠으로 가라앉고 오늘 화면의 행 상태·기록이 바뀜.'],
    together: ['M1 탭 전환은 짧은 크로스페이드, 탭 점은 미끄러짐.', 'M4 그룹/받은 초대 indicator.'],
    group: ['M6 응답 상태(울리는 중 → 그룹 명령 적용)는 글만 조용히 바뀜.', 'M2 현재 회차 시각 오도미터.'],
    history: ['M6 새 기록 한 줄이 위에서 미끄러져 들어오고 시각이 Ember에서 잉크로 식음.', 'M7 필터 변경 시 행 접힘·펼침.'],
    ready: ['M6 해결 → 상태 글 페이드.', 'M4 기기별 알람 받기 스위치.'],
    settings: ['M4 시간 형식·화면 모드 indicator.', '화면 모드 전환은 전체 크로스페이드(320ms).']
  };

  const ui = {
    view: 'app', theme: 'light', route: 'today', params: {}, stack: [],
    sheet: null, toasts: [], ring: null, lock: false, draft: null,
    filter: { today: 'all', together: 'groups', history: 'all', web: 'all' },
    web: { page: 'schedules', drawer: null, groupId: 'g-family' },
    testCountdown: null, inviteName: null, joinSel: {}, pendingAfterLogin: null
  };

  const App = { ui, SCREENS };
  window.App = App;

  /* ---------- 토스트 ---------- */
  App.toast = function (msg) {
    const id = store.uid();
    ui.toasts.push({ id, msg });
    renderToasts();
    setTimeout(() => {
      const n = document.querySelector('.toast[data-id="' + id + '"]');
      Motion.toastOut(n).then(() => { ui.toasts = ui.toasts.filter((t) => t.id !== id); renderToasts(); });
    }, 3400);
  };
  /* 토스트는 id로 유지한다. 다시 그려도 등장 모션은 처음 한 번만 */
  function renderToasts() {
    const layer = document.getElementById(ui.view === 'web' ? 'web-toasts' : 'toasts');
    ['toasts', 'web-toasts'].forEach((i) => { const l = document.getElementById(i); if (l && l !== layer) l.replaceChildren(); });
    if (!layer) return;
    const want = ui.toasts.slice(-2);
    Array.from(layer.children).forEach((n) => { if (!want.some((t) => t.id === n.dataset.id)) n.remove(); });
    want.forEach((t) => {
      if (layer.querySelector('[data-id="' + t.id + '"]')) return;
      const n = h('div', { class: 'toast', 'data-id': t.id }, t.msg);
      layer.appendChild(n);
      if (!t.shown) { t.shown = true; Motion.toastIn(n); }
    });
  }

  /* ---------- 내비게이션 ---------- */
  /* ui.nav = 다음 화면 전환 종류(push·pop·tab·fade·ring·ring-out·view·web) → motion.css */
  App.go = function (route, params, opts) {
    opts = opts || {};
    if (route.startsWith('web-')) { ui.nav = ui.view === 'web' ? 'web' : 'view'; ui.view = 'web'; ui.web.page = route.slice(4); ui.web.drawer = null; render(true); return; }
    ui.nav = ui.view === 'web' ? 'view' : (opts.nav || (opts.tab ? 'tab' : 'push'));
    ui.view = 'app';
    if (!opts.replace && ui.route !== route && !opts.tab) ui.stack.push({ route: ui.route, params: ui.params });
    if (opts.tab) ui.stack = [];
    ui.route = route; ui.params = params || {};
    ui.sheet = null;
    render(true);
  };
  App.back = function () {
    ui.nav = 'pop';
    const prev = ui.stack.pop();
    if (prev) { ui.route = prev.route; ui.params = prev.params; } else { ui.route = 'today'; ui.params = {}; }
    ui.sheet = null;
    render(true);
  };
  App.tab = function (route) { App.go(route, {}, { tab: true }); };

  App.update = function () { store.save(); render(false); };

  /* ---------- 시트 ---------- */
  let sheetReturn = null, sheetReturnKey = null;
  App.sheet = function (name, data) {
    if (!ui.sheet) {
      sheetReturn = document.activeElement;
      sheetReturnKey = sheetReturn && sheetReturn.dataset ? sheetReturn.dataset.k : null;
    }
    ui.sheet = { name, data: data || {} };
    ui.sheetFocus = true;
    render(false);
  };
  App.closeSheet = function (silent) {
    ui.sheet = null;
    render(false);
    /* 연 버튼은 다시 그려져 교체되므로 같은 data-k로 찾아 돌려준다 */
    const back = sheetReturn && document.contains(sheetReturn) ? sheetReturn
      : sheetReturnKey ? document.querySelector('#stage [data-k="' + CSS.escape(sheetReturnKey) + '"]') : null;
    if (!silent && back) back.focus({ preventScroll: true });
    sheetReturn = null; sheetReturnKey = null;
  };

  /* ---------- 로그인 흐름(16+ → Google 모사) ---------- */
  App.requireLogin = function (after) {
    if (store.s.loggedIn) { after && after(); return; }
    ui.pendingAfterLogin = after || null;
    App.sheet('age16');
  };
  App.completeLogin = function () {
    store.s.loggedIn = true; store.s.onboarded = true;
    store.s.user = { name: '지윤', email: 'ji•••@gmail.com' };
    if (!store.s.devices.length) {
      store.s.devices = [{ id: 'd-phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 1, applied: true, seen: '지금', current: true }];
    }
    store.save();
    ui.sheet = null;
    App.toast('Google 계정으로 로그인했어요');
    const f = ui.pendingAfterLogin; ui.pendingAfterLogin = null;
    if (f) f(); else render(false);
  };

  /* ---------- 알람 ---------- */
  App.toggleAlarm = function (a, on) {
    if (a.kind === 'group') {
      a.participating = on;
      App.toast(on ? '참여했어요 · 이 기기에 예약했어요' : '참여를 껐어요 · 이 기기 예약을 취소했어요');
    } else {
      a.enabled = on;
      if (on) { const o = store.nextOcc(a); App.toast('켰어요 · ' + store.when(o) + ' ' + store.timeStr(o.hour, o.minute) + '에 울려요'); }
      else App.toast('껐어요');
    }
    if (!on) a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null };
    if (a.kind === 'personal' && store.s.loggedIn) a.sync = store.s.online ? 'synced' : 'pending';
    App.update();
  };

  App.openEdit = function (id, preset) {
    const src = id ? store.alarmById(id) : null;
    ui.draft = src ? JSON.parse(JSON.stringify(src)) : store.alarm(Object.assign({ id: null, participating: true }, preset || {}));
    ui.draft._new = !src;
    if (src && !store.s.hour12) Motion.share(src.id);
    App.go('edit');
  };
  App.saveDraft = function () {
    const d = ui.draft; if (!d) return;
    const isNew = d._new; delete d._new;
    if (d.kind === 'group' && !d.groupId) { App.toast('그룹을 골라 주세요'); d._new = isNew; return; }
    if (d.kind === 'personal') { d.dismissScope = 'self'; d.snoozeScope = 'self'; d.allowRemoteDismiss = false; d.allowRemoteSnooze = false; d.groupId = null; }
    if (!d.allowRemoteDismiss) d.dismissScope = 'self';
    if (!d.allowRemoteSnooze) d.snoozeScope = 'self';
    d.sync = !store.s.loggedIn && d.kind === 'personal' ? 'local' : (store.s.online ? 'synced' : 'pending');
    if (isNew) { d.id = 'a-' + store.uid(); store.s.alarms.push(d); }
    else { const i = store.s.alarms.findIndex((x) => x.id === d.id); d.revision = (d.revision || 1) + 1; store.s.alarms[i] = d; }
    ui.draft = null;
    const first = !store.s.firstSaveDone; store.s.firstSaveDone = true;
    store.save();
    const o = store.nextOcc(d);
    const msg = d.kind === 'group' && !store.s.online ? '초안으로 보관했어요 · 연결되면 공유돼요'
      : (store.armed(d) && o ? '저장했어요 · ' + store.when(o) + ' ' + store.timeStr(o.hour, o.minute) + '에 울려요' : '저장했어요');
    ui.stack = [];
    ui.route = 'today'; ui.params = {};
    ui.nav = 'pop';
    if (!isNew && !store.s.hour12) Motion.share(d.id);
    render(true);
    App.toast(msg);
    if (first && store.issues().length) setTimeout(() => App.go('ready'), 500);
  };
  App.deleteDraft = function () {
    const d = ui.draft; if (!d) return;
    store.s.alarms = store.s.alarms.filter((a) => a.id !== d.id);
    ui.draft = null; store.save();
    ui.stack = []; ui.route = 'today'; ui.nav = 'pop'; render(true);
    App.toast('삭제했어요');
  };

  /* ---------- 울림 ---------- */
  let ringTimer = null;
  App.pickRingAlarm = function () {
    const armed = store.s.alarms.filter((a) => store.armed(a));
    if (!armed.length) return null;
    const g = armed.find((a) => a.id === 'a-fam') || armed.find((a) => a.kind === 'group');
    if (g) return g;
    armed.sort((x, y) => (store.nextOcc(x).minutes - store.nextOcc(y).minutes));
    return armed[0];
  };
  App.startRing = function (alarmId, opts) {
    opts = opts || {};
    const a = alarmId ? store.alarmById(alarmId) : null;
    if (!a && !opts.test) { App.toast('울릴 알람이 없어요 · 먼저 알람을 켜 주세요'); return; }
    if (a) {
      if (a.kind === 'group' && a.occ.snoozeCount === 0) {
        const g = store.group(a.groupId);
        const resp = {};
        if (g) g.members.forEach((m) => { if (!m.me && m.share) resp[m.id] = { kind: 'ringing', at: store.timeStr(a.hour, a.minute) }; });
        store.s.groupOcc[a.groupId] = { alarmId: a.id, updated: Date.now(), responses: resp };
      }
      a.occ.state = 'ringing';
    }
    ui.ring = { alarmId: a ? a.id : null, test: !!opts.test, started: Date.now() };
    ui.view = 'app';
    ui.nav = 'ring';
    Motion.ringOff();
    if (ui.route !== 'ring') ui.stack.push({ route: ui.route, params: ui.params });
    ui.route = 'ring'; ui.params = {}; ui.sheet = null;
    store.save();
    render(true);
    clearInterval(ringTimer);
    ringTimer = setInterval(tickRing, 1000);
  };
  function tickRing() {
    if (!ui.ring) { clearInterval(ringTimer); return; }
    const left = Math.max(0, 600 - Math.floor((Date.now() - ui.ring.started) / 1000));
    const el = document.getElementById('ring-left');
    if (el) el.textContent = Math.floor(left / 60) + ':' + store.pad(left % 60) + ' 후 자동 종료';
    if (left === 0) finishRing('timeout');
  }
  function leaveRing() {
    clearInterval(ringTimer);
    if (ui.ring && ui.ring.alarmId) Motion.flash(ui.ring.alarmId);
    ui.ring = null;
    ui.nav = 'ring-out';
    Motion.ringOff();
    const prev = ui.stack.pop();
    ui.route = prev && prev.route !== 'ring' ? prev.route : 'today';
    ui.params = prev ? prev.params : {};
    store.save();
    render(true);
  }
  function groupRespond(a, resp) {
    if (!a || a.kind !== 'group') return;
    const g = store.group(a.groupId);
    const occ = store.s.groupOcc[a.groupId] || (store.s.groupOcc[a.groupId] = { alarmId: a.id, responses: {} });
    if (occ.alarmId !== a.id) { occ.alarmId = a.id; occ.responses = {}; }
    occ.updated = Date.now();
    if (g && g.share) occ.responses.me = resp;
  }
  function finishRing(kind, scope) {
    const r = ui.ring; if (!r) return;
    const a = r.alarmId ? store.alarmById(r.alarmId) : null;
    const now = Date.now();
    const at = store.clock(now);
    if (r.test) {
      leaveRing();
      if (kind === 'timeout') { store.s.history.unshift({ id: store.uid(), at: now, alarmId: null, kind: 'test', ok: false, source: 'device' }); store.save(); render(false); return; }
      App.sheet('heard');
      return;
    }
    if (kind === 'snooze') {
      a.occ.snoozeCount += 1;
      a.occ.state = 'snoozed';
      a.occ.snoozeUntil = now + a.snoozeMin * 60000;
      store.s.history.unshift({ id: store.uid(), at: now, alarmId: a.id, kind: 'snooze', n: a.occ.snoozeCount, mins: a.snoozeMin, scope: a.snoozeScope, source: 'device' });
      groupRespond(a, { kind: 'snooze', n: a.occ.snoozeCount, at });
      const until = new Date(a.occ.snoozeUntil);
      leaveRing();
      App.toast('스누즈 ' + a.snoozeMin + '분 · ' + store.timeStr(until.getHours(), until.getMinutes()) + '에 다시 울려요' + (a.snoozeScope === 'group' ? (store.s.online ? ' · 그룹에 전달 중' : ' · 그룹 전달은 연결 후') : ''));
      return;
    }
    a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null };
    if (kind === 'timeout') {
      store.s.history.unshift({ id: store.uid(), at: now, alarmId: a.id, kind: 'timeout', source: 'device' });
      leaveRing();
      App.toast('10분 동안 응답이 없어 울림을 멈췄어요');
      return;
    }
    store.s.history.unshift({ id: store.uid(), at: now, alarmId: a.id, kind: 'dismiss', scope, source: 'device' });
    groupRespond(a, { kind: 'dismiss', at });
    leaveRing();
    if (scope === 'group') {
      if (!store.s.online) { App.toast('이 기기에서 해제했어요 · 그룹 전달은 연결되면 시도해요'); return; }
      App.toast('해제했어요 · 그룹에 전달 중(동의한 멤버만)');
      setTimeout(() => {
        const g = store.group(a.groupId); const occ = store.s.groupOcc[a.groupId];
        if (g && occ) { occ.updated = Date.now(); } if (g && occ) g.members.forEach((m) => { if (!m.me && m.share && (!occ.responses[m.id] || occ.responses[m.id].kind === 'ringing')) occ.responses[m.id] = { kind: 'applied', by: store.s.user ? store.s.user.name : '나', at }; });
        store.save(); render(false);
        App.toast('그룹 전달 완료 · 동의한 멤버에게 적용됨');
      }, 1600);
    } else {
      App.toast(scope === 'device' ? '이 기기만 해제했어요' : '해제했어요 · 내 기기만');
    }
  }
  App.dismiss = function (scope) { finishRing('dismiss', scope); };
  App.snooze = function () { finishRing('snooze'); };
  App.recordTest = function (ok) {
    store.s.history.unshift({ id: store.uid(), at: Date.now(), alarmId: null, kind: 'test', ok, source: 'device' });
    store.save();
    App.closeSheet(true);
    App.toast(ok ? '시험 울림을 기록했어요 · 들림 확인' : '안 들림으로 기록했어요 · 음량과 방해 금지를 확인해 주세요');
  };
  App.startTest = function () {
    ui.testCountdown = 5; render(false);
    const t = setInterval(() => {
      ui.testCountdown -= 1;
      if (ui.testCountdown <= 0) { clearInterval(t); ui.testCountdown = null; App.startRing(null, { test: true }); return; }
      const el = document.getElementById('test-left'); if (el) el.textContent = ui.testCountdown + '초 후 울려요';
    }, 1000);
  };

  /* 스누즈 만료 → 다시 울림 */
  setInterval(() => {
    if (ui.ring) return;
    const due = store.s.alarms.find((a) => a.occ && a.occ.state === 'snoozed' && a.occ.snoozeUntil && a.occ.snoozeUntil <= Date.now());
    if (due) App.startRing(due.id);
  }, 5000);

  /* ---------- 테마·연결 ---------- */
  /* 화면 모드는 전체 크로스페이드(View Transitions). 줄이기·미지원이면 즉시 */
  App.setTheme = function (t) {
    ui.theme = t;
    const apply = () => { document.documentElement.setAttribute('data-theme', t); paint(false, null); };
    if (!vtPending && document.querySelector('#stage > *') && Motion.willTransition()) {
      vtPending = true;
      Motion.transition('theme', () => { vtPending = false; apply(); });
    } else if (vtPending) document.documentElement.setAttribute('data-theme', t);
    else apply();
  };
  App.setOnline = function (on) {
    store.s.online = on;
    if (on) store.s.alarms.forEach((a) => { if (a.sync === 'pending' && a.id !== 'a-study') a.sync = 'synced'; });
    App.update();
    App.toast(on ? '온라인 · 대기 중인 변경을 보냈어요' : '오프라인 · 알람은 이 기기에서 그대로 울려요');
  };

  /* ---------- 렌더 ---------- */
  function captureFocus() {
    const a = document.activeElement;
    return a && a.dataset ? a.dataset.k : null;
  }
  function restoreFocus(k) {
    const want = window.focusNext || k; window.focusNext = null;
    if (!want) return;
    const el = document.querySelector('[data-k="' + CSS.escape(want) + '"]');
    if (el) el.focus();
  }

  function renderViewer() {
    const root = document.getElementById('viewer');
    if (root.dataset.ready) return;
    root.dataset.ready = '1';
    root.appendChild(h('header', { class: 'vbar' },
      h('div', { class: 'vbrand' }, h('span', { class: 'vmark', 'aria-hidden': 'true' }), h('strong', null, 'Let’s alarm'), h('span', { class: 'vsub' }, '시안 D 모션 · Quiet minimal')),
      h('div', { class: 'vctl', id: 'vctl' })));
    root.appendChild(h('div', { class: 'vbody' },
      h('nav', { class: 'vnav', 'aria-label': '화면 목록', id: 'vnav' }),
      h('main', { class: 'stage', id: 'stage' }),
      h('aside', { class: 'vnote', id: 'vnote', 'aria-label': '디자인 노트' })));
  }

  function renderControls() {
    const c = document.getElementById('vctl');
    c.replaceChildren(
      seg([{ value: 'app', label: 'Android 앱' }, { value: 'web', label: '웹 관리' }], ui.view, (v) => {
        if (v === 'web') App.go('web-' + ui.web.page); else { ui.view = 'app'; ui.nav = 'view'; render(true); }
      }, '화면 종류', { key: 'v-view' }),
      seg([{ value: 'light', label: '라이트' }, { value: 'dark', label: '다크' }], ui.theme, App.setTheme, '테마', { key: 'v-theme' }),
      h('button', { type: 'button', class: 'vbtn', 'aria-pressed': store.s.online ? 'false' : 'true', 'data-k': 'v-online', onclick: () => App.setOnline(!store.s.online) },
        h('span', { class: 'vdot' + (store.s.online ? ' on' : '') }), store.s.online ? '온라인' : '오프라인'),
      h('button', { type: 'button', class: 'vbtn', 'aria-pressed': ui.lock ? 'true' : 'false', 'data-k': 'v-lock', onclick: () => { ui.lock = !ui.lock; render(false); } }, ui.lock ? '잠금 화면 켜짐' : '잠금 화면'),
      h('button', { type: 'button', class: 'vbtn', 'aria-pressed': Motion.reduced() ? 'true' : 'false', 'data-k': 'v-rm', disabled: Motion.reduced() && !Motion.forced(),
        title: Motion.reduced() && !Motion.forced() ? '시스템 설정(동작 줄이기)이 켜져 있어요' : null,
        onclick: () => { Motion.setReduce(!Motion.forced()); render(false); App.toast(Motion.forced() ? '모션 줄이기 · 이동·튐·반복 없이 짧은 페이드만' : '모션 줄이기를 껐어요'); } },
        h('span', { class: 'vdot' + (Motion.reduced() ? ' on' : '') }), '모션 줄이기'),
      h('button', { type: 'button', class: 'vbtn vprimary', 'data-k': 'v-ring', onclick: () => { const a = App.pickRingAlarm(); App.startRing(a ? a.id : null); } }, '울림 시뮬레이션'),
      h('button', { type: 'button', class: 'vbtn', 'data-k': 'v-demo', onclick: () => { store.reset('demo'); resetUi('today'); App.toast('데모 데이터로 초기화했어요'); } }, '데모 데이터'),
      h('button', { type: 'button', class: 'vbtn', 'data-k': 'v-first', onclick: () => { store.reset('first'); resetUi('welcome'); } }, '첫 실행부터')
    );
  }
  function resetUi(route) {
    clearInterval(ringTimer);
    Object.assign(ui, { view: 'app', route, params: {}, stack: [], sheet: null, ring: null, draft: null, inviteName: null, joinSel: {}, nav: 'fade' });
    ui.web.drawer = null;
    seedMotion();
    render(true);
  }
  /* 모션 비교 기준 초기화: 지금 있는 알람·기록은 “새로 생긴 것”으로 보지 않는다 */
  function seedMotion() {
    Motion.reset();
    Motion.seed('a', store.s.alarms.map((a) => a.id));
    Motion.seed('h', store.s.history.map((e) => e.id));
  }

  function renderNav() {
    const n = document.getElementById('vnav');
    const cur = ui.view === 'web' ? 'web-' + ui.web.page : ui.route;
    const mk = (title, grp) => [h('p', { class: 'lbl vnav-h' }, title)].concat(SCREENS.filter((s) => s.group === grp).map((s, i) =>
      h('button', { type: 'button', class: 'vnav-i' + (s.id === cur ? ' cur' : ''), 'aria-current': s.id === cur ? 'page' : null, 'data-k': 'nav-' + s.id,
        onclick: () => jump(s.id) }, h('span', { class: 'vnav-n' }, store.pad(i + 1 + (grp === 'web' ? 11 : 0))), s.label)));
    n.replaceChildren.apply(n, mk('Android 앱 · 412×915dp', 'app').concat(mk('웹 관리 · 데스크톱', 'web')));
  }
  function jump(id) {
    if (id.startsWith('web-')) { App.go(id); return; }
    if (id === 'ring') { const a = App.pickRingAlarm(); App.startRing(a ? a.id : null, { test: !a }); return; }
    if (id === 'edit') { const a = store.alarmById('a-fam') || store.s.alarms[0]; App.openEdit(a ? a.id : null); return; }
    if (id === 'group') { const g = store.s.groups[0]; if (!g) { App.toast('그룹이 없어요 · 데모 데이터를 불러오세요'); return; } App.go('group', { id: g.id }, { nav: 'fade' }); return; }
    if (id === 'invite' || id === 'join') {
      if (!store.s.invites.length) { App.toast('받은 초대가 없어요 · 데모 데이터를 불러오세요'); return; }
      if (id === 'join' && !store.s.loggedIn) { App.toast('먼저 초대 미리보기에서 로그인해 주세요'); App.go('invite', { id: store.s.invites[0].id }); return; }
      App.go(id, { id: store.s.invites[0].id }, { nav: 'fade' }); return;
    }
    if (ui.ring && id !== 'ring') { clearInterval(ringTimer); const a = store.alarmById(ui.ring.alarmId); if (a && a.occ.state === 'ringing') a.occ.state = 'idle'; ui.ring = null; }
    const tab = SCREENS.find((s) => s.id === id).tab;
    App.go(id, {}, { tab, nav: tab ? 'tab' : 'fade' });
  }
  App.jump = jump;

  function renderNotes() {
    const n = document.getElementById('vnote');
    const id = ui.view === 'web' ? 'web-' + ui.web.page : ui.route;
    const s = SCREENS.find((x) => x.id === id);
    n.replaceChildren(
      h('p', { class: 'lbl' }, '디자인 노트'),
      h('h2', { class: 'vnote-t' }, s ? s.label : ''),
      h('ul', { class: 'vnote-l' }, (NOTES[id] || []).map((t) => h('li', null, t))),
      MOTION_NOTES[id] ? h('p', { class: 'lbl' }, '모션') : null,
      MOTION_NOTES[id] ? h('ul', { class: 'vnote-l' }, MOTION_NOTES[id].map((t) => h('li', null, t))) : null,
      h('p', { class: 'lbl' }, '시안 D 원칙'),
      h('ul', { class: 'vnote-l' }, ['무채색 + Ember 강조색 1개(켜짐·다음 알람·주요 행동).', '대문자 트래킹 라벨, 얇고 큰 숫자(Pretendard 200).', 'inset grouped 리스트, 아이콘 최소화.', '사진·일러스트 없음.', '모션은 바뀐 것만, 튐 없이(ζ ≥ 0.8). 반복은 울림 빛 호흡 하나.'].map((t) => h('li', null, t)))
    );
  }

  /* 화면 전환이 걸린 렌더는 View Transition 콜백 안에서 그린다(motion.js).
     콜백 대기 중에 들어온 렌더 요청은 그 콜백이 최신 상태로 한 번에 그린다. */
  let vtPending = false;
  const scrollMemo = {};
  let lastRoute = null;
  function render(routeChanged) {
    if (vtPending) return;
    const kind = routeChanged ? (ui.nav || 'fade') : null;
    ui.nav = null;
    if (routeChanged && document.querySelector('#stage > *') && Motion.willTransition()) {
      vtPending = true;
      Motion.transition(kind, () => { vtPending = false; paint(true, kind); });
      return;
    }
    paint(routeChanged, kind);
  }
  function paint(routeChanged, kind) {
    renderViewer();
    const k = routeChanged ? null : captureFocus();
    const stage = document.getElementById('stage');
    const oldScr = stage.querySelector('.scr');
    if (routeChanged && oldScr && lastRoute) scrollMemo[lastRoute] = oldScr.scrollTop;
    /* 뒤로(pop)·울림 끝에는 떠났던 위치로 돌아간다 → 편집 시각이 원래 행으로 되돌아가는 연결이 보인다 */
    const prevScroll = !routeChanged ? (oldScr ? oldScr.scrollTop : 0)
      : (kind === 'pop' || kind === 'ring-out') && ui.view === 'app' ? (scrollMemo[ui.route] || 0) : 0;
    const webPrevScroll = !routeChanged && stage.querySelector('.wmain') ? stage.querySelector('.wmain').scrollTop : 0;
    document.querySelector('.vbody').classList.toggle('is-web', ui.view === 'web');
    Motion.before();
    renderControls();
    renderNav();
    renderNotes();
    if (ui.view === 'web') stage.replaceChildren(window.W.render());
    else stage.replaceChildren(window.M.phone());
    const scr = stage.querySelector('.scr'); if (scr) scr.scrollTop = prevScroll;
    lastRoute = ui.view === 'app' ? ui.route : null;
    const wm = stage.querySelector('.wmain'); if (wm) wm.scrollTop = webPrevScroll;
    renderToasts();
    if (routeChanged) {
      const t = stage.querySelector('[data-focus-start]');
      if (t) t.focus({ preventScroll: true });
    } else restoreFocus(k);
    if (ui.sheetFocus) {
      ui.sheetFocus = false;
      const panel = stage.querySelector('.sheet:not(.is-ghost .sheet)');
      if (panel) { const f = panel.querySelector('input, button:not([disabled]), select'); (f || panel).focus({ preventScroll: true }); }
    }
    Motion.after({ routeChanged, kind });
  }
  App.render = render;

  /* Esc·포커스 가두기(시트) */
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && ui.sheet) { e.preventDefault(); App.closeSheet(); return; }
    if (e.key === 'Escape' && ui.view === 'web' && ui.web.drawer) { e.preventDefault(); ui.web.drawer = null; render(false); return; }
    if (e.key !== 'Tab') return;
    const trap = document.querySelector('.sheet') || document.querySelector('.wdrawer') || (ui.route === 'ring' && ui.view === 'app' ? document.querySelector('.ring') : null);
    if (!trap) return;
    const f = Array.from(trap.querySelectorAll('button:not([disabled]), input:not([disabled]), select, [tabindex="0"]')).filter((x) => x.offsetParent !== null);
    if (!f.length) return;
    const first = f[0], last = f[f.length - 1];
    if (!trap.contains(document.activeElement)) { e.preventDefault(); first.focus(); return; }
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  });

  /* 해시: #screen=today&theme=dark&offline=1&lock=1 */
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    const rs = p.get('reset');
    if (rs === 'first' || rs === 'demo') {
      store.reset(rs);
      clearInterval(ringTimer);
      Object.assign(ui, { view: 'app', route: rs === 'first' ? 'welcome' : 'today', params: {}, stack: [], sheet: null, ring: null, draft: null, inviteName: null, joinSel: {}, lock: false, toasts: [], nav: 'fade' });
      ui.web.drawer = null; ui.web.login = null;
      seedMotion();
    }
    if (p.has('rm')) Motion.setReduce(p.get('rm') === '1');
    if (p.has('theme')) { ui.theme = p.get('theme') === 'dark' ? 'dark' : 'light'; document.documentElement.setAttribute('data-theme', ui.theme); }
    if (p.has('offline')) store.s.online = p.get('offline') !== '1';
    if (p.has('lock')) ui.lock = p.get('lock') === '1';
    if (p.has('h12')) store.s.hour12 = p.get('h12') === '1';
    const sc = p.get('screen');
    if (sc && SCREENS.find((s) => s.id === sc)) jump(sc);
    else render(true);
  }
  window.addEventListener('hashchange', applyHash);
  /* 남은 시간·상태 바 시계: :00·:30초에 맞춰 다시 그린다(바뀐 자리만 굴러감). 탭이 안 보이면 쉼 */
  function quietTick() {
    if (!document.hidden && !ui.sheet && ui.route === 'today' && ui.view === 'app' && !document.activeElement.matches('input,select')) render(false);
  }
  function scheduleTick() { setTimeout(() => { quietTick(); scheduleTick(); }, 30000 - (Date.now() % 30000) + 40); }
  document.addEventListener('visibilitychange', () => { if (!document.hidden) quietTick(); });
  document.addEventListener('DOMContentLoaded', () => {
    document.documentElement.setAttribute('data-theme', ui.theme);
    if (!store.s.onboarded) ui.route = 'welcome';
    seedMotion();
    applyHash();
    scheduleTick();
  });
})();
