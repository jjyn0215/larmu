/* 라우터·뷰어·액션·울림 시뮬레이션·포커스 관리. */
(function () {
  'use strict';
  const { h, icon } = window.Dom;
  const U = window.UI;
  const St = window.Store;
  const M = window.Motion;

  const S0 = St.load();
  const App = {
    S: S0,
    ui: {
      mode: 'app', theme: 'light', screen: S0.onboarded ? 'today' : 'onboard', params: {}, stack: [],
      offline: false, lock: false, multi: false, sheet: null, toastTimer: null,
    },
  };
  window.App = App;
  const ui = App.ui;
  const S = () => App.S;

  App.save = () => St.save(App.S);

  /* ───────── 화면 목록·노트 ───────── */
  const MB = (id) => 'https://mobbin.com/screens/' + id;
  const MF = (id) => 'https://mobbin.com/flows/' + id;
  const SCREENS = [
    ['onboard', '01', '첫 시작'], ['permission', '02', '권한 안내'], ['firstAlarm', '03', '첫 알람'],
    ['today', '04', '오늘'], ['edit', '05', '알람 편집(그룹)'], ['ring', '06', '울림'], ['after', '07', '해제 후 아침 인사'],
    ['groups', '08', '함께'], ['group', '09', '그룹 상세'], ['invite', '10', '초대 미리보기'], ['join', '11', '가입 단계'],
    ['history', '12', '기록'], ['profile', '13', '프로필·울림 준비'], ['web', '14', '웹 관리'],
  ];
  const NOTES = {
    onboard: { p: [['Headspace 환영: 위 일러스트 + 아치형 흰 패널 + 큰 알약 버튼', MF('7cdc08c0-3bcb-4882-90dd-5cf92019616f')], ['Calm 첫 화면: 한 문장만 띄우는 그라디언트', MF('38549b00-2fe8-4fd1-914b-13c4905db245')]],
      k: ['무연령 ‘바로 알람 만들기’가 첫 버튼', '그룹은 16+ 자기 확인 → Google(모사)', '초대 링크 진입'] },
    permission: { p: [['Headspace 체험 안내: 아이콘 점이 이어진 세로 타임라인', MF('7cdc08c0-3bcb-4882-90dd-5cf92019616f')], ['Calm 리마인더: 가운데 아이콘 원 + 설명 + 알약', MB('f8a32877-5740-4fe0-94d9-4742c73aae72')]],
      k: ['기능별 이유를 한 줄로', '거절해도 편집 가능(FR-002)', '알림 허용은 Android 시스템 대화상자 모사'] },
    firstAlarm: { p: [['Calm 리마인더: 시간 알약 + 요일 체크 원', MF('c815a14b-e935-4084-a547-95121ece5bd7')], ['Headspace 질문형 제목 + 하단 고정 큰 버튼', MF('31b21791-dec6-448a-8253-648f5ebbba3e')]],
      k: ['로그인 없이 이 기기에 저장(FR-001)', '휠 대신 ▲▼ 스테퍼(키보드·TalkBack 친화)'] },
    today: { p: [['Calm 홈: 화면 위를 채운 풍경 + 인사', MB('ef1a6269-491a-47c4-8056-4001889880bd')], ['Headspace Today: 시간대 구획 + 점선 타임라인', MB('c7fcbf0d-0846-43a4-a0b5-89e681b6f4ce')], ['Calm 미니 플레이어 → 스누즈 바', MB('e26bfbb5-3a25-4510-9992-d3bf5be279bb')]],
      k: ['다음 울림·남은 시간·개인/그룹·울릴 기기', '스위치 = 개인 켜기 / 그룹 내 참여', '배지: 꺼짐·참여 안 함·동기화 대기·원격 미확인·스누즈 중', '준비 상태는 문제가 있을 때만'] },
    edit: { p: [['Calm 리마인더: 시간 알약·요일 원·시트', MF('c815a14b-e935-4084-a547-95121ece5bd7')], ['Calm 추천 시트: 테두리 선택 알약', MB('f7b6055d-a700-4807-b055-7d43e50bd120')], ['Headspace 체험 타임라인 → 다음 울림 3회', MF('7cdc08c0-3bcb-4882-90dd-5cf92019616f')]],
      k: ['해제·스누즈 범위 분리, 기본 내 기기만', '그룹 전체는 해당 원격 동의를 켰을 때만', '원격 동의 2종 기본 꺼짐 · 끄면 즉시 철회', '멤버는 일정 잠금, 내 설정만'] },
    ring: { p: [['Headspace 플레이어: 겹친 따뜻한 띠 + 가운데 큰 원 버튼', MB('d5b9ff12-33e0-4ec4-ae64-82c70e68ba0d')], ['Headspace “Breathe in”: 아래에서 떠오르는 큰 원', MF('31b21791-dec6-448a-8253-648f5ebbba3e')], ['Calm 호흡 화면: 천천히 커졌다 작아지는 점', MB('fec18d50-a7b6-4299-a5c1-824842e8cc06')]],
      k: ['해 = 해제(168px), 스누즈 알약(76px) 분리', '버튼 아래 현재 범위, 남은 스누즈 점', '“이 기기만 해제” 탈출', '버튼은 등장 애니메이션 없이 즉시 누름', '잠금 화면이면 이름 “알람”만'] },
    after: { p: [['Headspace “That’s great to hear”: 물결 띠 머리 + 가운데 제목', MB('b63e2a78-b109-4a51-b103-32e40e641f5a')], ['Headspace 세션 끝: 노란 머리 + 문장 + 완료', MB('b5f5652b-3033-4f25-8d19-8c93583dd184')], ['Calm 세션 뒤 “Take a deep breath”', MB('f82ec52f-f9d3-42eb-9073-db5ea575d00f')]],
      k: ['차분한 인사 + 해제 범위 결과', '숨 고르기는 제안(PRD 밖)', '“해제는 기상 증명이 아님” 고정 문구'] },
    groups: { p: [['Headspace Explore: 오른쪽 아래로 넘치는 일러스트 카드', MB('d05b1798-9389-4073-999b-693b84cca19e')], ['Headspace 게스트 패스: 겹친 두 원', MB('cb9c8eeb-c6d2-46e3-80b6-fe2b808916f9')]],
      k: ['받은 초대 카드', '그룹별 다음 알람·내 참여 n/m', '비로그인이면 계정 안내(16+)'] },
    group: { p: [['Headspace Sleep: 곡선 바닥 일러스트 머리 + 가운데 제목', MF('8b513deb-2b55-46ea-b910-e70cfcc75708')], ['Headspace 확인 대화상자·하단 시트', MB('ccd4130d-a5ab-4baa-aa88-fd230f116a4f')]],
      k: ['공개 멤버만 상태, 나머지는 “N명 현황 비공개”', '본인 해제 vs 그룹 해제 적용 구분', '랭킹·비난 문구 없음', '내 응답 공개 기본 꺼짐'] },
    invite: { p: [['Headspace 환영 레이아웃(일러스트 + 아치 패널)', MF('7cdc08c0-3bcb-4882-90dd-5cf92019616f')], ['Headspace 게스트 패스 일러스트(겹친 원)', MB('cb9c8eeb-c6d2-46e3-80b6-fe2b808916f9')]],
      k: ['그룹·초대자·멤버 수·공유 정보', '링크만으로 가입·울림 활성화 안 됨'] },
    join: { p: [['Headspace 프로그램: 번호 원 진행', MB('cda46030-4c2b-4b7c-b6f1-6e08db0ddf96')], ['Headspace “What’s on your mind?” 체크 목록', MF('31b21791-dec6-448a-8253-648f5ebbba3e')]],
      k: ['표시 이름 → 참여 알람(모두 꺼짐) → 응답 공개(기본 안 함)'] },
    history: { p: [['Headspace 활동 기록: 날짜별 썸네일 타임라인', MB('e779c6a0-bcdf-47e5-ad1b-77d69d21efa0')], ['Calm 주간 원(연속 기록) → 점수 없는 이번 주 요약', MB('f2dbc8b8-cd62-4853-b6bc-b2c34e1ae7ae')]],
      k: ['해제·스누즈·자동 종료·결과 미확인·그룹 해제 적용·시험', '연속 기록·점수 없음'] },
    profile: { p: [['Headspace 프로필: 동심원 무지개 머리 + 아바타', MB('bb0004ec-e553-4e4d-a10e-1e21e59c8781')], ['Calm 설정 목록(스위치·아이콘)', MF('c815a14b-e935-4084-a547-95121ece5bd7')]],
      k: ['준비 상태 5항목 · 해결 버튼', '1분 시험 울림 → “실제로 들렸나요?”', '기기 5대 제한 · 웹은 알람 기기 아님', '본인 데이터 JSON 내보내기'] },
    web: { p: [['Headspace 웹: 가운데 열 + 구석의 큰 해 일러스트', MB('f8868d26-69a4-4505-9174-2aea51539bee')], ['Headspace 웹 프로필: 크림 카드 + 통계 + Edit 알약', MB('eb779774-44d9-4e03-9abe-dde5ad2ac9c8')]],
      k: ['고정 배너 “이 브라우저는 알람을 울리지 않아요”', '해제·스누즈 버튼 없음', '저장 → 적용 대기 → 적용됨'] },
  };

  /* ───────── 뷰어 ───────── */
  const viewer = document.getElementById('viewer');
  let phoneEl, screenEl, sheetLayer, toastLayer, stageEl, listEl, notesEl, webEl;

  function seg(label, opts, val, on) {
    return h('div', { class: 'v-seg', role: 'radiogroup', 'aria-label': label }, opts.map(([v, l]) =>
      h('button', { type: 'button', role: 'radio', 'aria-checked': String(v === val), class: v === val ? 'on' : '', onclick: () => on(v), text: l })));
  }
  function pressBtn(label, pressed, on) {
    return h('button', { type: 'button', class: 'v-btn', 'aria-pressed': String(!!pressed), onclick: on, text: label });
  }
  function buildViewer() {
    viewer.textContent = '';
    const bar = h('header', { class: 'v-bar' },
      h('p', { class: 'v-title' }, window.Screens.brandMark(26), h('b', { text: 'Let’s alarm' }), h('span', { text: 'Headspace·Calm 편 — 햇살 아침' })),
      h('div', { class: 'v-ctrls' },
        seg('화면 종류', [['app', 'Android 앱'], ['web', '웹 관리']], ui.mode, (v) => { ui.mode = v; if (v === 'web') ui.screen = 'web'; else if (ui.screen === 'web') ui.screen = 'today'; full(); }),
        seg('테마', [['light', '아침'], ['dark', '밤']], ui.theme, (v) => { ui.theme = v; full(); }),
        pressBtn('모션 줄이기', M.force, () => { M.force = !M.force; M.sync(); full(); }),
        pressBtn('오프라인', ui.offline, () => { ui.offline = !ui.offline; full(); }),
        pressBtn('잠금 화면', ui.lock, () => { ui.lock = !ui.lock; full(); }),
        h('button', { type: 'button', class: 'v-btn accent', onclick: () => { ui.mode = 'app'; buildViewer(); App.act.ring(pickRingAlarm()); }, text: '울림 시뮬레이션' }),
        h('button', { type: 'button', class: 'v-btn', onclick: () => reset('demo'), text: '데모 데이터' }),
        h('button', { type: 'button', class: 'v-btn', onclick: () => reset('first'), text: '첫 실행부터' })));
    listEl = h('nav', { class: 'v-list', 'aria-label': '화면 목록' });
    stageEl = h('div', { class: 'v-stage' });
    notesEl = h('aside', { class: 'v-notes', 'aria-label': '디자인 노트' });
    viewer.append(bar, h('div', { class: 'v-body' }, listEl, stageEl, notesEl));
    phoneEl = h('div', { class: 'phone' });
    screenEl = h('div', { class: 'screen' });
    sheetLayer = h('div', { class: 'sheet-layer' });
    toastLayer = h('div', { class: 'toast-layer', role: 'status', 'aria-live': 'polite' });
    phoneEl.append(screenEl, sheetLayer, toastLayer);
    webEl = h('div', { class: 'web-frame' });
  }
  function pickRingAlarm() {
    const a = S().alarms.find((x) => x.id === 'g1a' && x.joined) || S().alarms.find(St.active) || S().alarms[0];
    return a ? a.id : null;
  }
  function renderList() {
    listEl.textContent = '';
    listEl.appendChild(h('p', { class: 'v-list-t', text: '화면' }));
    listEl.appendChild(h('ol', null, SCREENS.map(([id, n, l]) => h('li', null,
      h('button', { type: 'button', class: 'v-item' + (ui.screen === id ? ' on' : ''), 'aria-current': ui.screen === id ? 'page' : null, onclick: () => jump(id) },
        h('span', { class: 'v-n', text: n }), h('span', { text: l }))))));
    listEl.appendChild(h('p', { class: 'v-hint', text: '목록 이동은 즉시 바뀌어요. 모션은 화면 안에서 눌러 보세요(탭·카드·스위치·해·스누즈).' }));
  }
  function renderNotes() {
    const n = NOTES[ui.screen] || NOTES.today;
    const label = (SCREENS.find((x) => x[0] === ui.screen) || [])[2] || '';
    notesEl.textContent = '';
    notesEl.append(
      h('h2', { class: 'v-notes-t', text: label }),
      h('p', { class: 'v-notes-k', text: '빌려 온 패턴 (Mobbin)' }),
      h('ul', { class: 'v-pat' }, n.p.map(([t, url]) => h('li', null, h('a', { href: url, target: '_blank', rel: 'noopener noreferrer', text: t })))),
      h('p', { class: 'v-notes-k', text: '이 화면이 지키는 것' }),
      h('ul', { class: 'v-pol' }, n.k.map((t) => h('li', { text: t }))),
      h('p', { class: 'v-fine', text: 'Mobbin 링크는 외부 사이트예요(시안 자체는 외부 요청 0). 이미지·로고·캐릭터는 가져오지 않았어요.' }));
  }

  function jump(id) {
    closeSheetNow();
    ui.stack = [];
    if (id === 'web') { ui.mode = 'web'; ui.screen = 'web'; full(); return; }
    ui.mode = 'app';
    ui.params = {};
    if (id === 'edit') { const a = S().alarms.find((x) => x.id === 'g1a') || S().alarms[0]; if (a) { ui.draft = JSON.parse(JSON.stringify(a)); ui.params = { id: a.id }; } else ui.draft = newDraft(); ui.stack = [{ screen: 'today', params: {} }]; }
    if (id === 'ring') { const aid = pickRingAlarm(); if (!aid) { App.toast('울릴 알람이 없어요. 먼저 만들어 주세요.'); return; } ui.ringing = { alarmId: aid, startedAt: Date.now() }; }
    if (id === 'after') {
      const a = S().alarms.find((x) => x.id === 'g1a') || S().alarms[0];
      ui.after = { alarmId: a ? a.id : null, name: a ? a.name : '알람', at: Date.now(), scope: a && a.kind === 'group' ? a.dismissScope : 'self', groupId: a && a.kind === 'group' ? a.groupId : null, pending: false, applied: 1 };
    }
    if (id === 'group') { ui.params = { id: (S().groups[0] || {}).id }; ui.stack = [{ screen: 'groups', params: {} }]; }
    if (id === 'invite') { ui.params = { id: 'inv1' }; ui.stack = [{ screen: 'groups', params: {} }]; }
    if (id === 'join') { ui.params = { id: (S().invites[0] || {}).id || 'inv1', step: 2 }; ui.stack = [{ screen: 'groups', params: {} }]; if (!S().invites.length) S().invites = St.demoSeed().invites; }
    if (id === 'profile') ui.stack = [{ screen: 'today', params: {} }];
    if (id === 'permission' || id === 'firstAlarm') ui.stack = [{ screen: 'onboard', params: {} }];
    ui.screen = id;
    ui.heroShown = false;
    full();
  }

  function reset(kind) {
    App.S = kind === 'first' ? St.firstSeed() : St.demoSeed();
    App.save();
    Object.assign(ui, { screen: kind === 'first' ? 'onboard' : 'today', params: {}, stack: [], ringing: null, after: null, draft: null, first: null, join: null, heroShown: false, mode: 'app' });
    closeSheetNow();
    full();
    App.toast(kind === 'first' ? '첫 실행 상태예요. 로그인 없이 시작해요.' : '데모 데이터로 돌아왔어요.');
  }

  /* ───────── 렌더 ───────── */
  const BUILDERS = () => ({
    onboard: window.Screens.onboard, permission: window.Screens.permission, firstAlarm: window.Screens.firstAlarm,
    today: window.Screens.today, edit: window.Screens.edit, groups: window.Screens.groups, group: window.Screens.group,
    invite: window.Screens.invite, join: window.Screens.join, history: window.Screens.history, profile: window.Screens.profile,
    ring: window.Ring.ring, after: window.Ring.after,
  });
  let lastKey = '';

  function full() {
    document.documentElement.dataset.theme = ui.theme;
    M.sync();
    buildViewer();
    renderList();
    renderNotes();
    lastKey = '';
    render({ focus: false });
    fitPhone();
    syncHash();
  }

  App.render = function (opts = {}) {
    document.documentElement.dataset.theme = ui.theme;
    if (ui.mode === 'web') {
      stageEl.textContent = '';
      webEl.textContent = '';
      webEl.appendChild(window.Web.web());
      stageEl.appendChild(webEl);
      stageEl.classList.add('is-web');
      return;
    }
    stageEl.classList.remove('is-web');
    if (!phoneEl.isConnected) { stageEl.textContent = ''; stageEl.appendChild(phoneEl); }
    const key = ui.screen + ':' + JSON.stringify(ui.params || {});
    const same = key === lastKey;
    const prevScroll = same ? (screenEl.querySelector('.scroll') || {}).scrollTop || 0 : 0;
    const build = BUILDERS()[ui.screen] || window.Screens.today;
    const node = build();
    screenEl.textContent = '';
    phoneEl.dataset.screen = ui.screen;
    screenEl.append(U.statusbar(ui.theme === 'dark'), node);
    if (same) { const sc = screenEl.querySelector('.scroll'); if (sc) sc.scrollTop = prevScroll; }
    if (!same) {
      lastKey = key;
      if (opts.focus !== false) {
        const t = screenEl.querySelector('h1[tabindex="-1"]');
        if (t) t.focus({ preventScroll: true });
      }
      if (opts.rise !== false) M.riseIn(screenEl, { delay: opts.riseDelay || 120 });
      if (listEl) { renderList(); renderNotes(); }
      syncHash();
    }
  };
  const render = App.render;

  function fitPhone() {
    if (!stageEl || ui.mode === 'web') return;
    const avail = window.innerHeight - 78;
    const k = Math.min(1, avail / 940);
    stageEl.style.setProperty('--phone-k', String(k));
  }
  window.addEventListener('resize', fitPhone);

  function syncHash() {
    const p = new URLSearchParams();
    p.set('screen', ui.mode === 'web' ? 'web' : ui.screen);
    if (ui.theme === 'dark') p.set('theme', 'dark');
    if (M.force) p.set('motion', 'reduce');
    if (ui.offline) p.set('offline', '1');
    if (ui.lock) p.set('lock', '1');
    try { history.replaceState(null, '', '#' + p.toString()); } catch (e) { /* file:// 일부 환경 */ }
  }

  /* ───────── 이동 ───────── */
  App.go = function (screen, params = {}, type = 'push', sharedEl) {
    if (screen === 'edit') ui.draft = params.id ? JSON.parse(JSON.stringify(S().alarms.find((a) => a.id === params.id))) : newDraft();
    const doIt = () => {
      if (type !== 'back' && type !== 'step') ui.stack.push({ screen: ui.screen, params: ui.params });
      if (type === 'step') { /* 같은 화면 단계 이동은 스택에 쌓지 않는다 */ }
      ui.screen = screen; ui.params = params;
      render();
    };
    if (sharedEl && type === 'hero') sharedEl.style.viewTransitionName = 'hero';
    M.transition(doIt, type, () => screenEl.querySelector('.page, .ring, .after'));
  };
  App.back = function () {
    closeSheetNow();
    const prev = ui.stack.pop() || { screen: S().onboarded ? 'today' : 'onboard', params: {} };
    const fromGroup = ui.screen === 'group' && prev.screen === 'groups';
    const gid = ui.params && ui.params.id;
    M.transition(() => {
      ui.screen = prev.screen; ui.params = prev.params || {}; render();
      if (fromGroup) { const el = screenEl.querySelector('[data-gid="' + gid + '"] .gcard-art'); if (el) el.style.viewTransitionName = 'hero'; }
    }, fromGroup ? 'hero-back' : 'back', () => screenEl.querySelector('.page'));
  };
  App.tab = function (id) {
    if (ui.screen === id) { const sc = screenEl.querySelector('.scroll'); if (sc) sc.scrollTo({ top: 0, behavior: M.reduced() ? 'auto' : 'smooth' }); return; }
    ui.stack = [];
    M.transition(() => { ui.screen = id; ui.params = {}; render(); }, 'tab', () => screenEl.querySelector('.page'));
  };

  function newDraft() {
    return { id: null, kind: 'personal', h: 7, m: 0, days: [1, 2, 3, 4, 5], name: '', emblem: 'sunhill', enabled: true, sound: true, vibrate: true, snoozeMin: 5 };
  }

  /* ───────── 시트 ───────── */
  App.sheet = function (name, params = {}, opener) {
    const fresh = !ui.sheet;
    if (fresh) ui.sheetOpener = opener || document.activeElement;
    ui.sheet = { name, params };
    const spec = window.Sheets[name](params);
    const tid = 'sh-t-' + name;
    const sys = spec.variant === 'android' || spec.variant === 'system';
    const panel = h('div', { class: 'sheet' + (spec.variant ? ' v-' + spec.variant : ''), role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': tid },
      sys ? null : h('span', { class: 'sheet-handle', 'aria-hidden': 'true' }),
      sys ? null : U.roundBtn('close', '닫기', () => App.closeSheet(), 'sheet-x'),
      h('h2', { class: 'sheet-t', id: tid, text: spec.title, tabindex: '-1' }),
      h('div', { class: 'sheet-body' }, spec.body));
    const scrim = h('div', { class: 'scrim', onclick: () => App.closeSheet() });
    sheetLayer.textContent = '';
    sheetLayer.append(scrim, panel);
    sheetLayer.classList.add('open');
    if (fresh) M.sheetIn(panel, scrim);
    else M.animate(panel.querySelector('.sheet-body'), [{ opacity: 0, transform: 'translateY(8px)' }, { opacity: 1, transform: 'none' }], { duration: 360, easing: M.ease.dawn });
    panel.querySelector('.sheet-t').focus({ preventScroll: true });
  };
  App.closeSheet = function () {
    if (!ui.sheet) return Promise.resolve();
    const panel = sheetLayer.querySelector('.sheet'), scrim = sheetLayer.querySelector('.scrim');
    ui.sheet = null;
    return M.sheetOut(panel, scrim).then(() => {
      if (ui.sheet) return;
      sheetLayer.textContent = ''; sheetLayer.classList.remove('open');
      const op = ui.sheetOpener; ui.sheetOpener = null;
      if (op && op.isConnected) op.focus({ preventScroll: true });
      else { const t = screenEl.querySelector('h1[tabindex="-1"]'); if (t) t.focus({ preventScroll: true }); }
    });
  };
  function closeSheetNow() {
    ui.sheet = null; ui.sheetOpener = null;
    if (sheetLayer) { sheetLayer.textContent = ''; sheetLayer.classList.remove('open'); }
  }

  // Esc 닫기 + Tab 가두기(시트·울림 화면)
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && ui.sheet) { e.preventDefault(); App.closeSheet(); return; }
    if (e.key !== 'Tab') return;
    const scope = ui.sheet ? sheetLayer.querySelector('.sheet') : (ui.screen === 'ring' && ui.mode === 'app' ? screenEl.querySelector('.ring') : null);
    if (!scope) return;
    const f = [...scope.querySelectorAll('button:not([disabled]), input, a[href], [tabindex="0"]')].filter((x) => x.offsetParent !== null);
    if (!f.length) return;
    const i = f.indexOf(document.activeElement);
    if (e.shiftKey && (i <= 0)) { e.preventDefault(); f[f.length - 1].focus(); }
    else if (!e.shiftKey && (i === f.length - 1 || i < 0)) { e.preventDefault(); f[0].focus(); }
  });

  /* ───────── 토스트·막간 ───────── */
  App.toast = function (msg) {
    if (!toastLayer) return;
    toastLayer.textContent = '';
    const t = h('p', { class: 'toast' }, icon('sun', 18), h('span', { text: msg }));
    toastLayer.appendChild(t);
    M.animate(t, [{ opacity: 0, transform: 'translateY(16px) scale(.96)' }, { opacity: 1, transform: 'none' }], { duration: 520, easing: M.ease.pop });
    clearTimeout(ui.toastTimer);
    ui.toastTimer = setTimeout(() => { M.fadeOut(t, 360); }, 3000);
  };
  function interlude(text, ms = 1500) {
    const el = h('div', { class: 'interlude', role: 'status' }, h('p', { class: 'il-t', text }), window.Art.cloudBank());
    phoneEl.appendChild(el);
    M.animate(el, [{ opacity: 0 }, { opacity: 1 }], { duration: 360 });
    M.animate(el.querySelector('.art-cloudbank'), [{ transform: 'translateY(60%)' }, { transform: 'none' }], { duration: 1100, easing: M.ease.dawn });
    return new Promise((res) => setTimeout(() => { res(); M.fadeOut(el, 480); }, M.reduced() ? 400 : ms));
  }

  /* ───────── 액션 ───────── */
  const act = {};
  App.act = act;
  const findA = (id) => S().alarms.find((a) => a.id === id);
  const pushHist = (e) => { S().history.unshift(Object.assign({ id: 'h' + Date.now() + Math.random().toString(36).slice(2, 5), at: Date.now() }, e)); };

  act.toggleAlarm = function (id, v, el) {
    const a = findA(id); if (!a) return;
    if (a.kind === 'personal') a.enabled = v; else a.joined = v;
    App.save();
    const li = el && el.closest('.tl-item');
    if (li) {
      li.classList.toggle('on', v);
      const node = li.querySelector('.tl-node');
      if (node) { node.textContent = ''; node.appendChild(icon(v ? 'sun' : 'moon', 18)); M.pop(node, 1.22); }
    }
    App.toast(a.kind === 'group' ? (v ? '이 기기에서 받을게요 · 다른 멤버는 그대로예요' : '이 기기에서 그만 받아요') : (v ? '알람을 켰어요' : '알람을 껐어요'));
    setTimeout(() => render(), 440);
  };

  act.createFirst = function () {
    const d = ui.first;
    if (!d.days.length) d.days = [];
    const a = { id: 'a' + Date.now(), kind: 'personal', h: d.h, m: d.m, days: d.days, name: d.name.trim() || '아침 알람', emblem: 'sunhill', enabled: true, sound: true, vibrate: true, snoozeMin: 5 };
    S().alarms.push(a); S().onboarded = true; App.save();
    ui.stack = []; ui.first = null; ui.heroShown = false;
    M.transition(() => { ui.screen = 'today'; ui.params = {}; render(); }, 'push', () => screenEl.querySelector('.page'));
    const t = St.nextRing(a);
    App.toast(t ? St.dayWord(t) + ' ' + St.fmt(a.h, a.m) + '에 깨워 드릴게요' : '알람을 만들었어요');
  };

  act.saveDraft = function () {
    const d = ui.draft;
    d.name = (d.name || '').trim();
    let a;
    if (!d.id) {
      a = Object.assign({}, d, { id: (d.kind === 'group' ? 'g' : 'a') + Date.now(), name: d.name || (d.kind === 'group' ? '그룹 알람' : '알람'), emblem: d.kind === 'group' ? 'cloud' : 'sunhill' });
      if (a.kind === 'group') a.pendingSync = true;
      S().alarms.push(a);
    } else {
      a = findA(d.id);
      const wasGroupSchedule = a.kind === 'group' && (a.h !== d.h || a.m !== d.m || a.days.join() !== d.days.join());
      Object.assign(a, d);
      if (wasGroupSchedule) a.pendingSync = true;
    }
    App.save();
    if (a.pendingSync) setTimeout(() => { const x = findA(a.id); if (x && !ui.offline) { x.pendingSync = false; App.save(); if (ui.screen === 'today') render(); } }, 2600);
    const t = St.nextRing(a);
    App.back();
    App.toast(a.pendingSync ? '저장했어요 · 그룹에 공유하는 중이에요' : (St.active(a) && t ? '저장했어요 · ' + St.dayWord(t) + ' ' + St.fmt(a.h, a.m) + '에 울려요' : '저장했어요'));
  };

  // 원격 동의: 켜기는 시트에서 확정, 끄기는 즉시 철회(저장 버튼과 무관하게 바로 반영)
  act.consent = function (kind, v) {
    const d = ui.draft;
    if (v) { App.sheet('consent', { kind }); return; }
    const key = kind === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
    const sk = kind === 'dismiss' ? 'dismissScope' : 'snoozeScope';
    d[key] = false; d[sk] = 'self';
    const a = d.id && findA(d.id); if (a) { a[key] = false; a[sk] = 'self'; App.save(); }
    render();
    App.toast('철회했어요 · 이 기기에서 바로 막고 범위는 내 기기만으로 돌렸어요');
  };
  act.consentConfirm = function (kind) {
    const d = ui.draft;
    const key = kind === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
    d[key] = true;
    const a = d.id && findA(d.id); if (a) { a[key] = true; App.save(); }
    App.closeSheet().then(() => { render(); App.toast('허용했어요 · 이제 ‘그룹 전체’를 고를 수 있어요'); });
  };
  act.share = function (gid, v) {
    const g = S().groups.find((x) => x.id === gid);
    if (v) { App.sheet('share', { id: gid }); return; }
    g.myShare = false; App.save(); render();
    App.toast('공개를 껐어요 · 지난 기록도 그룹에서 숨겼어요');
  };
  act.shareConfirm = function (gid) {
    const g = S().groups.find((x) => x.id === gid); g.myShare = true; App.save();
    App.closeSheet().then(() => { render(); App.toast('공개했어요 · 언제든 끌 수 있어요'); });
  };

  /* 울림 시뮬레이션 */
  act.ring = function (alarmId, test) {
    if (!alarmId && !test) { App.toast('울릴 알람이 없어요'); return; }
    closeSheetNow();
    ui.ringing = { alarmId, test: !!test, startedAt: Date.now() };
    if (!test && S().snooze[alarmId]) S().snooze[alarmId].until = 0;
    if (ui.screen !== 'ring') ui.stack = [];
    ui.screen = 'ring'; ui.params = {};
    lastKey = '';
    render({ rise: false });
    phoneEl.classList.remove('ring-enter'); void phoneEl.offsetWidth; phoneEl.classList.add('ring-enter');
  };

  act.dismiss = function (scope, btn, all) {
    const r = ui.ringing; if (!r) return;
    const a = window.Ring.ringAlarm();
    if (r.test) {
      ui.ringing = null; ui.screen = ui.testFrom || 'today'; ui.params = {}; lastKey = '';
      render(); App.sheet('heard', {});
      return;
    }
    const g = a.kind === 'group' ? S().groups.find((x) => x.id === a.groupId) : null;
    pushHist({ alarmId: a.id, name: a.name, emblem: a.emblem, kind: 'dismiss', scope, src: '이 기기', occ: St.fmt(a.h, a.m) });
    delete S().snooze[a.id];
    if (g) { S().myStatus = S().myStatus || {}; S().myStatus[g.id] = { status: 'dismissed', at: St.fmt(new Date().getHours(), new Date().getMinutes()) }; }
    App.save();
    ui.ringing = null;
    ui.after = { alarmId: a.id, name: ui.lock ? '알람' : a.name, at: Date.now(), scope, groupId: g ? g.id : null, pending: scope === 'group', applied: 0 };
    if (scope === 'group' && g) {
      const go = () => {
        if (ui.offline) return;
        const targets = g.members.filter((m) => m.consentDismiss && m.status !== 'dismissed');
        targets.forEach((m) => { m.status = 'applied'; m.by = S().me.name; m.at = St.fmt(new Date().getHours(), new Date().getMinutes()); });
        g.updated = St.fmt(new Date().getHours(), new Date().getMinutes());
        if (ui.after) { ui.after.pending = false; ui.after.applied = targets.length; }
        App.save();
        if (ui.screen === 'after' || ui.screen === 'group') { render(); }
      };
      setTimeout(go, 1800);
    }
    const toAfter = () => { ui.screen = 'after'; ui.params = {}; lastKey = ''; render({ riseDelay: 260 }); };
    if (M.reduced()) { toAfter(); if (all) App.toast('이 기기의 현재 알람을 모두 껐어요(그룹에는 보내지 않아요)'); return; }
    M.bloom(btn, phoneEl, getComputedStyle(document.documentElement).getPropertyValue('--sun-core').trim() || '#FFCB63', 760).then((veil) => {
      toAfter();
      M.fadeOut(veil, 700);
      if (all) App.toast('이 기기의 현재 알람을 모두 껐어요(그룹에는 보내지 않아요)');
    });
  };

  act.snooze = function (scope, btn) {
    const r = ui.ringing; if (!r) return;
    const a = window.Ring.ringAlarm();
    const sz = S().snooze[a.id] || (S().snooze[a.id] = { used: 0, until: 0 });
    if (sz.used >= 3) return;
    sz.used += 1;
    sz.until = Date.now() + a.snoozeMin * 60000;
    if (!r.test) pushHist({ alarmId: a.id, name: a.name, emblem: a.emblem, kind: 'snooze', scope, src: '이 기기', occ: St.fmt(a.h, a.m) });
    App.save();
    const ringEl = screenEl.querySelector('.ring');
    const finish = () => {
      ui.ringing = null; ui.screen = 'today'; ui.params = {}; ui.stack = []; lastKey = '';
      render({ rise: false });
      const mini = screenEl.querySelector('.mini');
      if (mini) M.animate(mini, [{ transform: 'translateY(120%)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: 560, easing: M.ease.float, delay: 120, fill: 'backwards' });
      App.toast(scope === 'group' ? '스누즈했어요 · 동의한 멤버의 지금 울림에만 보내요' : '스누즈했어요 · 내 기기만 · ' + (3 - sz.used) + '회 남음');
    };
    if (M.reduced() || !ringEl) { finish(); return; }
    ringEl.classList.add('snoozing');
    setTimeout(() => {
      const an = M.animate(ringEl, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(18%)', opacity: 0 }], { duration: 520, easing: M.ease.quick, fill: 'forwards' });
      M.done(an).then(finish);
    }, 720);
  };

  act.closeAfter = function (to) {
    ui.after = null; ui.stack = []; ui.heroShown = true;
    M.transition(() => { ui.screen = to || 'today'; ui.params = {}; render(); }, 'tab', () => screenEl.querySelector('.page'));
  };

  act.startTest = function () {
    if (ui.testCount) return;
    ui.testFrom = ui.screen === 'profile' ? 'profile' : 'today';
    ui.testCount = 5;
    render();
    App.toast('5초 뒤 시험 울림이 울려요');
    const iv = setInterval(() => {
      ui.testCount -= 1;
      if (ui.testCount <= 0) { clearInterval(iv); ui.testCount = 0; act.ring(null, true); return; }
      const tc = screenEl.querySelector('.tc-d'); if (tc) tc.textContent = ui.testCount + '초 뒤 울려요…';
    }, 1000);
  };
  act.heard = function (yes) {
    pushHist({ alarmId: 'test', name: '1분 시험 울림', emblem: 'window', kind: 'test', heard: yes, scope: 'self', src: '이 기기', occ: '시험' });
    S().tested = true; App.save();
    App.closeSheet().then(() => { render(); App.toast(yes ? '좋아요 · 기록에 남겼어요' : '음량·방해 금지·배터리 설정을 확인해 주세요'); });
  };
  act.notif = function (allow) {
    S().ready.notif = allow; App.save();
    App.closeSheet().then(() => { render(); App.toast(allow ? '알림을 허용했어요' : '알림 없이도 알람은 만들 수 있어요'); });
  };
  act.fixReady = function (key) {
    S().ready[key] = true; App.save(); render();
    App.toast('켜졌어요(설정 앱에서 허용했다고 가정)');
  };

  act.login = function (p) {
    S().loggedIn = true;
    if (!S().groups.length) { const d = St.demoSeed(); S().groups = d.groups; S().alarms.push(...d.alarms.filter((a) => a.kind === 'group')); }
    if (!S().invites.length && p.then !== 'join') S().invites = St.demoSeed().invites;
    if (!S().invites.length && p.then === 'join') S().invites = St.demoSeed().invites;
    App.save();
    App.closeSheet().then(() => {
      if (p.then === 'join') App.go('join', { id: p.id || 'inv1', step: 1 });
      else if (p.then === 'groups') App.tab('groups');
      else render();
      App.toast('로그인했어요(모사)' + (p.picks && p.picks.length ? ' · 알람 ' + p.picks.length + '개를 옮겼어요' : ''));
    });
  };

  act.finishJoin = function (ivId) {
    const iv = S().invites.find((x) => x.id === ivId); if (!iv) return;
    const j = ui.join || { name: S().me.name, picks: [], share: false };
    interlude('‘' + iv.group + '’에 들어가는 중이에요').then(() => {
      const gid = 'g' + Date.now();
      const names = ['유나', '건우', '소율', '현수', '다인'];
      S().groups.push({ id: gid, name: iv.group, emblem: iv.emblem, role: 'member', myShare: j.share, zone: iv.zone, updated: '방금',
        members: names.map((n, i) => ({ id: 'x' + i, name: n, role: i === 0 ? 'owner' : 'member', color: (i + 2) % 6, share: i % 2 === 0, consentDismiss: i < 2, status: 'waiting' })) });
      iv.alarms.forEach((a) => S().alarms.push({ id: gid + a.id, kind: 'group', groupId: gid, h: a.h, m: a.m, days: a.days, name: a.name, emblem: a.emblem,
        joined: j.picks.includes(a.id), sound: true, vibrate: true, snoozeMin: 5, dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false }));
      S().invites = S().invites.filter((x) => x.id !== ivId);
      App.save();
      ui.join = null; ui.stack = [{ screen: 'groups', params: {} }];
      ui.screen = 'group'; ui.params = { id: gid }; lastKey = '';
      render();
      App.toast('가입했어요 · 고른 알람 ' + j.picks.length + '개만 이 기기에서 울려요');
    });
  };
  act.leave = function (gid) {
    S().groups = S().groups.filter((g) => g.id !== gid);
    S().alarms = S().alarms.filter((a) => a.groupId !== gid);
    App.save();
    App.closeSheet().then(() => { ui.stack = []; ui.screen = 'groups'; ui.params = {}; lastKey = ''; render(); App.toast('그룹에서 나왔어요 · 이 기기의 그룹 알람을 취소했어요'); });
  };
  act.deleteAlarm = function (id) {
    S().alarms = S().alarms.filter((a) => a.id !== id); App.save();
    App.closeSheet().then(() => { App.back(); App.toast('알람을 지웠어요'); });
  };
  act.exportJson = function () {
    const s = S();
    const data = { exportedAt: new Date().toISOString(), note: '본인 데이터만(다른 멤버 정보·토큰 제외). 시안 모사 데이터.',
      me: { displayName: s.me.name }, alarms: s.alarms, groups: s.groups.map((g) => ({ id: g.id, name: g.name, myRole: g.role, myShare: g.myShare })),
      history: s.history, devices: s.devices.map((d) => ({ name: d.name, receives: d.on, web: !!d.web })) };
    try {
      const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
      const a = h('a', { href: url, download: 'letsalarm-my-data.json' });
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 2000);
      App.toast('내 데이터 JSON 파일을 만들었어요');
    } catch (e) { App.toast('내보내기를 만들 수 없었어요'); }
  };
  act.copy = function (text) {
    const ok = () => App.toast('링크를 복사했어요');
    try { navigator.clipboard.writeText(text).then(ok, () => App.toast('복사했다고 가정할게요(브라우저가 막음)')); }
    catch (e) { App.toast('복사했다고 가정할게요(브라우저가 막음)'); }
  };
  act.webToggle = function (id, v) {
    const a = findA(id); if (!a) return;
    if (a.kind === 'personal') a.enabled = v; else a.joined = v;
    App.save();
    const ws = ui.webStatus || (ui.webStatus = {});
    ws[id] = 'saving';
    setTimeout(() => render(), 420);
    setTimeout(() => { ws[id] = 'pending'; if (ui.mode === 'web') render(); }, 1100);
    setTimeout(() => { ws[id] = 'applied'; if (ui.mode === 'web') render(); }, 3200);
  };

  /* ───────── 타이머: 울림 카운트다운·스누즈 만료 ───────── */
  setInterval(() => {
    if (ui.screen === 'ring' && ui.ringing) {
      const c = document.getElementById('ring-count'); if (c) c.textContent = window.Ring.countText();
      if (Date.now() - ui.ringing.startedAt > 600000 && !ui.ringing.test) {
        const a = window.Ring.ringAlarm();
        pushHist({ alarmId: a.id, name: a.name, emblem: a.emblem, kind: 'timeout', scope: 'self', src: '이 기기', occ: St.fmt(a.h, a.m) });
        ui.ringing = null; ui.screen = 'today'; lastKey = ''; App.save(); render(); App.toast('10분 동안 응답이 없어 자동으로 멈췄어요');
      }
    }
    if (ui.screen !== 'ring') {
      const due = Object.entries(S().snooze).find(([, v]) => v.until && v.until <= Date.now());
      if (due) { S().snooze[due[0]].until = 0; act.ring(due[0]); }
    }
  }, 1000);

  /* ───────── 시작 ───────── */
  function boot() {
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('reset') === 'first') { App.S = St.firstSeed(); App.save(); ui.screen = 'onboard'; }
    if (p.get('reset') === 'demo') { App.S = St.demoSeed(); App.save(); ui.screen = 'today'; }
    if (p.get('theme') === 'dark') ui.theme = 'dark';
    if (p.get('motion') === 'reduce') M.force = true;
    if (p.get('offline') === '1') ui.offline = true;
    if (p.get('lock') === '1') ui.lock = true;
    if (p.get('multi') === '1') ui.multi = true;
    buildViewer();
    const sc = p.get('screen');
    if (sc && (SCREENS.some((x) => x[0] === sc))) { jump(sc); return; }
    full();
  }
  boot();
})();
