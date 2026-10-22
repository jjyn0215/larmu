/* 셸: 뷰어(도구 막대·화면 목록·노트), 라우터, 시트·메뉴·대화상자·토스트, 울림 시뮬레이션, 동작(Act). */
'use strict';

const MB = (id) => 'https://mobbin.com/screens/' + id;
const MBF = (id) => 'https://mobbin.com/flows/' + id;

/* 화면별 디자인 노트: 차용한 Linear 패턴 + Mobbin 근거 */
const NOTES = {
  today: [
    ['왼쪽 정렬 제목 + 오른쪽 원형 버튼 캡슐(준비 상태·프로필)', [['Inbox', MB('f97b18e7-5e86-42f2-85df-9e7a000fae0e')], ['My issues', MB('da5b1f34-e51d-45c9-90aa-ba08e5684afa')]]],
    ['상태별 그룹 머리 + 개수, 행 앞 원형 진행 아이콘 → 기기 적용 상태(대기·서버 저장·전달됨·적용됨·실패)', [['Project issues(다크)', MB('c4cfc742-1a09-4b85-a3c3-d6dd2b28f1de')], ['웹 그룹 목록', MB('ef923b0e-9a40-4fdd-80f2-f3aafb4f36ce')]]],
    ['다음 울림 카드의 속성 칩 줄(종류·시간대·기기 n/n)', [['Project overview', MB('f8e3aa03-00f2-4985-a6ae-1055ae0f4144')]]],
    ['보기 옵션(묶기·꺼진 항목 표시) 메뉴', [['Display options', MB('f02d53ae-347f-46d6-9ce4-96063f4edc90')], ['Inbox 필터', MB('f688fc71-2060-49c2-be67-bc6ab5e53bee')]]],
    ['떠 있는 탭 알약 + 분리된 원형 버튼(검색 → 알람 추가)', [['Inbox 탭 바', MB('f688fc71-2060-49c2-be67-bc6ab5e53bee')]]],
    ['실시간 표시: “누가 보고 있나” 아바타 → 내 기기 연결 아바타로 재해석(다른 멤버 현재 상태는 노출 안 함)', [['Issue 활동 아바타', MB('b64a923b-dad7-457f-aaa6-0fb31dc826c9')]]]
  ],
  edit: [
    ['작성 시트: 왼쪽 ✕ · 가운데 맥락 · 오른쪽 ↑ 제출 원형 버튼', [['Creating an issue', MBF('3e4a012b-8efb-4107-98eb-02f351f9fa3c')]]],
    ['제목 아래 속성 칩 줄(반복·시간대·종류·소리·스누즈) → 누르면 짧은 메뉴', [['Issue detail 속성', MB('ed788cb0-3715-4383-9cbd-783d2a55bdf8')], ['Create issue 칩', MBF('521cd408-2f23-4edc-ab2b-43c5b0c0e260')]]],
    ['체크 표시 메뉴(현재 값 ✓)', [['Inbox 필터 메뉴', MB('f688fc71-2060-49c2-be67-bc6ab5e53bee')]]],
    ['적용 기기 행에 상태 아이콘 + rev — 서버 저장/전달/적용을 구분(PRD 6.4 반향·확인)', []],
    ['그룹 범위·수신 동의는 이 시안 고유(Linear에 없음): 기본 꺼짐, 켤 때 위험 시트', []]
  ],
  ring: [
    ['다크 정밀 화면 + 위쪽 아주 옅은 광택 그라데이션, 1px 경계 버튼', [['Issue detail(다크)', MB('b64a923b-dad7-457f-aaa6-0fb31dc826c9')]]],
    ['자동 종료까지 남은 시간을 원형 진행 링으로(상태 아이콘 문법 재사용)', [['진행 링 8/8', MB('ef923b0e-9a40-4fdd-80f2-f3aafb4f36ce')]]],
    ['울림 화면 자체는 Linear에 없는 고유 패턴: 큰 해제/스누즈 분리, 각 버튼 아래 범위, 항상 “이 기기만 해제”', []]
  ],
  together: [
    ['받은 초대 = 인박스 행(안 읽음 점·아바타·한 줄 요약·시간)', [['Inbox', MB('f97b18e7-5e86-42f2-85df-9e7a000fae0e')]]],
    ['팀 목록 = 그룹 행(색 사각 아이콘·메타·오른쪽 다음 시각+상태)', [['Teams 메뉴', MB('f97b18e7-5e86-42f2-85df-9e7a000fae0e')], ['팀 설정 행', MB('e6325df4-b56e-4d43-b2a4-bab4c5f9e359')]]],
    ['빈 상태: 가운데 선 그림 + 한 줄 + 버튼 하나', [['No notifications', MBF('3e4a012b-8efb-4107-98eb-02f351f9fa3c')], ['웹 빈 홈', MB('91bb1f70-f2a9-4c6b-b153-522c8b6a8d62')]]]
  ],
  group: [
    ['상세: 제목 + 속성 칩 + 하위 목록 + 활동 타임라인', [['Issue detail', MB('ed788cb0-3715-4383-9cbd-783d2a55bdf8')], ['Activity', MB('f03367b0-cbbe-497c-bfc5-4479a5ed4fd1')]]],
    ['지금 회차 응답 = 멤버 행 + 상태 아이콘, 비공개 멤버는 자물쇠 “비공개”', [['Members 표', MB('eddaff7c-37b8-4382-b53c-e4e09c1003d0')]]],
    ['⋯ 메뉴의 파괴적 항목은 빨간 글자로 맨 아래', [['Project 메뉴', MB('f8a9de1f-ef1c-45e6-8db3-9239bdd5c690')]]],
    ['“N초 전 업데이트” 실시간 점(업데이트 시각 PRD 4절)', []]
  ],
  invite: [
    ['초대 화면: 가운데 정렬 카드 + 짧은 설명 + 주 버튼/보조 버튼', [['Invite co-workers', MB('ea105d60-40f2-4cfc-9854-c051dca7875b')]]],
    ['가입하면 공유되는 것 = 속성 목록(키·값 2열)', [['Properties 패널', MB('f687b5fd-9354-45b2-af71-74140aaedf3d')]]],
    ['가입 후 알람은 전부 꺼짐 → 원하는 것만 켬(PRD 3.1 opt-in)', []]
  ],
  history: [
    ['알약 탭 필터(Assigned/Created/Subscribed → 해제/스누즈/…)', [['My issues 탭', MB('da5b1f34-e51d-45c9-90aa-ba08e5684afa')], ['웹 보기 탭', MB('fd1b4d88-f021-49a3-98af-4cd3a87e1d29')]]],
    ['날짜 그룹 머리 + 개수, 활동 행', [['Activity', MB('f03367b0-cbbe-497c-bfc5-4479a5ed4fd1')]]],
    ['출처 배지(이 기기/계정), “해제는 기상 증명이 아님” 고정 안내', []]
  ],
  devices: [
    ['설정 행: 아이콘·제목·값·셰브런, 그룹 사이 간격', [['팀 설정', MB('e6325df4-b56e-4d43-b2a4-bab4c5f9e359')], ['Settings 시트', MB('dcea67ad-1c09-4964-9ca2-97d04ec16201')]]],
    ['빈 행 + 오른쪽 동작 버튼(“No OAuth applications + New”) → 문제 행 + 해결', [['API 설정', MB('fc41ba13-34f5-429c-8f96-d37e18311c2d')]]],
    ['상태 아이콘 범례 — 상태 선택 메뉴의 아이콘 목록에서', [['Status 메뉴', MB('d1d26f7d-e1e5-490f-ab4f-c96dd12854c1')]]],
    ['“Online” 점 → 기기 접속 점', [['Members 표', MB('eddaff7c-37b8-4382-b53c-e4e09c1003d0')]]]
  ],
  settings: [
    ['설정 시트: 키-값 행, 외부 링크, 로그아웃은 빨간 글자, 하단 버전', [['Settings', MB('dcea67ad-1c09-4964-9ca2-97d04ec16201')]]],
    ['시간대 설정에 설명 문단', [['팀 시간대', MB('e8c2ce28-54ef-43c6-b35f-c31e8e4dc091')]]]
  ],
  web: [
    ['왼쪽 사이드바(계정 전환·검색·내비·팀) + 둥근 본문 패널', [['Issues 목록', MB('ed670cda-0527-4716-a1a6-0159f12c4f42')]]],
    ['상태별 그룹 띠(아이콘·이름·개수) + 촘촘한 행(우선순위·ID·제목·라벨·날짜)', [['그룹 목록', MB('ef923b0e-9a40-4fdd-80f2-f3aafb4f36ce')], ['Backlog 보기', MB('fd1b4d88-f021-49a3-98af-4cd3a87e1d29')]]],
    ['메뉴의 단축키 힌트(G then S, ⇧P)', [['계정 메뉴', MB('e8fe60b4-6db4-4485-99b8-3395d69ea7db')], ['문서 메뉴', MB('f71cec1e-a119-485b-9164-969169030e1a')]]],
    ['상단 고정 배너(이 브라우저는 알람을 울리지 않음)는 고유 요구 — Linear의 체험판 띠 위치를 참고', []]
  ],
  webAlarm: [
    ['상세 + 오른쪽 속성 패널(상태·담당·라벨 → 적용 상태·종류·범위)', [['Issue + Properties', MB('f00cc4fb-4083-43fc-a0fb-703a6c4ef771')], ['Project 속성·진행', MB('f687b5fd-9354-45b2-af71-74140aaedf3d')]]],
    ['머리의 “2 / 5 ↑ ↓” 이전·다음 이동', [['Issue 머리', MB('f00cc4fb-4083-43fc-a0fb-703a6c4ef771')]]],
    ['인라인 편집 후 취소/저장 막대', [['Update schedule', MB('ef9e1029-1437-4774-a7cf-ca3d2a657f83')]]],
    ['활동 타임라인 = 서버 저장 → 전달됨 → 기기별 적용됨', [['Project activity', MB('f687b5fd-9354-45b2-af71-74140aaedf3d')]]],
    ['함께 보는 관리자 아바타(제안 — PRD에 없음, 409 충돌 예방용)', [['Activity 아바타', MB('b64a923b-dad7-457f-aaa6-0fb31dc826c9')]]]
  ],
  webGroup: [
    ['멤버 표(이름·상태 배지·가입일) + 초대 모달', [['Members + Invite', MB('eddaff7c-37b8-4382-b53c-e4e09c1003d0')]]],
    ['응답 현황은 조회 전용, 해제·스누즈 UI 없음(PRD FR-029)', []]
  ],
  webDevices: [
    ['표 + “Online” 점 → 기기 접속·적용 rev·상태 아이콘', [['Members 표', MB('eddaff7c-37b8-4382-b53c-e4e09c1003d0')]]]
  ],
  cmd: [
    ['커맨드 메뉴: 위 검색 입력 + 묶음 머리 + 오른쪽 단축키, 키보드만으로 조작', [['필터 팝오버', MB('f1e8745b-81b7-4a78-85e1-a325f4843f42')], ['명령형 입력', MB('eb3e1166-31dc-4fc5-846f-4de5f0782952')], ['필터 메뉴(F)', MB('ed670cda-0527-4716-a1a6-0159f12c4f42')]]],
    ['검색 결과 묶음(Projects/Initiatives → 이동/알람/동작)', [['Move to', MB('f1e8745b-81b7-4a78-85e1-a325f4843f42')], ['Search', MB('dba91946-d147-4b2f-ad92-4195eae017fc')]]],
    ['“해제/스누즈” 검색 시 실행 대신 안내 행(웹 제어 차단)', []]
  ]
};

const App = (() => {
  const { h, icon, seg } = D;
  const ui = {
    view: 'app', theme: 'dark', reduce: false, lock: false, multi: false,
    tab: 'today', route: { name: 'today', params: {} }, stack: [],
    draft: null, groupBy: 'state', showOff: true, histFilter: 'all', inviteStep: 'preview', invitePick: {}, joinName: null,
    ring: null, testCountdown: null, sheet: null, dialog: null, menu: null,
    web: { page: 'schedules', alarmId: null, groupId: 'g-family', sel: 0, filter: 'all', groupBy: 'state', edit: null, cmd: null, help: false, modal: null, gTab: 'status', activity: {} }
  };
  let els = {};
  let routeChanged = true;

  /* ---------- 뼈대 ---------- */
  function mount() {
    const root = document.getElementById('viewer');
    els.bar = h('header', { class: 'vbar' });
    els.nav = h('nav', { class: 'vnav', 'aria-label': '화면 바로가기' });
    els.notes = h('aside', { class: 'vnotes', 'aria-label': '디자인 노트' });
    els.screen = h('div', { class: 'scr', id: 'scr' });
    els.tabdock = h('div', { class: 'tabdock' });
    els.layer = h('div', { class: 'layer' });
    els.toasts = h('div', { class: 'toasts', role: 'status', 'aria-live': 'polite' });
    els.phone = h('div', { class: 'phone', role: 'region', 'aria-label': 'Android 앱 시안' },
      h('div', { class: 'sbar', 'aria-hidden': 'true' }, h('span', { class: 'sbar-time', id: 'sbar-time', text: '' }), h('span', { class: 'sbar-ic' }, icon('volume', 14), icon('battery', 16))),
      h('div', { class: 'screen' }, els.screen), els.tabdock, els.layer, els.toasts);
    els.phoneWrap = h('div', { class: 'phone-wrap' }, els.phone);
    els.webapp = h('div', { class: 'webapp' });
    els.wlayer = h('div', { class: 'wlayer' });
    els.wtoasts = h('div', { class: 'wtoasts', role: 'status', 'aria-live': 'polite' });
    els.browser = h('div', { class: 'browser', role: 'region', 'aria-label': '웹 관리 시안' },
      h('div', { class: 'browser-bar', 'aria-hidden': 'true' }, h('span', { class: 'bdots' }, h('i'), h('i'), h('i')), h('span', { class: 'burl', text: 'letsalarm.app/manage' })),
      h('div', { class: 'browser-body' }, els.webapp, els.wlayer, els.wtoasts));
    els.stage = h('main', { class: 'vstage' }, els.phoneWrap, els.browser);
    root.replaceChildren(els.bar, h('div', { class: 'vbody' }, els.nav, els.stage, els.notes));
    window.addEventListener('resize', fit);
    document.addEventListener('keydown', onKey, true);
  }
  function fit() {
    const avail = els.stage.clientHeight - 24;
    const s = Math.min(1, Math.max(.55, avail / 892));
    els.phoneWrap.style.setProperty('--ps', s.toFixed(3));
    els.phoneWrap.style.height = Math.round(892 * s) + 'px';
    els.phoneWrap.style.width = Math.round(412 * s) + 'px';
  }

  /* ---------- 렌더 ---------- */
  function render() {
    const root = document.documentElement;
    root.dataset.theme = ui.theme;
    root.classList.toggle('reduce-motion', ui.reduce);
    root.dataset.view = ui.view;
    const focusK = document.activeElement && document.activeElement.dataset ? document.activeElement.dataset.k : null;
    const scrollTop = els.screen.scrollTop;
    renderBar(); renderNav(); renderNotes();
    if (ui.view === 'app') {
      const name = ui.route.name;
      const nodes = (Screens[name] || Screens.today)(ui.route.params || {});
      els.screen.replaceChildren(...[nodes].flat(3).filter(Boolean));
      els.screen.dataset.route = name;
      renderTabbar();
      if (ui.sheet) renderSheet();
      if (ui.ring) renderRing();
      if (routeChanged) { els.screen.scrollTop = 0; Motion.stagger(els.screen); } else els.screen.scrollTop = scrollTop;
      Motion.syncStatuses(els.phone);
    } else {
      Web.render(els.webapp, routeChanged);
      Motion.syncStatuses(els.browser);
    }
    routeChanged = false;
    if (focusK) {
      const t = document.querySelector('[data-k="' + CSS.escape(focusK) + '"]');
      if (t && t !== document.activeElement) t.focus({ preventScroll: true });
    }
    updateClock();
    fit();
  }
  function updateClock() {
    const t = document.getElementById('sbar-time'); const n = new Date();
    if (t) t.textContent = Store.pad(n.getHours()) + ':' + Store.pad(n.getMinutes());
  }

  function tbtn(label, on, onclick, k) {
    return h('button', { class: 'vbtn' + (on ? ' on' : ''), type: 'button', 'aria-pressed': on == null ? null : on ? 'true' : 'false', onclick, 'data-k': k, text: label });
  }
  function renderBar() {
    const s = Store.s;
    els.bar.replaceChildren(
      h('div', { class: 'vbar-brand' }, h('span', { class: 'vlogo', 'aria-hidden': 'true' }), h('strong', { text: 'Let’s alarm' }), h('span', { class: 'vbar-tag', text: 'Linear 패턴 편' })),
      seg('보기', ui.view, [{ value: 'app', label: '앱' }, { value: 'web', label: '웹 관리' }], (v) => { ui.view = v; routeChanged = true; Motion.transition('tab', render); }, { class: 'vseg', k: 'v-view' }),
      seg('테마', ui.theme, [{ value: 'dark', label: '다크' }, { value: 'light', label: '라이트' }], (v) => { ui.theme = v; render(); }, { class: 'vseg', k: 'v-theme' }),
      h('div', { class: 'vbar-group' },
        tbtn('오프라인', !s.online, () => Act.setOnline(!s.online), 'v-off'),
        tbtn('잠금 화면', ui.lock, () => { ui.lock = !ui.lock; render(); }, 'v-lock'),
        tbtn('동시 울림', ui.multi, () => { ui.multi = !ui.multi; render(); }, 'v-multi'),
        tbtn('모션 축소', ui.reduce, () => { ui.reduce = !ui.reduce; render(); }, 'v-reduce'),
        tbtn('12시간제', s.h12, () => { s.h12 = !s.h12; Store.save(); render(); }, 'v-h12')),
      h('div', { class: 'vbar-group' },
        h('button', { class: 'vbtn vbtn-accent', type: 'button', 'data-k': 'v-ring', onclick: () => Act.simulateRing() }, icon('bell', 16), '울림 시뮬레이션'),
        tbtn('데모 데이터', null, () => Act.reset('demo'), 'v-demo'),
        tbtn('첫 실행부터', null, () => Act.reset('first'), 'v-first')));
  }
  const NAV_APP = [['today', '오늘'], ['edit', '알람 편집'], ['ring', '울림'], ['together', '함께'], ['group', '그룹 상세'], ['invite', '초대'], ['history', '기록'], ['devices', '기기·준비 상태'], ['settings', '계정·설정']];
  const NAV_WEB = [['schedules', '일정'], ['alarm', '일정 상세'], ['group', '그룹'], ['devices', '기기'], ['account', '계정·데이터'], ['cmd', '커맨드 메뉴 ⌘K']];
  function renderNav() {
    const cur = ui.view === 'app' ? (ui.ring ? 'ring' : ui.route.name) : (ui.web.cmd ? 'cmd' : ui.web.page);
    const items = ui.view === 'app' ? NAV_APP : NAV_WEB;
    els.nav.replaceChildren(h('p', { class: 'vnav-title', text: ui.view === 'app' ? 'Android 앱' : '웹 관리' }),
      h('ul', {}, items.map(([k, l]) => h('li', {}, h('button', { class: 'vnav-btn' + (k === cur ? ' on' : ''), type: 'button', 'aria-current': k === cur ? 'true' : null, 'data-k': 'nav:' + k, text: l, onclick: () => jump(k) })))));
  }
  function jump(k) {
    if (ui.view === 'web') {
      if (k === 'cmd') { Web.openCmd(); return; }
      if (k === 'alarm' && !ui.web.alarmId) ui.web.alarmId = (Store.s.alarms[0] || {}).id;
      Web.go(k); return;
    }
    closeAllOverlays();
    if (k === 'ring') { const n = Store.nextArmed() || { a: Store.s.alarms[0] }; if (n && n.a) Act.ring(n.a.id); else Act.startTestNow(); return; }
    const p = {};
    if (k === 'edit') p.id = (Store.s.alarms.find((a) => a.kind === 'group' && Store.armed(a)) || Store.s.alarms[0] || {}).id || null;
    if (k === 'group') p.id = (Store.s.groups[0] || {}).id;
    if (k === 'invite') { p.id = (Store.s.invites[0] || {}).id || 'none'; ui.inviteStep = 'preview'; }
    const tabOf = { today: 'today', together: 'together', history: 'history', group: 'together', invite: 'together' };
    ui.tab = tabOf[k] || ui.tab;
    ui.stack = ['today', 'together', 'history'].includes(k) ? [] : [{ name: ui.tab, params: {} }];
    setRoute(k, p, 'tab');
  }
  function renderNotes() {
    const key = ui.view === 'app' ? (ui.ring ? 'ring' : ui.route.name) : (ui.web.cmd ? 'cmd' : ({ schedules: 'web', alarm: 'webAlarm', group: 'webGroup', devices: 'webDevices', account: 'web' })[ui.web.page]);
    const notes = NOTES[key] || NOTES.today;
    els.notes.replaceChildren(h('p', { class: 'vnotes-title', text: '이 화면의 Linear 패턴' }),
      h('ol', { class: 'vnotes-list' }, notes.map(([t, links]) => h('li', {}, h('p', { text: t }),
        links.length ? h('p', { class: 'vnotes-links' }, links.map(([l, u]) => h('a', { href: u, target: '_blank', rel: 'noopener noreferrer', text: l }))) : h('p', { class: 'vnotes-own', text: '자체 패턴' })))),
      h('p', { class: 'vnotes-foot', text: 'Mobbin 이미지는 저장소에 넣지 않았다. 링크만 기록.' }));
  }

  function renderTabbar() {
    const hide = ['edit', 'invite'].includes(ui.route.name);
    els.tabdock.hidden = hide;
    if (hide) { els.tabdock.replaceChildren(); return; }
    const tabs = [['today', '오늘', 'today'], ['together', '함께', 'together'], ['history', '기록', 'history']];
    els.tabdock.replaceChildren(
      h('nav', { class: 'tabbar', 'aria-label': '탭' }, tabs.map(([k, l, ic]) => h('button', { class: 'tab' + (ui.tab === k ? ' on' : ''), type: 'button', 'aria-current': ui.tab === k ? 'page' : null, 'aria-label': l, 'data-k': 'tab:' + k, onclick: () => tab(k) },
        icon(ic, 22), h('span', { class: 'tab-label', text: l })))),
      h('button', { class: 'fab', type: 'button', 'aria-label': '알람 추가', 'data-k': 'fab', onclick: () => go('edit', { id: null }) }, icon('plus', 24)));
  }

  /* ---------- 라우팅 ---------- */
  function setRoute(name, params, kind) {
    if (name === 'edit') beginDraft(params.id);
    routeChanged = true;
    Motion.transition(kind || 'push', () => { ui.route = { name, params: params || {} }; render(); focusTitle(); });
  }
  function go(name, params) { ui.stack.push(ui.route); if (name === 'invite') { ui.inviteStep = 'preview'; ui.invitePick = {}; ui.joinName = null; } setRoute(name, params, 'push'); }
  function back() { const prev = ui.stack.pop() || { name: ui.tab, params: {} }; if (ui.route.name === 'edit') ui.draft = null; routeChanged = true; Motion.transition('pop', () => { ui.route = prev; render(); focusTitle(); }); }
  function tab(k) { if (ui.tab === k && ui.route.name === k) { els.screen.scrollTo({ top: 0, behavior: Motion.reduced() ? 'auto' : 'smooth' }); return; } ui.tab = k; ui.stack = []; setRoute(k, {}, 'tab'); }
  function focusTitle() { const t = els.screen.querySelector('[data-k="title"]'); if (t && !ui.sheet && !ui.ring) t.focus({ preventScroll: true }); }
  function beginDraft(id) {
    const a = id ? Store.alarmById(id) : null;
    if (a) ui.draft = Object.assign(JSON.parse(JSON.stringify(a)), { existing: true, dirty: false });
    else { const n = new Date(); ui.draft = Object.assign(Store.alarm({ hour: (n.getHours() + 1) % 24, minute: 0 }), { existing: false, dirty: false, rev: 0 }); }
  }

  /* ---------- 오버레이: 시트 ---------- */
  function layer() { return ui.view === 'web' ? els.wlayer : els.layer; }
  function sheet(o) {
    closeMenu();
    ui.sheet = Object.assign({ opener: document.activeElement }, o);
    const scrim = h('div', { class: 'scrim', onclick: () => { if (!o.locked) closeSheet(); } });
    const panel = h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'sheet-title' });
    const wrap = h('div', { class: 'sheet-wrap' }, scrim, panel);
    ui.sheet.el = wrap; ui.sheet.panel = panel; ui.sheet.scrim = scrim;
    layer().appendChild(wrap);
    renderSheet();
    Motion.sheetIn(panel, scrim);
    const f = panel.querySelector('[data-autofocus]') || panel.querySelector('button, input, [tabindex]');
    if (f) f.focus({ preventScroll: true });
  }
  function renderSheet() {
    const o = ui.sheet; if (!o || !o.panel) return;
    const focusK = document.activeElement && o.panel.contains(document.activeElement) ? document.activeElement.dataset.k : null;
    o.panel.replaceChildren(h('div', { class: 'sheet-grip', 'aria-hidden': 'true' }),
      h('div', { class: 'sheet-head' }, h('h2', { class: 'sheet-title', id: 'sheet-title', text: o.title }),
        o.locked ? null : h('button', { class: 'ibtn ibtn-s', type: 'button', 'aria-label': '닫기', 'data-k': 'sheet-x', onclick: () => closeSheet() }, h('span', { class: 'ibtn-face' }, icon('x', 18)))),
      h('div', { class: 'sheet-body' }, [o.build()].flat(3).filter(Boolean)));
    if (focusK) { const t = o.panel.querySelector('[data-k="' + CSS.escape(focusK) + '"]'); if (t) t.focus({ preventScroll: true }); }
  }
  function closeSheet(after) {
    const o = ui.sheet; if (!o) return Promise.resolve();
    ui.sheet = null;
    return Motion.sheetOut(o.panel, o.scrim).then(() => { o.el.remove(); if (o.opener && o.opener.isConnected) o.opener.focus({ preventScroll: true }); if (after) after(); });
  }

  /* ---------- 오버레이: 메뉴(팝오버) ---------- */
  function menu(anchor, items, opts) {
    closeMenu();
    const L = layer();
    const lr = L.getBoundingClientRect(); const ar = anchor.getBoundingClientRect();
    const scale = ui.view === 'app' ? parseFloat(getComputedStyle(els.phoneWrap).getPropertyValue('--ps')) || 1 : 1;
    const el = h('div', { class: 'menu', role: 'menu', 'aria-label': (opts && opts.label) || '메뉴' });
    items.forEach((it) => {
      if (it.sep) { el.appendChild(h('div', { class: 'menu-sep', role: 'separator' })); return; }
      if (it.header) { el.appendChild(h('div', { class: 'menu-head', text: it.label })); return; }
      el.appendChild(h('button', {
        class: 'menu-item' + (it.tone ? ' menu-' + it.tone : ''), type: 'button', role: it.checked != null ? 'menuitemradio' : 'menuitem', 'aria-checked': it.checked != null ? String(!!it.checked) : null,
        disabled: it.disabled, tabindex: '-1', onclick: () => { closeMenu(true); if (it.run) it.run(); }
      }, h('span', { class: 'menu-check', 'aria-hidden': 'true' }, it.checked ? icon('check', 16) : null), h('span', { class: 'menu-label', text: it.label }), it.kbd ? D.kbd(...it.kbd) : null));
    });
    const wrap = h('div', { class: 'menu-wrap' }, h('div', { class: 'menu-scrim', onclick: () => closeMenu(true) }), el);
    L.appendChild(wrap);
    const lw = L.clientWidth; const lh = L.clientHeight;
    const x = (ar.left - lr.left) / scale; const y = (ar.bottom - lr.top) / scale; const top = (ar.top - lr.top) / scale;
    const w = el.offsetWidth; const hh = el.offsetHeight;
    let left = Math.min(Math.max(8, x), lw - w - 8);
    const rightAligned = x + w > lw - 8;
    let ty = y + 6; let origin = rightAligned ? 'top right' : 'top left';
    if (ty + hh > lh - 8) { ty = Math.max(8, top - hh - 6); origin = origin.replace('top', 'bottom'); }
    el.style.left = left + 'px'; el.style.top = ty + 'px';
    ui.menu = { wrap, el, opener: anchor };
    Motion.popIn(el, origin);
    const first = el.querySelector('.menu-item:not([disabled])'); if (first) first.focus();
    el.addEventListener('keydown', (e) => {
      const list = [...el.querySelectorAll('.menu-item:not([disabled])')];
      const i = list.indexOf(document.activeElement);
      if (e.key === 'ArrowDown') { e.preventDefault(); list[(i + 1) % list.length].focus(); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); list[(i - 1 + list.length) % list.length].focus(); }
      else if (e.key === 'Home') { e.preventDefault(); list[0].focus(); }
      else if (e.key === 'End') { e.preventDefault(); list[list.length - 1].focus(); }
      else if (e.key === 'Tab') { e.preventDefault(); }
    });
  }
  function closeMenu(restore) {
    const m = ui.menu; if (!m) return;
    ui.menu = null;
    Motion.popOut(m.el).then(() => m.wrap.remove());
    if (restore && m.opener && m.opener.isConnected) m.opener.focus({ preventScroll: true });
  }

  /* ---------- 오버레이: 대화상자 ---------- */
  function dialog(o) {
    closeMenu();
    const opener = document.activeElement;
    const scrim = h('div', { class: 'scrim' });
    const close = (fn) => { Motion.popOut(box).then(() => wrap.remove()); scrim.remove(); ui.dialog = null; if (opener && opener.isConnected) opener.focus({ preventScroll: true }); if (fn) fn(); };
    const box = h('div', { class: 'dialog' + (o.system ? ' dialog-sys' : ''), role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'dlg-title', 'aria-describedby': 'dlg-body' },
      o.system ? h('p', { class: 'dialog-app', text: 'Android 시스템 대화상자(모사)' }) : null,
      h('h2', { class: 'dialog-title', id: 'dlg-title', text: o.title }),
      h('p', { class: 'dialog-body', id: 'dlg-body', text: o.body }),
      o.content || null,
      h('div', { class: 'dialog-actions' }, o.actions.map((a, i) => h('button', { class: 'btn ' + (a.tone === 'danger' ? 'btn-danger' : a.tone === 'primary' || (i === o.actions.length - 1 && !a.tone) ? 'btn-primary' : 'btn-ghost'), type: 'button', 'data-k': 'dlg:' + i, text: a.label, onclick: () => close(a.run) }))));
    const wrap = h('div', { class: 'dialog-wrap' }, scrim, box);
    layer().appendChild(wrap);
    ui.dialog = { wrap, close: () => close() };
    Motion.dialogIn(box, scrim);
    const btns = box.querySelectorAll('.dialog-actions button');
    (o.focusLast ? btns[btns.length - 1] : btns[0]).focus();
  }

  /* ---------- 토스트 ---------- */
  function toast(text, o) {
    const host = ui.view === 'web' ? els.wtoasts : els.toasts;
    const el = h('div', { class: 'toast' }, (o && o.icon) ? D.status(o.icon, { size: 16, label: false }) : icon('check', 16), h('span', { text }),
      o && o.action ? h('button', { class: 'toast-act', type: 'button', text: o.action.label, onclick: () => { o.action.run(); dismiss(); } }) : null);
    host.appendChild(el);
    Motion.toastIn(el);
    while (host.children.length > 2) host.firstChild.remove();
    let done = false;
    const dismiss = () => { if (done) return; done = true; Motion.toastOut(el).then(() => el.remove()); };
    setTimeout(dismiss, (o && o.ms) || 3200);
  }

  /* ---------- 울림 오버레이 ---------- */
  function openRing() {
    closeMenu(); if (ui.sheet) { ui.sheet.el.remove(); ui.sheet = null; }
    els.toasts.replaceChildren();
    const wrap = h('div', { class: 'ring', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title' });
    els.layer.appendChild(wrap);
    ui.ring.el = wrap;
    renderRing();
    Motion.ringIn(wrap, wrap.firstChild);
    const t = wrap.querySelector('[data-k="ring-dismiss"]'); if (t) t.focus({ preventScroll: true });
  }
  function renderRing() {
    const r = ui.ring; if (!r || !r.el) return;
    const focusK = document.activeElement && r.el.contains(document.activeElement) ? document.activeElement.dataset.k : null;
    r.el.replaceChildren(Screens.ring(r));
    if (focusK) { const t = r.el.querySelector('[data-k="' + CSS.escape(focusK) + '"]'); if (t) t.focus({ preventScroll: true }); }
  }
  function closeRing() {
    const r = ui.ring; if (!r) return Promise.resolve();
    ui.ring = null;
    return Motion.ringOut(r.el, r.el.firstChild).then(() => r.el.remove());
  }
  function closeAllOverlays() {
    closeMenu();
    if (ui.sheet) { ui.sheet.el.remove(); ui.sheet = null; }
    if (ui.dialog) { ui.dialog.wrap.remove(); ui.dialog = null; }
    if (ui.ring) { if (ui.ring.el) ui.ring.el.remove(); ui.ring = null; }
  }

  /* ---------- 키보드 ---------- */
  function topModal() {
    if (ui.menu) return ui.menu.el;
    if (ui.dialog) return ui.dialog.wrap.querySelector('.dialog');
    if (ui.view === 'web' && ui.web.cmd) return document.querySelector('.cmd');
    if (ui.view === 'web' && (ui.web.help || ui.web.modal)) return document.querySelector('.wmodal');
    if (ui.sheet) return ui.sheet.panel;
    if (ui.ring && ui.view === 'app') return ui.ring.el;
    return null;
  }
  function onKey(e) {
    const m = topModal();
    if (e.key === 'Escape') {
      if (ui.menu) { e.preventDefault(); closeMenu(true); return; }
      if (ui.dialog) { e.preventDefault(); ui.dialog.close(); return; }
      if (ui.sheet && !ui.sheet.locked) { e.preventDefault(); closeSheet(); return; }
    }
    if (e.key === 'Tab' && m) {
      const f = [...m.querySelectorAll('button:not([disabled]), input:not([disabled]), select, a[href], [tabindex="0"], summary')].filter((x) => x.offsetParent !== null);
      if (!f.length) return;
      const i = f.indexOf(document.activeElement);
      if (e.shiftKey && (i <= 0)) { e.preventDefault(); f[f.length - 1].focus(); }
      else if (!e.shiftKey && (i === f.length - 1 || i < 0)) { e.preventDefault(); f[0].focus(); }
      return;
    }
    if (ui.view === 'web') Web.onKey(e);
  }

  /* ---------- 해시 ---------- */
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('reset')) Store.reset(p.get('reset') === 'first' ? 'first' : 'demo');
    if (p.get('theme')) ui.theme = p.get('theme') === 'light' ? 'light' : 'dark';
    if (p.has('offline')) Store.s.online = p.get('offline') !== '1';
    ui.lock = p.get('lock') === '1'; ui.multi = p.get('multi') === '1'; ui.reduce = p.get('reduce') === '1';
    if (p.has('h12')) Store.s.h12 = p.get('h12') === '1';
    closeAllOverlays();
    const scr = p.get('screen');
    if (p.get('view') === 'web' || (scr && scr.startsWith('web'))) {
      ui.view = 'web';
      const map = { web: 'schedules', webAlarm: 'alarm', webGroup: 'group', webDevices: 'devices', webAccount: 'account', webCmd: 'schedules' };
      ui.web.page = map[scr] || 'schedules';
      if (ui.web.page === 'alarm') ui.web.alarmId = p.get('id') || (Store.s.alarms[0] || {}).id;
      routeChanged = true; render();
      if (scr === 'webCmd') Web.openCmd(p.get('q') || '');
      return;
    }
    ui.view = 'app';
    routeChanged = true;
    if (scr) {
      if (scr === 'ring') { ui.route = { name: 'today', params: {} }; ui.tab = 'today'; render(); const n = Store.nextArmed(); if (n) Act.ring(n.a.id); return; }
      if (scr === 'editGroup') { ui.tab = 'today'; ui.stack = [{ name: 'today', params: {} }]; beginDraft('a-fam'); ui.route = { name: 'edit', params: { id: 'a-fam' } }; render(); return; }
      const p2 = {};
      if (scr === 'edit') p2.id = p.get('id') || null;
      if (scr === 'group') p2.id = p.get('id') || (Store.s.groups[0] || {}).id;
      if (scr === 'invite') { p2.id = p.get('id') || 'inv-camp'; ui.inviteStep = p.get('step') === 'pick' ? 'pick' : 'preview'; ui.invitePick = {}; }
      const tabOf = { today: 'today', together: 'together', history: 'history', group: 'together', invite: 'together', edit: 'today', devices: 'today', settings: 'today' };
      ui.tab = tabOf[scr] || 'today';
      ui.stack = ['today', 'together', 'history'].includes(scr) ? [] : [{ name: ui.tab, params: {} }];
      if (scr === 'edit') beginDraft(p2.id);
      ui.route = { name: Screens[scr] ? scr : 'today', params: p2 };
    }
    render();
    if (p.get('sheet') === 'consent' && ui.route.name === 'edit') Act.consentSheet(ui.draft, 'allowRemoteDismiss');
  }

  function start() {
    mount();
    window.addEventListener('hashchange', applyHash);
    applyHash();
    setInterval(Act.tick, 1000);
  }

  return { ui, start, render, go, back, tab, sheet, closeSheet, renderSheet, menu, closeMenu, dialog, toast, openRing, renderRing, closeRing, closeAllOverlays, beginDraft, els: () => els, markRoute: () => { routeChanged = true; } };
})();

/* ================= 동작 ================= */
const Act = (() => {
  const { h, icon } = D;
  const S = () => Store.s;
  const ui = App.ui;
  const commit = () => { Store.save(); App.render(); };

  /* 기기 적용 진행 시뮬레이션: 저장 대기 → 서버 저장 → 전달됨 → 적용됨(기기마다 시차) */
  function propagate(a, onlyDev) {
    const devs = Store.receivers().filter((d) => !onlyDev || d.id === onlyDev);
    if (!onlyDev) a.rev = (a.rev || 0) + 1;
    devs.forEach((d) => { a.apply[d.id] = { st: 'queued', rev: a.rev }; });
    log(a, '저장 · rev ' + a.rev, 'queued');
    if (!S().loggedIn) { setTimeout(() => { a.apply['d-phone'] = { st: 'local', rev: a.rev }; commit(); }, 300); return; }
    if (!S().online) return;
    flush(a, devs);
  }
  function flush(a, devs) {
    const id = a.id; const rev = a.rev;
    const step = (ms, fn) => setTimeout(() => { const x = Store.alarmById(id); if (!x || x.rev !== rev || !S().online) return; fn(x); commit(); }, ms);
    step(420, (x) => { devs.forEach((d) => { x.apply[d.id] = { st: 'saved', rev }; }); log(x, '서버 저장 · rev ' + rev, 'saved'); });
    step(1000, (x) => { devs.forEach((d) => { x.apply[d.id] = { st: 'sent', rev }; }); log(x, '기기 ' + devs.length + '대에 전달', 'sent'); });
    devs.forEach((d, i) => step(1500 + i * 1100, (x) => { x.apply[d.id] = { st: 'applied', rev }; log(x, d.name + ' · ' + d.model + ' 적용 (예약 완료)', 'applied'); }));
  }
  function log(a, text, st) {
    const act = ui.web.activity[a.id] || (ui.web.activity[a.id] = []);
    act.unshift({ text, st, at: Date.now() });
    if (act.length > 12) act.pop();
  }

  function toggleAlarm(id) {
    const a = Store.alarmById(id);
    if (a.kind === 'group') {
      a.participating = !a.participating;
      if (!a.enabled) a.enabled = true;
      if (a.participating) propagateParticipation(a); else a.apply = Object.fromEntries(Object.keys(a.apply).map((k) => [k, { st: 'off', rev: a.rev }]));
      App.toast(a.participating ? '참여 · 내 기기에 적용 중' : '참여 끔 · 이 기기에서 바로 취소', { icon: a.participating ? 'sent' : 'off' });
    } else {
      a.enabled = !a.enabled;
      if (a.enabled) propagate(a); else { a.rev++; a.apply = Object.fromEntries(Object.keys(a.apply).map((k) => [k, { st: 'off', rev: a.rev }])); }
      App.toast(a.enabled ? '켬 · 내 기기에 적용 중' : '끔 · 앞으로의 회차가 울리지 않아요', { icon: a.enabled ? 'sent' : 'off' });
    }
    commit();
  }
  function propagateParticipation(a) {
    // 참여 변경은 participationRevision — 알람 정의 rev는 그대로 두고 적용만 진행
    const devs = Store.receivers();
    devs.forEach((d) => { a.apply[d.id] = { st: 'queued', rev: a.rev }; });
    log(a, '참여 켬', 'queued');
    if (!S().loggedIn || !S().online) return;
    flush(a, devs);
  }

  function setOnline(on) {
    S().online = on;
    if (on) {
      S().alarms.forEach((a) => {
        const q = Store.receivers().filter((d) => a.apply[d.id] && a.apply[d.id].st === 'queued');
        if (q.length && Store.armed(a)) flush(a, q);
      });
      App.toast('다시 연결됨 · 대기 중인 변경을 보내요', { icon: 'saved' });
    } else App.toast('오프라인 · 이 기기의 예약은 그대로 울려요', { icon: 'queued' });
    commit();
  }

  /* ---------- 편집 ---------- */
  function closeEdit() {
    const d = ui.draft;
    if (d && d.dirty) {
      App.dialog({ title: '변경 사항을 버릴까요?', body: '저장하지 않은 변경은 사라져요.', actions: [{ label: '계속 편집' }, { label: '버리기', tone: 'danger', run: () => App.back() }] });
    } else App.back();
  }
  function saveDraft() {
    const d = ui.draft; const s = S();
    const isNew = !d.existing;
    const clean = Object.assign({}, d); delete clean.existing; delete clean.dirty;
    let a;
    if (isNew) {
      a = Store.alarm(clean); a.rev = 0; a.apply = {};
      if (a.kind === 'group') { a.participating = d.participating; }
      s.alarms.push(a);
    } else {
      a = Store.alarmById(d.id);
      const schedChanged = ['hour', 'minute', 'days', 'tz', 'name'].some((k) => JSON.stringify(a[k]) !== JSON.stringify(d[k]));
      ['name', 'hour', 'minute', 'days', 'tz', 'sound', 'snoozeMin', 'participating', 'dismissScope', 'snoozeScope', 'allowRemoteDismiss', 'allowRemoteSnooze'].forEach((k) => { a[k] = clean[k]; });
      if (!schedChanged) { a.rev--; }
    }
    if (Store.armed(a)) propagate(a); else { a.rev = (a.rev || 0) + 1; a.apply = {}; }
    const first = !s.readyChecked && a.kind === 'personal';
    ui.draft = null;
    App.markRoute();
    const prev = ui.stack.pop() || { name: 'today', params: {} };
    Motion.transition('pop', () => { ui.route = prev; Store.save(); App.render(); });
    App.toast(isNew ? '알람을 만들었어요 · ' + (s.loggedIn ? (s.online ? '내 기기에 적용 중' : '연결되면 전달') : '이 기기에 예약') : '저장됨 · rev ' + a.rev + (s.online ? ' 적용 중' : ' 동기화 대기'), { icon: s.online || !s.loggedIn ? 'sent' : 'queued' });
    if (first) { s.readyChecked = true; s.onboarded = true; setTimeout(readySheet, 380); }
  }
  function deleteAlarm(id) {
    const s = S();
    s.alarms = s.alarms.filter((a) => a.id !== id);
    ui.draft = null;
    App.markRoute();
    const prev = ui.stack.pop() || { name: 'today', params: {} };
    Motion.transition('pop', () => { ui.route = prev; commit(); });
    App.toast('삭제했어요 · 내 모든 기기에서 지워요', { icon: 'sent' });
  }
  function readySheet() {
    App.sheet({
      title: '울림 준비를 확인할까요?',
      build: () => {
        const issues = Store.readyIssues();
        return [h('p', { class: 'sheet-text', text: '알람을 저장했어요. 이 기기에서 확실히 울리려면 아래 항목을 확인해 주세요. 거부해도 알람은 편집할 수 있어요.' }),
          h('div', { class: 'list' }, issues.map((k) => h('div', { class: 'row prow' }, D.status(S().readiness[k], { size: 16, label: false }), h('span', { class: 'prow-main', text: { exact: '정확한 알람', notif: '알림', fullscreen: '전체 화면 알림', volume: '알람 음량', battery: '배터리 최적화', dnd: '방해 금지' }[k] }), h('span', { class: 'prow-meta', text: { ok: '정상', limited: '제한됨', problem: '확인 필요', ask: '아직 확인 안 함' }[S().readiness[k]] })))),
          h('div', { class: 'btn-row' }, h('button', { class: 'btn btn-ghost', type: 'button', text: '나중에', onclick: () => App.closeSheet() }),
            h('button', { class: 'btn btn-primary', type: 'button', 'data-autofocus': '', text: '준비 상태 보기', onclick: () => App.closeSheet(() => App.go('devices')) }))];
      }
    });
  }

  function consentSheet(d, key) {
    const isD = key === 'allowRemoteDismiss';
    let ack = false;
    App.sheet({
      title: isD ? '다른 멤버가 내 알람을 해제하도록 허용할까요?' : '다른 멤버가 내 알람을 스누즈하도록 허용할까요?',
      build: () => [
        h('ul', { class: 'risk' },
          h('li', {}, D.resp(isD ? 'dismiss' : 'snooze'), h('span', { text: isD ? '그룹 전체로 해제한 멤버가 있으면, 이 회차에 참여 중인 내 알람도 멈춰요.' : '내 알람이 울리는 중일 때만, 다른 멤버가 미룰 수 있어요(최대 2번, 내 직접 1번은 남겨 둬요).' })),
          h('li', {}, D.resp('ringing'), h('span', { text: '내가 일어나지 못했는데 알람이 멈출 수 있어요. 늦잠 위험이 있어요.' })),
          h('li', {}, D.resp('private'), h('span', { text: '언제든 끌 수 있어요. 끄면 이 기기에서 바로 막히고, 다시 켜도 지난 명령은 적용되지 않아요.' }))),
        h('label', { class: 'check' }, h('input', { type: 'checkbox', 'data-k': 'ack', 'data-autofocus': '', checked: ack || null, onchange: (e) => { ack = e.target.checked; App.renderSheet(); } }), h('span', { text: '늦잠 위험을 이해했어요' })),
        h('div', { class: 'btn-row' },
          h('button', { class: 'btn btn-ghost', type: 'button', text: '취소', onclick: () => App.closeSheet() }),
          h('button', { class: 'btn btn-primary', type: 'button', 'data-k': 'consent-ok', disabled: !ack, text: '허용', onclick: () => { d[key] = true; d.dirty = true; App.closeSheet(); App.toast((isD ? '원격 해제' : '원격 스누즈') + ' 받기 켜짐 · 저장하면 적용'); App.render(); } }))
      ]
    });
  }

  /* ---------- 울림 ---------- */
  function ring(id, o) {
    const a = id ? Store.alarmById(id) : null;
    if (ui.view !== 'app') { ui.view = 'app'; App.render(); }
    App.closeAllOverlays();
    ui.ring = { id, test: !!(o && o.test), start: Date.now() };
    if (a) { a.occ.state = 'ringing'; if (a.kind === 'group') setMine(a, { kind: 'ringing', at: hhmm() }); }
    App.openRing();
    Store.save();
    App.render();
  }
  function hhmm() { const n = new Date(); return Store.pad(n.getHours()) + ':' + Store.pad(n.getMinutes()); }
  function setMine(a, r) {
    const occ = S().groupOcc[a.groupId] || (S().groupOcc[a.groupId] = { alarmId: a.id, responses: {}, updated: Date.now() });
    occ.alarmId = a.id; occ.responses.me = r; occ.updated = Date.now();
  }
  function simulateRing() {
    const n = Store.nextArmed();
    if (n) ring(n.a.id); else startTestNow();
  }
  function startTestNow() { ring(null, { test: true }); }
  function dismiss(scope, o) {
    const r = ui.ring; if (!r) return;
    const s = S();
    if (r.test) {
      App.closeRing().then(() => App.dialog({
        title: '실제로 들렸나요?', body: '예약 성공만으로는 울림을 확인할 수 없어요. 들린 경우에만 성공으로 기록해요.',
        actions: [{ label: '안 들렸어요', run: () => { s.lastTest = { at: Date.now(), ok: false }; s.history.push({ id: Store.uid(), at: Date.now(), alarmId: null, kind: 'test', ok: false, source: 'device' }); commit(); App.toast('기록함 · 음량·방해 금지를 확인해 보세요', { icon: 'problem' }); } },
          { label: '들렸어요', tone: 'primary', run: () => { s.lastTest = { at: Date.now(), ok: true }; s.history.push({ id: Store.uid(), at: Date.now(), alarmId: null, kind: 'test', ok: true, source: 'device' }); commit(); App.toast('들림 확인을 기록했어요', { icon: 'applied' }); } }]
      }));
      return;
    }
    const ids = o && o.all ? s.alarms.filter((a) => a.occ.state === 'ringing').map((a) => a.id).concat(r.id) : [r.id];
    [...new Set(ids)].forEach((id) => {
      const a = Store.alarmById(id); if (!a) return;
      const sc = (o && o.all) ? 'device' : scope;
      a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null };
      s.history.push({ id: Store.uid(), at: Date.now(), alarmId: a.id, kind: 'dismiss', scope: sc, source: 'device' });
      if (a.kind === 'group') setMine(a, { kind: 'dismiss', at: hhmm() });
    });
    Store.save();
    App.closeRing().then(() => {
      App.render();
      if (scope === 'group') {
        App.toast(s.online ? '해제함 · 그룹 전체(동의한 멤버)에 요청 보냄' : '해제함 · 그룹 요청은 연결 후 120초 안에만 전달', { icon: s.online ? 'saved' : 'queued' });
        if (s.online) setTimeout(() => App.toast('그룹 해제 요청 수락됨 · 동의한 멤버에게 전달 중', { icon: 'sent' }), 1100);
      } else App.toast('해제함 · ' + (scope === 'device' ? '이 기기만' : '내 기기만'), { icon: 'applied' });
    });
  }
  function snooze() {
    const r = ui.ring; const a = Store.alarmById(r.id); const s = S();
    if (!a || a.occ.snoozeCount >= 3) return;
    a.occ.snoozeCount++; a.occ.state = 'snoozed'; a.occ.snoozeUntil = Date.now() + a.snoozeMin * 60000;
    s.history.push({ id: Store.uid(), at: Date.now(), alarmId: a.id, kind: 'snooze', n: a.occ.snoozeCount, mins: a.snoozeMin, scope: a.snoozeScope, source: 'device' });
    if (a.kind === 'group') setMine(a, { kind: 'snooze', n: a.occ.snoozeCount, at: hhmm() });
    Store.save();
    App.closeRing().then(() => { App.render(); App.toast(a.snoozeMin + '분 스누즈 · ' + (a.snoozeScope === 'group' ? '그룹 전체(지금 울리는 동의 멤버)' : '내 기기만') + ' · 남은 ' + (3 - a.occ.snoozeCount) + '회', { icon: 'sent' }); });
  }
  function dismissSnoozed(id) {
    const a = Store.alarmById(id);
    a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null };
    S().history.push({ id: Store.uid(), at: Date.now(), alarmId: a.id, kind: 'dismiss', scope: 'device', source: 'device' });
    if (a.kind === 'group') setMine(a, { kind: 'dismiss', at: hhmm() });
    commit(); App.toast('스누즈 중인 회차를 해제했어요 · 이 기기만', { icon: 'applied' });
  }
  function timeout() {
    const r = ui.ring; const a = r && r.id ? Store.alarmById(r.id) : null;
    if (a) { a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null }; S().history.push({ id: Store.uid(), at: Date.now(), alarmId: a.id, kind: 'timeout', source: 'device' }); if (a.kind === 'group') setMine(a, { kind: 'timeout' }); }
    App.closeRing().then(() => { commit(); App.toast('10분이 지나 자동 종료 · 미응답으로 기록', { icon: 'off' }); });
  }

  function tick() {
    const s = S();
    if (ui.ring && ui.ring.el) {
      const remain = Math.max(0, 600 - Math.floor((Date.now() - ui.ring.start) / 1000));
      const el = ui.ring.el.querySelector('[data-ring-remain]'); if (el) el.textContent = Screens.mmss(remain * 1000);
      const bar = ui.ring.el.querySelector('.ring-timer-bar'); if (bar) bar.setAttribute('stroke-dashoffset', (2 * Math.PI * 17 * (1 - remain / 600)).toFixed(2));
      if (!remain) timeout();
    }
    document.querySelectorAll('[data-countdown]').forEach((el) => { el.textContent = Screens.mmss(Math.max(0, +el.dataset.countdown - Date.now())); });
    document.querySelectorAll('[data-ago]').forEach((el) => { el.textContent = Store.ago(+el.dataset.ago) + ' 업데이트'; });
    const due = s.alarms.find((a) => a.occ.state === 'snoozed' && a.occ.snoozeUntil <= Date.now());
    if (due && !ui.ring) ring(due.id);
    if (ui.testCountdown != null) {
      ui.testCountdown--;
      const el = document.querySelector('[data-test-count]'); if (el) el.textContent = ui.testCountdown + '초 후 울림';
      if (ui.testCountdown <= 0) { ui.testCountdown = null; startTestNow(); }
    }
    const t = document.getElementById('sbar-time'); if (t) { const n = new Date(); t.textContent = Store.pad(n.getHours()) + ':' + Store.pad(n.getMinutes()); }
  }

  /* ---------- 계정 ---------- */
  function startAccount(then) {
    App.dialog({
      title: '만 16세 이상인가요?', body: '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 받지 않아요. 아니라면 로그인 없이 이 기기에서 알람을 계속 쓸 수 있어요.',
      actions: [{ label: '아니요', run: () => App.toast('로그인 없이 이 기기에서 계속 써요', { icon: 'local' }) }, { label: '예, 16세 이상', tone: 'primary', run: () => googleSheet(then) }]
    });
  }
  function googleSheet(then) {
    App.sheet({
      title: 'Google 계정으로 계속 (모사)',
      build: () => [h('p', { class: 'sheet-text', text: '실제 앱은 Android 계정 선택기(Credential Manager)를 띄워요. 이 시안은 공식 버튼·로고를 쓰지 않아요.' }),
        h('button', { class: 'row acct-pick', type: 'button', 'data-autofocus': '', 'data-k': 'acct-pick', onclick: () => App.closeSheet(() => login(then)) }, D.avatar('지', 1, { size: 's' }), h('span', { class: 'srow-body' }, h('span', { class: 'srow-title', text: '지윤' }), h('span', { class: 'srow-sub', text: 'ji•••@gmail.com' })), icon('chevR', 16)),
        h('button', { class: 'btn btn-ghost btn-block', type: 'button', text: '취소', onclick: () => App.closeSheet() })]
    });
  }
  function login(then) {
    const s = S();
    s.loggedIn = true; s.age16 = true; s.user = { name: '지윤', initial: '지', email: 'ji•••@gmail.com' };
    if (s.devices.length < 2) s.devices.push({ id: 'd-web', kind: 'web', name: '이 브라우저', model: 'Chrome · Windows', os: '', receive: false, web: true, seen: 0 });
    const locals = s.alarms.filter((a) => a.kind === 'personal');
    if (locals.length) {
      const pick = Object.fromEntries(locals.map((a) => [a.id, true]));
      App.sheet({
        title: '이 기기 알람을 계정으로 옮길까요?', locked: true,
        build: () => [h('p', { class: 'sheet-text', text: '옮긴 알람은 내 다른 알람 기기에도 적용돼요. 옮기지 않은 알람은 이 기기에만 남아요.' }),
          h('div', { class: 'list' }, locals.map((a) => h('label', { class: 'row check-row' }, h('input', { type: 'checkbox', checked: pick[a.id] || null, 'data-k': 'mig:' + a.id, onchange: (e) => { pick[a.id] = e.target.checked; } }),
            h('span', { class: 'arow-time', text: Store.time(a.hour, a.minute) }), h('span', { text: a.name || '알람' })))),
          h('button', { class: 'btn btn-primary btn-block', type: 'button', 'data-k': 'mig-ok', text: '옮기기', onclick: () => App.closeSheet(() => { locals.forEach((a) => { if (pick[a.id]) propagate(a); }); commit(); App.toast('로그인했어요 · 고른 알람을 옮기는 중', { icon: 'sent' }); if (then) then(); }) })]
      });
    } else { commit(); App.toast('로그인했어요', { icon: 'applied' }); if (then) then(); }
  }
  function logout() {
    App.dialog({ title: '로그아웃할까요?', body: '이 기기에서 계정 알람 예약을 바로 지워요. 로그인 전 로컬 알람은 남아요.', actions: [{ label: '취소' }, { label: '로그아웃', tone: 'danger', run: () => {
      const s = S(); s.loggedIn = false; s.user = null; s.alarms = s.alarms.filter((a) => a.kind === 'personal' && a.rev <= 1); s.groups = []; s.groupOcc = {};
      s.devices = s.devices.filter((d) => d.current); App.markRoute(); App.ui.stack = []; App.ui.tab = 'today'; App.ui.route = { name: 'today', params: {} }; commit(); App.toast('로그아웃 · 계정 예약을 이 기기에서 지웠어요', { icon: 'off' });
    } }] });
  }

  /* ---------- 그룹 ---------- */
  function newGroup() {
    let name = '';
    App.sheet({
      title: '새 그룹',
      build: () => [h('label', { class: 'field' }, h('span', { class: 'field-label', text: '그룹 이름' }), h('input', { class: 'input', type: 'text', 'data-autofocus': '', maxlength: 24, placeholder: '예: 우리 집', 'data-k': 'ng-name', oninput: (e) => { name = e.target.value; } })),
        h('p', { class: 'hint', text: '그룹을 만들면 내가 소유자가 돼요. 멤버는 초대 링크로 들어와요(최대 20명).' }),
        h('button', { class: 'btn btn-primary btn-block', type: 'button', 'data-k': 'ng-ok', text: '만들기', onclick: () => {
          const n = name.trim() || '새 그룹';
          const g = { id: 'g-' + Store.uid(), name: n, tone: (S().groups.length + 3) % 6, role: 'owner', shareResponse: false, members: [{ id: 'me', name: S().user.name, ini: S().user.initial, role: 'owner', share: false, me: true }] };
          S().groups.push(g); Store.save();
          App.closeSheet(() => App.go('group', { id: g.id }));
        } })]
    });
  }
  function inviteSheet(g) {
    App.sheet({
      title: g.name + ' 초대 링크',
      build: () => [h('div', { class: 'linkbox' }, icon('link', 16), h('span', { class: 'mono', text: 'letsalarm.app/j/••••••' }),
        h('button', { class: 'btn btn-sm', type: 'button', 'data-autofocus': '', 'data-k': 'copy', onclick: () => App.toast('링크를 복사했어요 (시연)') }, icon('copy', 16), '복사')),
        h('ul', { class: 'risk' },
          h('li', {}, D.resp('private'), h('span', { text: '링크만으로는 가입되지 않아요. 받은 사람이 미리보기를 보고 직접 가입해요.' })),
          h('li', {}, D.resp('none'), h('span', { text: '7일 뒤 만료 · 언제든 회수할 수 있어요.' })),
          h('li', {}, D.resp('dismiss'), h('span', { text: '가입해도 알람은 모두 꺼진 상태로 시작해요.' }))),
        h('button', { class: 'btn btn-danger btn-block', type: 'button', text: '링크 회수', onclick: () => { App.closeSheet(); App.toast('링크를 회수했어요'); } })]
    });
  }
  function sharedInfoSheet() {
    App.sheet({
      title: '그룹에 공유되는 정보',
      build: () => [h('dl', { class: 'props' },
        prop('항상', '표시 이름 · 역할 · 그룹 알람 일정'),
        prop('내가 켰을 때만', '해제·스누즈 응답(응답 공개) — 기본 꺼짐'),
        prop('공유 안 함', '내 개인 알람 · 기기 목록 · 정확한 수면 상태'),
        prop('그룹 명령', '‘그룹 명령 적용’은 받은 사람의 응답으로 추정하지 않아요')),
      h('p', { class: 'hint', text: '응답 공개를 끄면 지난 기록도 그룹 화면에서 숨겨요. 내 기록 탭에는 남아요.' })]
    });
  }
  function prop(k, v) { return h('div', { class: 'prop' }, h('dt', { text: k }), h('dd', { text: v })); }
  function toggleShare(g, v) {
    if (!v) { g.shareResponse = false; const m = g.members.find((x) => x.me); if (m) m.share = false; commit(); App.toast('응답 비공개 · 지난 기록도 그룹에서 숨겨요', { icon: 'off' }); return; }
    App.sheet({
      title: '내 해제·스누즈를 ' + g.name + '에 공개할까요?',
      build: () => [h('p', { class: 'sheet-text', text: '공개하면 멤버들이 이 그룹 알람에서 내가 언제 해제·스누즈했는지 볼 수 있어요. 해제는 기상 증명이 아니에요. 원격 해제·스누즈 동의와는 별개예요.' }),
        h('div', { class: 'btn-row' }, h('button', { class: 'btn btn-ghost', type: 'button', text: '취소', onclick: () => App.closeSheet() }),
          h('button', { class: 'btn btn-primary', type: 'button', 'data-autofocus': '', 'data-k': 'share-ok', text: '공개', onclick: () => { g.shareResponse = true; const m = g.members.find((x) => x.me); if (m) m.share = true; App.closeSheet(); commit(); App.toast('응답 공개 켜짐', { icon: 'applied' }); } }))]
    });
  }
  function leaveGroup(g) {
    App.dialog({ title: g.name + '에서 나갈까요?', body: '이 그룹 알람이 내 기기에서 바로 취소돼요. 그룹 일정은 다른 멤버에게 그대로 남아요.', actions: [{ label: '취소' }, { label: '나가기', tone: 'danger', run: () => {
      const s = S(); s.groups = s.groups.filter((x) => x.id !== g.id); s.alarms = s.alarms.filter((a) => a.groupId !== g.id); delete s.groupOcc[g.id];
      App.markRoute(); ui.stack = []; ui.tab = 'together'; ui.route = { name: 'together', params: {} }; commit(); App.toast('그룹에서 나갔어요 · 예약을 취소했어요', { icon: 'off' });
    } }] });
  }
  function joinInvite(inv) {
    if (!S().loggedIn) { startAccount(() => joinInvite(inv)); return; }
    ui.inviteStep = 'pick'; ui.invitePick = {}; App.markRoute();
    Motion.transition('push', () => { App.render(); });
  }
  function declineInvite(inv) {
    const s = S(); s.invites = s.invites.filter((x) => x.id !== inv.id);
    App.markRoute(); ui.route = ui.stack.pop() || { name: 'together', params: {} }; commit(); App.toast('초대를 거절했어요');
  }
  function finishJoin(inv) {
    const s = S();
    const name = (ui.joinName || s.user.name).trim() || s.user.name;
    const g = { id: inv.group.id, name: inv.group.name, tone: inv.group.tone, role: 'member', shareResponse: false, members: [
      { id: 'me', name, ini: name.slice(0, 1), role: 'member', share: false, me: true },
      { id: 'c-1', name: inv.inviter, ini: inv.inviter.slice(0, 1), role: 'owner', share: true },
      { id: 'c-2', name: '유나', ini: '유', role: 'member', share: false },
      { id: 'c-3', name: '건', ini: '건', role: 'member', share: true },
      { id: 'c-4', name: '하은', ini: '하', role: 'member', share: false }] };
    s.groups.push(g);
    inv.alarms.forEach((x) => {
      const a = Store.alarm({ id: 'a-' + x.id, name: x.name, hour: x.hour, minute: x.minute, days: x.days, kind: 'group', groupId: g.id, participating: !!ui.invitePick[x.id], rev: 1, apply: {} });
      s.alarms.push(a);
      if (a.participating) propagateParticipation(a);
    });
    s.invites = s.invites.filter((x) => x.id !== inv.id);
    ui.stack = [{ name: 'together', params: {} }];
    App.markRoute();
    Motion.transition('push', () => { ui.route = { name: 'group', params: { id: g.id } }; commit(); });
    App.toast(g.name + '에 가입했어요', { icon: 'applied' });
  }

  /* ---------- 준비 상태 ---------- */
  function fix(k) {
    const s = S();
    if (k === 'notif') {
      App.dialog({ system: true, title: 'Let’s alarm에서 알림을 보내도록 허용하시겠습니까?', body: '울림 화면과 스누즈 카운트다운을 표시하는 데 쓰여요.', actions: [{ label: '허용 안함', run: () => { s.readiness.notif = 'problem'; commit(); } }, { label: '허용', tone: 'primary', run: () => { s.readiness.notif = 'ok'; commit(); App.toast('알림 허용됨', { icon: 'ok' }); } }] });
      return;
    }
    const name = { exact: '정확한 알람', fullscreen: '전체 화면 알림', volume: '알람 음량', battery: '배터리 최적화', dnd: '방해 금지' }[k];
    App.sheet({
      title: name + ' 해결',
      build: () => [h('p', { class: 'sheet-text', text: k === 'battery' ? '설정 > 배터리 > 앱 절전에서 Let’s alarm을 ‘제한 없음’으로 바꿔 주세요. 제조사마다 메뉴 이름이 달라요.' : k === 'fullscreen' ? '설정 > 앱 > 특별한 앱 접근에서 전체 화면 알림을 허용해 주세요. 허용하지 않으면 잠금 화면에서 알림으로만 보여요.' : '시스템 설정에서 이 항목을 확인해 주세요.' }),
        h('div', { class: 'btn-row' }, h('button', { class: 'btn btn-ghost', type: 'button', text: '나중에', onclick: () => App.closeSheet() }),
          h('button', { class: 'btn btn-primary', type: 'button', 'data-autofocus': '', 'data-k': 'fix-ok', text: '설정 열기 (시연: 해결됨)', onclick: () => { s.readiness[k] = 'ok'; App.closeSheet(); commit(); App.toast(name + ' 정상', { icon: 'ok' }); } }))]
    });
  }
  function startTest() { ui.testCountdown = 5; App.render(); }
  function toggleReceive(id, v) {
    const s = S(); const d = s.devices.find((x) => x.id === id);
    if (v && s.devices.filter((x) => x.receive && !x.web).length >= 5) { App.toast('알람 받을 기기는 5대까지예요 · 다른 기기를 먼저 끄세요', { icon: 'problem' }); return; }
    d.receive = v;
    s.alarms.filter(Store.armed).forEach((a) => { if (v) { a.apply[id] = { st: 'queued', rev: a.rev }; if (s.online) flush(a, [d]); } else a.apply[id] = { st: 'off', rev: a.rev }; });
    commit(); App.toast(d.name + (v ? ' 알람 받기 켬 · 예약 보내는 중' : ' 알람 받기 끔 · 그 기기 예약 취소'), { icon: v ? 'sent' : 'off' });
  }
  function retry(alarmId, devId) {
    const a = Store.alarmById(alarmId); if (!a) return;
    S().devices.forEach(() => {});
    a.apply[devId] = { st: 'queued', rev: a.rev };
    log(a, '다시 보내기', 'queued');
    if (S().online) flush(a, Store.receivers().filter((d) => d.id === devId));
    commit(); App.toast('다시 보내는 중', { icon: 'saved' });
  }
  function reset(kind) {
    Store.reset(kind);
    App.closeAllOverlays();
    ui.stack = []; ui.tab = 'today'; ui.route = { name: 'today', params: {} }; ui.draft = null; ui.web.page = 'schedules'; ui.web.edit = null; ui.web.activity = {};
    App.markRoute(); App.render();
    App.toast(kind === 'first' ? '첫 실행 상태로 돌렸어요' : '데모 데이터를 불러왔어요');
  }

  return { propagate, flush, log, toggleAlarm, setOnline, closeEdit, saveDraft, deleteAlarm, consentSheet, ring, simulateRing, startTestNow, dismiss, snooze, dismissSnoozed, tick,
    startAccount, logout, newGroup, inviteSheet, sharedInfoSheet, toggleShare, leaveGroup, joinInvite, declineInvite, finishJoin, fix, startTest, toggleReceive, retry, reset };
})();

document.addEventListener('DOMContentLoaded', () => App.start());
