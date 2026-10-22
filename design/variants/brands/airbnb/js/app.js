/* 라우터·뷰어·액션·모션 연결. */
(function () {
  'use strict';
  const { h, icon, logo } = UI;
  const St = Store;
  const M = Motion;
  const $ = (s, r = document) => r.querySelector(s);
  const TABS = ['today', 'together', 'history'];
  const TAB_LABEL = { today: '오늘', together: '함께', history: '기록' };
  const TAB_ICON = { today: 'sunrise', together: 'users', history: 'history' };
  const clone = (o) => JSON.parse(JSON.stringify(o));
  const MOBBIN = (id) => 'https://mobbin.com/screens/' + id;
  const FLOW = (id) => 'https://mobbin.com/flows/' + id;

  const App = {
    S: St.load(),
    ui: {
      view: 'app', route: { name: 'today' }, stack: [], cat: 'all', histFilter: 'all',
      sheet: null, ring: null, draft: null, createOpen: false, createEntering: false, cardVT: false,
      edit: null, editIsNew: false, join: null, enter: false, justAdded: null, testIn: 0, pendingInvite: null,
      web: { tab: 'schedule', status: {} },
    },
  };
  window.App = App;
  const S = () => App.S;
  const ui = App.ui;

  /* ───────── 뷰어 골격 ───────── */
  let els = {};
  function buildViewer() {
    const root = $('#viewer');
    const tb = (label, key, onclick) => h('button', { type: 'button', class: 'vbtn', 'aria-pressed': 'false', 'data-tog': key, onclick }, label);
    const bar = h('header', { class: 'vbar' },
      h('div', { class: 'vbrand' }, logo(28), h('span', null, h('b', null, 'let’s alarm'), ' × Airbnb 패턴 시안')),
      h('div', { class: 'vgroup', role: 'group', 'aria-label': '화면 종류' },
        h('button', { type: 'button', class: 'vseg', 'data-view': 'app', onclick: () => setView('app') }, 'Android 앱'),
        h('button', { type: 'button', class: 'vseg', 'data-view': 'web', onclick: () => setView('web') }, '웹 관리')),
      h('div', { class: 'vgroup', role: 'group', 'aria-label': '테마' },
        h('button', { type: 'button', class: 'vseg', 'data-theme-btn': 'light', onclick: () => setTheme('light') }, '라이트'),
        h('button', { type: 'button', class: 'vseg', 'data-theme-btn': 'dark', onclick: () => setTheme('dark') }, '다크')),
      tb('오프라인', 'offline', () => { S().offline = !S().offline; commit(); }),
      tb('잠금 화면', 'lock', () => { S().lockScreen = !S().lockScreen; commit(); }),
      tb('모션 축소', 'reduce', () => { M.forceReduce = !M.forceReduce; document.documentElement.classList.toggle('reduce-motion', M.forceReduce); syncViewer(); }),
      h('button', { type: 'button', class: 'vbtn vbtn-accent', onclick: () => simulateRing() }, icon('bell', 16), '울림 시뮬레이션'),
      h('button', { type: 'button', class: 'vbtn', onclick: () => reset('demo') }, '데모 데이터'),
      h('button', { type: 'button', class: 'vbtn', onclick: () => reset('first') }, '첫 실행(로그인 없음)'));

    const list = h('nav', { class: 'vlist', 'aria-label': '화면 목록' }, h('p', { class: 'vlist-h' }, 'Android 앱'), SCREEN_LIST.map((s) => {
      if (s.head) return h('p', { class: 'vlist-h' }, s.head);
      return h('button', { type: 'button', class: 'vitem', 'data-sid': s.id, onclick: () => jump(s.id) }, h('span', { class: 'vnum' }, s.num), s.label);
    }));

    const phone = h('div', { class: 'phone', id: 'phone' },
      h('div', { class: 'statusbar', 'aria-hidden': 'true' }, h('span', { id: 'sbTime' }, '9:41'), h('span', { class: 'sb-ic' }, '● ● ▮')),
      h('div', { class: 'app-surface', id: 'surface' },
        h('main', { class: 'screen', id: 'screen', tabindex: '-1' }),
        h('div', { class: 'float-layer', id: 'floatLayer' }),
        h('nav', { class: 'tabbar', id: 'tabbar', 'aria-label': '주 메뉴' })),
      h('div', { class: 'create-layer', id: 'createLayer' }),
      h('div', { class: 'sheet-layer', id: 'sheetLayer' }),
      h('div', { class: 'ring-layer', id: 'ringLayer' }),
      h('div', { class: 'toast-layer', id: 'toastLayer', role: 'status', 'aria-live': 'polite' }));
    const browser = h('div', { class: 'browser', id: 'browser', hidden: true });
    const stage = h('div', { class: 'vstage' }, phone, browser);
    const notes = h('aside', { class: 'vnotes', id: 'vnotes', 'aria-label': '디자인 노트' });
    root.replaceChildren(bar, h('div', { class: 'vmain' }, list, stage, notes));
    els = { screen: $('#screen'), tabbar: $('#tabbar'), float: $('#floatLayer'), create: $('#createLayer'), sheet: $('#sheetLayer'), ring: $('#ringLayer'), toast: $('#toastLayer'), phone, browser, notes, surface: $('#surface') };
  }

  const SCREEN_LIST = [
    { id: 'today', num: '01', label: '오늘' },
    { id: 'create', num: '02', label: '새 알람 (검색 바→시트)' },
    { id: 'edit', num: '03', label: '알람 편집 (개인)' },
    { id: 'editGroup', num: '04', label: '알람 편집 (그룹·범위·동의)' },
    { id: 'consent', num: '05', label: '원격 해제 동의 시트' },
    { id: 'ring', num: '06', label: '울림 (개인)' },
    { id: 'ringGroup', num: '07', label: '울림 (그룹 범위)' },
    { id: 'together', num: '08', label: '함께 (그룹 목록)' },
    { id: 'group', num: '09', label: '그룹 상세 (응답 현황)' },
    { id: 'inviteSend', num: '10', label: '초대 보내기 시트' },
    { id: 'invite', num: '11', label: '초대 미리보기' },
    { id: 'join', num: '12', label: '가입 단계 (진행 바)' },
    { id: 'history', num: '13', label: '기록' },
    { id: 'profile', num: '14', label: '프로필·준비 상태' },
    { head: '웹' },
    { id: 'web', num: '15', label: '웹 관리 (일정·현황)' },
  ];

  function jump(id) {
    const prevReduce = M.forceReduce;
    M.forceReduce = true;   // 목록 이동은 즉시(전환 없이) — 결정적 화면
    try { jumpTo(id); } finally { M.forceReduce = prevReduce; syncViewer(); }
  }
  function jumpTo(id) {
    const s = S();
    closeAllInstant();
    if (id === 'web') { setView('web'); return; }
    setView('app', true);
    const need = (cond) => { if (!cond) { toast('데모 데이터에서 볼 수 있는 화면이에요 — ‘데모 데이터’를 누르세요'); } return cond; };
    switch (id) {
      case 'today': case 'together': case 'history': setRoot(id); break;
      case 'create': setRoot('today'); App.openCreate($('#searchPill')); break;
      case 'edit': if (need(s.alarms.some((a) => a.id === 'a1'))) { setRoot('today'); App.openEdit('a1', firstThumb('a1')); } break;
      case 'editGroup': if (need(s.alarms.some((a) => a.id === 'g1a'))) { setRoot('today'); App.openEdit('g1a', firstThumb('g1a')); } break;
      case 'consent': if (need(s.alarms.some((a) => a.id === 'g1a'))) { setRoot('today'); App.openEdit('g1a', null); App.openSheet('consent', { alarmId: 'g1a', type: 'dismiss' }, null); } break;
      case 'ring': if (need(s.alarms.some((a) => a.id === 'a1'))) { setRoot('today'); App.startRing('a1'); } break;
      case 'ringGroup': if (need(s.alarms.some((a) => a.id === 'g2a'))) { setRoot('today'); App.startRing('g2a'); } break;
      case 'group': if (need(s.groups.some((g) => g.id === 'g1'))) { setRoot('together'); App.openGroup('g1', $('[data-hero="g1"]')); } break;
      case 'inviteSend': if (need(s.groups.some((g) => g.id === 'g1'))) { setRoot('together'); App.openGroup('g1', null); App.openSheet('members', { groupId: 'g1', mode: 'invite' }, null); } break;
      case 'invite': setRoot('together'); App.openInvite('inv1', null); break;
      case 'join': setRoot('together'); App.findInvite('inv1'); ui.route = { name: 'invite', id: 'inv1' }; ui.stack = [{ name: 'together' }]; startJoin('inv1'); break;
      case 'profile': setRoot('today'); App.go('profile'); break;
      default: break;
    }
  }
  const firstThumb = (id) => document.querySelector(`[data-thumb="${id}"]`);

  /* ───────── 렌더 ───────── */
  function render(opts = {}) {
    syncViewer();
    if (ui.view === 'web') { Web.render(els.browser); renderNotes(); return; }
    const s = S();
    const scr = els.screen;
    const prevTop = scr.scrollTop;
    const focusKey = document.activeElement && document.activeElement.dataset ? document.activeElement.dataset.key : null;
    const before = opts.flip ? M.flipCapture(scr) : null;
    const fn = Screens[ui.route.name] || Screens.today;
    scr.replaceChildren(...[].concat(fn(s, ui)).filter(Boolean));
    scr.dataset.route = ui.route.name;
    if (opts.newRoute) scr.scrollTop = 0; else scr.scrollTop = prevTop;

    const isTab = TABS.includes(ui.route.name);
    els.tabbar.hidden = !isTab;
    els.surface.classList.toggle('has-tabbar', isTab);
    if (isTab) renderTabbar();
    renderFloat();

    els.create.replaceChildren(ui.createOpen && ui.draft ? Screens.createSheet(s, ui) : '');
    if (ui.createOpen) {
      const c = $('#createSheet');
      if (ui.createEntering) c.classList.add('is-entering');
    }
    els.create.classList.toggle('on', !!ui.createOpen);

    els.sheet.replaceChildren(ui.sheet ? h('div', { class: 'sheet-backdrop', onclick: () => App.closeSheet() }) : '', ui.sheet ? Screens.sheet(s, ui) : '');
    els.sheet.classList.toggle('on', !!ui.sheet);
    els.phone.classList.toggle('sheet-open', !!ui.sheet);

    els.ring.replaceChildren(ui.ring ? Screens.ring(s, ui) : '');
    els.ring.classList.toggle('on', !!ui.ring);
    els.phone.classList.toggle('ringing', !!ui.ring);
    updateCountdown();

    const blocked = !!(ui.ring || ui.sheet || ui.createOpen);
    els.surface.inert = blocked;
    if (ui.ring) { els.create.inert = true; els.sheet.inert = true; } else { els.create.inert = !!ui.sheet; els.sheet.inert = false; }

    if (focusKey && !opts.newRoute) {
      const f = els.phone.querySelector(`[data-key="${CSS.escape(focusKey)}"]`);
      if (f && f !== document.activeElement) f.focus({ preventScroll: true });
    }
    if (before) M.flipPlay(scr, before);
    if (ui.justAdded) {
      const row = scr.querySelector(`[data-flip="row-${ui.justAdded}"]`);
      if (row) { row.classList.add('just-added'); M.animate(row, [{ opacity: 0, transform: 'translateY(16px) scale(.96)' }, { opacity: 1, transform: 'none' }], { spring: 'bouncy', fill: 'none', delay: 80 }); row.scrollIntoView({ block: 'nearest' }); }
      ui.justAdded = null;
    }
    if (ui.enter) {
      const body = scr.querySelector('.detail-body.enter');
      if (body) M.animate(body, [{ transform: 'translateY(48px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'sheet', delay: 60, fill: 'none' });
      ui.enter = false;
    }
    renderNotes();
  }
  App.rerender = () => render();

  function renderTabbar() {
    els.tabbar.replaceChildren(...TABS.map((t) => {
      const on = ui.route.name === t;
      const badgeN = t === 'together' ? S().invites.length : 0;
      return h('button', { type: 'button', class: 'tab' + (on ? ' on' : ''), 'aria-current': on ? 'page' : null, 'data-key': 'tab:' + t, onclick: (e) => App.tab(t, e.currentTarget) },
        h('span', { class: 'tab-ic' }, icon(TAB_ICON[t], 26), badgeN ? h('span', { class: 'nub' }) : null),
        h('span', { class: 'tab-label' }, TAB_LABEL[t]), badgeN ? h('span', { class: 'sr-only' }, `, 새 초대 ${badgeN}개`) : null);
    }));
  }

  function renderFloat() {
    const show = ui.route.name === 'today' && S().alarms.length > 0;
    els.float.replaceChildren(show ? h('button', { type: 'button', class: 'float-pill', disabled: ui.testIn > 0, onclick: () => App.startTest() },
      icon('play', 16), ui.testIn > 0 ? `시험 울림 ${ui.testIn}초 전` : '1분 시험 울림') : '');
  }

  function syncViewer() {
    document.querySelectorAll('[data-view]').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.view === ui.view)));
    const th = document.documentElement.dataset.theme;
    document.querySelectorAll('[data-theme-btn]').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.themeBtn === th)));
    const tog = { offline: !!S().offline, lock: !!S().lockScreen, reduce: M.reduced() };
    document.querySelectorAll('[data-tog]').forEach((b) => b.setAttribute('aria-pressed', String(!!tog[b.dataset.tog])));
    els.phone.hidden = ui.view !== 'app';
    els.browser.hidden = ui.view !== 'web';
    const sid = currentSid();
    document.querySelectorAll('.vitem').forEach((b) => b.setAttribute('aria-current', b.dataset.sid === sid ? 'true' : 'false'));
  }
  function currentSid() {
    if (ui.view === 'web') return 'web';
    if (ui.ring) { const a = S().alarms.find((x) => x.id === ui.ring.alarmId); return a && a.kind === 'group' ? 'ringGroup' : 'ring'; }
    if (ui.sheet && ui.sheet.kind === 'consent') return 'consent';
    if (ui.sheet && ui.sheet.kind === 'members') return 'inviteSend';
    if (ui.createOpen) return 'create';
    if (ui.route.name === 'edit') return ui.edit && ui.edit.kind === 'group' ? 'editGroup' : 'edit';
    return ui.route.name;
  }

  /* ───────── 노트 ───────── */
  const NOTES = {
    today: {
      t: '오늘 — 탐색 홈 패턴',
      p: [['떠 있는 검색 알약 + 동그란 보조 버튼', MOBBIN('4f347fd4-5793-41df-a0d9-b29fe02131cc')], ['아이콘 카테고리 탭 + 밑줄', MOBBIN('179b0617-5e5e-479b-9cff-de092b6f804b')], ['사진 중심 카드 + 흰 알약 배지', MOBBIN('b961fe67-3637-4f52-bbf5-56f79595571e')], ['떠 있는 검정 알약(“Map”)', MOBBIN('e2549343-66f9-4eb6-bc88-829a364fc273')]],
      r: ['검색 알약 = 새 알람 진입(언제·반복·누구와). 검색 기능은 없음.', '카테고리 = 전체/개인/그룹/꺼짐 필터. 밑줄이 스프링으로 미끄러짐.', '히어로 = 다음 울림·남은 시간·개인/그룹·울릴 기기. 스위치는 개인=켜기, 그룹=내 참여.', '떠 있는 알약 = 1분 시험 울림(FR-002).'],
    },
    create: {
      t: '새 알람 — 검색 바 → 풀스크린 시트',
      p: [['Where/When/Who 쌓인 카드', FLOW('0fb29365-f327-46b6-9a6d-2dfbb5589716')], ['Who? 카운터·하단 Clear all + 주 버튼', FLOW('1f33df0a-7fd5-4b98-8e59-75918018433c')]],
      r: ['알약이 시트로 모핑(View Transition, 스프링). 카드는 하나만 펼침.', '언제(−/+ 스테퍼·빠른 칩) → 반복(프리셋·요일·이름) → 누구와(개인/그룹).', '그룹 알람은 Owner·Admin만, 작성자 참여도 꺼짐으로 시작.', '로그인 없으면 그룹 선택 시 16+ 확인 시트로.'],
    },
    edit: {
      t: '알람 편집 — 숙소 상세·예약 상세 패턴',
      p: [['사진 히어로 위로 겹치는 흰 본문 + 하단 고정 예약 바', MOBBIN('53d912ff-a3dc-472b-b525-379c327a89e8')], ['굵은 구획 띠로 나눈 예약 상세', MOBBIN('8153b618-9c51-4c1e-8b1b-32b692a02e9b')], ['−/+ 원형 스테퍼', MOBBIN('7f04f4bf-bdfd-4dcd-ad10-2b4225a08b7f')]],
      r: ['행 썸네일 → 히어로 공유 요소 전환.', '하단 고정 바: 다음 울림(가격 자리) + 저장(주 버튼).', '다음 울림 3회 미리보기·울릴 기기 표시.'],
    },
    editGroup: {
      t: '알람 편집(그룹) — 범위·동의 분리',
      p: [['설명 있는 선택 카드·세그먼트', MOBBIN('a79788d5-b71c-408e-b07c-a6ad904c331b')], ['예약 상세의 정보 행', MOBBIN('8153b618-9c51-4c1e-8b1b-32b692a02e9b')]],
      r: ['해제 범위·스누즈 범위 따로(기본 내 기기만).', '그룹 전체는 해당 원격 동의를 켠 경우에만 선택 가능.', '원격 동의 2종 기본 꺼짐 → 켜면 위험 시트. 끄면 즉시 철회 + 범위 복귀.', '멤버 역할이면 일정 필드 잠금.'],
    },
    consent: {
      t: '원격 동의 — 예약 취소 확인 패턴',
      p: [['큰 제목 + 요약 행 + 굵은 구획 + 하단 검정 버튼', MOBBIN('ebc6e8b6-4379-4812-ad23-c8174f7a8869')]],
      r: ['효과·늦잠 위험·철회를 먼저 보여주고 “위험을 이해했어요” 체크 전엔 허용 비활성.', '원격 스누즈: 지금 울리는 알람만·최대 2회·직접 1회 보호·60초 간격.'],
    },
    ring: {
      t: '울림 — 자체 패턴(사진 전면 + 분리된 버튼)',
      p: [['사진 히어로 몰입감', MOBBIN('fbf3a86a-e0f9-4c49-88ec-d4b99d527720')]],
      r: ['큰 해제(테라코타)와 스누즈(유리) 분리, 각 버튼 아래 현재 범위.', '항상 “이 기기만 해제”. 남은 스누즈 점·10분 자동 종료.', '해제하면 원형으로 번진 뒤 오늘 카드로 줄어듦(공유 요소 역전환).', '잠금 화면 모드는 일반 이름 “알람”만.'],
    },
    ringGroup: {
      t: '울림(그룹 범위) — 전달 한계 표시',
      p: [['상태 점 문장(“● Confirmed · 날짜”)', MOBBIN('05ec1960-cbd4-4506-9959-0ec2b4671799')]],
      r: ['해제 범위 “그룹 전체 · 동의한 멤버만”. 울림 화면에서 기본값을 바꾸지 않음.', '오프라인이면 이 기기 행동은 즉시, 그룹 전달은 연결 뒤.', '해제 후 그룹 상세에 “그룹 명령 적용”이 공개 멤버에게만 반영.'],
    },
    together: {
      t: '함께 — 위시리스트 그리드',
      p: [['2×2 콜라주 카드 그리드', MOBBIN('02971bff-af3d-4aed-ae1f-48659ddca761')], ['알림 카드(아이콘 원 + 굵은 문장)', MOBBIN('1b33adfa-21ab-4e24-84e7-78dbd514e3ee')]],
      r: ['그룹 = 콜라주 카드 + 멤버 아바타 스택, 내 참여 n/m·다음 울림.', '받은 초대는 알림 카드. 링크만으로 가입 안 됨.', '비로그인은 빈 상태(떠 있는 타일) + 16+ 진입.'],
    },
    group: {
      t: '그룹 상세 — 공동 편집 위시리스트 + 숙소 상세',
      p: [['아바타 + “+” 협업자 알약', MOBBIN('3b4ca947-4adf-4002-854c-6744b82898f9')], ['대화 참여자 목록', MOBBIN('fa88a636-24fb-4955-838f-3d045784b72a')], ['통계 행(평점 | 배지 | 후기)', MOBBIN('53d912ff-a3dc-472b-b525-379c327a89e8')]],
      r: ['콜라주 → 히어로 공유 요소 전환.', '응답 현황: 공개 멤버만 상태, 비공개는 “현황 비공개”. 본인 행동 vs 그룹 명령 적용 구분.', '“해제는 기상 증명이 아님”, 랭킹·비난 문구 없음.', '내 응답 공개 기본 꺼짐(켤 때 설명 시트).'],
    },
    inviteSend: {
      t: '초대 보내기 — 위시리스트 공유 시트',
      p: [['You · Owner + Invite others', FLOW('2937d88a-1bff-4f9e-a14c-faa9ae46b1fb')]],
      r: ['멤버 목록 → 초대하기 → 링크(7일 만료)·받는 사람이 보게 될 것.'],
    },
    invite: {
      t: '초대 미리보기 — 숙소 상세',
      p: [['사진 히어로 + 가운데 제목 + 통계 + 호스트 행 + 고정 예약 바', MOBBIN('53d912ff-a3dc-472b-b525-379c327a89e8')], ['편의시설 아이콘 목록', MOBBIN('32e6070e-74e7-4d1c-aae1-c7cc9ec48450')]],
      r: ['그룹·초대자·멤버 수·공유 정보 → 가입하기. 가입해도 알람 꺼짐.', '비로그인은 16+ 확인 → Google(모사) → 가입 단계.'],
    },
    join: {
      t: '가입 단계 — 숙소 등록 단계형 플로우',
      p: [['상단 알약(저장 후 나가기·질문) + 굵은 질문 + 하단 진행 바·뒤로/다음', FLOW('ac0a721e-274d-4b18-97eb-403b4c59b394')], ['설명 있는 선택 카드', MOBBIN('fd25fb02-cbdd-4db6-bf46-0a90943c4308')]],
      r: ['표시 이름 → 참여할 알람(모두 꺼짐) → 응답 공개(기본 안 함).', '진행 바가 단계마다 채워지고 본문이 좌우로 밀림.'],
    },
    history: {
      t: '기록 — 메시지 받은편지함',
      p: [['검정 필터 칩 + 썸네일·아바타 겹침 행 + 상태 점 문장', MOBBIN('05ec1960-cbd4-4506-9959-0ec2b4671799')], ['스와이프 행동', MOBBIN('80102fd0-902c-4100-8e61-67cc202b1516')]],
      r: ['날짜별 해제/스누즈/자동 종료(미응답)/결과 미확인/그룹 명령 적용/시험.', '출처(이 기기·태블릿·멤버의 그룹 해제)와 범위를 함께.', '그룹 명령 적용은 “본인 응답 아님”.'],
    },
    profile: {
      t: '프로필·준비 상태 — 게시 전 마무리 목록',
      p: [['상태 점(● Complete / ● Required) 목록', MOBBIN('cf0264f7-185c-48c2-9875-78f62ff48bbc')], ['프로필 카드', FLOW('ac0a721e-274d-4b18-97eb-403b4c59b394')]],
      r: ['정확 알람·알림·전체 화면·배터리·방해 금지 상태와 해결 진입.', '1분 시험 울림 → “실제로 들렸나요?” 확인 후에만 성공 기록.', '기기별 수신 ON/OFF·5대 제한·웹은 알람 기기 아님.'],
    },
    web: {
      t: '웹 관리 — Airbnb 웹 여행(Trips)',
      p: [['가로 여행 카드 + 날짜 타임라인', MOBBIN('55e2ec66-9296-44d6-b811-e89b4a422581')], ['경고 카드 목록', MOBBIN('81cb5333-40c3-431b-a728-d2266e728b35')], ['왼쪽 목록 + 빈 상태', MOBBIN('b9f65aa5-7f00-4b81-8655-1e0899218a27')]],
      r: ['고정 배너 “이 브라우저는 알람을 울리지 않아요”.', '서버 계산 다음 울림 + Android 적용 상태(적용됨/적용 대기).', '참여 토글만, 해제·스누즈 버튼 없음. 그룹 현황은 조회 전용.'],
    },
  };
  function renderNotes() {
    const n = NOTES[currentSid()] || NOTES.today;
    els.notes.replaceChildren(
      h('h2', { class: 'vn-title' }, n.t),
      h('h3', { class: 'vn-h' }, 'Airbnb에서 차용한 패턴'),
      h('ul', { class: 'vn-list' }, n.p.map(([t, url]) => h('li', null, h('a', { href: url, target: '_blank', rel: 'noopener noreferrer' }, t)))),
      h('h3', { class: 'vn-h' }, 'Let’s alarm 적용·정책'),
      h('ul', { class: 'vn-list' }, n.r.map((t) => h('li', null, t))),
      h('p', { class: 'vn-foot' }, '링크는 Mobbin 참고 화면(클릭할 때만 열림). 이미지·로고·색 값은 복제하지 않았다.'));
  }

  /* ───────── 내비게이션 ───────── */
  function setRoot(name) { ui.route = { name }; ui.stack = []; render({ newRoute: true }); }
  App.tab = function (name, btn) {
    if (ui.route.name === name) { els.screen.scrollTo({ top: 0, behavior: M.reduced() ? 'auto' : 'smooth' }); return; }
    M.transition(() => { ui.route = { name }; ui.stack = []; render({ newRoute: true }); }, 'tab').then(() => {
      const t = els.tabbar.querySelector(`[data-key="tab:${name}"] .tab-ic`);
      if (t) M.pop(t);
      focusTitle();
    });
  };
  App.go = function (name, params = {}, opts = {}) {
    const from = ui.route;
    ui.stack.push(from);
    const update = () => { ui.route = Object.assign({ name }, params); ui.enter = !!opts.enter; render({ newRoute: true }); if (opts.after) opts.after(); };
    if (opts.sharedFrom && opts.sharedName) {
      opts.sharedFrom.style.viewTransitionName = opts.sharedName;
      return M.transition(() => {
        opts.sharedFrom.style.viewTransitionName = '';
        update();
        const t = els.screen.querySelector(opts.sharedTo);
        if (t) t.style.viewTransitionName = opts.sharedName;
      }, 'shared').then(() => { clearVT(opts.sharedName); focusTitle(); });
    }
    return M.transition(update, 'push').then(focusTitle);
  };
  App.back = function () {
    const prev = ui.stack.pop() || { name: 'today' };
    const cur = ui.route;
    let shared = null;
    if (cur.name === 'group') shared = { from: '[data-hero-target]', to: `[data-hero="${cur.id}"]` };
    if (cur.name === 'edit' && ui.edit) shared = { from: '[data-thumb-target]', to: `[data-thumb="${ui.edit.id}"]` };
    const update = () => { ui.route = prev; if (cur.name === 'edit') ui.edit = null; render({ newRoute: false }); };
    const fromEl = shared && els.screen.querySelector(shared.from);
    if (fromEl) {
      fromEl.style.viewTransitionName = 'vt-hero';
      return M.transition(() => {
        fromEl.style.viewTransitionName = '';
        update();
        const t = els.screen.querySelector(shared.to);
        if (t) t.style.viewTransitionName = 'vt-hero';
      }, 'shared-back').then(() => clearVT('vt-hero'));
    }
    return M.transition(update, 'pop');
  };
  function clearVT(name) { document.querySelectorAll('[style*="view-transition-name"]').forEach((e) => { if (e.style.viewTransitionName === name) e.style.viewTransitionName = ''; }); }
  function focusTitle() {
    const t = els.screen.querySelector('[data-focus-title]');
    if (t && !ui.sheet && !ui.ring && !ui.createOpen) t.focus({ preventScroll: true });
  }

  App.openEdit = function (id, fromEl) {
    const a = S().alarms.find((x) => x.id === id);
    if (!a) return;
    ui.edit = clone(a); ui.editIsNew = false;
    return App.go('edit', { id }, { enter: true, sharedFrom: fromEl, sharedName: 'vt-hero', sharedTo: '[data-thumb-target]' });
  };
  App.openGroup = function (id, fromEl) {
    return App.go('group', { id }, { enter: true, sharedFrom: fromEl, sharedName: 'vt-hero', sharedTo: '[data-hero-target]' });
  };
  App.findInvite = function (id) {
    let inv = S().invites.find((x) => x.id === id);
    if (!inv) {
      inv = St.demoSeed().invites.find((x) => x.id === id) || St.demoSeed().invites[0];
      if (!S().groups.some((g) => g.name === inv.group)) S().invites.push(inv);
    }
    return inv;
  };
  App.openInvite = function (id, fromEl) { App.findInvite(id); return App.go('invite', { id }, { enter: true, sharedFrom: fromEl, sharedName: 'vt-hero', sharedTo: '[data-hero-target]' }); };

  /* ───────── 상태 커밋·토스트 ───────── */
  function commit(opts) { St.save(S()); render(opts); }

  let toastTimer = null;
  function toast(msg, ic = 'check') {
    const card = h('div', { class: 'toast' }, h('span', { class: 'toast-ic' }, icon(ic, 18)), h('span', { class: 'toast-txt' }, msg));
    els.toast.replaceChildren(card);
    M.animate(card, [{ transform: 'translateY(140%)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'bouncy', fill: 'none' });
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => {
      const a = M.animate(card, [{ opacity: 1 }, { opacity: 0, transform: 'translateY(30%)' }], { duration: 200, easing: 'ease-in' });
      const done = () => { if (card.parentNode) card.remove(); };
      if (a) a.finished.then(done, done); else done();
    }, 3400);
  }
  App.toast = toast;

  /* ───────── 오늘: 카테고리·토글 ───────── */
  App.setCat = function (v) {
    if (ui.cat === v) return;
    const before = M.flipCapture(els.screen);
    ui.cat = v;
    render();
    M.flipPlay(els.screen, before);
    const t = els.screen.querySelector(`[data-key="cat:${v}"] .cat-ic`);
    if (t) M.pop(t);
  };
  App.toggleAlarm = function (id, v, el) {
    const s = S();
    const a = s.alarms.find((x) => x.id === id);
    if (!a) return;
    if (a.kind === 'group') { a.joined = v; if (s.offline) a.pendingSync = true; } else a.enabled = v;
    el.setAttribute('aria-checked', String(v));
    const row = el.closest('.alarm-row');
    if (row) { row.classList.toggle('is-off', !v); M.pop(row.querySelector('.row-thumb')); }
    St.save(s);
    const t = St.nextRing(a);
    if (a.kind === 'group') toast(v ? `참여를 켰어요 · 내 기기에만 예약해요${s.offline ? ' (동기화 대기)' : ''}` : '참여를 껐어요 · 내 기기 예약만 취소돼요', v ? 'check' : 'bell');
    else toast(v && t ? `켰어요 · 다음 울림 ${St.dayWord(t)} ${St.fmt(a.h, a.m)}` : '껐어요 · 편집해도 저절로 켜지지 않아요', v ? 'check' : 'moon');
    setTimeout(() => render({ flip: true }), M.reduced() ? 0 : M.springs.snappy.duration);
  };
  App.setHistFilter = function (v) {
    const before = M.flipCapture(els.screen);
    ui.histFilter = v;
    render();
    M.flipPlay(els.screen, before);
  };

  /* ───────── 새 알람 시트 ───────── */
  function newDraft() { return { h: 7, m: 0, days: [1, 2, 3, 4, 5], name: '', who: 'me', open: 'when' }; }
  App.openCreate = function (fromEl) {
    ui.draft = newDraft();
    const pill = fromEl || $('#searchPill');
    if (pill) pill.style.viewTransitionName = 'vt-search';
    ui.createEntering = true;
    M.transition(() => {
      if (pill) pill.style.viewTransitionName = '';
      ui.createOpen = true;
      render();
      const c = $('#createSheet'); if (c) c.style.viewTransitionName = 'vt-search';
    }, 'search').then(() => {
      clearVT('vt-search');
      const hh = $('#sc-h-when'); if (hh) { hh.setAttribute('tabindex', '-1'); hh.focus({ preventScroll: true }); }
      setTimeout(() => { ui.createEntering = false; const c = $('#createSheet'); if (c) c.classList.remove('is-entering'); }, 700);
    });
  };
  App.closeCreate = function (afterRender) {
    const c = $('#createSheet');
    if (c) c.style.viewTransitionName = 'vt-search';
    return M.transition(() => {
      ui.createOpen = false; ui.createEntering = false;
      if (afterRender) afterRender();
      render();
      const p = $('#searchPill'); if (p) p.style.viewTransitionName = 'vt-search';
    }, 'search-close').then(() => {
      clearVT('vt-search');
      if (!ui.sheet) { const p = $('#searchPill'); if (p) p.focus({ preventScroll: true }); }
    });
  };
  App.openCard = function (key) {
    if (!ui.draft || ui.draft.open === key) return;
    ui.cardVT = true; render();
    M.transition(() => { ui.draft.open = key; render(); }, 'cards').then(() => {
      ui.cardVT = false; render();
      const hh = $('#sc-h-' + key); if (hh) { hh.setAttribute('tabindex', '-1'); hh.focus({ preventScroll: true }); }
    });
  };
  App.resetDraft = function () { const open = ui.draft.open; ui.draft = newDraft(); ui.draft.open = open; render(); toast('처음 값으로 되돌렸어요', 'sync'); };
  App.saveCreate = function () {
    const s = S();
    const d = ui.draft;
    if (d.days.length === 0 && false) return;
    const id = 'n' + Date.now().toString(36);
    const photo = St.PHOTO_CYCLE[s.alarms.length % St.PHOTO_CYCLE.length];
    const isGroup = d.who !== 'me';
    const a = isGroup
      ? { id, kind: 'group', groupId: d.who, h: d.h, m: d.m, days: d.days, name: d.name.trim() || '새 그룹 알람', photo, joined: false, sound: true, vibrate: true, snoozeMin: 5, dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false, pendingSync: !!s.offline }
      : { id, kind: 'personal', h: d.h, m: d.m, days: d.days, name: d.name.trim() || '새 알람', photo, enabled: true, sound: true, vibrate: true, snoozeMin: 5 };
    const first = s.alarms.length === 0;
    s.alarms.push(a);
    St.save(s);
    ui.cat = 'all';
    ui.justAdded = id;
    App.closeCreate(() => { if (ui.route.name !== 'today') { ui.route = { name: 'today' }; ui.stack = []; } }).then(() => {
      const t = St.nextRing(a);
      if (isGroup) toast('그룹 알람을 만들었어요 · 내 참여는 꺼져 있어요(직접 켜기)', 'users');
      else toast(t ? `저장했어요 · 다음 울림 ${St.dayWord(t)} ${St.fmt(a.h, a.m)}` : '저장했어요', 'check');
      if (first) {
        const miss = Object.keys(s.ready).find((k) => !s.ready[k]);
        if (miss) setTimeout(() => App.openSheet('ready', { key: miss }, $('#searchPill')), 500);
      }
    });
  };

  /* ───────── 편집 저장·동의 ───────── */
  App.saveEdit = function () {
    const s = S();
    const d = ui.edit;
    const a = s.alarms.find((x) => x.id === d.id);
    if (!a) return;
    const g = a.kind === 'group' ? s.groups.find((x) => x.id === a.groupId) : null;
    const locked = g && !(g.role === 'owner' || g.role === 'admin');
    const personalKeys = ['sound', 'vibrate', 'snoozeMin', 'joined', 'dismissScope', 'snoozeScope', 'allowRemoteDismiss', 'allowRemoteSnooze'];
    const defKeys = ['h', 'm', 'days', 'name'];
    personalKeys.forEach((k) => { if (k in d) a[k] = d[k]; });
    if (!locked) defKeys.forEach((k) => { a[k] = k === 'name' ? (d.name.trim() || a.name) : d[k]; });
    if (g && !locked) a.pendingSync = true;
    St.save(s);
    const t = St.nextRing(a);
    App.back().then(() => {
      toast(t && St.active(a) ? `저장했어요 · 다음 울림 ${St.dayWord(t)} ${St.fmt(t.getHours(), t.getMinutes())}` : '저장했어요 · 꺼진 알람은 저절로 켜지지 않아요');
      if (g && !locked) setTimeout(() => { a.pendingSync = false; St.save(s); render(); toast('그룹 일정이 서버에 확정됐어요 · 멤버 기기에 배포 중', 'sync'); }, 2600);
    });
  };
  App.setConsent = function (type, v, el) {
    const d = ui.edit;
    if (v) { App.openSheet('consent', { alarmId: d.id, type }, el); return false; }
    applyConsent(type, false);
    el.setAttribute('aria-checked', 'false');
    toast('철회했어요 · 이 기기에서 바로 차단되고 범위는 ‘내 기기만’으로 돌아가요', 'shield');
    setTimeout(render, M.springs.snappy.duration);
  };
  function applyConsent(type, v) {
    const d = ui.edit;
    const a = S().alarms.find((x) => x.id === d.id);
    const key = type === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
    const sk = type === 'dismiss' ? 'dismissScope' : 'snoozeScope';
    [d, a].forEach((o) => { if (!o) return; o[key] = v; if (!v) o[sk] = 'self'; });
    St.save(S());
  }
  App.confirmConsent = function () {
    const type = ui.sheet.data.type;
    applyConsent(type, true);
    App.closeSheet().then(() => toast(`허용했어요 · 이제 ${type === 'dismiss' ? '해제' : '스누즈'} 범위에서 ‘그룹 전체’를 고를 수 있어요`, 'shield'));
  };
  App.setShare = function (gid, v, el) {
    const g = S().groups.find((x) => x.id === gid);
    if (v) { App.openSheet('share', { groupId: gid }, el); return false; }
    g.myShare = false; St.save(S());
    el.setAttribute('aria-checked', 'false');
    toast('공개를 껐어요 · 지난 현황도 그룹에서 숨겨요', 'eyeOff');
    setTimeout(render, M.springs.snappy.duration);
  };
  App.confirmShare = function () {
    const g = S().groups.find((x) => x.id === ui.sheet.data.groupId);
    g.myShare = true; St.save(S());
    App.closeSheet().then(() => toast('공개했어요 · 본인 행동과 그룹 명령 적용을 나눠 보여줘요'));
  };
  App.deleteAlarm = function (id) {
    const s = S();
    s.alarms = s.alarms.filter((a) => a.id !== id);
    delete s.snooze[id];
    St.save(s);
    closeAllInstant();
    ui.edit = null;
    const prev = ui.stack.pop() || { name: 'today' };
    M.transition(() => { ui.route = prev; render(); }, 'pop').then(() => toast('삭제했어요 · 지난 기록은 남아요', 'trash'));
  };
  App.setDevice = function (id, v) {
    const d = S().devices.find((x) => x.id === id);
    const on = S().devices.filter((x) => x.on && !x.web).length;
    if (v && on >= 5) { toast('알람 기기는 5대까지예요 · 다른 기기를 먼저 끄세요', 'alert'); render(); return; }
    d.on = v; St.save(S());
    toast(v ? `${d.name} 알람 수신을 켰어요` : `${d.name} 알람 수신을 껐어요 · 그 기기 예약만 취소돼요`, v ? 'check' : 'bell');
    setTimeout(render, M.springs.snappy.duration);
  };
  App.fixReady = function (k) { S().ready[k] = true; St.save(S()); App.closeSheet().then(() => toast('허용했어요(모사) · 시험 울림으로 다시 확인하세요', 'shield')); };
  App.exportJson = function () {
    const s = S();
    const data = { exportedAt: new Date().toISOString(), note: '본인 데이터만(시안)', alarms: s.alarms.map((a) => ({ name: a.name, time: St.fmt(a.h, a.m), days: a.days, kind: a.kind, joined: a.joined, enabled: a.enabled, dismissScope: a.dismissScope, snoozeScope: a.snoozeScope })), history: s.history.map((x) => ({ at: new Date(x.at).toISOString(), alarm: x.name, kind: x.kind, scope: x.scope })) };
    const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
    const a = h('a', { href: url, download: 'letsalarm-export.json' });
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    toast('내 데이터 JSON을 만들었어요(이 브라우저에서만)', 'download');
  };
  App.logout = function () { toast('로그아웃은 시안에서 실행하지 않아요 · ‘첫 실행’으로 로그인 전 상태를 보세요', 'info'); };

  /* ───────── 로그인·초대·가입 ───────── */
  App.login = function () {
    const s = S();
    s.loggedIn = true;
    if (!s.groups.length && !s.invites.length) s.invites = St.demoSeed().invites;
    if (s.devices.length < 2) s.devices = St.demoSeed().devices;
    St.save(s);
    const inv = ui.pendingInvite;
    ui.pendingInvite = null;
    App.closeSheet().then(() => {
      toast(s.alarms.length ? `로그인했어요 · 이 기기 알람 ${s.alarms.length}개는 옮길지 나중에 고를 수 있어요` : '로그인했어요 · 이제 그룹을 쓸 수 있어요', 'check');
      if (inv) startJoin(inv);
    });
  };
  App.acceptInvite = function (id, btn) {
    if (!S().loggedIn) { ui.pendingInvite = id; App.openSheet('age', {}, btn); return; }
    startJoin(id);
  };
  function startJoin(id) {
    ui.join = { inviteId: id, step: 0, name: S().loggedIn ? S().me.name : '하늘', picks: {}, share: false };
    App.go('join', { id }).then(() => { const i = $('#joinName'); if (i) i.focus({ preventScroll: true }); });
  }
  App.joinStep = function (dir) {
    const j = ui.join;
    const changed = dir > 0 ? j.step + 1 : j.step;
    M.transition(() => { j.step += dir; render({ newRoute: true }); }, dir > 0 ? 'step-next' : 'step-prev').then(focusTitle);
    const fill = els.screen.querySelector(`[data-prog="${changed}"]`);
    requestAnimationFrame(() => {
      const f = els.screen.querySelector(`[data-prog="${changed}"]`) || fill;
      if (f) M.animate(f, dir > 0 ? [{ width: '0%' }, { width: '50%' }] : [{ width: '50%' }, { width: '0%' }], { duration: 600, easing: 'cubic-bezier(.65,0,.35,1)', fill: 'none' });
      const p = els.screen.querySelector(`[data-prog="${changed - 1}"]`);
      if (p && dir > 0) M.animate(p, [{ width: '50%' }, { width: '100%' }], { duration: 600, easing: 'cubic-bezier(.65,0,.35,1)', fill: 'none' });
    });
  };
  App.cancelJoin = function () { ui.join = null; App.back(); };
  App.finishJoin = function () {
    const s = S();
    const j = ui.join;
    const inv = App.findInvite(j.inviteId);
    const gid = 'g' + Date.now().toString(36);
    const names = [['유나', 'owner'], ['리아', 'member'], ['건우', 'member'], ['수아', 'member'], ['시우', 'member']];
    s.groups.push({ id: gid, name: inv.group, photos: [inv.photo, 'tent', 'hiker', 'lake'], role: 'member', myShare: j.share, zone: inv.zone,
      members: names.slice(0, Math.max(1, inv.members - 1)).map(([n, r], i) => ({ id: gid + 'm' + i, name: n, role: r, color: i + 2, share: i % 2 === 0, consentDismiss: i === 0, status: 'waiting' })),
      updated: '방금' });
    inv.alarms.forEach((a, i) => s.alarms.push({ id: gid + 'a' + i, kind: 'group', groupId: gid, h: a.h, m: a.m, days: a.days, name: a.name, photo: i ? 'tent' : inv.photo, joined: !!j.picks[a.id], sound: true, vibrate: true, snoozeMin: 5, dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false }));
    s.invites = s.invites.filter((x) => x.id !== inv.id);
    s.me.name = j.name.trim() || s.me.name;
    St.save(s);
    const on = Object.values(j.picks).filter(Boolean).length;
    ui.join = null;
    ui.stack = [{ name: 'together' }];
    M.transition(() => { ui.route = { name: 'group', id: gid }; ui.enter = true; render({ newRoute: true }); }, 'push').then(() => {
      toast(`‘${inv.group}’에 가입했어요 · 켠 알람 ${on}개`, 'users'); focusTitle();
    });
  };

  /* ───────── 시트 ───────── */
  App.openSheet = function (kind, data, opener, replace) {
    const wasOpen = !!ui.sheet;
    ui.sheet = { kind, data: data || {}, opener: opener || (ui.sheet && ui.sheet.opener) || document.activeElement };
    render();
    const sh = els.sheet.querySelector('.sheet');
    if (!wasOpen && !replace) {
      M.animate(sh, [{ transform: 'translateY(100%)' }, { transform: 'none' }], { spring: 'sheet', fill: 'none' });
      M.animate(els.sheet.querySelector('.sheet-backdrop'), [{ opacity: 0 }, { opacity: 1 }], { duration: 220, fill: 'none' });
    } else {
      M.animate(sh.querySelector('.sheet-body'), [{ opacity: 0, transform: 'translateX(24px)' }, { opacity: 1, transform: 'none' }], { spring: 'snappy', fill: 'none' });
    }
    const f = sh.querySelector('#sheetTitle');
    if (f) { f.setAttribute('tabindex', '-1'); f.focus({ preventScroll: true }); }
  };
  App.closeSheet = function () {
    if (!ui.sheet) return Promise.resolve();
    const opener = ui.sheet.opener;
    const sh = els.sheet.querySelector('.sheet');
    const bd = els.sheet.querySelector('.sheet-backdrop');
    const a = M.animate(sh, [{ transform: 'none' }, { transform: 'translateY(100%)' }], { duration: 220, easing: 'cubic-bezier(.4,0,1,1)' });
    M.animate(bd, [{ opacity: 1 }, { opacity: 0 }], { duration: 220 });
    els.phone.classList.remove('sheet-open');
    const done = () => {
      ui.sheet = null;
      render();
      if (opener && opener.isConnected) opener.focus({ preventScroll: true });
      else if (opener && opener.dataset && opener.dataset.key) { const e = els.phone.querySelector(`[data-key="${CSS.escape(opener.dataset.key)}"]`); if (e) e.focus({ preventScroll: true }); }
    };
    return a ? a.finished.then(done, done) : Promise.resolve(done());
  };
  function closeAllInstant() {
    ui.sheet = null; ui.ring = null; ui.createOpen = false; ui.createEntering = false;
    clearInterval(countdownTimer);
    document.getAnimations && document.getAnimations().forEach((an) => { try { if (an.effect && an.effect.target && els.phone.contains(an.effect.target)) an.cancel(); } catch (e) { /* 무시 */ } });
  }

  /* ───────── 울림 ───────── */
  let countdownTimer = null;
  function updateCountdown() {
    const el = $('#ringCountdown');
    if (!el || !ui.ring) return;
    const left = Math.max(0, 600 - Math.floor((Date.now() - ui.ring.startedAt) / 1000));
    el.textContent = `${St.pad(Math.floor(left / 60))}:${St.pad(left % 60)} 후 자동 종료`;
  }
  App.startRing = function (id, opts = {}) {
    const s = S();
    if (!opts.test && !s.alarms.some((a) => a.id === id)) return;
    ui.sheet = null; ui.createOpen = false;
    els.toast.replaceChildren();
    ui.ring = { alarmId: id, test: !!opts.test, startedAt: Date.now() };
    if (s.snooze[id]) s.snooze[id].until = null;
    render();
    const root = $('#ringRoot');
    M.animate(root.querySelector('.ring-bg img'), [{ transform: 'scale(1.14)', opacity: .2 }, { transform: 'scale(1)', opacity: 1 }], { duration: 1100, easing: 'cubic-bezier(.16,1,.3,1)', fill: 'none' });
    M.animate(root, [{ opacity: 0 }, { opacity: 1 }], { duration: 220, fill: 'none' });
    M.stagger(root.querySelectorAll('.ring-top, .ring-main > *, .ring-note, .ring-actions > *'), [{ opacity: 0, transform: 'translateY(28px)' }, { opacity: 1, transform: 'none' }], { spring: 'gentle', delay: 160 }, 60);
    const d = $('#ringDismiss'); if (d) d.focus({ preventScroll: true });
    clearInterval(countdownTimer);
    countdownTimer = setInterval(updateCountdown, 1000);
  };
  function simulateRing() {
    setView('app', true);
    const s = S();
    let best = null;
    s.alarms.filter(St.active).forEach((a) => { const t = St.nextRing(a); if (t && (!best || t < best.t)) best = { a, t }; });
    if (!best && s.alarms[0]) best = { a: s.alarms[0] };
    if (!best) { App.startTest(); return; }
    App.startRing(best.a.id);
  }
  App.startTest = function () {
    if (ui.testIn > 0) return;
    ui.testIn = 5;
    toast('5초 뒤 시험 울림이 시작돼요 (실제 앱은 1분)', 'play');
    render();
    const tick = setInterval(() => {
      ui.testIn -= 1;
      if (ui.testIn <= 0) { clearInterval(tick); ui.testIn = 0; App.startRing('test', { test: true }); return; }
      renderFloat();
    }, 1000);
  };

  App.dismiss = async function (mode, btn) {
    const s = S();
    const r = ui.ring;
    if (!r) return;
    const a = r.test ? null : s.alarms.find((x) => x.id === r.alarmId);
    const g = a && a.kind === 'group' ? s.groups.find((x) => x.id === a.groupId) : null;
    const scope = mode === 'device' ? 'device' : (g && a.dismissScope === 'group' ? 'group' : 'self');
    const root = $('#ringRoot');
    // 1) 해제 버튼에서 원형으로 번짐
    if (btn && root && !M.reduced()) {
      const rb = btn.getBoundingClientRect(), rr = root.getBoundingClientRect();
      const cx = rb.left + rb.width / 2 - rr.left, cy = rb.top + rb.height / 2 - rr.top;
      const rad = Math.hypot(Math.max(cx, rr.width - cx), Math.max(cy, rr.height - cy));
      const dotEl = h('span', { class: 'ring-ripple' + (mode === 'device' ? ' is-device' : ''), style: { left: cx + 'px', top: cy + 'px' } });
      root.appendChild(dotEl);
      const an = M.animate(dotEl, [{ transform: 'translate(-50%,-50%) scale(0)' }, { transform: `translate(-50%,-50%) scale(${(rad * 2) / 40})` }], { duration: 420, easing: 'cubic-bezier(.3,0,.2,1)' });
      if (an) await an.finished.catch(() => {});
    }
    // 2) 상태 반영
    clearInterval(countdownTimer);
    const occ = a ? St.fmt(a.h, a.m) : St.fmt(new Date().getHours(), new Date().getMinutes());
    if (!r.test) {
      s.history.push({ id: 'h' + Date.now(), at: Date.now(), alarmId: a.id, name: a.name, photo: a.photo, kind: 'dismiss', scope, src: '이 기기', occ });
      delete s.snooze[a.id];
    }
    St.save(s);
    // 3) 울림 화면이 원래 카드로 줄어듦(공유 요소 역전환)
    if (root) root.style.viewTransitionName = 'vt-ring';
    await M.transition(() => {
      ui.ring = null;
      render();
      const t = a && els.screen.querySelector(`[data-thumb="${a.id}"]`);
      if (t) t.style.viewTransitionName = 'vt-ring';
    }, 'ring-out');
    clearVT('vt-ring');
    if (r.test) { App.openSheet('heard', {}, $('.float-pill')); return; }
    if (scope === 'device') toast('이 기기에서만 해제했어요 · 다른 내 기기는 계속 울릴 수 있어요', 'phone');
    else if (scope === 'self') toast(s.loggedIn ? '해제했어요 · 내 다른 기기에도 전해요' : '해제했어요', 'check');
    else {
      toast(s.offline ? '이 기기는 해제했어요 · 그룹 전달은 연결되면 시도해요' : '해제했어요 · 동의한 멤버에게 그룹 해제를 보내는 중', 'users');
      g.members.forEach((m) => { if (m.consentDismiss && m.status !== 'dismissed' && m.status !== 'applied') { m.status = 'pending'; } });
      g.updated = '방금'; St.save(s); render();
      if (!s.offline) {
        setTimeout(() => {
          let n = 0;
          g.members.forEach((m) => { if (m.status === 'pending') { m.status = 'applied'; m.by = s.me.name; m.at = occ; n++; } });
          St.save(s); render();
          toast(`그룹 명령이 동의한 멤버 ${n}명에게 적용됐어요 · 비공개 멤버 결과는 보이지 않아요`, 'users');
        }, 1800);
      }
    }
    if (g && g.myShare) g.updated = '방금';
  };

  App.snooze = async function () {
    const s = S();
    const r = ui.ring;
    if (!r || r.test) return;
    const a = s.alarms.find((x) => x.id === r.alarmId);
    const g = a.kind === 'group' ? s.groups.find((x) => x.id === a.groupId) : null;
    const cur = s.snooze[a.id] || { used: 0 };
    if (cur.used >= 3) return;
    const until = new Date(Date.now() + a.snoozeMin * 60000);
    s.snooze[a.id] = { used: cur.used + 1, until: St.fmt(until.getHours(), until.getMinutes()) };
    const scope = g && a.snoozeScope === 'group' ? 'group' : 'self';
    s.history.push({ id: 'h' + Date.now(), at: Date.now(), alarmId: a.id, name: a.name, photo: a.photo, kind: 'snooze', scope, src: '이 기기', occ: St.fmt(a.h, a.m) });
    St.save(s);
    clearInterval(countdownTimer);
    const root = $('#ringRoot');
    const an = M.animate(root, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(100%)', opacity: .6 }], { duration: 380, easing: 'cubic-bezier(.4,0,1,1)' });
    if (an) await an.finished.catch(() => {});
    ui.ring = null;
    render();
    const left = 3 - s.snooze[a.id].used;
    toast(`${a.snoozeMin}분 뒤 다시 울려요 · 남은 스누즈 ${left}회${scope === 'group' ? ' · 그룹에는 지금 울리는 동의 멤버에게만' : ''}`, 'zzz');
  };
  App.heard = function (yes) {
    const s = S();
    s.history.push({ id: 'h' + Date.now(), at: Date.now(), alarmId: 'test', name: '1분 시험 울림', photo: 'lake', kind: 'test', scope: 'self', heard: yes, src: '이 기기', occ: St.fmt(new Date().getHours(), new Date().getMinutes()) });
    if (yes) s.tested = true;
    St.save(s);
    App.closeSheet().then(() => toast(yes ? '시험 성공으로 기록했어요' : '안 들렸다고 기록했어요 · 준비 상태를 확인해 보세요', yes ? 'check' : 'alert'));
  };

  /* ───────── 뷰어 동작 ───────── */
  function setView(v, silent) {
    if (ui.view === v) { if (!silent) render(); return; }
    ui.view = v;
    render({ newRoute: true });
  }
  function setTheme(t) {
    document.documentElement.dataset.theme = t;
    try { localStorage.setItem(St.KEY + '-theme', t); } catch (e) { /* 무시 */ }
    syncViewer();
  }
  function reset(mode) {
    closeAllInstant();
    App.S = mode === 'first' ? St.firstSeed() : St.demoSeed();
    ui.cat = 'all'; ui.histFilter = 'all'; ui.edit = null; ui.join = null; ui.draft = null;
    St.save(App.S);
    setView('app', true);
    setRoot('today');
    toast(mode === 'first' ? '첫 실행 상태예요 · 로그인 없이 알람을 만들어 보세요' : '데모 데이터를 불러왔어요', 'sync');
  }

  /* 포커스 가두기 + Esc */
  document.addEventListener('keydown', (e) => {
    const modal = ui.ring ? $('#ringRoot') : ui.sheet ? els.sheet.querySelector('.sheet') : ui.createOpen ? $('#createSheet') : null;
    if (e.key === 'Escape' && !ui.ring) {
      if (ui.sheet) { e.preventDefault(); App.closeSheet(); return; }
      if (ui.createOpen) { e.preventDefault(); App.closeCreate(); return; }
    }
    if (e.key !== 'Tab' || !modal) return;
    const f = Array.from(modal.querySelectorAll('button:not([disabled]), input:not([disabled]), [tabindex="0"], a[href]')).filter((x) => x.offsetParent !== null);
    if (!f.length) return;
    const first = f[0], last = f[f.length - 1];
    if (!modal.contains(document.activeElement)) { e.preventDefault(); first.focus(); return; }
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  });

  function tickClock() {
    const d = new Date();
    const t = $('#sbTime'); if (t) t.textContent = St.fmt(d.getHours(), d.getMinutes());
  }

  /* ───────── 시작 ───────── */
  function init() {
    let theme = 'light';
    try { theme = localStorage.getItem(St.KEY + '-theme') || (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'); } catch (e) { /* 무시 */ }
    const hp = new URLSearchParams(location.hash.slice(1));
    if (hp.get('theme')) theme = hp.get('theme') === 'dark' ? 'dark' : 'light';
    document.documentElement.dataset.theme = theme;
    if (hp.get('motion') === 'reduce') { M.forceReduce = true; document.documentElement.classList.add('reduce-motion'); }
    if (hp.get('reset') === 'first') App.S = St.firstSeed();
    if (hp.get('reset') === 'demo') App.S = St.demoSeed();
    if (hp.has('offline')) App.S.offline = hp.get('offline') === '1';
    if (hp.has('lock')) App.S.lockScreen = hp.get('lock') === '1';
    buildViewer();
    tickClock(); setInterval(tickClock, 30000);
    render({ newRoute: true });
    const scr = hp.get('screen');
    if (scr) jump(scr);
  }
  App.jump = jump;
  init();
})();
