/* 알람 앱 최종 시안 — 뷰어·렌더 루프·포커스·시스템 뒤로(예측형)·리플·해시 이동.
   화면이 바뀌는 렌더는 View Transitions로 감싸고(미지원·모션 줄이기면 WAAPI 대체), 그리기 전 상태를 찍어 두었다가
   스위치·세그먼트·탭 indicator·적용 상태·목록 위치 차이만큼 움직인다(js/motion.js). 뷰어(상단 바·목록·노트)는 제품 UI가 아니다. */
(function () {
  'use strict';
  const { h, icon, t } = LA;
  const app = (LA.app = {});
  const M = LA.mobile;
  const U = () => LA.store.ui;
  const S = () => LA.store.s;
  const MO = LA.motion;
  const html = document.documentElement;

  let phone, screenEl, underEl, tabSlot, layer, layerOut, dlgLayer, fxEl, toastSlot, statusEl, navEl, arrowEl, stageEl, devWrap, deviceEl, listEl, notesEl, mainEl, brandEl;
  let lastRoute = null, lastSheet = null, lastDialog = null, sheetOpener = null, lastView = null, lastPeek = null;
  let lastRouteObj = null, lastStackLen = 0, lastDraft = null, lastWebPhase = null, pending = false, forcedKind = null, resultAt = 0;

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
  app.setSky = function (phase, hint) {
    if (!phone) return;
    phase = LA.skyOf(phase);
    const from = phone.dataset.sky, theme = LA.themeOf(phase);
    const themeChanged = phone.dataset.theme !== theme;
    if (from === phase && !themeChanged && !(hint && hint.kind)) return;
    const fromTok = themeChanged ? MO.skyTokens(from) : null;
    phone.dataset.sky = phase;
    phone.dataset.theme = theme;
    MO.sky(phone, from, phase, Object.assign({}, hint || {}, themeChanged ? { force: true, fromTok: lastTok || fromTok } : {}));
    lastTok = null;
  };
  let lastTok = null;

  /* ---------- 뷰어 ---------- */
  const SCREENS = [
    ['', '앱 · 시작'], ['welcome', '첫 시작'], ['today', '오늘'], ['migrate', '로그인 전 알람 이전'], ['age', '16+ 확인 → Google'],
    ['', '앱 · 알람'], ['edit', '알람 편집 · 그룹'], ['edit-new', '새 알람'], ['edit-kb', '시간 직접 입력'], ['consent', '수신 동의 2단계'], ['result', '저장 결과 · 첫 저장'], ['conflict', '일정 충돌 409'], ['draft', '오프라인 그룹 초안'],
    ['', '앱 · 울림'], ['ring', '울림'], ['ring-multi', '동시 울림'], ['history', '기록'],
    ['', '앱 · 함께'], ['together', '함께'], ['group', '그룹 상세'], ['members', '멤버와 역할'], ['group-new', '그룹 만들기'], ['leave-owner', '나가기 · 소유권 자동 승계'], ['owner-new', '소유권 넘겨받음'], ['invite', '초대 미리보기'],
    ['', '앱 · 설정'], ['settings', '계정·설정'], ['readiness', '준비 상태'], ['devices', '기기 · 적용 상태'], ['device-limit', '기기 한도(무료 3대) · 기존 초과 유지'], ['data', '내 데이터'], ['delete', '계정 삭제'],
    ['', '웹 관리'], ['web-signup', '웹 가입(16+ → Google → 계정 만들기)'], ['web-signin-replaces', '로그인 → 이전 브라우저 로그아웃 안내(새 브라우저 쪽)'], ['web-replaced', '다른 브라우저 로그인으로 로그아웃(이전 브라우저 쪽)'], ['web', '일정 · 표'], ['web-cal', '일정 · 캘린더'], ['web-peek', '사이드 피크'], ['web-groups', '그룹 현황'], ['web-members', '멤버와 권한'], ['web-devices', '기기'],
    ['', '웹 보조 울림'], ['web-ring-setup', '켜기 ①~③ 온보딩'], ['web-ring-limit', '울리는 브라우저 한도 → 바꾸기(웹 로그인 > 울림 한도인 플랜에서만, 현재 없음)'], ['web-ring-denied', '알림 권한 거부'], ['web-ring', '웹 울림'], ['web-ring-late', '지연 울림'], ['web-ring-multi', '동시 울림'],
    ['web-ring-snoozed', '스누즈 카운트다운'], ['web-ring-again', '스누즈 뒤 다시 울림'], ['web-ring-takeover', '리더 탭 교대 · 이어 울림'], ['web-ring-stopped', '휴대폰에서 멈춤'], ['web-ring-group', '그룹 명령으로 멈춤(스누즈)'], ['web-ring-phone-first', '휴대폰 스누즈 먼저 받음(안 울림)'], ['web-sound-locked', '소리 잠김'], ['web-missed', '놓친 알람'], ['web-mobile', '모바일 브라우저(숨김)']
  ];
  const NOTES = {
    welcome: { p: ['TIDE 홈의 하늘 + 큰 인사말', 'Bevel 24시간 링'], r: ['무연령 ‘바로 알람 만들기’ 우선', '계정·그룹은 16+ 자기 확인 → Google', '로고는 심볼, 앱 이름은 사전 appName 한 곳'], a: ['edge-to-edge: 상태 막대·내비게이션 바 밑까지 하늘', '시스템 뒤로 = 앱 닫기(홈으로 줄어드는 예측형 애니메이션)'] },
    today: { p: ['Bevel 다이얼 호 = 지금 → 다음 울림', 'TIDE 떠 있는 유리 탭 바 + 둥근 버튼', '시간대·DST 배지(이번 시안 추가)'], r: ['배지: 꺼짐/참여 안 함/저장 대기/적용 실패/원격 미확인/스누즈 중/다른 시간대/DST', '그룹 스위치 = 내 참여', '켜기·끄기 스낵바에 실행 취소'], a: ['누름 = 리플(M3 상태 층), 눌려 줄어드는 iOS식 반응 없음', '탭 바는 제스처 내비게이션 영역 위로 띄움', '토스트 → 스낵바(시작 정렬 + 동작)'] },
    edit: { p: ['Bevel 다이얼 손잡이(관성·5분 스냅)', 'Linear 상태 아이콘 → 기기별 적용 상태(궤도 링)', 'Toss 2단계 동의 시트'], r: ['해제·스누즈 범위 분리, 기본 ‘내 기기만’', '수신 동의 2종 기본 꺼짐, 켤 때 위험 확인 → 최종 확인', '멤버는 정의 잠금', '시간대·DST: 없는 시각은 간격만큼 뒤로, 두 번이면 먼저'], a: ['M3 전체 화면 대화상자: ✕ · 제목 시작 정렬 · 저장', '시간 입력 = 다이얼 + 숫자 직접 입력(키보드 전환 버튼)', '변경 후 뒤로 → “버릴까요?” 대화상자'] },
    ring: { p: ['TIDE 링 + 궤도 점(10분 자동 종료 진행)', '해제(크림 불투명) / 스누즈(유리)'], r: ['버튼마다 현재 범위', '항상 ‘이 기기만 해제’', '동시 울림: 내 현재 알람 모두 해제(이 기기만, 그룹 전파 없음)', '잠금화면은 ‘알람’만'], a: ['시스템 뒤로는 막음(해제·스누즈로만 닫힘)', '잠금화면 위 전용 Activity, 화면 켜짐'] },
    result: { p: ['Toss 결과 화면(체크 + 3줄 + 칩 + 각주) → 시안 A 링 위의 체크'], r: ['평소 저장은 결과 화면 없이 스낵바 “예약했어요 · 내일 07:30” + 실행 취소', '결과 화면은 첫 저장 1회 · 제때 울리지 않을 위험 · 그룹 일정 일부 기기 미적용/실패(재동의 거절 포함)만', '“예약했어요” = 예약 성공, 울림 성공 아님 · 1분 시험 울림 권유', '적용 상태는 궤도 링으로 따로'], a: ['결과 화면에서 뒤로 = 오늘', '스낵바 = M3 Snackbar(동작 1개: 실행 취소)'] },
    conflict: { p: ['비교 카드(기준 rev → 최신 rev / 내 변경) — 앱·오프라인 초안·웹이 같은 규칙'], r: ['409: 자동 병합·마지막 쓰기 우선 없음', '겹친 필드만 고르게, 나머지는 자동 유지', '고른 값만 최신 위에 다시 적용(rev+1)', '오프라인 그룹 수정 = 보내기 대기 초안(확정 일정 그대로 울림), 재연결 때 전송·충돌이면 비교'], a: ['뒤로 = 다시 편집(초안 유지)'] },
    together: { p: ['TIDE 구슬 → 그룹 식별'], r: ['받은 초대, 내 참여 n/m, 응답 공개 여부', '랭킹·비난 문구 없음'], a: ['그룹 만들기·초대 링크는 Android 공유 시트'] },
    group: { p: ['유리 카드 묶음 + 응답 행'], r: ['공개 멤버만 + “N명 비공개”(서버도 비공개 행을 보내지 않음)', '업데이트 시각 = 공개 멤버 변화만(비공개 멤버 활동 시점 비노출)', '그룹 명령 보낸 사람도 공개일 때만 이름', '내 응답이 비공개면 “나만 보여요”', '소유자 나가기 = 자동 승계(관리자 → 멤버 가입 순) · 다른 멤버에게 넘기고 나가기 · 보관', '넘겨받은 사람: “이 그룹의 소유자가 되었어요” 배너 + 다른 멤버에게 넘기기'], a: ['예측형 뒤로: 화면이 줄며 함께 탭이 뒤에 보임', '새 소유자 알림은 시스템 알림 + 그룹 화면 배너'] },
    members: { p: ['Notion 공유 UI → 사람별 역할 + 설명'], r: ['역할 = 일정 관리 권한, 원격 제어 동의와 별개', '소유권 넘기기는 고른 멤버에게 즉시(요청·수락·대기 없음), 받은 사람도 다시 넘길 수 있음', '자동 승계 대상(서버 succession-preview, Owner 전용·시간당 20회)은 나가기·삭제 흐름에서만 · 다른 멤버의 접속 시각은 보이지 않음'], a: ['역할 선택은 하단 시트 라디오 목록'] },
    invite: { p: ['큰 구슬 + 가운데 정렬 제목'], r: ['그룹·초대자·멤버 수·공유 정보 설명', '가입 후 모든 알람 꺼짐 → 원하는 것만'], a: ['초대 링크는 앱 링크(App Links)로 열림'] },
    history: { p: ['가는 숫자 시각 + 유리 목록'], r: ['해제/스누즈/자동 종료/미확인/그룹 명령/시험', '그룹 명령은 내 응답 아님'], a: ['필터 칩 = M3 Filter chip(선택 시 채움)'] },
    settings: { p: ['유리 목록 묶음'], r: ['언어·12/24·기본 시간대 분리(언어가 시각·ID를 바꾸지 않음)', '그룹별 응답 공개 기본 꺼짐', '원격 허용 목록·철회 설명', '운영자·문의는 출시 전 입력'], a: ['언어: Android 13+ 앱별 언어(per-app language)와 연동'] },
    data: { p: ['로컬/계정 카드 분리'], r: ['JSON = 본인 데이터만(타인 응답·토큰 제외)', '계정 삭제: 소유 그룹마다 “소유권이 △△님에게 넘어가요. 다른 사람을 고를까요?” → 재인증 → 진행 상태 4단계', '고르지 않으면 자동 승계, 받을 사람 없으면 보관 · 삭제를 막지 않음'], a: ['파일 저장은 Storage Access Framework(CreateDocument)'] },
    devices: { p: ['Linear 상태 아이콘 → 궤도 링(저장 대기 → 서버 저장 → 전달됨 → 적용됨, 실패)'], r: ['알람 받을 기기는 플랜별(무료 3대), 한도에서 새로 켜면 422 → 직접 끄기(자동 축출 없음), 이미 넘는 기존 계정은 유지', '웹 행의 보조 울림 등록은 앱에서도 끌 수 있음', '적용됨 ≠ 울림 성공', '웹은 알람 기기 아님'], a: ['90일 미접속 기기는 받기 꺼짐'] },
    web: { p: ['Notion: 표 ⇄ 캘린더 보기, 사이드 피크, 사람별 역할 메뉴', 'Linear: 기기별 적용 상태', '앱 울림 화면 재질(크림 해제·유리 스누즈) → 웹 울림 대화상자'], r: ['고정 배너 “탭이 열려 있을 때만 보조로 울려요”(꺼짐·알림 차단·모바일은 다른 문구)', '보조 울림: 기본 꺼짐·브라우저 로컬, 해제·스누즈 기본 ‘이 브라우저만’, 보조 ‘내 기기 모두’(온라인), 그룹 전체 없음', '휴대폰과 동시에 울림, 휴대폰·그룹에서 멈추면 탭도 멈춤 · 5대·적용 상태 대상 아님 · 모바일 브라우저는 울림 설정 숨김', '놓친 알람: 10분 안 지연 울림, 60분 안 소리 없는 알림 + 띠', '서버 계산 다음 울림·적용 상태', '범위는 읽기 전용, 원격 받기는 끄기(철회)만 · 켜기는 Android 앱에서', '소유권 넘기기 확인 대화상자(즉시)'], a: ['768px 이하는 단일 열 · 피크 → 전체 화면 시트(M5)'] }
  };
  const MOTION_NOTES = {
    welcome: ['링 호가 지금 → 07:00으로 그려지고 목표점이 떠오름'],
    today: ['다이얼 호 그리기', '탭 indicator 늘어나며 이동 · FAB 회전 등장', '카드 시각 → 편집 다이얼 시각(공유 요소)', '켜기/끄기·저장·삭제 FLIP', '리플: 누른 점에서 번짐'],
    edit: ['손잡이 관성 → 5분 눈금', '하늘이 시계 방향 경로로 보간', '키보드·▲▼는 손잡이가 짧은 길로', '동의 1단계 → 2단계: 같은 시트가 높이만 바뀜', '적용 상태: 궤도가 차오르고 적용되면 체크'],
    ring: ['해가 떠오르고 궤도 점이 링을 그림', '해제: 아침 빛 번짐 · 스누즈: 가라앉음'],
    result: ['링이 그려진 뒤 체크가 톡 튀어나오고 문장이 차례로'],
    group: ['구슬 공유 전환', '예측형 뒤로 미리보기'],
    web: ['피크: 표 옆에서 열림(표는 계속 조작)', '역할 메뉴 · 적용 상태 아이콘']
  };
  const NOTE_ALIAS = { draft: 'conflict', 'edit-new': 'edit', 'edit-kb': 'edit', consent: 'edit', 'ring-multi': 'ring', 'group-new': 'together', 'leave-owner': 'group', 'owner-new': 'group', 'device-limit': 'devices', readiness: 'devices', delete: 'data', migrate: 'welcome', age: 'welcome' };
  function noteKey() {
    const ui = U();
    if (ui.view === 'web') return 'web';
    const r = ui.route.name;
    const k = NOTE_ALIAS[r] || r;
    return NOTES[k] ? k : 'today';
  }

  function buildViewer() {
    const body = document.body;
    const sel = (id, label, opts, onchange) => h('label', { class: 'vctl', for: id }, label, h('select', { id, onchange: (e) => onchange(e.target.value) }, opts.map(([v, tx]) => h('option', { value: v }, tx))));
    const chk = (id, label, get, set) => h('label', { class: 'vcheck' }, h('input', { type: 'checkbox', id, checked: get(), onchange: (e) => { set(e.target.checked); app.render(); } }), label);
    brandEl = h('span', { class: 'vb-name' });
    const nameIn = h('input', { id: 'v-app', class: 'vinput', maxlength: '24', 'aria-label': '앱 이름 토큰(appName)', placeholder: '앱 이름', oninput: (e) => { LA.setAppName(e.target.value); app.render(); } });
    const row1 = h('div', { class: 'vrow' },
      h('div', { class: 'vbrand' }, LA.logo(26), brandEl, h('small', null, '최종 시안 · 시안 A 기반')),
      h('div', { class: 'vctl', role: 'group', 'aria-label': '화면 종류' },
        h('button', { class: 'vbtn', 'data-v': 'app', onclick: () => { U().view = 'app'; app.render(); } }, 'Android 앱'),
        h('button', { class: 'vbtn', 'data-v': 'web', onclick: () => { U().view = 'web'; app.render(); } }, '웹 관리')),
      sel('v-lang', '언어', [['ko', '한국어'], ['en', 'English']], (v) => { LA.setLang(v); }),
      sel('v-h12', '시간', [['0', '24시간'], ['1', '12시간']], (v) => { S().settings.h12 = v === '1'; LA.store.save(); app.render(); }),
      sel('v-fs', '글자', [['1', '100%'], ['1.3', '130%'], ['1.5', '150%'], ['2', '200%']], (v) => { setScale(+v); }),
      sel('v-sky', '하늘', [['auto', '자동 · 현재 시각'], ['dawn', '새벽'], ['day', '아침'], ['dusk', '황혼'], ['night', '밤']], (v) => { U().skyMode = v; app.render(); }),
      sel('v-theme', '테마', [['sky', '하늘 따라(아침=라이트)'], ['dark', '항상 어둡게']], (v) => { lastTok = phone ? curTokens() : null; S().settings.theme = v; LA.store.save(); MO.clearTokens(); app.render(); }),
      h('label', { class: 'vctl', for: 'v-app' }, '앱 이름', nameIn));
    const row2 = h('div', { class: 'vrow' },
      chk('v-nb', 'Android 10~11 (블러 없음)', () => !!U().noblur, (v) => setNoblur(v)),
      sel('v-nav', '내비게이션', [['gesture', '제스처'], ['buttons', '3버튼']], (v) => { U().navMode = v; app.render(); }),
      chk('v-rm', '모션 줄이기', () => !!U().reduceMotion, (v) => { U().reduceMotion = v; MO.setReduce(v); }),
      sel('v-spd', '재생 속도', [['1', '1×'], ['0.5', '½×'], ['0.25', '¼×']], (v) => { MO.setSpeed(+v); app.render(); }),
      chk('v-lock', '잠금화면', () => U().ringLocked, (v) => { U().ringLocked = v; }),
      chk('v-multi', '동시 울림', () => U().ringMulti, (v) => { U().ringMulti = v; }),
      chk('v-off', '오프라인', () => !S().online, (v) => app.setOnline(!v)),
      chk('v-rtl', 'RTL 의사 로캘', () => !!U().rtl, (v) => { U().rtl = v; }),
      chk('v-409', '다음 저장 409', () => !!U().conflictNext, (v) => { U().conflictNext = v; }),
      h('button', { class: 'vbtn on', id: 'v-ring', onclick: () => { U().view = 'app'; M.ring(null); } }, '울림 시뮬레이션'),
      h('button', { class: 'vbtn', id: 'v-back', 'aria-label': '시스템 뒤로(◁)', onclick: () => systemBack() }, '◁ 뒤로'),
      h('button', { class: 'vbtn', onclick: () => { LA.store.reset('demo'); resetUi('today'); } }, '데모 데이터'),
      h('button', { class: 'vbtn', onclick: () => { LA.store.reset('first'); resetUi('welcome'); } }, '첫 실행부터'));
    const bar = h('header', { class: 'vbar' }, row1, row2);
    listEl = h('nav', { class: 'vlist', 'aria-label': '시안 화면 목록' }, h('h2', null, '화면'));
    SCREENS.forEach(([k, tx]) => listEl.append(k ? h('button', { 'data-s': k, onclick: () => openScreen(k) }, tx) : h('h3', null, tx)));
    phone = h('div', { class: 'phone skyhost', 'data-sky': 'dawn', 'data-theme': 'dark', lang: 'ko' });
    statusEl = h('div', { class: 'statusbar', 'aria-hidden': 'true' });
    screenEl = h('div', { class: 'screen' });
    underEl = h('div', { class: 'under', 'aria-hidden': 'true', inert: true });
    tabSlot = h('div', { class: 'tabslot' });
    layer = h('div', { class: 'layer' });
    layerOut = h('div', { class: 'layer-out', 'aria-hidden': 'true', inert: true });
    dlgLayer = h('div', { class: 'dlg-layer' });
    fxEl = h('div', { class: 'fx', 'aria-hidden': 'true' });
    toastSlot = h('div', { class: 'toastslot' });
    navEl = h('div', { class: 'navbar' });
    arrowEl = h('div', { class: 'back-arrow', 'aria-hidden': 'true' }, icon('back', 20));
    phone.append(h('div', { class: 'sky', 'aria-hidden': 'true' }), underEl, screenEl, tabSlot, layerOut, layer, dlgLayer, fxEl, toastSlot, statusEl, navEl, arrowEl);
    MO.watch(phone);
    deviceEl = h('div', { class: 'device' }, phone);
    devWrap = h('div', { class: 'device-wrap' }, deviceEl);
    stageEl = h('div', { class: 'vstage' }, devWrap);
    notesEl = h('aside', { class: 'vnotes', 'aria-label': '디자인 노트' });
    mainEl = h('main', { class: 'vmain' }, listEl, stageEl, notesEl);
    body.append(bar, mainEl);
    bindGestures();
  }
  function curTokens() { const cs = getComputedStyle(phone); const o = {}; ['--s1', '--s2', '--s3', '--s4', '--glow', '--stars', '--ink', '--ink-2', '--ink-3', '--glass', '--line'].forEach((k) => { o[k] = cs.getPropertyValue(k).trim(); }); return o; }
  function setScale(v) {
    U().fscale = v;
    html.style.fontSize = (16 * v) + 'px';
    html.dataset.fscale = String(v);
    app.render();
  }
  function setNoblur(v) { U().noblur = !!v; html.dataset.noblur = v ? '1' : '0'; MO.clearTokens(); }
  function resetUi(route) {
    const ui = U();
    Object.assign(ui, { route: { name: route }, stack: [], sheet: null, dialog: null, draft: null, ring: null, toast: null, view: 'app', webPeek: null, webDialog: null, webMenu: null, webDel: null, exportJob: null, webExport: null, inviteStep: 'preview', inviteName: null, delStep: null, newGroup: null });
    app.render();
  }
  function openScreen(k) {
    const ui = U();
    ui.sheet = null; ui.dialog = null; ui.webPeek = null; ui.webDialog = null; ui.webMenu = null;
    ['webRinging', 'webSnoozed', 'webMissed', 'webNotif', 'webPermPrompt', 'webPermFixed', 'tabLeader', 'webReplacedOthers', 'webOut', 'webSignup'].forEach((x) => { ui[x] = null; });
    ui.webNewAccount = false;
    ui.webMobile = k === 'web-mobile';
    if (/^web-(ring|sound|missed|mobile)/.test(k)) { openWebRing(k); return; }
    if (k === 'web-signup' || k === 'web-replaced' || k === 'web-signin-replaces') { // 로그아웃 상태의 웹 화면(개정 8)
      LA.store.reset('demo'); ui.view = 'web'; ui.webPage = 'schedules'; ui.webAge = false; ui.webSignup = null; ui.webReplacedOthers = null;
      ui.webNewAccount = k === 'web-signup'; ui.webOut = null;
      if (k === 'web-signin-replaces') S().otherSessions = [{ lastSeenMin: 600, wasRinging: true }]; // 대표: 이름 없는 경우(웹이 로그인 때 deviceName을 보내기 전 — 서버 S1-d3, 웹 M5) // 다른 브라우저가 로그인해 있고 울리는 중
      if (k === 'web-replaced') { const r = LA.web.ringState(); r.on = true; r.perm = 'granted'; LA.web.demoReplaced(); return; }
      S().loggedIn = false; LA.store.save(); app.render(); return;
    }
    const web = { web: ['schedules', 'table'], 'web-cal': ['schedules', 'calendar'], 'web-peek': ['schedules', 'table'], 'web-groups': ['groups', null, 'status'], 'web-members': ['groups', null, 'members'], 'web-devices': ['devices'] }[k];
    if (web) {
      if (!S().loggedIn) LA.store.reset('demo');
      ui.view = 'web'; ui.webPage = web[0]; if (web[1]) ui.webView = web[1]; if (web[2]) { ui.webTab = web[2]; ui.webGroup = 'g-family'; }
      if (k === 'web-peek') { app.render(); const a = LA.alarm('a-fam') || S().alarms.find((x) => x.owner !== 'local'); if (a) LA.web.openPeek(a.id); return; }
      app.render(); return;
    }
    ui.view = 'app';
    ui.stack = [];
    ui.timeInput = 'dial';
    const needDemo = ['edit', 'consent', 'conflict', 'draft', 'ring-multi', 'group', 'members', 'leave-owner', 'owner-new', 'devices', 'device-limit', 'data', 'delete', 'result', 'group-new'];
    if (needDemo.indexOf(k) >= 0 && !S().loggedIn) LA.store.reset('demo');
    const hasFam = !!LA.alarm('a-fam');
    if (k === 'welcome') { ui.route = { name: 'welcome' }; app.render(); return; }
    if (k === 'edit') { ui.route = { name: 'today' }; M.go('edit', hasFam ? { id: 'a-fam' } : {}); return; }
    if (k === 'edit-new') { ui.route = { name: 'today' }; M.go('edit', {}); return; }
    if (k === 'edit-kb') { ui.route = { name: 'today' }; ui.timeInput = 'keyboard'; M.go('edit', {}); return; }
    if (k === 'consent') { ui.route = { name: 'today' }; M.go('edit', { id: 'a-fam' }); M.sheet('consent', { type: 'snooze', step: 'risk', checked: [] }); return; }
    if (k === 'result') { S().hasSavedAlarm = false; ui.route = { name: 'today' }; M.go('edit', {}); const d = ui.draft; d.hour = 6; d.minute = 30; d.name = ''; M.commitDraft(d, null); return; }
    if (k === 'conflict') {
      ui.route = { name: 'today' }; M.go('edit', { id: 'a-fam' });
      const d = ui.draft; d.hour = 7; d.minute = 15; d.name = t('demo.famRename');
      ui.conflictNext = true; M.saveDraft(); return;
    }
    if (k === 'draft') {
      S().online = false; ui.route = { name: 'today' }; M.go('edit', { id: 'a-fam' });
      const d = ui.draft; d.hour = 7; d.minute = 15; M.saveDraft(); return;
    }
    if (k === 'ring') { ui.ringMulti = false; ui.route = { name: 'today' }; M.ring(hasFam ? 'a-fam' : null); return; }
    if (k === 'ring-multi') { ui.ringMulti = true; ui.route = { name: 'today' }; M.ring('a-work'); return; }
    if (k === 'group') { M.go('together'); M.go('group', { id: LA.group('g-family') ? 'g-family' : (S().groups[0] || {}).id }); return; }
    if (k === 'members') { M.go('together'); M.go('group', { id: 'g-family' }); M.go('members', { id: 'g-family' }); return; }
    if (k === 'group-new') { ui.newGroup = null; M.go('together'); M.go('group-new'); return; }
    if (k === 'leave-owner') { M.go('together'); M.go('group', { id: 'g-family' }); M.sheet('leaveOwner', { id: 'g-family' }); return; }
    if (k === 'owner-new') { // 시연: 토요 러닝 크루의 소유자(태오)가 나감 → 가입 순 첫 관리자인 내가 자동 승계
      if (LA.group('g-run') && LA.group('g-run').role !== 'owner') M.simOwnerLeft('g-run');
      M.go('together'); M.go('group', { id: LA.group('g-run') ? 'g-run' : (S().groups[0] || {}).id }); return;
    }
    if (k === 'invite') { M.go('together'); M.go('invite', { id: 'inv-camp' }); return; }
    if (k === 'readiness') { M.go('today'); M.sheet('readiness'); return; }
    if (k === 'age') { M.go('today'); M.sheet('age', { then: 'together' }); return; }
    if (k === 'migrate') {
      LA.store.reset('first');
      const st = S(); st.onboarded = true;
      st.alarms.push(LA.newAlarm({ id: 'l-1', name: { ko: '아침 운동', en: 'Morning workout' }, hour: 6, minute: 20, days: [1, 3, 5] }), LA.newAlarm({ id: 'l-2', name: { ko: '약 먹기', en: 'Take vitamins' }, hour: 8, minute: 0, days: [0, 1, 2, 3, 4, 5, 6] }));
      LA.store.save(); ui.route = { name: 'today' };
      M.sheet('migrate', { then: 'today', pick: ['l-1', 'l-2'] }); return;
    }
    if (k === 'settings') { M.go('today'); M.go('settings'); return; }
    if (k === 'devices') { M.go('today'); M.go('settings'); M.go('devices'); return; }
    if (k === 'device-limit') { M.deviceLimitScenario(); M.go('today'); M.go('settings'); M.go('devices'); return; }
    if (k === 'data') { M.go('today'); M.go('settings'); M.go('data'); return; }
    if (k === 'delete') { ui.delStep = 'intro'; M.go('today'); M.go('settings'); M.go('data'); M.go('delete'); return; }
    M.go(k);
  }
  app.openScreen = openScreen;
  /* 웹 보조 울림 시연(js/webring.js). 제품에서는 서버 회차 목록 + Worker 타이머가 울림을 시작한다 */
  function openWebRing(k) {
    const ui = U();
    if (!S().loggedIn) LA.store.reset('demo');
    const W = LA.web, r = W.ringState();
    ui.view = 'web'; ui.webView = 'table'; ui.webPeek = null; ui.webDialog = null; ui.webMenu = null;
    ui.webPage = /setup|denied|mobile|limit/.test(k) ? 'devices' : 'schedules';
    S().otherRinger = null; S().planOverride = null; S().devices = S().devices.filter((d) => !d.other);
    if (k === 'web-ring-setup') ui.webDialog = { kind: 'ringSetup', step: 'limits' };
    else if (k === 'web-ring-limit') { // 웹 로그인 한도(2)가 울림 한도(1)보다 큰 가상 플랜 — 현재 플랜 표에는 없음. 울리는 Edge도 살아 있는 웹 세션이라 기기 목록에 있다
      S().planOverride = { name: 'example', alarmDevices: 3, webRingers: 1, webSessions: 2 };
      S().devices.push({ id: 'd-edge', kind: 'web', name: 'Edge · Windows', os: '', receive: false, rev: null, web: true, other: true, ringer: true, seenMin: 12 });
      r.on = false; r.perm = 'granted'; r.sound = 'ok'; S().otherRinger = { name: 'Edge · Windows', seenMin: 12 }; ui.webDialog = { kind: 'ringSetup', step: 'limit' };
    }
    else if (k === 'web-ring-denied') { r.on = true; r.perm = 'denied'; ui.webDialog = { kind: 'ringSetup', step: 'denied' }; }
    else if (k !== 'web-mobile') { r.on = true; r.perm = 'granted'; r.sound = k === 'web-sound-locked' ? 'locked' : 'ok'; }
    r.ledger = {}; r.srvSeen = {}; r.leaderEpoch = 0; S().ringPlan = {}; // 시연 상태마다 새 회차·새 서버 상태
    LA.store.save();
    if (k === 'web-ring' || k === 'web-sound-locked' || k === 'web-ring-snoozed' || k === 'web-ring-stopped') W.startRing('a-fam');
    if (k === 'web-ring-late') W.wakeUp('a-work', 4);
    if (k === 'web-ring-multi') W.startRing('a-work', { others: ['a-fam'] });
    if (k === 'web-ring-snoozed') W.ringSnooze();
    if (k === 'web-ring-stopped') W.remoteStop('phone');
    if (k === 'web-ring-group') { W.startRing('a-fam'); W.remoteStop('group', 'snooze'); }
    if (k === 'web-ring-takeover') W.demoTakeover('a-fam', 3);
    if (k === 'web-ring-phone-first') { W.serverSays('a-fam', 'phone', 'snooze'); W.startRing('a-fam'); }
    if (k === 'web-ring-again') { W.startRing('a-fam'); W.ringSnooze(); W.demoSnoozeDue('a-fam'); }
    if (k === 'web-missed') W.wakeUp('a-work', 35);
    app.render();
  }
  /* 네트워크 상태: 다시 연결되면 보내기 대기 초안·그룹 행동·저장 대기를 처리(mobile.js M.onReconnect) */
  app.setOnline = function (v) {
    const st = S();
    const was = st.online;
    st.online = !!v;
    LA.store.save();
    if (v && !was) M.onReconnect(); else app.render();
  };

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
    const k = noteKey(), n = NOTES[k];
    notesEl.replaceChildren(h('h2', null, '디자인 노트'),
      h('div', { class: 'nb' }, h('h3', null, '차용(시안 A 언어로 다시 그림)'), h('ul', null, n.p.map((x) => h('li', null, x)))),
      h('div', { class: 'nb' }, h('h3', null, '정책'), h('ul', null, n.r.map((x) => h('li', null, x)))),
      h('div', { class: 'nb' }, h('h3', null, 'Android 관례'), h('ul', null, (n.a || []).map((x) => h('li', null, x)))),
      h('div', { class: 'nb' }, h('h3', null, '모션'), h('ul', null, (MOTION_NOTES[k] || MOTION_NOTES.today).map((x) => h('li', null, x))),
        h('p', null, MO.reduced() ? '모션 줄이기 켜짐: 이동·튐·반복 없이 짧은 페이드만.' : '‘재생 속도 ¼×’로 천천히 볼 수 있어요. 가장자리에서 끌면 예측형 뒤로.')));
  }
  function syncViewer() {
    const ui = U(), st = S();
    document.querySelectorAll('.vctl [data-v]').forEach((b) => { b.classList.toggle('on', b.dataset.v === ui.view); b.setAttribute('aria-pressed', b.dataset.v === ui.view ? 'true' : 'false'); });
    const setv = (id, v) => { const el = document.getElementById(id); if (el && el.value !== v) el.value = v; };
    setv('v-sky', ui.skyMode); setv('v-lang', st.settings.lang); setv('v-h12', st.settings.h12 ? '1' : '0'); setv('v-fs', String(ui.fscale)); setv('v-theme', st.settings.theme);
    setv('v-nav', ui.navMode); setv('v-spd', String(MO.speed()));
    const ck = (id, v) => { const el = document.getElementById(id); if (el) el.checked = !!v; };
    ck('v-off', !st.online); ck('v-rtl', ui.rtl); ck('v-lock', ui.ringLocked); ck('v-multi', ui.ringMulti); ck('v-rm', ui.reduceMotion); ck('v-nb', ui.noblur); ck('v-409', ui.conflictNext);
    const nameIn = document.getElementById('v-app'); if (nameIn && document.activeElement !== nameIn) nameIn.value = t('appName');
    brandEl.textContent = t('appName');
    document.title = t('appName') + ' — 최종 시안';
    const r = ui.route.name, sh = ui.sheet && ui.sheet.name;
    const RW = ui.webRinging;
    const cur = ui.view === 'web' ? (!S().loggedIn ? (ui.webOut === 'replaced' ? 'web-replaced' : ui.webNewAccount || ui.webSignup ? 'web-signup' : (S().otherSessions || []).length ? 'web-signin-replaces' : 'web') : RW ? (RW.late ? 'web-ring-late' : RW.resumed ? 'web-ring-takeover' : RW.cycle > 0 ? 'web-ring-again' : RW.others.length ? 'web-ring-multi' : LA.web.ringState().sound !== 'ok' ? 'web-sound-locked' : 'web-ring')
      : ui.webDialog && ui.webDialog.kind === 'ringSetup' ? (ui.webDialog.step === 'denied' ? 'web-ring-denied' : ui.webDialog.step === 'limit' ? 'web-ring-limit' : 'web-ring-setup')
      : ui.webMobile ? 'web-mobile' : ui.webMissed && ui.webMissed.length ? 'web-missed' : ui.webSnoozed ? (ui.webSnoozed.by === 'group' ? 'web-ring-group' : ui.webSnoozed.by === 'phone' ? 'web-ring-phone-first' : 'web-ring-snoozed') : ui.webPeek ? 'web-peek' : ui.webPage === 'groups' ? (ui.webTab === 'members' ? 'web-members' : 'web-groups') : ui.webPage === 'devices' ? 'web-devices' : ui.webView === 'calendar' ? 'web-cal' : 'web')
      : sh === 'readiness' ? 'readiness' : (sh === 'age' || sh === 'google') ? 'age' : sh === 'consent' ? 'consent' : sh === 'migrate' ? 'migrate' : (sh === 'leaveOwner' || (sh === 'transfer' && ui.sheet.args && ui.sheet.args.purpose === 'leave')) ? 'leave-owner'
        : r === 'group' && (LA.group(ui.route.id) || {}).ownerNotice ? 'owner-new'
        : r === 'edit' ? (ui.draft && ui.draft._isNew ? (ui.timeInput === 'keyboard' ? 'edit-kb' : 'edit-new') : 'edit') : r === 'ring' && ui.ring && ui.ring.others.length ? 'ring-multi' : r;
    listEl.querySelectorAll('button').forEach((b) => b.setAttribute('aria-current', b.dataset.s === cur ? 'true' : 'false'));
    mainEl.classList.toggle('is-web', ui.view === 'web');
    notesEl.hidden = ui.view === 'web';
    renderNotes();
  }
  function statusBar() {
    const st = S();
    const z = LA.zoned(LA.TZ, LA.nowMs());
    statusEl.replaceChildren(h('span', { class: 'num' }, LA.fmt.time(z.h, z.mi)),
      h('span', { class: 'sb-r' }, icon('signal', 16), icon(st.online ? 'wifi' : 'wifiOff', 16), icon('battery', 16)));
  }
  /* Android 내비게이션 바: 제스처(핸들) 또는 3버튼(◁ ○ □). 앱은 이 영역 밑까지 하늘을 그리고 조작 요소는 위로 띄운다 */
  function navBar() {
    const ui = U();
    phone.dataset.nav = ui.navMode;
    if (ui.navMode === 'buttons') {
      navEl.replaceChildren(
        h('button', { class: 'nav-b', 'aria-label': t('sys.back'), 'data-k': 'sys-back', onclick: () => systemBack() }, icon('navBack', 22)),
        h('button', { class: 'nav-b', 'aria-label': t('sys.home'), 'data-k': 'sys-home', onclick: () => M.toast(t('nav.homeDemo')) }, icon('navHome', 22)),
        h('button', { class: 'nav-b', 'aria-label': t('sys.recents'), 'data-k': 'sys-recent', onclick: () => M.toast(t('nav.recentDemo')) }, icon('navRecent', 22)));
    } else navEl.replaceChildren(h('span', { class: 'gesture-pill', 'aria-hidden': 'true' }));
  }

  /* ---------- 렌더 ---------- */
  function routeKeyOf(ui) {
    return JSON.stringify(ui.route, (k, v) => (k === 'pick' || k === 'theirs' ? undefined : v)) + '|' + (ui.route.name === 'invite' ? ui.inviteStep : '') + '|' + (ui.route.name === 'ring' && ui.ring ? ui.ring.started + ui.ring.alarmId : '') + '|' + (ui.route.name === 'delete' ? ui.delStep : '');
  }
  const TAB_NAMES = ['today', 'together', 'history'];
  function navInfo() {
    const ui = U();
    if (ui.view !== 'app' || lastView === 'web') return null;
    if (lastRoute === null || !lastRouteObj) return { kind: 'load', from: null, to: ui.route.name };
    if (routeKeyOf(ui) === lastRoute) return null;
    const P = lastRouteObj.name, N = ui.route.name;
    if (P === N && N === 'edit') return null; // 입력 방식 전환 등 같은 화면
    const nav = { from: P, to: N, kind: 'push' };
    if (forcedKind) { nav.kind = forcedKind; return nav; }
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
    if (nav.from === 'edit' && lastDraft && nav.to === 'today') return LA.alarm(lastDraft.id) ? { type: 'time', id: lastDraft.id } : null;
    if (nav.to === 'group' && nav.from !== 'members') return { type: 'orb', id: ui.route.id };
    if (nav.from === 'group' && nav.to === 'together' && lastRouteObj.id) return { type: 'orb', id: lastRouteObj.id };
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
    return null;
  }
  app.render = function () {
    if (pending) return;
    const nav = navInfo();
    if (!nav || nav.kind === 'load' || nav.kind === 'back' || !MO.canVT()) { draw(nav); return; }
    nav.vt = true;
    pending = true;
    MO.transition(nav, phone, () => { try { draw(nav); } finally { pending = false; } });
  };
  function draw(nav) {
    const ui = U();
    LA.syncLang();
    syncViewer();
    if (ui.view === 'web') { renderWeb(); fit(); lastView = 'web'; return; }
    if (lastView === 'web') { stageEl.replaceChildren(devWrap); lastRoute = null; lastRouteObj = null; }
    lastView = 'app';
    phone.setAttribute('lang', LA.lang);
    phone.setAttribute('dir', ui.rtl ? 'rtl' : 'ltr'); // RTL 의사 로캘(문자열은 ko/en 그대로, 배치만 오른쪽에서 왼쪽)
    const snap = MO.snapshot(phone);
    const oldSheet = layer.querySelector('.sheet'), oldScrim = layer.querySelector('.scrim');
    const oldSheetH = oldSheet ? oldSheet.offsetHeight : 0;
    const oldDlg = dlgLayer.querySelector('.dialog'), oldDlgScrim = dlgLayer.querySelector('.scrim');
    const phase = routePhase();
    if (nav && nav.kind === 'load') { phone.dataset.sky = LA.skyOf(phase); phone.dataset.theme = LA.themeOf(phase); } // 첫 그림은 하늘 전환 없이
    else app.setSky(phase, skyHint(nav));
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
    navBar();
    const tb = M.tabbar();
    tabSlot.replaceChildren(...(tb ? [tb] : []));
    // 시트
    const sheetKey = ui.sheet ? ui.sheet.key : null;
    layer.replaceChildren();
    const hadSheet = !!(oldSheet && lastSheet);
    let sh = null;
    if (ui.sheet) sh = M.sheetEl();
    if (ui.sheet && !sh) ui.sheet = null;
    if (sh) {
      const fresh = sheetKey !== lastSheet;
      const scrim = h('div', { class: 'scrim', onclick: () => M.closeSheet() });
      layer.append(scrim, sh);
      if (fresh) {
        MO.sheetIn(sh, scrim, hadSheet ? { h: oldSheetH } : null);
        if (hadSheet && !(nav && nav.vt)) MO.sheetOut(oldSheet, null, layerOut, true);
      }
    } else if (hadSheet && !(nav && nav.vt)) MO.sheetOut(oldSheet, oldScrim, layerOut, false);
    // 대화상자
    const dlgKey = ui.dialog ? ui.dialog.key : null;
    dlgLayer.replaceChildren();
    let dl = ui.dialog ? M.dialogEl() : null;
    if (ui.dialog && !dl) { ui.dialog = null; dl = null; }
    if (dl) {
      const scrim = h('div', { class: 'scrim', onclick: () => { if (!dl.classList.contains('sysdlg')) M.closeDialog(); } });
      dlgLayer.append(scrim, dl);
      if (dlgKey !== lastDialog) MO.dialogIn(dl, scrim);
    } else if (oldDlg && lastDialog) MO.dialogOut(oldDlg, oldDlgScrim, layerOut);
    const modal = !!(ui.sheet || ui.dialog);
    screenEl.inert = modal; tabSlot.inert = modal; layer.inert = !!ui.dialog;
    // 스낵바(Android): 같은 메시지면 노드 유지
    const curToast = toastSlot.firstElementChild;
    if (!ui.toast) toastSlot.replaceChildren();
    else if (!curToast || curToast.dataset.id !== String(ui.toast.id)) {
      const tt = ui.toast;
      toastSlot.replaceChildren(h('div', { class: 'toast' + (tb ? '' : ' no-tab'), role: 'status', 'aria-live': 'polite', 'data-id': String(tt.id) },
        h('span', { class: 'tmsg' }, tt.msg), tt.action ? h('button', { class: 'tact', 'data-k': 'snack-act', onclick: () => { U().toast = null; tt.action.fn(); } }, tt.action.label) : null));
    } else curToast.classList.toggle('no-tab', !tb);
    // 포커스
    if (ui.dialog && dlgKey !== lastDialog) {
      if (!lastDialog && !lastSheet) sheetOpener = focusKey;
      const f = dlgLayer.querySelector('.dialog button'); if (f) f.focus({ preventScroll: true });
    } else if (ui.sheet && sheetKey !== lastSheet) {
      if (!lastSheet) sheetOpener = focusKey;
      const f = layer.querySelector('.sheet h2 ~ * button:not([disabled]), .sheet h2 ~ * input, .sheet h2 ~ * [tabindex="0"], .sheet .acts button');
      if (f) f.focus({ preventScroll: true });
    } else if ((ui.sheet || ui.dialog) && focusKey) {
      const el = (ui.dialog ? dlgLayer : layer).querySelector('[data-k="' + focusKey + '"]'); if (el) el.focus({ preventScroll: true });
    } else if (!ui.sheet && !ui.dialog && (lastSheet || lastDialog) && same) {
      const el = sheetOpener && phone.querySelector('[data-k="' + sheetOpener + '"]'); if (el) el.focus({ preventScroll: true });
      sheetOpener = null;
    } else if (!same) {
      const tt = phone.querySelector('#ring-title, .screen #scr-title'); if (tt) tt.focus({ preventScroll: true });
      sheetOpener = null;
    } else if (focusKey) {
      const el = phone.querySelector('[data-k="' + focusKey + '"]'); if (el && el !== document.activeElement) el.focus({ preventScroll: true });
    }
    // 모션
    if (nav && !same) MO.enter(scr, nav);
    MO.diff(phone, snap, nav);
    if (nav && !same) {
      resultAt = ui.route.name === 'result' ? performance.now() : 0;
      if (ui.route.name === 'ring') MO.ringIn(scr, phone);
      else MO.drawDials(scr);
      if (ui.route.name === 'result') MO.resultIn(scr);
      if (nav.kind === 'ring-out') MO.ringOut(nav.fx, phone, fxEl);
    } else if (same && resultAt && ui.route.name === 'result') {
      // 저장 직후 적용 상태 갱신(900·1900ms)으로 다시 그려도 링·체크·문장 진입을 끊지 않고 이어 간다
      const el = performance.now() - resultAt;
      if (el < MO.resultSpan / MO.speed()) { MO.drawDials(scr, el); MO.resultIn(scr, el); }
    }
    if (ui.route.name === 'today') MO.list(scr, { glow: !!(nav && (nav.from === 'edit' || nav.from === 'result')) });
    lastRoute = routeKey;
    lastRouteObj = ui.route;
    lastStackLen = ui.stack.length;
    lastDraft = ui.route.name === 'edit' && ui.draft ? { id: ui.draft.id, isNew: !!ui.draft._isNew } : null;
    lastSheet = ui.sheet ? sheetKey : null;
    lastDialog = ui.dialog ? dlgKey : null;
    forcedKind = null;
    fit();
  }
  function renderWeb() {
    const ui = U();
    const act = document.activeElement;
    const focusKey = act && act.dataset ? act.dataset.k : null;
    const phase = globalPhase();
    const snap = lastView === 'web' ? MO.snapshot(stageEl) : null;
    const win = LA.web.render(phase);
    win.setAttribute('lang', LA.lang);
    win.setAttribute('dir', ui.rtl ? 'rtl' : 'ltr');
    stageEl.replaceChildren(win);
    if (lastView !== 'web') lastWebPhase = null;
    if (lastWebPhase && lastWebPhase !== phase) MO.sky(win.querySelector('.skyhost'), lastWebPhase, phase);
    lastWebPhase = phase;
    MO.diff(win, snap, null);
    const peekKey = ui.webPeek ? (ui.webPeek.id || 'new') : null;
    if (peekKey && peekKey !== lastPeek && !MO.reduced()) { const p = win.querySelector('.peek'); if (p) MO.anim(p, [{ opacity: 0, transform: 'translateX(32px)' }, { opacity: 1, transform: 'none' }], { duration: 240, easing: 'cubic-bezier(.2,.8,.2,1)' }); }
    // 웹 울림: 첫 포커스는 제목(실수 Enter로 해제되지 않게). 다시 그릴 때는 대화상자 안에서 누르던 버튼으로 되돌린다
    if (ui.webRinging) { const f = (focusKey && win.querySelector('.wring [data-k="' + focusKey + '"]')) || win.querySelector('.wring #wr-t'); if (f) f.focus({ preventScroll: true }); }
    else if (ui.webDialog) { const f = (focusKey && win.querySelector('.wdialog [data-k="' + focusKey + '"]')) || win.querySelector('.wdialog button'); if (f) f.focus({ preventScroll: true }); }
    else if (peekKey && peekKey !== lastPeek) { const f = win.querySelector('.peek-title'); if (f) f.focus({ preventScroll: true }); }
    else if (focusKey) { const el = win.querySelector('[data-k="' + focusKey + '"]'); if (el) el.focus({ preventScroll: true }); }
    else if (lastView !== 'web') { const tt = win.querySelector('#web-title'); if (tt) tt.focus({ preventScroll: true }); }
    lastPeek = peekKey;
  }

  /* ---------- 시스템 뒤로 · 예측형 뒤로 제스처 · 리플 ---------- */
  function systemBack() {
    const ui = U();
    if (ui.view === 'web') {
      if (ui.webRinging) return; // 웹 울림은 Esc로 닫지 않는다(해제·스누즈로만)
      if (ui.webDialog) { ui.webDialog = null; ui.webPermPrompt = false; } else if (ui.webMenu) ui.webMenu = null; else if (ui.webPeek) ui.webPeek = null; else return;
      app.render(); return;
    }
    M.systemBack();
  }
  app.systemBack = systemBack;
  function prevRouteFor(kind) {
    const ui = U();
    if (kind === 'tab') return { name: 'today' };
    if (kind === 'screen') { const p = ui.stack[ui.stack.length - 1] || { name: 'today' }; return p.name === 'edit' || p.name === 'ring' || p.name === 'result' ? null : p; }
    return null;
  }
  function buildUnder(route) {
    const ui = U();
    const save = ui.route;
    ui.route = route;
    let el = null, tb = null;
    try { el = M.screen(globalPhase()); tb = M.tabbar(); } catch (e) { el = null; }
    ui.route = save;
    underEl.replaceChildren(...[el, tb].filter(Boolean));
    underEl.style.opacity = '0';
    return underEl;
  }
  function bindGestures() {
    let g = null;
    const EDGE = 20;
    phone.addEventListener('pointerdown', (e) => {
      if (U().view !== 'app' || e.button > 0) return;
      const r = phone.getBoundingClientRect(), k = phone.offsetWidth / r.width;
      const x = (e.clientX - r.left) * k;
      const edge = x <= EDGE ? 'left' : x >= phone.offsetWidth - EDGE ? 'right' : null;
      if (!edge || pending) return;
      e.stopPropagation(); e.preventDefault();
      phone.setPointerCapture(e.pointerId);
      g = { edge, x0: e.clientX, y0: e.clientY, k, w: phone.offsetWidth, started: false, ctx: null, samples: [] };
    }, true);
    phone.addEventListener('pointermove', (e) => {
      if (!g) return;
      const dx = (e.clientX - g.x0) * g.k * (g.edge === 'left' ? 1 : -1);
      g.samples.push({ t: e.timeStamp, dx }); if (g.samples.length > 6) g.samples.shift();
      if (!g.started && dx > 8) {
        g.started = true;
        let kind = M.backKind();
        const ctx = { kind, cur: null, under: null, sheet: null, arrow: arrowEl };
        if (kind === 'screen' || kind === 'tab') {
          const pr = prevRouteFor(kind);
          ctx.kind = 'screen';
          ctx.cur = screenEl;
          if (pr) ctx.under = buildUnder(pr);
          if (kind === 'tab') ctx.curTab = tabSlot;
        } else if (kind === 'home') { ctx.cur = phone.querySelector('.screen'); ctx.kind = 'home'; }
        else if (kind === 'sheet') ctx.sheet = layer.querySelector('.sheet');
        else if (kind === 'dialog') ctx.sheet = dlgLayer.querySelector('.dialog');
        else { ctx.kind = 'blocked'; ctx.cur = screenEl; } // 울림·변경 사항 확인: 앱이 뒤로를 가로챔(미리보기 없음)
        g.ctx = ctx;
        arrowEl.dataset.edge = g.edge;
        arrowEl.style.top = Math.max(80, Math.min(phone.offsetHeight - 120, (e.clientY - phone.getBoundingClientRect().top) * g.k)) + 'px';
        phone.classList.add('backing');
      }
      if (g.started) {
        const p = dx / (g.w * 0.42);
        MO.backMove(g.ctx, p, g.edge);
        if (g.ctx.curTab && !MO.reduced()) g.ctx.curTab.style.opacity = String(1 - Math.min(1, p) * 0.8);
      }
    });
    const end = (e) => {
      if (!g) return;
      const gg = g; g = null;
      if (!gg.started) { phone.classList.remove('backing'); return; }
      const s0 = gg.samples[0], s1 = gg.samples[gg.samples.length - 1];
      const v = s1 && s0 && s1.t > s0.t ? (s1.dx - s0.dx) / (s1.t - s0.t) : 0;
      const dx = (e.clientX - gg.x0) * gg.k * (gg.edge === 'left' ? 1 : -1);
      const commit = e.type === 'pointerup' && (dx / (gg.w * 0.42) > 0.35 || v > 0.6);
      const ctx = gg.ctx;
      if (ctx.curTab) ctx.curTab.style.opacity = '';
      const blocked = ctx.kind === 'blocked';
      MO.backEnd(ctx, commit && !blocked).then(() => {
        phone.classList.remove('backing');
        if (!commit) return; // 이전 화면 미리보기는 motion.js가 페이드 후 비움
        if (ctx.kind === 'screen') forcedKind = 'back';
        if (ctx.kind === 'sheet' || ctx.kind === 'dialog') { /* 시트는 현재 위치에서 내려감 */ }
        M.systemBack();
        underEl.replaceChildren(); underEl.style.opacity = ''; underEl.style.transform = '';
      });
    };
    phone.addEventListener('pointerup', end);
    phone.addEventListener('pointercancel', end);
    // 리플: M3 상태 층(누른 점에서 번짐). 앱·웹 공통
    const RIP = '.btn, .icon-btn, .chip, .day, .tab, .fab, .rbtn, .acard-main, .gcard, .row-btn, .ready-strip, .acct, .seg > button, .risk-row, .cf-opt, .orb-opt, .nav-b, .sys-btn, .tact, .ev, .rm-item, .web-nav button, .wtabs button';
    document.addEventListener('pointerdown', (e) => {
      if (e.button > 0) return;
      const el = e.target.closest(RIP);
      if (!el || el.disabled || el.getAttribute('aria-disabled') === 'true' || !(el.closest('.phone') || el.closest('.webwin'))) return;
      MO.ripple(el, e);
    });
  }

  /* ---------- 시작 ---------- */
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('at') || p.get('date')) LA.setDemoClock(p.get('at'), p.get('date'));
    if (p.get('reset')) LA.store.reset(p.get('reset') === 'first' ? 'first' : 'demo');
    const ui = U(), st = S();
    if (p.get('lang')) st.settings.lang = p.get('lang') === 'en' ? 'en' : 'ko';
    if (p.has('h12')) st.settings.h12 = p.get('h12') === '1';
    if (p.get('theme')) st.settings.theme = p.get('theme') === 'dark' ? 'dark' : 'sky';
    if (p.get('app')) LA.setAppName(p.get('app'));
    if (p.get('sky')) ui.skyMode = p.get('sky');
    if (p.get('fs')) setScale(Math.max(1, Math.min(2, +p.get('fs') || 1)));
    if (p.has('nb')) setNoblur(p.get('nb') === '1');
    if (p.has('rtl')) ui.rtl = p.get('rtl') === '1';
    if (p.get('region')) st.settings.region = p.get('region');
    if (p.get('week')) st.settings.weekStart = p.get('week') === 'auto' ? 'auto' : +p.get('week');
    if (p.get('nav')) ui.navMode = p.get('nav') === 'buttons' ? 'buttons' : 'gesture';
    if (p.get('shot') === '1') { document.body.classList.add('shot'); html.style.setProperty('--phone-r', '0px'); }
    if (p.has('rm')) { ui.reduceMotion = p.get('rm') === '1'; MO.setReduce(ui.reduceMotion); }
    if (p.get('spd')) MO.setSpeed(+p.get('spd'));
    if (p.has('offline')) st.online = p.get('offline') !== '1';
    if (p.has('nodl')) ui.noDownload = true;
    ui.ringLocked = p.get('lock') === '1';
    ui.ringMulti = p.get('multi') === '1';
    LA.store.save();
    const scr = p.get('screen');
    if (scr) openScreen(scr);
    else if (!st.onboarded && !st.alarms.length) { ui.route = { name: 'welcome' }; app.render(); }
    else app.render();
  }
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    if (e.target && e.target.closest && e.target.closest('.vbar')) return;
    if (U().view === 'app' && !U().sheet && !U().dialog && !e.target.closest('.phone')) return;
    systemBack();
  });
  window.addEventListener('resize', fit);
  window.addEventListener('hashchange', applyHash);
  setInterval(() => { M.tickRing(); }, 1000);
  setInterval(() => { if (U().view === 'app') statusBar(); }, 20000);

  buildViewer();
  applyHash();
})();
