/* Let's alarm — 시안 A 모션판: 뷰어·렌더 루프·포커스 관리·해시 이동.
   화면이 바뀌는 렌더는 View Transitions로 감싸고(미지원·모션 줄이기면 WAAPI 대체), 그리기 전 상태를 찍어 두었다가
   스위치·세그먼트·탭 indicator·목록 위치 차이만큼 움직인다(js/motion.js). */
(function () {
  'use strict';
  const { h, icon } = LA;
  const app = (LA.app = {});
  const M = LA.mobile;
  const U = () => LA.store.ui;
  const S = () => LA.store.s;
  const MO = LA.motion;
  const TAB_NAMES = ['today', 'together', 'history'];

  let phone, screenEl, tabSlot, layer, layerOut, fxEl, toastSlot, statusEl, stageEl, devWrap, deviceEl, listEl, notesEl, mainEl;
  let lastRoute = null, lastSheet = null, sheetOpener = null, lastView = null, lastDrawer = null;
  let lastRouteObj = null, lastStackLen = 0, lastDraft = null, lastWebPhase = null, pending = false;

  function globalPhase() {
    const m = U().skyMode;
    return m !== 'auto' ? m : LA.phaseOf(LA.zoned(LA.TZ, LA.nowMs()).h);
  }
  function routePhase() {
    const ui = U();
    if (ui.route.name === 'edit' && ui.draft) return LA.phaseOf(ui.draft.hour);
    if (ui.route.name === 'ring' && ui.ring && !ui.ring.test) { const a = LA.alarm(ui.ring.alarmId); if (a) return LA.phaseOf(a.hour); }
    return globalPhase();
  }
  /* hint: {dir: 1 시계 방향 | -1 반대} 또는 {kind: 'dismiss' | 'snooze'}(같은 하늘이어도 결과 연출) */
  app.setSky = function (phase, hint) {
    if (!phone) return;
    const from = phone.dataset.sky;
    if (from === phase && !(hint && hint.kind)) return;
    phone.dataset.sky = phase;
    phone.dataset.theme = LA.themeOf(phase);
    MO.sky(phone, from, phase, hint);
  };

  /* ---------- 뷰어 ---------- */
  const SCREENS = [
    ['welcome', '첫 시작'], ['today', '오늘'], ['edit', '알람 편집 · 그룹'], ['edit-new', '새 알람'], ['consent', '수신 동의 시트'],
    ['ring', '울림'], ['together', '함께'], ['group', '그룹 상세'], ['invite', '초대 미리보기'], ['history', '기록'],
    ['readiness', '준비 상태 시트'], ['age', '16+ 확인 → Google'], ['web', '웹 관리 · 일정'], ['web-groups', '웹 관리 · 그룹']
  ];
  const NOTES = {
    welcome: { p: ['TIDE 홈: 하늘 그라디언트 위 큰 인사말·가는 글자', 'Bevel: 24시간 링(해·달 표식)'], r: ['무연령 ‘바로 알람 만들기’ 우선', '계정·그룹은 16+ 자기 확인 → Google', '초대 링크만으로 가입·울림 활성화 없음'] },
    today: { p: ['Bevel 수면 다이얼 → 다음 울림까지 남은 구간을 24시간 링의 호로 표시', 'TIDE 떠 있는 유리 탭 바 + 둥근 버튼', '가는 큰 숫자(Pretendard 200)'], r: ['다음 울림·남은 시간·개인/그룹·적용 기기·준비 상태', '배지: 꺼짐/참여 안 함/동기화 대기/원격 미확인/스누즈 중/다른 시간대', '그룹 알람 스위치 = 내 참여'] },
    edit: { p: ['Bevel 다이얼 손잡이를 끌어 시각 설정(키보드 화살표·▲▼ 대체)', '시각을 바꾸면 배경 하늘이 그 시간대로 부드럽게 바뀜', 'TIDE 유리 설정 시트의 카드 묶음'], r: ['해제·스누즈 범위 분리, 기본 ‘내 기기만’', '수신 동의 2종 기본 꺼짐 + 늦잠 위험 확인', '동의를 켜야 그룹 범위 선택 가능', '멤버는 그룹 일정 정의 수정 불가'] },
    ring: { p: ['TIDE 울림: 얇은 원형 링 + 궤도 점, 시·분 세로 쌓기', '반투명 유리 알약(스누즈) + 불투명 크림 알약(해제)', '궤도 점 = 10분 자동 종료 진행'], r: ['버튼마다 현재 범위 표기', '항상 ‘이 기기만 해제’ 탈출', '남은 스누즈 점, 3회 소진 시 비활성', '잠금화면은 일반 이름 ‘알람’만'] },
    together: { p: ['TIDE 벨소리 고르기의 구슬(orb) → 그룹 식별 구슬', '유리 카드 + 가는 숫자 다음 알람'], r: ['받은 초대 카드', '내 참여 n/m, 응답 공개 여부', '랭킹·비난 문구 없음'] },
    group: { p: ['Bevel 카드형 지표 → 응답 현황 행', '유리 카드 묶음'], r: ['공개 멤버만 표시 + “N명 현황 비공개”', '본인 행동 vs ‘그룹 명령 적용’ 구분', '응답 공개 기본 꺼짐, 켤 때 설명 시트', '원격 스누즈 제한 규칙 고정 표시'] },
    invite: { p: ['큰 구슬 + 가운데 정렬 제목(TIDE 결과 화면 여백)'], r: ['그룹·초대자·멤버 수·공유 정보 설명', '가입 후 모든 알람 꺼짐 → 원하는 것만 켬'] },
    history: { p: ['가는 숫자 시각 + 유리 목록', '종류별 아이콘 원'], r: ['해제/스누즈/자동 종료/미확인/그룹 명령/시험 구분', '그룹 명령은 내 응답으로 세지 않음'] },
    web: { p: ['같은 하늘 토큰을 데스크톱 관리 화면에 적용', '고정 유리 배너'], r: ['“이 브라우저에서는 알람이 울리지 않아요” 고정 배너', '해제·스누즈 UI 없음', '서버 계산 다음 울림·Android 적용 상태'] }
  };
  const MOTION_NOTES = {
    welcome: ['24시간 링 호가 지금 → 07:00으로 그려지고 목표점이 톡 떠오름'],
    today: ['다이얼 호가 지금 → 다음 울림으로 그려짐', '탭 indicator가 늘어나며 미끄러짐 · FAB는 돌며 피어남', 'FAB(+)가 편집 다이얼로 피어남, 카드 시각 → 다이얼 시각', '켜기/끄기·저장·삭제 시 카드가 새 자리로 이동(FLIP)'],
    edit: ['손잡이를 빠르게 놓으면 관성으로 돌다 5분 눈금에 멈춤', '시각을 바꾸면 하늘이 시계 방향 경로(밤→새벽→아침→황혼)로 보간', '키보드·▲▼는 손잡이가 짧은 길로 돌아감', '시트 → 시트는 같은 유리판이 높이만 바꿈'],
    ring: ['하늘 아래 빛이 떠오르고 궤도 점(해)이 한 바퀴 돌며 링을 그림', '시·분이 차례로 떠오르고 버튼이 올라옴', '해제: 버튼에서 빛이 번지며 하늘이 아침 쪽으로 밝아짐', '스누즈: 하늘이 잠깐 어두워지고 화면이 가라앉음'],
    together: ['그룹 구슬이 상세 화면 큰 구슬로 이어짐(공유 요소)', '탭 전환 방향대로 내용이 미끄러짐'],
    group: ['상세 구슬 ↔ 목록 구슬 공유 전환', '참여 스위치 노브 스프링'],
    invite: ['초대 카드 구슬 → 초대 화면 구슬 → 가입 후 구슬로 이어짐'],
    history: ['탭 전환 방향대로 내용이 미끄러짐', '필터 칩 선택'],
    web: ['관리 화면은 차분하게: 하늘 보간과 스위치 노브만']
  };
  function noteKey() {
    const ui = U();
    if (ui.view === 'web') return 'web';
    const r = ui.route.name;
    return NOTES[r] ? r : 'today';
  }

  function buildViewer() {
    const body = document.body;
    const viewSeg = h('div', { class: 'vctl', role: 'group', 'aria-label': '화면 종류' },
      h('button', { class: 'vbtn', 'data-v': 'app', onclick: () => { U().view = 'app'; app.render(); } }, 'Android 앱'),
      h('button', { class: 'vbtn', 'data-v': 'web', onclick: () => { U().view = 'web'; app.render(); } }, '웹 관리'));
    const skySel = h('select', { id: 'v-sky', onchange: (e) => { U().skyMode = e.target.value; app.render(); } },
      [['auto', '자동 · 현재 시각'], ['dawn', '새벽 (다크)'], ['day', '아침 (라이트)'], ['dusk', '황혼 (다크)'], ['night', '밤 (다크)']].map(([v, t]) => h('option', { value: v }, t)));
    const chk = (id, label, get, set) => h('label', { class: 'vcheck' }, h('input', { type: 'checkbox', id, checked: get(), onchange: (e) => { set(e.target.checked); app.render(); } }), label);
    const bar = h('header', { class: 'vbar' },
      h('div', { class: 'vbrand' }, 'Let’s alarm', h('small', null, '시안 A 모션판 · Dawn motion')),
      viewSeg,
      h('label', { class: 'vctl', for: 'v-sky' }, '하늘·테마', skySel),
      h('button', { class: 'vbtn on', id: 'v-ring', onclick: () => { U().view = 'app'; M.ring(null); } }, '울림 시뮬레이션'),
      chk('v-lock', '잠금화면', () => U().ringLocked, (v) => { U().ringLocked = v; }),
      chk('v-multi', '동시 울림', () => U().ringMulti, (v) => { U().ringMulti = v; }),
      chk('v-rm', '모션 줄이기', () => !!U().reduceMotion, (v) => { U().reduceMotion = v; MO.setReduce(v); }),
      h('label', { class: 'vctl', for: 'v-spd' }, '재생 속도', h('select', { id: 'v-spd', onchange: (e) => { MO.setSpeed(+e.target.value); app.render(); } },
        [['1', '1×'], ['0.5', '½×'], ['0.25', '¼×']].map(([v, t]) => h('option', { value: v }, t)))),
      chk('v-off', '오프라인', () => !S().online, (v) => { S().online = !v; if (!v) S().alarms.forEach((a) => { if (a.sync === 'pending') setTimeout(() => { a.sync = 'synced'; LA.store.save(); app.render(); }, 1500); }); LA.store.save(); }),
      h('button', { class: 'vbtn', onclick: () => { LA.store.reset('demo'); resetUi('today'); } }, '데모 데이터'),
      h('button', { class: 'vbtn', onclick: () => { LA.store.reset('first'); resetUi('welcome'); } }, '첫 실행부터'));
    listEl = h('nav', { class: 'vlist', 'aria-label': '시안 화면 목록' }, h('h2', null, '화면'));
    SCREENS.forEach(([k, t]) => listEl.append(h('button', { 'data-s': k, onclick: () => openScreen(k) }, t)));
    phone = h('div', { class: 'phone skyhost', 'data-sky': 'dawn', 'data-theme': 'dark', lang: 'ko' });
    statusEl = h('div', { class: 'statusbar', 'aria-hidden': 'true' });
    screenEl = h('div', { class: 'screen' });
    tabSlot = h('div');
    layer = h('div', { class: 'layer' });
    layerOut = h('div', { class: 'layer-out', 'aria-hidden': 'true', inert: true });
    fxEl = h('div', { class: 'fx', 'aria-hidden': 'true' });
    toastSlot = h('div');
    phone.append(h('div', { class: 'sky', 'aria-hidden': 'true' }), statusEl, screenEl, tabSlot, layerOut, layer, fxEl, toastSlot);
    MO.watch(phone);
    deviceEl = h('div', { class: 'device' }, phone);
    devWrap = h('div', { class: 'device-wrap' }, deviceEl);
    stageEl = h('div', { class: 'vstage' }, devWrap);
    notesEl = h('aside', { class: 'vnotes', 'aria-label': '디자인 노트' });
    mainEl = h('main', { class: 'vmain' }, listEl, stageEl, notesEl);
    body.append(bar, mainEl);
  }
  function resetUi(route) {
    const ui = U();
    Object.assign(ui, { route: { name: route }, stack: [], sheet: null, draft: null, ring: null, toast: null, view: 'app', webDrawer: null, inviteStep: 'preview', inviteName: null });
    app.render();
  }
  function openScreen(k) {
    const ui = U();
    ui.sheet = null; ui.webDrawer = null;
    if (k === 'web' || k === 'web-groups') { ui.view = 'web'; ui.webPage = k === 'web' ? 'schedules' : 'groups'; app.render(); return; }
    ui.view = 'app';
    ui.stack = [];
    const hasFam = !!LA.alarm('a-fam');
    if (k === 'welcome') { ui.route = { name: 'welcome' }; app.render(); return; }
    if (k === 'edit') { ui.route = { name: 'today' }; M.go('edit', hasFam ? { id: 'a-fam' } : {}); return; }
    if (k === 'edit-new') { ui.route = { name: 'today' }; M.go('edit', {}); return; }
    if (k === 'consent') { ui.route = { name: 'today' }; M.go('edit', hasFam ? { id: 'a-fam' } : {}); if (ui.draft.kind === 'group') M.sheet('consent', { type: 'snooze' }); return; }
    if (k === 'ring') { ui.route = { name: 'today' }; M.ring(hasFam ? 'a-fam' : null); return; }
    if (k === 'group') { M.go('together'); if (S().groups[0]) M.go('group', { id: LA.group('g-family') ? 'g-family' : S().groups[0].id }); return; }
    if (k === 'invite') { M.go('together'); M.go('invite', { id: 'inv-camp' }); return; }
    if (k === 'readiness') { M.go('today'); M.sheet('readiness'); return; }
    if (k === 'age') { M.go('today'); M.sheet('age', { then: 'together' }); return; }
    M.go(k);
  }
  app.openScreen = openScreen;

  function fit() {
    if (document.body.classList.contains('shot') || U().view === 'web') { deviceEl.style.transform = ''; devWrap.style.width = ''; devWrap.style.height = ''; return; }
    const bar = document.querySelector('.vbar');
    const avail = window.innerHeight - (bar ? bar.offsetHeight : 0) - 40;
    const f = Math.max(0.55, Math.min(1, avail / 935));
    deviceEl.style.transform = 'scale(' + f + ')';
    devWrap.style.width = Math.round(432 * f) + 'px';
    devWrap.style.height = Math.round(935 * f) + 'px';
  }

  function renderNotes() {
    const n = NOTES[noteKey()];
    notesEl.replaceChildren(h('h2', null, '디자인 노트'),
      h('div', { class: 'nb' }, h('h3', null, '차용한 패턴 (Mobbin 참고, 고유 요소 미복제)'), h('ul', null, n.p.map((x) => h('li', null, x)))),
      h('div', { class: 'nb' }, h('h3', null, '정책 (기존 시안과 동일)'), h('ul', null, n.r.map((x) => h('li', null, x)))),
      h('div', { class: 'nb' }, h('h3', null, '모션 (모션판)'), h('ul', null, (MOTION_NOTES[noteKey()] || []).map((x) => h('li', null, x))),
        h('p', { style: { margin: '6px 0 0' } }, MO.reduced() ? '모션 줄이기 켜짐: 이동·튐·반복 없이 짧은 페이드만.' : '‘재생 속도 ¼×’로 천천히 볼 수 있어요.')),
      h('div', { class: 'nb' }, h('h3', null, '하늘'), h('p', { style: { margin: 0 } }, '자동: 현재 시각(서울) 기준 밤·새벽·아침·황혼. 편집 화면은 고른 시각, 울림 화면은 알람 시각의 하늘을 써요. 아침만 라이트.')));
  }
  function syncViewer() {
    const ui = U();
    document.querySelectorAll('.vctl [data-v]').forEach((b) => { b.classList.toggle('on', b.dataset.v === ui.view); b.setAttribute('aria-pressed', b.dataset.v === ui.view ? 'true' : 'false'); });
    const sel = document.getElementById('v-sky'); if (sel) sel.value = ui.skyMode;
    const off = document.getElementById('v-off'); if (off) off.checked = !S().online;
    const lock = document.getElementById('v-lock'); if (lock) lock.checked = ui.ringLocked;
    const multi = document.getElementById('v-multi'); if (multi) multi.checked = ui.ringMulti;
    const rm = document.getElementById('v-rm'); if (rm) rm.checked = !!ui.reduceMotion;
    const spd = document.getElementById('v-spd'); if (spd) spd.value = String(MO.speed());
    const cur = ui.view === 'web' ? (ui.webPage === 'groups' ? 'web-groups' : 'web') : ui.sheet && ui.sheet.name === 'readiness' ? 'readiness' : ui.sheet && (ui.sheet.name === 'age' || ui.sheet.name === 'google') ? 'age'
      : ui.sheet && ui.sheet.name === 'consent' ? 'consent' : ui.route.name === 'edit' ? (ui.draft && ui.draft._isNew ? 'edit-new' : 'edit') : ui.route.name;
    listEl.querySelectorAll('button').forEach((b) => b.setAttribute('aria-current', b.dataset.s === cur ? 'true' : 'false'));
    mainEl.style.gridTemplateColumns = ui.view === 'web' ? '210px minmax(0, 1fr)' : '';
    notesEl.hidden = ui.view === 'web';
    renderNotes();
  }

  function statusBar() {
    const st = S();
    statusEl.replaceChildren(h('span', { class: 'num' }, LA.localHM(LA.nowMs())),
      h('span', { class: 'sb-r' }, icon('signal', 16), icon(st.online ? 'wifi' : 'wifiOff', 16), icon('battery', 16)));
  }

  /* ---------- 렌더 ---------- */
  function routeKeyOf(ui) {
    return JSON.stringify(ui.route) + '|' + (ui.route.name === 'invite' ? ui.inviteStep : '') + '|' + (ui.route.name === 'ring' && ui.ring ? ui.ring.started : '');
  }
  /* 어떤 전환인지: push/pop(깊이), tab(방향), ring-in/out(결과), 공유 요소 */
  function navInfo() {
    const ui = U();
    if (ui.view !== 'app' || lastView === 'web') return null;
    if (lastRoute === null || !lastRouteObj) return { kind: 'load', from: null, to: ui.route.name };
    if (routeKeyOf(ui) === lastRoute) return null;
    const P = lastRouteObj.name, N = ui.route.name;
    const nav = { from: P, to: N, kind: 'push' };
    if (N === 'ring') nav.kind = 'ring-in';
    else if (P === 'ring') { nav.kind = 'ring-out'; nav.fx = MO.takeMark() || { type: 'timeout' }; }
    else if (TAB_NAMES.indexOf(P) >= 0 && TAB_NAMES.indexOf(N) >= 0) { nav.kind = 'tab'; nav.dir = TAB_NAMES.indexOf(N) >= TAB_NAMES.indexOf(P) ? 1 : -1; }
    else if (ui.stack.length < lastStackLen) nav.kind = 'pop';
    nav.share = shareOf(nav, ui);
    return nav;
  }
  function shareOf(nav, ui) {
    const st = S();
    if (nav.to === 'edit' && ui.draft) return ui.draft._isNew ? (nav.from === 'today' ? { type: 'dial', id: 'new' } : null) : { type: 'time', id: ui.draft.id };
    if (nav.from === 'edit' && lastDraft) return LA.alarm(lastDraft.id) ? { type: 'time', id: lastDraft.id } : lastDraft.isNew ? { type: 'dial', id: 'new' } : null;
    if (nav.to === 'group') return { type: 'orb', id: ui.route.id };
    if (nav.from === 'group' && lastRouteObj.id) return { type: 'orb', id: lastRouteObj.id };
    if (nav.to === 'invite' || nav.from === 'invite') {
      const id = nav.to === 'invite' ? ui.route.id : lastRouteObj.id;
      const inv = st.invites.find((x) => x.id === id) || (id === LA.CAMP_INVITE.id ? LA.CAMP_INVITE : null);
      return inv ? { type: 'orb', id: inv.group.id } : null;
    }
    return null;
  }
  function skyHint(nav) {
    if (!nav) return null;
    if (nav.kind === 'ring-out' && nav.fx && (nav.fx.type === 'dismiss' || nav.fx.type === 'snooze')) return { kind: nav.fx.type };
    return null; // 그 밖에는 짧은 경로(동률이면 시계 방향)
  }

  app.render = function () {
    if (pending) return; // 대기 중인 뷰 전환이 콜백에서 최신 상태로 그린다
    const nav = navInfo();
    if (!nav || nav.kind === 'load' || !MO.canVT()) { draw(nav); return; }
    nav.vt = true;
    pending = true;
    MO.transition(nav, phone, () => { try { draw(nav); } finally { pending = false; } });
  };
  function draw(nav) {
    const ui = U();
    syncViewer();
    if (ui.view === 'web') { renderWeb(); fit(); lastView = 'web'; return; }
    if (lastView === 'web') { stageEl.replaceChildren(devWrap); lastRoute = null; lastRouteObj = null; }
    lastView = 'app';
    const snap = MO.snapshot(phone);
    const oldSheet = layer.querySelector('.sheet'), oldScrim = layer.querySelector('.scrim');
    const oldSheetH = oldSheet ? oldSheet.offsetHeight : 0;
    const phase = routePhase();
    app.setSky(phase, skyHint(nav));
    const routeKey = routeKeyOf(ui);
    const same = routeKey === lastRoute;
    const act = document.activeElement;
    const focusKey = act && act.dataset ? act.dataset.k : null;
    const old = screenEl.firstElementChild;
    const top = same && old ? old.scrollTop : 0;
    const scr = M.screen(phase);
    screenEl.replaceChildren(scr);
    if (same) scr.scrollTop = top;
    statusBar();
    const tb = M.tabbar();
    tabSlot.replaceChildren(...(tb ? [tb] : []));
    // 시트: 새로 열림 = 스프링, 시트 → 시트 = 높이 이어짐, 닫힘 = 아래로(화면 전환과 겹치면 View Transitions가 맡음)
    const sheetKey = ui.sheet ? ui.sheet.key : null;
    layer.replaceChildren();
    const hadSheet = !!(oldSheet && lastSheet);
    if (ui.sheet) {
      const sh = M.sheetEl();
      const fresh = sheetKey !== lastSheet;
      const scrim = h('div', { class: 'scrim', onclick: () => M.closeSheet() });
      layer.append(scrim, sh);
      if (fresh) {
        MO.sheetIn(sh, scrim, hadSheet ? { h: oldSheetH } : null);
        if (hadSheet && !(nav && nav.vt)) MO.sheetOut(oldSheet, null, layerOut, true);
      }
    } else if (hadSheet && !(nav && nav.vt)) MO.sheetOut(oldSheet, oldScrim, layerOut, false);
    screenEl.inert = !!ui.sheet;
    tabSlot.inert = !!ui.sheet;
    // 토스트: 같은 토스트면 노드를 유지해 다시 그릴 때 등장 애니메이션이 반복되지 않게
    const curToast = toastSlot.firstElementChild;
    if (!ui.toast) toastSlot.replaceChildren();
    else if (!curToast || curToast.dataset.id !== String(ui.toast.id)) toastSlot.replaceChildren(h('div', { class: 'toast' + (tb ? '' : ' no-tab'), role: 'status', 'aria-live': 'polite', 'data-id': String(ui.toast.id) }, ui.toast.msg));
    else curToast.classList.toggle('no-tab', !tb);
    // 포커스
    if (ui.sheet && sheetKey !== lastSheet) {
      if (!lastSheet) sheetOpener = focusKey;
      const f = layer.querySelector('.sheet button:not([disabled]), .sheet input, .sheet [tabindex="0"]');
      if (f) f.focus({ preventScroll: true });
    } else if (ui.sheet && focusKey) {
      const el = layer.querySelector('[data-k="' + focusKey + '"]'); if (el) el.focus({ preventScroll: true });
    } else if (!ui.sheet && lastSheet && same) {
      const el = sheetOpener && phone.querySelector('[data-k="' + sheetOpener + '"]'); if (el) el.focus({ preventScroll: true });
      sheetOpener = null;
    } else if (!same) {
      const t = phone.querySelector('#ring-title, #scr-title'); if (t) t.focus({ preventScroll: true });
      sheetOpener = null;
    } else if (focusKey) {
      const el = phone.querySelector('[data-k="' + focusKey + '"]'); if (el && el !== document.activeElement) el.focus({ preventScroll: true });
    }
    // 모션: 전환 대체 경로 → 선택 표시 차이 → 링 그리기·울림 등장·결과 → 목록 위치
    if (nav && !same) MO.enter(scr, nav);
    MO.diff(phone, snap, nav);
    if (nav && !same) {
      if (ui.route.name === 'ring') MO.ringIn(scr, phone);
      else MO.drawDials(scr);
      if (nav.kind === 'ring-out') MO.ringOut(nav.fx, phone, fxEl);
    }
    if (ui.route.name === 'today') MO.list(scr, { glow: !!(nav && nav.from === 'edit') });
    lastRoute = routeKey;
    lastRouteObj = ui.route;
    lastStackLen = ui.stack.length;
    lastDraft = ui.route.name === 'edit' && ui.draft ? { id: ui.draft.id, isNew: !!ui.draft._isNew } : null;
    lastSheet = sheetKey;
    fit();
  }
  function renderWeb() {
    const ui = U();
    const act = document.activeElement;
    const focusKey = act && act.dataset ? act.dataset.k : null;
    const phase = globalPhase();
    const snap = lastView === 'web' ? MO.snapshot(stageEl) : null;
    const win = LA.web.render(phase);
    stageEl.replaceChildren(win);
    if (lastView !== 'web') lastWebPhase = null;
    if (lastWebPhase && lastWebPhase !== phase) MO.sky(win.querySelector('.skyhost'), lastWebPhase, phase);
    lastWebPhase = phase;
    MO.diff(win, snap, null);
    const drawerKey = ui.webDrawer ? (ui.webDrawer.id || 'new') : null;
    if (drawerKey && drawerKey !== lastDrawer) { const f = win.querySelector('.drawer select, .drawer input'); if (f) f.focus(); }
    else if (focusKey) { const el = win.querySelector('[data-k="' + focusKey + '"]'); if (el) el.focus({ preventScroll: true }); }
    else if (lastView !== 'web') { const t = win.querySelector('#web-title'); if (t) t.focus({ preventScroll: true }); }
    lastDrawer = drawerKey;
  }

  /* ---------- 시작 ---------- */
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('at')) LA.setDemoClock(p.get('at'));
    if (p.get('reset')) LA.store.reset(p.get('reset') === 'first' ? 'first' : 'demo');
    const ui = U();
    if (p.get('sky')) ui.skyMode = p.get('sky');
    if (p.get('shot') === '1') { document.body.classList.add('shot'); document.documentElement.style.setProperty('--phone-r', '0px'); }
    if (p.has('rm')) { ui.reduceMotion = p.get('rm') === '1'; MO.setReduce(ui.reduceMotion); }
    if (p.get('spd')) MO.setSpeed(+p.get('spd'));
    if (p.has('offline')) S().online = p.get('offline') !== '1';
    ui.ringLocked = p.get('lock') === '1';
    ui.ringMulti = p.get('multi') === '1';
    const scr = p.get('screen');
    if (scr) openScreen(scr);
    else if (!S().onboarded && !S().alarms.length) { ui.route = { name: 'welcome' }; app.render(); }
    else app.render();
  }
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    const ui = U();
    if (ui.view === 'web' && ui.webDrawer) { ui.webDrawer = null; app.render(); return; }
    if (ui.sheet) { M.closeSheet(); }
  });
  window.addEventListener('resize', fit);
  window.addEventListener('hashchange', applyHash);
  setInterval(() => { M.tickRing(); }, 1000);
  setInterval(() => { if (U().view === 'app') statusBar(); }, 20000);

  buildViewer();
  applyHash();
})();
