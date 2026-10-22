/* 라우터·뷰어·시트·피드백 배너·울림 시뮬레이션 */
(function () {
  'use strict';
  const { h, icon, mark, clear } = window.LA;
  const S = window.LA.store;
  const M = window.LA.motion;
  const UI = window.LA.ui;
  const SCR = window.LA.screens;
  const st = () => S.state;

  const TABS = [['today', '오늘', 'today'], ['groups', '함께', 'group'], ['history', '기록', 'history']];
  const TAB_SCREENS = new Set(['today', 'groups', 'history']);

  const ui = {
    view: 'app', screen: 'today', params: {}, stack: [], theme: 'light', offline: false,
    ob: { h: 7, m: 0, days: [1, 2, 3, 4, 5], picked: false, custom: false, customDays: false, created: false },
    draft: null, pathSel: null, histFilter: 'all', join: { name: '', picked: [] }, sendState: null, celebrated: false,
  };

  let els = {};
  let ringTimer = null;

  /* ───────────── 뷰어 ───────────── */
  const NAV = [
    ['첫 시작', () => { ui.ob = freshOb(); go('onboard', { step: 0 }, 'tab'); }, 'onboard:0'],
    ['질문형 단계', () => { ui.ob = Object.assign(freshOb(), { picked: true }); go('onboard', { step: 1 }, 'tab'); }, 'onboard:1'],
    ['알림 권한 안내', () => go('onboard', { step: 3 }, 'tab'), 'onboard:3'],
    ['오늘', () => go('today', {}, 'tab'), 'today'],
    ['알람 편집(그룹)', () => editAlarm(firstGroupAlarm()), 'edit'],
    ['울림', () => simulateRing(), 'ring'],
    ['해제 축하', () => demoDone(), 'done'],
    ['함께', () => go('groups', {}, 'tab'), 'groups'],
    ['그룹 상세', () => go('group', { id: (st().groups[0] || {}).id }, 'push'), 'group'],
    ['초대 보내기', () => go('invite-send', { id: (st().groups[0] || {}).id }, 'push'), 'invite-send'],
    ['초대 미리보기', () => go('invite', { step: 1 }, 'push'), 'invite'],
    ['기록', () => go('history', {}, 'tab'), 'history'],
    ['프로필·설정', () => go('profile', {}, 'push'), 'profile'],
  ];

  const NOTES = {
    onboard: ['질문형 단계 온보딩', ['위쪽 두꺼운 진행 바 + 뒤로 화살표', '말풍선 질문 + 선택 카드, 고르기 전 ‘계속’ 비활성', '권한 요청 전 이유를 먼저 보여 주는 예고 화면(시스템 대화상자 모사 + 화살표)', '마지막 단계는 축하 화면(통계 카드 3개 + 색종이)'],
      'PRD 4절 첫 시작·FR-001/002: 무연령 ‘바로 알람 만들기’ 우선, 거부해도 편집 가능, 예약 성공 ≠ 울림 성공(시험 울림 유도). 마스코트 대신 자체 ‘두 해’ 마크.'],
    today: ['오늘', ['상단 카운터 줄(준비 상태·연속 기록) — Duolingo 상단 스트릭/젬 줄', '단원 배너 = 다음 울림 카드(입체 아래 두께, 오른쪽 아이콘 버튼)', '‘오늘의 경로’ 노드(입체 원형) + 눌렀을 때 말풍선 카드', '입체 카드 목록 + 입체 스위치'],
      'PRD 4절 오늘: 다음 울림·남은 시간·개인/그룹·적용 기기·준비 상태, 추가 버튼, 꺼짐/동기화 대기/원격 미확인 배지. 그룹 스위치는 ‘내 참여’.'],
    edit: ['알람 편집', ['선택 카드로 종류·범위 고르기(질문형 온보딩과 같은 컴포넌트)', '입체 ▲▼ 버튼과 큰 둥근 숫자', '저장 후 아래에서 올라오는 피드백 배너(정답 배너 패턴)', '잘못된 입력은 흔들기'],
      'PRD 3.1·4절: 해제/스누즈 범위 분리, 그룹 전체는 해당 수신 동의 ON일 때만, 수신 동의 기본 OFF + 위험 설명 후 허용, 원격 스누즈 2회·본인 1회 보호, 관리자만 일정 수정.'],
    ring: ['울림', ['레슨 화면처럼 꽉 찬 단색 무대 + 큰 둥근 숫자', '종 흔들림(캐릭터 흔들기 원리) · 버튼 아래에서 튀어 오름', '두꺼운 진행 바 = 10분 자동 종료까지 남은 시간'],
      'PRD 울림 화면 원칙: 큰 해제·스누즈 분리, 각 버튼 아래 현재 범위, 항상 ‘이 기기만 해제’, 그룹 전달 한계·오프라인 안내, 남은 스누즈 표시.'],
    done: ['해제 축하', ['레슨 완료 화면: 큰 제목 + 색 머리띠 통계 카드 3개 + 아래 주 버튼', '연속 기록 화면의 요일 체크 줄', '색종이·숫자 올리기 마이크로 인터랙션'],
      '‘해제는 기상 증명이 아님’을 화면에 고정. 연속 해제·주간 체크는 PRD에 없는 내 기록 표시 = 제안. 그룹 범위면 전달 중 → 전달됨(동의한 멤버만).'],
    testDone: ['시험 울림 결과', ['질문형 선택 카드'], 'FR-002: 1분 시험의 실제 울림 확인 — 사용자가 들었다고 답할 때만 성공으로 기록.'],
    groups: ['함께', ['친구 스트릭 목록의 점선 ‘초대’ 자리 → 새 그룹 만들기', '가족 플랜 멤버 줄(겹친 아바타)', '친구 퀘스트 진행 바 → 공개 멤버 응답 협동 바'],
      'PRD 4절 함께: 그룹 목록·다음 알람·참여 상태. 랭킹·미응답 비난 없음. 비로그인은 잠긴 빈 상태(업적 잠김 패턴)로 16+ 안내.'],
    group: ['그룹 상세', ['친구 퀘스트 카드 → “공개 멤버 N명 중 M명 응답” 협동 진행 바(기여도 비교 없음)', '멤버 줄: 아바타 + 상태 배지', '가족 플랜 ‘N자리 남음’'],
      'PRD 3.1 응답 공유 기본 OFF: 비공개 멤버는 ‘비공개’, 그룹 명령 적용은 본인 응답과 구분, 순위·늦은 사람 표시 없음. 나가기 확인은 안전한 쪽(남기)을 주 버튼으로.'],
    'invite-send': ['초대 보내기', ['초대 화면의 원형 공유 버튼 3개(링크·메시지·공유)', '점선 빈 자리 줄'],
      'FR-005: 링크 클릭만으로 가입·울림 활성화 금지를 보내는 쪽에도 미리 설명. 최대 20명.'],
    invite: ['초대 미리보기 → 참여 고르기', ['통계 카드(멤버·알람·만료)', '친구 추가 화면의 다중 선택 + “N개 참여하기” 개수 버튼'],
      'PRD 4절 초대: 그룹·초대자·멤버 수·공유 정보 설명 → 16+·로그인 → 가입 → 모든 알람 OFF에서 원하는 것만 켬.'],
    history: ['기록', ['개인 스트릭 화면: 큰 숫자 + 요일 체크', '퀘스트 목록의 색 아이콘 타일 행', '잠긴 업적식 빈 상태'],
      'FR-013: 날짜별 해제/스누즈/자동 종료/미확인, 그룹 명령 적용은 본인 응답과 구분, 출처(이 기기/계정). 연속 기록은 제안.'],
    profile: ['프로필·설정', ['프로필 상단 큰 아바타 + 개요 격자(숫자 3칸)', '설정 행 + 입체 스위치'],
      'PRD 4절 계정·설정·기기: 그룹별 응답 공개 기본 OFF, 기기 5대 제한, 웹은 알람 기기 아님, 내보내기·운영자 정보.'],
    'web': ['웹 관리', ['Duolingo 웹: 왼쪽 아이콘+굵은 라벨 내비, 활성 항목은 테두리 타일', '오른쪽 보조 열 카드(퀘스트 진행 바 → 그룹 현황)', '가운데 단원 배너 → 일정 묶음 머리띠'],
      'FR-029·6.5: 고정 배너 “이 브라우저는 알람을 울리지 않아요”, 해제·스누즈 버튼 없음, 서버 계산 다음 울림 + Android 적용 상태.'],
  };

  function freshOb() { return { h: 7, m: 0, days: [1, 2, 3, 4, 5], picked: false, custom: false, customDays: false, created: false }; }
  function firstGroupAlarm() { const a = st().alarms.find((x) => x.kind === 'group') || st().alarms[0]; return a ? a.id : null; }

  function buildViewer() {
    const root = document.getElementById('viewer');
    clear(root);
    const seg = (label, opts, cur, onPick) => h('div', { class: 'vseg', role: 'radiogroup', 'aria-label': label },
      opts.map(([v, l]) => h('button', { type: 'button', role: 'radio', 'aria-checked': cur === v ? 'true' : 'false', class: cur === v ? 'is-on' : '', onClick: () => onPick(v) }, l)));
    const bar = h('header', { class: 'vbar' },
      h('div', { class: 'vbrand' }, mark(36), h('div', null, h('b', null, 'Let’s alarm'), h('span', null, 'Duolingo 패턴 시안 · 브랜드 비교'))),
      h('div', { class: 'vtools' },
        seg('화면 종류', [['app', 'Android 앱'], ['web', '웹 관리']], ui.view, (v) => { ui.view = v; syncHash(); buildViewer(); render('none'); }),
        seg('테마', [['light', '라이트'], ['dark', '다크']], ui.theme, (v) => { setTheme(v); buildViewer(); render('none'); }),
        h('button', { type: 'button', class: ['vbtn', M.reduced() && 'is-on'], 'aria-pressed': M.reduced() ? 'true' : 'false', onClick: () => { M.setForcedReduce(!M.reduced()); buildViewer(); render('none'); } }, '모션 줄이기'),
        h('button', { type: 'button', class: ['vbtn', ui.offline && 'is-on'], 'aria-pressed': ui.offline ? 'true' : 'false', onClick: () => { ui.offline = !ui.offline; buildViewer(); render('none'); } }, '오프라인'),
        h('button', { type: 'button', class: 'vbtn vbtn-ring', onClick: () => { if (ui.view !== 'app') { ui.view = 'app'; buildViewer(); } simulateRing(); } }, icon('bell', 18), '울림 시뮬레이션'),
        h('button', { type: 'button', class: 'vbtn', onClick: () => { S.reset('demo'); resetUi(); buildViewer(); go('today', {}, 'tab'); toast('데모 데이터로 초기화했어요'); } }, '데모 데이터'),
        h('button', { type: 'button', class: 'vbtn', onClick: () => { S.reset('first'); resetUi(); buildViewer(); go('onboard', { step: 0 }, 'tab'); } }, '첫 실행부터')));
    const list = h('nav', { class: 'vlist', 'aria-label': '화면 목록' },
      h('p', { class: 'vlist-h' }, 'Android 앱'),
      h('ol', null, NAV.map(([label, fn, key], i) => h('li', null, h('button', { type: 'button', class: 'vlink', 'data-key': key, onClick: () => { if (ui.view !== 'app') { ui.view = 'app'; buildViewer(); } fn(); } },
        h('span', { class: 'vnum' }, String(i + 1).padStart(2, '0')), label)))),
      h('p', { class: 'vlist-h' }, '웹'),
      h('ol', null, h('li', null, h('button', { type: 'button', class: 'vlink', 'data-key': 'web', onClick: () => { ui.view = 'web'; buildViewer(); render('none'); } }, h('span', { class: 'vnum' }, 'W'), '웹 관리 · 일정'))));
    const stage = h('main', { class: 'stage' });
    if (ui.view === 'app') {
      els.host = h('div', { class: 'host', id: 'host' });
      els.tabbar = h('nav', { class: 'tabbar', 'aria-label': '주 탭' });
      els.layer = h('div', { class: 'layer' });
      els.live = h('div', { class: 'toast-live', 'aria-live': 'polite', role: 'status' });
      els.phone = h('div', { class: 'phone', role: 'region', 'aria-label': 'Android 앱 미리보기' },
        h('div', { class: 'sbar', 'aria-hidden': 'true' }, h('b', null, clockText()), h('span', { class: 'sbar-r' }, ui.offline ? icon('wifioff', 16) : null, h('i', { class: 'batt' }))),
        els.host, els.tabbar, els.layer, els.live);
      stage.appendChild(els.phone);
    } else {
      els.web = h('div', { class: 'browser', role: 'region', 'aria-label': '웹 관리 미리보기' },
        h('div', { class: 'browser-bar', 'aria-hidden': 'true' }, h('i'), h('i'), h('i'), h('span', null, 'letsalarm.example/manage')));
      els.webHost = h('div', { class: 'browser-body' });
      els.web.appendChild(els.webHost);
      stage.appendChild(els.web);
    }
    els.notes = h('aside', { class: 'vnotes', 'aria-label': '디자인 노트' });
    if (ui.view === 'web') stage.appendChild(els.notes);
    root.append(bar, h('div', { class: ['vmain', ui.view === 'web' && 'is-web'] }, list, stage, ui.view === 'web' ? null : els.notes));
  }

  function clockText() { const d = new Date(); return S.fmtTime(d.getHours(), d.getMinutes()); }

  function renderNotes() {
    const key = ui.view === 'web' ? 'web' : ui.screen;
    const n = NOTES[key] || NOTES.today;
    clear(els.notes).append(
      h('p', { class: 'vnotes-k' }, '이 화면'),
      h('h2', { class: 'vnotes-t' }, n[0]),
      h('p', { class: 'vnotes-k' }, '차용한 Duolingo 패턴(원리만)'),
      h('ul', null, n[1].map((x) => h('li', null, x))),
      h('p', { class: 'vnotes-k' }, 'PRD 근거·정책'),
      h('p', null, n[2]),
      h('p', { class: 'vnotes-k' }, '모션'),
      h('p', { class: 'vnotes-m' }, M.reduced() ? '모션 줄이기: 이동·튐·색종이 끔, 120ms 페이드만' : 'linear() 스프링 사용: ' + (M.supportsLinear ? '예' : '아니요(cubic-bezier 대체)')));
    document.querySelectorAll('.vlink').forEach((b) => {
      const k = b.dataset.key; const on = ui.view === 'web' ? k === 'web' : (k === ui.screen || k === ui.screen + ':' + (ui.params.step || 0));
      b.classList.toggle('is-on', on); if (on) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
    });
  }

  /* ───────────── 라우팅 ───────────── */
  function go(screen, params, kind) {
    if (ui.view !== 'app') { ui.view = 'app'; buildViewer(); }
    if (kind === 'push') ui.stack.push({ screen: ui.screen, params: ui.params });
    if (kind === 'tab') ui.stack = [];
    if (screen !== 'ring') stopRingTimer();
    ui.screen = screen; ui.params = params || {};
    if (screen !== 'today') ui.pathSel = null;
    syncHash();
    render(kind || 'push');
  }
  function back() {
    const prev = ui.stack.pop();
    if (!prev) { go('today', {}, 'tab'); return; }
    ui.screen = prev.screen; ui.params = prev.params; syncHash();
    render('pop');
  }

  function render(kind) {
    if (ui.view === 'web') { clear(els.webHost).appendChild(window.LA.web.render()); renderNotes(); return; }
    const update = () => {
      const prevKey = document.activeElement && document.activeElement.dataset ? document.activeElement.dataset.fkey : null;
      const old = els.host.firstElementChild;
      const keepScroll = kind === 'none' && old && old.dataset.screen === ui.screen ? old.scrollTop : 0;
      const fn = SCR[ui.screen] || SCR.today;
      const scr = fn(ui.params);
      scr.dataset.screen = ui.screen;
      clear(els.host).appendChild(scr);
      scr.scrollTop = keepScroll;
      renderTabbar();
      UI.flash = null;
      if (kind === 'none' && prevKey) {
        const again = els.host.querySelector('[data-fkey="' + CSS.escape(prevKey) + '"]') || els.tabbar.querySelector('[data-fkey="' + CSS.escape(prevKey) + '"]');
        if (again) again.focus({ preventScroll: true });
      } else if (kind !== 'none') {
        const t = scr.querySelector('h1[tabindex="-1"]');
        if (t) t.focus({ preventScroll: true });
      }
    };
    const vtKind = kind === 'ring' ? 'ring' : kind === 'cele' ? 'cele' : kind;
    M.transition(vtKind, update, () => els.host.firstElementChild);
    renderNotes();
  }
  function rerender() { render('none'); }

  function renderTabbar() {
    const show = TAB_SCREENS.has(ui.screen);
    els.phone.dataset.screen = ui.screen;
    els.tabbar.hidden = !show;
    els.phone.classList.toggle('has-tabbar', show);
    const prevActive = els.tabbar.dataset.active;
    clear(els.tabbar);
    if (!show) return;
    for (const [key, label, ic] of TABS) {
      const on = ui.screen === key;
      const b = h('button', { type: 'button', class: ['tab', on && 'is-on'], 'aria-current': on ? 'page' : null, 'data-fkey': 'tab-' + key,
        onClick: () => { if (!on) go(key, {}, 'tab'); } }, h('span', { class: 'tab-ic' }, icon(ic, 28)), h('span', { class: 'tab-l' }, label));
      els.tabbar.appendChild(b);
      if (on && prevActive !== key) requestAnimationFrame(() => M.pop(b.querySelector('.tab-ic'), 0, 0.7));
    }
    els.tabbar.dataset.active = ui.screen;
  }

  /* ───────────── 시트 · 대화상자 · 피드백 배너 · 토스트 ───────────── */
  let sheetStack = [];
  function openSheet(title, body, opts = {}) {
    const opener = document.activeElement;
    const titleId = 'sh' + Math.random().toString(36).slice(2, 7);
    const kind = opts.kind || 'sheet';
    const panel = h('div', { class: ['sheet', 'sheet-' + kind, opts.tone && 'sheet-' + opts.tone], role: opts.role || 'dialog', 'aria-modal': 'true', 'aria-labelledby': titleId },
      kind === 'sheet' ? h('span', { class: 'sheet-grip', 'aria-hidden': 'true' }) : null,
      opts.ic ? h('span', { class: 'sheet-ic' }, icon(opts.ic, 30)) : null,
      h('h2', { class: 'sheet-t', id: titleId }, title));
    const scrim = h('div', { class: ['scrim', kind === 'feedback' && 'scrim-clear'], onClick: (e) => { if (e.target === scrim && !opts.persistent) close(); } }, panel);
    let closed = false;
    function close(after) {
      if (closed) return; closed = true;
      sheetStack = sheetStack.filter((x) => x !== entry);
      const done = () => { scrim.remove(); setInert(sheetStack.length > 0); if (opener && opener.isConnected) opener.focus({ preventScroll: true }); if (after) after(); };
      if (M.reduced()) { done(); return; }
      const from = kind === 'dialog' ? 'scale(.92)' : 'translateY(100%)';
      M.animate(panel, [{ transform: 'none', opacity: 1 }, { transform: from, opacity: kind === 'dialog' ? 0 : 1 }], { duration: 180, easing: 'cubic-bezier(.4,0,1,1)' });
      M.animate(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 180 }).onfinish = done;
    }
    const content = typeof body === 'function' ? body(close) : body;
    panel.append(...[].concat(content));
    const entry = { close, panel };
    sheetStack.push(entry);
    els.layer.appendChild(scrim);
    setInert(true);
    if (M.reduced()) M.animate(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 120 });
    else {
      M.animate(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 200 });
      if (kind === 'dialog') M.animate(panel, [{ transform: 'scale(.86)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: M.dur('pop'), easing: M.ease('pop') });
      else M.animate(panel, [{ transform: 'translateY(100%)' }, { transform: 'none' }], { duration: M.dur('sheet'), easing: M.ease('sheet') });
      if (opts.ic) M.pop(panel.querySelector('.sheet-ic'), 160, 0.3);
    }
    const first = panel.querySelector(opts.focus || 'button:not([disabled]), input, [tabindex="0"]');
    (first || panel.querySelector('.sheet-t')).focus({ preventScroll: true });
    return close;
  }
  function setInert(on) {
    if (!els.host) return;
    els.host.inert = on; els.tabbar.inert = on;
  }
  document.addEventListener('keydown', (e) => {
    const top = sheetStack[sheetStack.length - 1];
    if (!top) return;
    if (e.key === 'Escape') { e.preventDefault(); top.close(); }
    if (e.key === 'Tab') {
      const f = [...top.panel.querySelectorAll('button:not([disabled]), input:not([disabled]), [tabindex="0"]')];
      if (!f.length) return;
      const i = f.indexOf(document.activeElement);
      if (e.shiftKey && (i <= 0)) { e.preventDefault(); f[f.length - 1].focus(); }
      else if (!e.shiftKey && i === f.length - 1) { e.preventDefault(); f[0].focus(); }
    }
  });

  /* 정답 배너 패턴: 아래에서 올라오는 색 배너 + 입체 버튼 */
  function feedback({ tone = 'mint', ic = 'check', title, body, cta = '확인', onDone }) {
    openSheet(title, (close) => [
      body ? h('p', { class: 'sheet-p' }, body) : null,
      UI.btn(cta, { tone: tone === 'sun' ? 'sun' : tone === 'sky' ? 'sky' : 'mint', size: 'l', onClick: () => close(onDone) }),
    ], { kind: 'feedback', tone, ic, persistent: true, role: 'alertdialog' });
  }

  function toast(msg) {
    if (!els.live) return;
    const t = h('div', { class: 'toast' }, msg);
    clear(els.live).appendChild(t);
    M.pop(t, 0, 0.9);
    clearTimeout(toast.tm);
    toast.tm = setTimeout(() => { if (t.isConnected) t.remove(); }, 2600);
  }

  function systemDialog(cb) {
    openSheet('Let’s alarm에서 알림을 보내도록 허용하시겠습니까?', (close) => [
      h('div', { class: 'sysdlg-btns' },
        h('button', { type: 'button', class: 'sysbtn', onClick: () => close(() => cb(true)) }, '허용'),
        h('button', { type: 'button', class: 'sysbtn', onClick: () => close(() => cb(false)) }, '허용 안함')),
    ], { kind: 'dialog', ic: 'bell', tone: 'system' });
  }

  /* ───────────── 계정: 16+ → Google(모사) → 로컬 알람 이전 ───────────── */
  function ageGate(onDone) {
    if (st().signedIn) { onDone(); return; }
    let ans = null;
    openSheet('만 16세 이상인가요?', (close) => {
      const yes = UI.choice('네, 만 16세 이상이에요', { ic: 'check', fkey: 'age-y', onClick: () => pick('y') });
      const no = UI.choice('아니요', { ic: 'x', fkey: 'age-n', onClick: () => pick('n') });
      const go1 = UI.btn('계속', { tone: 'brand', size: 'l', disabled: true, onClick: () => {
        if (ans === 'y') close(() => googleSheet(onDone));
        else close(() => feedback({ tone: 'sky', ic: 'info', title: '괜찮아요! 알람은 그대로 써요', body: '계정·그룹은 만 16세 이상만 쓸 수 있어요. 이 기기의 알람은 로그인 없이 계속 쓸 수 있어요.' }));
      } });
      function pick(v) {
        ans = v;
        [yes, no].forEach((b, i) => { const on = (i === 0) === (v === 'y'); b.classList.toggle('is-on', on); b.setAttribute('aria-checked', on ? 'true' : 'false'); });
        go1.disabled = false;
      }
      return [h('p', { class: 'sheet-p' }, '그룹과 계정 동기화는 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 받지 않아요.'),
        h('div', { class: 'choices', role: 'radiogroup', 'aria-label': '만 16세 이상 확인' }, yes, no), go1];
    });
  }

  function googleSheet(onDone) {
    openSheet('계정 선택', (close) => [
      h('p', { class: 'sheet-p' }, 'Google 계정으로 Let’s alarm에 로그인(시안 모사). 실제 버튼은 Google 브랜딩 가이드를 따릅니다.'),
      h('button', { type: 'button', class: 'acct', onClick: () => close(() => afterLogin(onDone)) },
        UI.avatar('지우', { tone: 'sky' }), h('span', { class: 'acct-n' }, h('b', null, '지우'), h('span', null, 'j•••@example.com')), icon('chev', 20)),
      UI.link('취소', () => close()),
    ], { ic: 'key' });
  }

  function afterLogin(onDone) {
    const s = st();
    s.signedIn = true; s.me.display = s.me.display || '지우'; S.save();
    const locals = s.alarms.filter((a) => a.kind === 'personal' && !a.migrated);
    if (!locals.length) { toast('로그인했어요'); onDone(); return; }
    const picked = new Set(locals.map((a) => a.id));
    openSheet('이 기기 알람을 계정으로 옮길까요?', (close) => [
      h('p', { class: 'sheet-p' }, '옮긴 알람만 내 다른 기기에도 동기화돼요. 안 옮긴 알람은 이 기기에만 남아요.'),
      h('div', { class: 'choices', role: 'group', 'aria-label': '옮길 알람' }, locals.map((a) => {
        const c = UI.choice(S.fmtTime(a.h, a.m) + ' ' + (a.label || '알람'), { role: 'checkbox', sub: S.daysLabel(a.days), selected: true, onClick: () => {
          if (picked.has(a.id)) picked.delete(a.id); else picked.add(a.id);
          const on = picked.has(a.id); c.classList.toggle('is-on', on); c.setAttribute('aria-checked', on ? 'true' : 'false');
          clear(c.querySelector('.choice-box')); if (on) c.querySelector('.choice-box').appendChild(icon('check', 18));
        } });
        return c;
      })),
      UI.btn('옮기기', { tone: 'brand', size: 'l', onClick: () => close(() => {
        s.alarms.forEach((a) => { if (picked.has(a.id)) { a.migrated = true; a.sync = 'synced'; } }); S.save();
        toast(picked.size + '개를 계정으로 옮겼어요'); onDone();
      }) }),
      UI.link('옮기지 않기', () => close(() => { toast('알람은 이 기기에만 남겨 뒀어요'); onDone(); })),
    ], { ic: 'phone' });
  }

  function signOut() {
    const s = st();
    s.signedIn = false; s.alarms = s.alarms.filter((a) => a.kind === 'personal'); s.groups = []; s.round = {}; S.save();
    toast('로그아웃했어요. 그룹 알람 예약은 이 기기에서 취소했어요');
    go('today', {}, 'tab');
  }

  /* ───────────── 알람 ───────────── */
  function editAlarm(id, preset) {
    const a = id ? st().alarms.find((x) => x.id === id) : null;
    ui.draft = a ? JSON.parse(JSON.stringify(a)) : Object.assign({
      id: null, kind: 'personal', groupId: null, h: 7, m: 0, days: [1, 2, 3, 4, 5], label: '', on: true, joined: false, snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowDismiss: false, allowSnooze: false,
    }, preset || {});
    go('edit', { id }, 'push');
  }

  function saveDraft() {
    const d = ui.draft; const s = st();
    if (d.kind === 'group' && !d.groupId) {
      M.shake(document.getElementById('grp-choices') || document.getElementById('kind-choices'));
      toast('그룹을 골라 주세요');
      return;
    }
    d.label = (d.label || '').trim();
    if (d.kind === 'personal') { delete d.joined; d.dismissScope = 'self'; d.snoozeScope = 'self'; }
    if (!d.allowDismiss) d.dismissScope = 'self';
    if (!d.allowSnooze) d.snoozeScope = 'self';
    const isNew = !d.id || !s.alarms.some((a) => a.id === d.id);
    if (isNew) d.id = S.uid('a');
    d.sync = d.kind === 'group' ? 'pending' : (s.signedIn && d.migrated ? 'synced' : 'local');
    const idx = s.alarms.findIndex((a) => a.id === d.id);
    const saved = JSON.parse(JSON.stringify(d));
    if (idx >= 0) s.alarms[idx] = saved; else s.alarms.push(saved);
    S.save();
    if (saved.kind === 'group') settleSync(saved.id);
    const nf = S.active(saved) ? S.nextFire(saved) : null;
    feedback({
      tone: 'mint', title: isNew ? '알람을 만들었어요!' : '저장했어요!',
      body: nf ? '다음 울림 ' + S.whenText(nf) + ' · 이 기기(Pixel 8)' + (saved.kind === 'group' ? ' · 그룹에 공유 중' : '')
        : saved.kind === 'group' && !saved.joined ? '내 참여가 꺼져 있어 이 기기에서는 울리지 않아요.' : '알람이 꺼져 있어요.',
      cta: '확인', onDone: () => back(),
    });
  }

  function settleSync(id) {
    setTimeout(() => {
      if (ui.offline) return;
      const a = st().alarms.find((x) => x.id === id);
      if (a && a.sync === 'pending') { a.sync = 'synced'; S.save(); if (!sheetStack.length && ui.view === 'app') rerender(); }
    }, 2400);
  }

  function deleteAlarm(id) {
    openSheet('이 알람을 삭제할까요?', (close) => [
      h('p', { class: 'sheet-p' }, '앞으로의 울림이 모두 취소돼요. 기록은 남아요.'),
      UI.btn('그대로 두기', { tone: 'brand', size: 'l', onClick: () => close() }),
      UI.link('삭제', () => close(() => { st().alarms = st().alarms.filter((a) => a.id !== id); S.save(); toast('알람을 삭제했어요'); back(); }), { tone: 'rose', ic: 'trash' }),
    ], { ic: 'trash', tone: 'rose' });
  }

  function toggleAlarm(id, v) {
    const a = st().alarms.find((x) => x.id === id); if (!a) return;
    if (a.kind === 'group') { a.joined = v; a.sync = 'pending'; settleSync(a.id); toast(v ? '참여했어요 · 이 기기에 예약했어요' : '참여를 껐어요 · 이 기기 예약을 바로 취소했어요'); }
    else { a.on = v; if (!v) a.snoozedUntil = null; toast(v ? '켰어요 · 다음 울림 ' + S.whenText(S.nextFire(a)) : '껐어요'); }
    S.save(); rerender();
  }

  function consent(kind, v) {
    const d = ui.draft;
    const key = kind === 'dismiss' ? 'allowDismiss' : 'allowSnooze';
    const scopeKey = kind === 'dismiss' ? 'dismissScope' : 'snoozeScope';
    const verb = kind === 'dismiss' ? '해제' : '스누즈';
    if (!v) { d[key] = false; d[scopeKey] = 'self'; UI.flash = 'd-a' + kind[0]; rerender(); toast('바로 철회했어요 · ' + verb + ' 범위를 ‘내 기기만’으로 돌렸어요'); return; }
    let ok = false;
    openSheet('다른 멤버가 내 알람을 ' + verb + '하도록 허용할까요?', (close) => {
      const go1 = UI.btn('허용하기', { tone: 'rose', size: 'l', disabled: true, onClick: () => close(() => { d[key] = true; UI.flash = 'd-a' + kind[0]; rerender(); toast(verb + ' 받기를 허용했어요'); }) });
      const chk = UI.choice('늦잠 위험을 이해했어요', { role: 'checkbox', fkey: 'risk-ok', onClick: () => {
        ok = !ok; chk.classList.toggle('is-on', ok); chk.setAttribute('aria-checked', ok ? 'true' : 'false');
        clear(chk.querySelector('.choice-box')); if (ok) chk.querySelector('.choice-box').appendChild(icon('check', 18));
        go1.disabled = !ok;
      } });
      return [
        h('ul', { class: 'risk' },
          h('li', null, icon('group', 20), h('span', null, '동의한 멤버가 ‘그룹 전체’로 ' + verb + '하면 이 알람이 내 기기에서도 ' + (kind === 'dismiss' ? '멈춰요.' : '미뤄져요.'))),
          h('li', null, icon('warn', 20), h('span', null, kind === 'dismiss' ? '내가 일어나지 않았는데 멈출 수 있어요. 늦잠 위험이 있어요.' : '지금 울리는 회차에만, 다른 멤버는 최대 2회. 내가 직접 쓸 1회는 남겨 둬요.')),
          h('li', null, icon('info', 20), h('span', null, '언제든 끌 수 있어요. 끄면 이 기기에서 바로 막히지만, 꺼져 있던 다른 기기에는 늦게 닿을 수 있어요.'))),
        chk, go1, UI.link('허용 안 함', () => close()),
      ];
    }, { ic: 'warn', tone: 'rose' });
  }

  /* ───────────── 그룹 ───────────── */
  function setShare(gid, v) {
    const g = st().groups.find((x) => x.id === gid); if (!g) return;
    if (!v) { g.myShare = false; S.save(); rerender(); toast('응답 공개를 껐어요 · 지난 기록도 그룹에서 숨겨요'); return; }
    openSheet('내 해제·스누즈를 ' + g.name + '에 공개할까요?', (close) => [
      h('ul', { class: 'risk' },
        h('li', null, icon('group', 20), h('span', null, '공개 멤버에게 내 해제·스누즈 시각과 ‘그룹 명령 적용’ 여부가 보여요.')),
        h('li', null, icon('eyeoff', 20), h('span', null, '수면 상태나 기상 여부는 보이지 않아요. 해제는 기상 증명이 아니에요.')),
        h('li', null, icon('info', 20), h('span', null, '언제든 끌 수 있고, 끄면 지난 기록도 그룹에서 숨겨요.'))),
      UI.btn('공개하기', { tone: 'brand', size: 'l', onClick: () => close(() => { g.myShare = true; S.save(); UI.flash = 'share-' + gid; rerender(); toast('응답을 공개해요'); }) }),
      UI.link('취소', () => close()),
    ], { ic: 'group' });
  }

  function leaveGroup(gid) {
    const g = st().groups.find((x) => x.id === gid); if (!g) return;
    openSheet(g.name + '에서 나갈까요?', (close) => [
      h('p', { class: 'sheet-p' }, '나가면 이 그룹 알람 예약이 이 기기에서 바로 취소돼요. 그룹 일정은 남은 멤버에게 그대로 있어요.'),
      UI.btn('그룹에 남기', { tone: 'brand', size: 'l', onClick: () => close() }),
      UI.link('나가기', () => close(() => {
        const s = st(); s.groups = s.groups.filter((x) => x.id !== gid); s.alarms = s.alarms.filter((a) => a.groupId !== gid); S.save();
        toast(g.name + '에서 나갔어요'); go('groups', {}, 'tab');
      }), { tone: 'rose', ic: 'door' }),
    ], { ic: 'door', tone: 'rose' });
  }

  function createGroup() {
    let val = '';
    openSheet('새 그룹 만들기', (close) => {
      const input = h('input', { class: 'input', type: 'text', maxlength: '24', placeholder: '예: 아침 스터디', 'aria-label': '그룹 이름', onInput: (e) => { val = e.target.value; } });
      return [
        h('p', { class: 'sheet-p' }, '만든 사람이 관리자가 돼요. 최대 20명까지 초대할 수 있어요.'),
        input,
        UI.btn('만들기', { tone: 'brand', size: 'l', onClick: () => {
          if (!val.trim()) { M.shake(input); input.focus(); return; }
          close(() => {
            const g = { id: S.uid('g'), name: val.trim(), tone: 'sky', role: 'admin', myShare: false, members: [] };
            st().groups.push(g); S.save(); toast('그룹을 만들었어요'); go('group', { id: g.id }, 'push');
          });
        } }),
      ];
    }, { ic: 'group', focus: 'input' });
  }

  function joinInvite(skip) {
    const s = st(); const inv = s.invite; if (!inv) return;
    const names = ['하준', '소윤', '이안', '다은', '재민', '유나'];
    const g = { id: S.uid('g'), name: inv.group, tone: 'sky', role: 'member', myShare: false, myName: ui.join.name.trim() || null,
      members: names.slice(0, inv.members - 1).map((n, i) => ({ id: S.uid('m'), name: n, share: i % 2 === 0, consentDismiss: i === 0, consentSnooze: false })) };
    s.groups.push(g);
    const picked = skip ? [] : ui.join.picked;
    for (const a of inv.alarms) s.alarms.push({ id: S.uid('a'), kind: 'group', groupId: g.id, h: a.h, m: a.m, days: a.days.slice(), label: a.label, on: true, joined: picked.includes(a.id), snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowDismiss: false, allowSnooze: false, sync: 'synced' });
    s.invite = null; S.save();
    ui.stack = [{ screen: 'groups', params: {} }];
    feedback({ tone: 'mint', title: '가입했어요!', body: picked.length ? picked.length + '개 알람에 참여해요. 이 기기에 예약했어요.' : '모든 알람이 꺼진 채로 가입했어요. 그룹 화면에서 골라요.',
      cta: '그룹 보기', onDone: () => { ui.screen = 'group'; ui.params = { id: g.id }; syncHash(); render('push'); } });
  }

  /* ───────────── 준비 상태 · 시험 울림 ───────────── */
  function readiness() {
    const s = st();
    const items = [['정확한 알람', 'ok', '정해진 시각에 깨우려면 필요해요'], ['알림', s.notif === 'granted' ? 'ok' : 'warn', '울림 화면을 띄우려면 필요해요'], ['전체 화면 알림', 'ok', '잠금 화면 위에 울림을 띄워요'],
      ['알람 음량', 'ok', '지금 70%'], ['배터리 최적화 예외', s.battery === 'warn' ? 'warn' : 'ok', '일부 제조사는 예약을 늦출 수 있어요']];
    openSheet('울림 준비 상태', (close) => [
      h('ul', { class: 'rows readiness' }, items.map(([l, v, why]) => h('li', { class: 'crow' },
        h('span', { class: ['htile', v === 'ok' ? 'htile-mint' : 'htile-sun'] }, icon(v === 'ok' ? 'check' : 'warn', 20)),
        h('span', { class: 'hrow-n' }, h('b', null, l), h('span', null, why)),
        v === 'ok' ? h('span', { class: 'ok-l' }, '정상') : UI.btn('해결', { tone: 'sun', size: 's', full: false, onClick: () => close(() => fixIssue(l)) })))),
      UI.btn('1분 시험 울림', { tone: 'sky', size: 'l', ic: 'bell', onClick: () => close(() => testRing()) }),
    ], { ic: 'shield' });
  }

  function fixIssue(label) {
    if (label === '알림') { systemDialog((ok) => { st().notif = ok ? 'granted' : 'denied'; S.save(); rerender(); toast(ok ? '알림을 허용했어요' : '알림이 꺼져 있어요. 울림 화면이 늦을 수 있어요'); }); return; }
    st().battery = 'ok'; S.save(); rerender(); toast('배터리 설정에서 예외로 바꿨어요(시안)');
  }

  function testRing() {
    toast('시험 울림 예약 · 시안에서는 3초 뒤에 울려요');
    setTimeout(() => { if (ui.view !== 'app') { ui.view = 'app'; buildViewer(); } startRing(null, { test: true }); }, 3000);
  }

  function testResult(heard) {
    S.addHistory({ alarmId: null, label: '1분 시험 울림', type: 'test', scope: 'self', heard }); S.save();
    if (heard) feedback({ tone: 'mint', title: '좋아요! 이 기기에서 잘 울려요', body: '시험 성공으로 기록했어요.', onDone: () => go('today', {}, 'tab') });
    else feedback({ tone: 'sun', ic: 'warn', title: '준비 상태를 확인해 볼까요?', body: '음량·방해 금지·배터리 설정이 울림을 막을 수 있어요.', cta: '준비 상태 보기', onDone: () => { go('today', {}, 'tab'); setTimeout(readiness, 350); } });
  }

  /* ───────────── 울림 ───────────── */
  function simulateRing() {
    const nx = S.nextActive();
    const id = nx ? nx.alarm.id : (st().alarms[0] || {}).id;
    if (!id) { testRing(); return; }
    startRing(id);
  }

  function startRing(alarmId, opts = {}) {
    const a = alarmId ? st().alarms.find((x) => x.id === alarmId) : null;
    st().ringing = { alarmId: a ? a.id : null, snoozeUsed: a ? (a.snoozeUsed || 0) : 0, test: !!opts.test, startedAt: Date.now() };
    S.save();
    closeAllSheets();
    go('ring', {}, 'ring');
    startRingTimer();
  }

  function closeAllSheets() { [...sheetStack].forEach((x) => x.close()); }

  function startRingTimer() {
    stopRingTimer();
    ringTimer = setInterval(() => {
      const r = st().ringing; if (!r || ui.screen !== 'ring') { stopRingTimer(); return; }
      const left = Math.max(0, 600 - Math.floor((Date.now() - r.startedAt) / 1000));
      const c = els.host.querySelector('.ring-count');
      if (c) c.textContent = String(Math.floor(left / 60)).padStart(2, '0') + ':' + String(left % 60).padStart(2, '0');
      const f = els.host.querySelector('.ring-auto .pg-fill');
      if (f) { f.style.width = (left / 600 * 100) + '%'; f.parentElement.setAttribute('aria-valuenow', String(left)); }
      if (left <= 0) act('timeout');
    }, 1000);
  }
  function stopRingTimer() { if (ringTimer) { clearInterval(ringTimer); ringTimer = null; } }

  function act(type) {
    const s = st(); const r = s.ringing; if (!r) return;
    const a = r.alarmId ? s.alarms.find((x) => x.id === r.alarmId) : null;
    stopRingTimer();
    if (r.test) {
      s.ringing = null; S.save();
      go('testDone', {}, 'push');
      return;
    }
    const now = new Date(); const at = S.fmtTime(now.getHours(), now.getMinutes());
    const g = a ? S.groupOf(a) : null;
    const round = g && s.round[g.id] && s.round[g.id].alarmId === a.id ? s.round[g.id] : null;
    if (type === 'snooze') {
      const sScope = a.kind === 'group' && a.snoozeScope === 'group' && a.allowSnooze ? 'group' : 'self';
      a.snoozeUsed = (a.snoozeUsed || 0) + 1;
      a.snoozedUntil = Date.now() + a.snoozeMin * 60000;
      S.addHistory({ alarmId: a.id, label: a.label, type: 'snooze', scope: sScope });
      if (round) round.me = 'snooze';
      s.ringing = null; S.save();
      go('today', {}, 'tab');
      feedback({ tone: 'sun', ic: 'snooze', title: a.snoozeMin + '분 뒤에 다시 울려요', body: '남은 스누즈 ' + (3 - a.snoozeUsed) + '회 · 범위 ' + (sScope === 'group' ? '그룹 전체(지금 울리는 동의 멤버만, 최대 2회)' : '내 기기만'), cta: '확인' });
      return;
    }
    if (type === 'timeout') {
      S.addHistory({ alarmId: a ? a.id : null, label: a ? a.label : '알람', type: 'timeout', scope: 'self' });
      if (a) { a.snoozedUntil = null; a.snoozeUsed = 0; }
      if (round) round.me = 'timeout';
      s.ringing = null; S.save();
      go('today', {}, 'tab'); toast('10분 동안 응답이 없어 자동으로 멈췄어요');
      return;
    }
    const scope = type === 'dismiss-device' ? 'device' : (a && a.kind === 'group' && a.dismissScope === 'group' && a.allowDismiss ? 'group' : 'self');
    const snoozes = a ? (a.snoozeUsed || 0) : 0;
    S.addHistory({ alarmId: a ? a.id : null, label: a ? a.label : '알람', type: 'dismiss', scope });
    if (a) { a.snoozedUntil = null; a.snoozeUsed = 0; }
    if (round) round.me = 'dismiss';
    s.ringing = null; S.save();
    ui.celebrated = false;
    ui.sendState = scope === 'group' ? 'sending' : null;
    if (scope === 'group' && a) {
      a.remotePending = true;
      const finish = () => {
        if (ui.offline) { setTimeout(finish, 1500); return; }
        ui.sendState = 'sent'; a.remotePending = false;
        if (round) for (const m of g.members) if (m.share && m.consentDismiss && (round[m.id] || 'pending') === 'pending') round[m.id] = 'groupApplied';
        S.save();
        if (ui.screen === 'done' && !sheetStack.length) rerender();
      };
      setTimeout(finish, 1800);
    }
    go('done', { at, snoozes, scope, groupId: g ? g.id : null }, 'cele');
  }

  function demoDone() {
    const id = firstGroupAlarm();
    if (!id) { go('today', {}, 'tab'); return; }
    st().ringing = { alarmId: id, snoozeUsed: 1, test: false, startedAt: Date.now() };
    const a = st().alarms.find((x) => x.id === id); a.snoozeUsed = 1;
    act('dismiss');
  }

  /* ───────────── 테마 · 해시 ───────────── */
  function setTheme(t) { ui.theme = t; document.documentElement.dataset.theme = t; syncHash(); }
  function syncHash() {
    const p = new URLSearchParams();
    p.set('screen', ui.view === 'web' ? 'web' : ui.screen);
    if (ui.params && ui.params.id) p.set('id', ui.params.id);
    if (ui.params && ui.params.step != null) p.set('step', ui.params.step);
    if (ui.theme === 'dark') p.set('theme', 'dark');
    history.replaceState(null, '', '#' + p.toString());
  }
  function resetUi() {
    Object.assign(ui, { screen: 'today', params: {}, stack: [], ob: freshOb(), draft: null, pathSel: null, histFilter: 'all', join: { name: '', picked: [] }, sendState: null });
  }

  function boot() {
    M.installCssVars();
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('reset')) S.reset(p.get('reset') === 'first' ? 'first' : 'demo');
    if (p.get('reduce') === '1') M.setForcedReduce(true); else M.setForcedReduce(false);
    if (p.get('offline') === '1') ui.offline = true;
    ui.theme = p.get('theme') === 'dark' ? 'dark' : 'light';
    document.documentElement.dataset.theme = ui.theme;
    const screen = p.get('screen') || (st().firstRun ? 'onboard' : 'today');
    ui.view = screen === 'web' ? 'web' : 'app';
    buildViewer();
    if (ui.view === 'web') { syncHash(); render('none'); return; }
    if (st().ringing && screen !== 'ring') st().ringing = null;
    if (screen === 'ring') { const id = p.get('id'); if (id) startRing(id); else simulateRing(); return; }
    if (screen === 'done') { demoDone(); return; }
    if (screen === 'edit') { editAlarm(p.get('id') || null); return; }
    if (screen === 'onboard') { ui.ob = Object.assign(freshOb(), { picked: +p.get('step') > 0 }); }
    if (screen === 'invite' && +p.get('step') === 2) ui.join = { name: '지우', picked: [] };
    ui.screen = SCR[screen] ? screen : 'today';
    ui.params = { id: p.get('id') || (screen === 'group' || screen === 'invite-send' ? (st().groups[0] || {}).id : undefined), step: p.get('step') != null ? +p.get('step') : undefined };
    if (ui.screen === 'invite' && ui.params.step == null) ui.params.step = 1;
    syncHash();
    render('none');
  }

  window.LA.app = {
    ui, go, back, rerender, openSheet, feedback, toast, systemDialog, ageGate, signOut, editAlarm, saveDraft, deleteAlarm, toggleAlarm, consent,
    setShare, leaveGroup, createGroup, joinInvite, readiness, fixIssue, testRing, testResult, startRing, act,
  };
  window.LA.web = window.LA.web || { render: () => h('p', null, '웹') };
  document.addEventListener('DOMContentLoaded', boot);
})();
