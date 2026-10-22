/* app.js — 뷰어·라우터·시트/대화상자/토스트·울림 시뮬레이션·시간 흐름(지금 선).
   모션 번호(M1~M7)는 README “모션 스펙” 표와 같다. */
(function () {
  'use strict';
  const LA = window.LA;
  const { h, icon, $, $$, sw, seg, avatar } = LA;
  const V = LA.V;
  const html = document.documentElement;

  const U = (LA.U = {
    route: { screen: 'today', params: {} }, stack: [], theme: 'light', offline: false, locked: false, multi: false,
    day: LA.TODAY.wd, ring: null, layers: [], scale: 1, draft: null, hFilter: 'all', laneAid: null,
  });
  const TABS = new Set(['today', 'together', 'history', 'group']);
  const NO_DOCK = new Set(['edit', 'welcome', 'join', 'web']);

  /* ───────── 뷰어 ───────── */
  let phone, stage, notesEl, webEl = null;
  const SCREENS = [['welcome', '01 첫 시작'], ['today', '02 오늘 · 하루 타임라인'], ['quick', '03 빠른 추가 시트'], ['edit', '04 알람 편집(그룹)'], ['ring', '05 울림'],
    ['together', '06 함께'], ['group', '07 그룹 상세 · 멤버 레인'], ['invite', '08 초대 링크'], ['join', '09 초대 미리보기 → 참여'], ['history', '10 기록'], ['web', '11 웹 관리']];
  const M = (id) => 'https://mobbin.com/screens/' + id;
  const F = (id) => 'https://mobbin.com/flows/' + id;
  const NOTES = {
    welcome: ['첫 시작', ['Structured 온보딩의 ‘강조색 한 단어’ 헤드라인과 하늘 그래픽을 빌렸다. 화면 위 미리보기 타임라인이 앱의 정체성(하루 흐름 위 알약)을 첫 화면에서 보여준다.', '‘바로 알람 만들기’(로그인·연령 없음)가 1순위. 계정·그룹은 16+ 확인 → Google(모사).'],
      [['온보딩 플로우(기상 시각 휠·강조 단어)', F('88def011-f342-45ad-9597-764a72338f2d')], ['플랜 완성 화면', M('2ccea049-12ce-490a-a0a0-3b9ad0ae5ed7')]]],
    today: ['오늘 · 하루 타임라인', ['큰 날짜 + 강조색 요일, 주간 스트립의 날짜별 알약 점, 둥근 하루 시트 위 세로 척추와 알약 — Structured 타임라인 구조.', '색 = 의미: 주황 개인, 보라 그룹, 청록 줄무늬 스누즈 구간, 분홍 지금 선. 꺼짐·참여 안 함은 점선 유령 알약.', '빈 시간 행: “다음 울림까지 25분”, “빈 시간 · 6시간” — 일정 사이 여백을 정보로.', '지금 선은 실제 시간으로 흐른다(스누즈·울림 중 ×20). 하늘 헤더의 해 위치도 시각을 따른다.', '오른쪽 링 토글 = 개인은 켜기, 그룹은 내 참여. 행을 누르면 편집.'],
      [['타임라인(에너지 링·빈 시간 문구)', M('574482d9-3640-4553-805e-944f11f27428')], ['진행 중 작업·지금 시각', M('bacda7ff-814b-4309-9f7c-a3418bc0097f')], ['겹침 경고·긴 캡슐', M('f87538a4-bf7c-46ac-80ed-061e9ee855a5')], ['보라 알약(모임)·반복 아이콘', M('5e644756-2f41-4b88-90c2-2c4aab56667b')], ['완료 체크', F('b6543471-5ecb-4ebe-8e81-ae715b973cee')], ['다크 타임라인', M('d60591fd-4c5e-4976-8a77-65c96a0e7876')]]],
    quick: ['빠른 추가 시트', ['떠 있는 + 버튼이 시트로 펼쳐진다(M4). 이름 · 큰 시간 휠(가운데 알약 강조) · 반복 · 종류만.', '빈 시간 행의 “+ 06:15에 알람”은 그 시각으로 미리 채운다.', '‘자세히’는 같은 초안으로 전체 편집을 연다.'],
      [['작업 만들기 플로우', F('36669951-b8b6-4542-a555-85edbde06cd9')], ['온보딩 시간 휠', F('88def011-f342-45ad-9597-764a72338f2d')]]],
    edit: ['알람 편집', ['Structured 작업 상세처럼 종류 색으로 칠한 머리 + 점선 척추를 관통하는 큰 알약, 아래는 둥근 묶음 행.', '그룹이면 ‘함께 울림 규칙’: 해제/스누즈 범위 분리(기본 내 기기만), 수신 허용 2종(기본 꺼짐, 켤 때 위험 시트, 끄면 즉시 철회).', 'Member는 일정 잠금, 내 설정(참여·범위·소리)만.', '아이콘 고르기는 ‘제안’ — 색은 종류를 뜻하므로 고를 수 없다.'],
      [['작업 상세(색 머리·행 묶음)', F('3baa2e09-2514-44ec-9424-e069d289e494')], ['색·아이콘 바꾸기', F('cc2904d9-4b47-4e41-985e-88c79fd08493')], ['알림·소리 시트', F('faff7875-3f6e-4146-8d10-3f6cfb7b69a2')]]],
    ring: ['울림', ['Structured 포커스 화면의 ‘색 머리 + 초대형 숫자 + 큰 알약 버튼 2개’를 울림에 적용. 알약에서 화면이 피어난다(M2).', '해제(큰 밝은 알약)와 스누즈(테두리 알약)를 크기·모양으로 분리하고 각각 아래에 현재 범위.', '항상 ‘이 기기만 해제’. 남은 스누즈 점, 10분 자동 종료 진행선. 잠금 화면이면 ‘알람’만.', '닫히면 화면이 알약으로 접히고(M3) 해제는 체크, 스누즈는 캡슐이 늘어난다.'],
      [['포커스 화면(남은 시간)', F('c066e250-e74d-40ba-a63f-5816a663d348')], ['작업 상세 → 포커스', M('a42cf935-fb6c-4316-9511-b667181f68c4')]]],
    together: ['함께', ['보라 띠 머리 + 세로 레인 무늬(주간 레인 보기에서 착안).', '그룹 카드: 아바타, 오늘 알람이 놓인 가로 리본(작은 알약), 참여 n/m.', '받은 초대는 점선 카드. 비로그인은 16+ 안내.'],
      [['주간 보기(날짜별 세로 레인)', M('e4f1982d-084a-4bdb-8553-e2729644a4eb')], ['주간 보기 + 떠 있는 카드', M('297aa3fc-85b4-4fc6-b9c2-8ba935f089e5')], ['위젯(알약 목록)', M('e914a470-e0f3-47da-baf8-3fe508898d7e')]]],
    group: ['그룹 상세 · 멤버 레인', ['Structured 주간 보기의 ‘날짜별 세로 레인’을 ‘멤버별 레인’으로 바꿨다. 같은 회차를 나란히 보여준다.', '순서는 가입 순 고정. 가장 빠른 사람 강조·순위·기록 비교 없음. 응답 공개를 켠 멤버만 상태, 비공개는 자물쇠 + ‘비공개’.', '내 레인은 나에게만 실제 상태(공개를 껐으면 ‘나만 보여요’).', '레인 알약: 울림 · 청록 줄무늬 = 스누즈 구간 · 체크 = 해제 · 신호 = 그룹 명령 적용.'],
      [['주간 레인', M('e4f1982d-084a-4bdb-8553-e2729644a4eb')], ['레인 + 알람 아이콘 줄', M('8c2a6cb1-5012-4d5d-aa2a-aca8b1ad411f')], ['보완: Outlook 일간 보기', M('d10a3019-67fa-408a-a175-ca69857ee3f6')]]],
    invite: ['초대 링크', ['그룹 색 미리보기 카드 + 링크 복사 + 일반 공유. 7일 만료·20명·링크만으로 가입되지 않음.'], [['플랜 카드 미리보기', M('2ccea049-12ce-490a-a0a0-3b9ad0ae5ed7')]]],
    join: ['초대 미리보기 → 참여 선택', ['가입 전: 그룹·초대자·멤버 수·알람 리본·공유되는 정보·표시 이름.', '가입 후: 모든 알람 꺼짐에서 링 토글로 원하는 것만 켠다.'], [['온보딩 단계(진행 막대·건너뛰기)', F('88def011-f342-45ad-9597-764a72338f2d')]]],
    history: ['기록', ['타임라인과 같은 척추·알약 문법으로 날짜별 기록. 결과 아이콘(체크·Zz·시계·신호)과 칩.', '해제/스누즈/자동 종료(미응답)/결과 미확인/그룹 명령 적용/시험 울림, 출처(이 기기/계정).', '‘해제는 기상 증명이 아니에요’ 고정 문구.'],
      [['완료 표시 타임라인', M('79c1499b-7d1f-443c-89ef-55791669fbbc')], ['위젯 목록', M('e914a470-e0f3-47da-baf8-3fe508898d7e')]]],
    web: ['웹 관리', ['Structured에는 웹 화면이 없어(맥 앱만) 웹 캘린더(Amie·Motion·Todoist 웹)의 주간 레인을 보완 근거로 썼다.', '상단 고정 배너 “이 브라우저는 알람을 울리지 않아요”. 해제·스누즈 버튼 0개.', '주간 레인에서 알약을 누르면 오른쪽 패널에서 일정·참여 편집 → 저장 → Android 적용 대기 → 적용됨.'],
      [['보완: Amie 웹 주간', M('ff9b0ff4-cdf3-465c-9959-eba67c46fa3f')], ['보완: Motion 웹', M('28001df3-b3ba-4ed4-854c-cea779f7ec2f')], ['보완: Todoist 웹 캘린더', M('b26332e4-546b-495c-80ca-5dbf6ec9a95b')]]],
  };

  function buildViewer() {
    const root = $('#viewer');
    const tb = (id, label, on, fn) => h('button', { type: 'button', id, 'aria-pressed': String(!!on), onclick: fn }, label);
    const bar = h('div', { class: 'vbar', role: 'toolbar', 'aria-label': '시안 도구' },
      h('span', { class: 'vbrand' }, LA.logo(26), 'let’s alarm', h('small', null, ' · Structured 패턴 시안')),
      h('label', { class: 'sr', for: 'v-screen' }, '화면'),
      h('select', { id: 'v-screen', onchange: (e) => jump(e.target.value) }, SCREENS.map(([v, t]) => h('option', { value: v }, t))),
      tb('v-theme', '다크', U.theme === 'dark', () => LA.setTheme(U.theme === 'dark' ? 'light' : 'dark')),
      tb('v-off', '오프라인', U.offline, () => LA.setOffline(!U.offline)),
      tb('v-lock', '잠금 화면', U.locked, () => { U.locked = !U.locked; syncBar(); refreshRing(); }),
      tb('v-multi', '동시 울림', U.multi, () => { U.multi = !U.multi; syncBar(); refreshRing(); }),
      tb('v-motion', '모션 축소', html.dataset.motion === 'reduce', () => { if (html.dataset.motion === 'reduce') delete html.dataset.motion; else html.dataset.motion = 'reduce'; syncBar(); writeHash(); }),
      h('button', { type: 'button', class: 'primary', id: 'v-ring', onclick: () => LA.simulate() }, '울림 시뮬레이션'),
      h('button', { type: 'button', id: 'v-demo', onclick: () => resetTo('demo') }, '데모 데이터'),
      h('button', { type: 'button', id: 'v-first', onclick: () => resetTo('first') }, '첫 실행부터'),
      h('span', { class: 'vclock', id: 'v-clock', 'aria-live': 'off' }));
    phone = h('div', { class: 'phone', id: 'phone' },
      h('div', { class: 'statusbar', 'aria-hidden': 'true' }, h('span', { class: 'sb-time', id: 'sb-time' }, '06:05'), h('span', { class: 'sb-icons' }, icon('wifiOff', 14, 'sb-off'), h('span', { class: 'sb-bat' }))),
      h('div', { class: 'screen-host' }),
      h('div', { class: 'toast-host', 'aria-live': 'polite', 'aria-atomic': 'true' }));
    stage = h('div', { class: 'stage' }, h('div', { class: 'frame-fit', id: 'fit' }, h('div', { class: 'phone-shell' }, phone)));
    notesEl = h('aside', { class: 'notes', 'aria-label': '디자인 노트' });
    root.append(bar, h('main', { class: 'vmain' }, stage, notesEl));
    window.addEventListener('resize', fit);
  }
  function syncBar() {
    const set = (id, v) => { const b = $('#' + id); if (b) b.setAttribute('aria-pressed', String(!!v)); };
    set('v-theme', U.theme === 'dark'); set('v-off', U.offline); set('v-lock', U.locked); set('v-multi', U.multi); set('v-motion', html.dataset.motion === 'reduce');
    phone.classList.toggle('is-offline', U.offline);
  }
  function fit() {
    const f = $('#fit'); if (!f) return;
    const web = U.route.screen === 'web';
    const avail = stage.clientWidth || 900;
    const s = web ? Math.min(1, avail / 1240) : Math.min(1, (window.innerHeight - 92) / 935);
    U.scale = html.classList.contains('bare') ? 1 : Math.max(0.5, s);
    f.style.transform = U.scale < 1 ? 'scale(' + U.scale + ')' : '';
    f.style.marginBottom = U.scale < 1 ? -(f.offsetHeight * (1 - U.scale)) + 'px' : '';
  }
  function noteKey() { return U.ring ? 'ring' : U.layers.some((l) => l.key === 'quick') ? 'quick' : U.layers.some((l) => l.key === 'invite') ? 'invite' : U.route.screen; }
  function renderNotes() {
    const k = noteKey(), n = NOTES[k] || NOTES.today;
    notesEl.replaceChildren(h('h2', null, n[0]), h('ul', null, n[1].map((t) => h('li', null, t))),
      h('h3', null, '근거 Mobbin(정지 이미지 · 링크만)'), h('ul', null, n[2].map(([t, u]) => h('li', null, h('a', { href: u, target: '_blank', rel: 'noopener noreferrer' }, t)))),
      h('h3', null, '정책 고정'), h('ul', null, h('li', null, '오늘/함께/기록 3탭 · 로그인 없는 로컬 알람 · 16+ 확인 + Google'), h('li', null, '참여·응답 공개·원격 허용 기본 꺼짐 · 해제/스누즈 범위 분리'), h('li', null, '해제는 기상 증명이 아님 · 웹은 울리지 않음 · 순위·경쟁 연출 없음')),
      h('h3', null, '시연'), h('p', null, '시계는 10/20(화) 06:05에서 실제 시간으로 흐르고, 울림·스누즈 중에는 ×20(스누즈 5분 = 15초, 자동 종료 10분 = 30초).'));
    const sel = $('#v-screen'); if (sel) sel.value = SCREENS.some(([v]) => v === k) ? k : U.route.screen;
  }
  function writeHash() {
    const p = new URLSearchParams();
    p.set('screen', noteKey());
    if (U.route.params.id) p.set('id', U.route.params.id);
    if (U.theme !== 'light') p.set('theme', U.theme);
    if (U.offline) p.set('offline', '1');
    if (U.locked) p.set('lock', '1');
    if (html.dataset.motion === 'reduce') p.set('motion', 'reduce');
    if (html.classList.contains('bare')) p.set('bare', '1');
    history.replaceState(null, '', '#' + p.toString());
  }
  function resetTo(kind) {
    closeAll(); closeRing(true);
    LA.reset(kind);
    LA.setClock(6 * 60 + 5); LA.setSpeed(1);
    Object.assign(U, { stack: [], day: LA.TODAY.wd, draft: null, laneAid: null, hFilter: 'all', joinPick: null });
    U.route = { screen: kind === 'first' ? 'welcome' : 'today', params: {} };
    LA.render(); focusTitle();
  }
  function jump(v) {
    closeAll();
    if (v === 'ring') { if (!TABS.has(U.route.screen)) { U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); } LA.simulate(); return; }
    if (U.ring) closeRing(true);
    if (v === 'quick') { U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); LA.quickAdd(null, $('#fab', phone)); return; }
    if (v === 'edit') { U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); const a = LA.S.alarms.find((x) => x.id === 'g-run') || LA.S.alarms[0]; if (a) LA.openEdit(a.id); else LA.quickAdd(); return; }
    if (v === 'invite') { const g = LA.S.groups[0]; if (!g) { LA.toast('그룹이 없어요 — 데모 데이터에서 볼 수 있어요'); return; } U.stack = [{ screen: 'together', params: {} }]; U.route = { screen: 'group', params: { id: g.id } }; LA.render(); LA.inviteSheet(g.id); return; }
    if (v === 'group' && !LA.S.groups.length) { LA.toast('그룹이 없어요 — 데모 데이터에서 볼 수 있어요'); return; }
    const params = v === 'group' ? { id: LA.S.groups[0].id } : v === 'join' ? { inv: 'inv1', step: 1 } : {};
    U.stack = v === 'group' || v === 'join' ? [{ screen: 'together', params: {} }] : [];
    U.route = { screen: v, params };
    LA.render(); focusTitle();
  }
  LA.setTheme = function (t) { U.theme = t; html.dataset.theme = t; syncBar(); LA.render(); refreshRing(); };
  LA.setOffline = function (v) {
    U.offline = v; syncBar();
    if (!v) {
      let n = 0;
      LA.S.alarms.forEach((a) => { if (a.syncPending) { a.syncPending = false; n++; } if (a.remoteUnconfirmed) { a.remoteUnconfirmed = false; n++; } });
      LA.commit();
      if (U.pendingGroup) { const pg = U.pendingGroup; U.pendingGroup = null; deliver(pg.aid, pg.kind, pg.at); }
      LA.toast(n ? '다시 연결됐어요 · ' + n + '건 동기화' : '다시 연결됐어요');
    } else LA.toast('오프라인 — 이 기기 알람은 그대로 울려요');
    LA.render(); refreshRing();
  };

  /* ───────── 렌더 ───────── */
  let lastKey = '';
  LA.render = function () {
    const r = U.route, web = r.screen === 'web';
    phone.parentNode.style.display = web ? 'none' : '';
    if (web) {
      const nw = V.web();
      if (webEl) webEl.replaceWith(nw); else $('#fit').appendChild(nw);
      webEl = nw;
    } else if (webEl) { webEl.remove(); webEl = null; }
    if (!web) {
      const ae = document.activeElement, fid = ae && ae.id && phone.contains(ae) && !ae.closest('.layer') ? ae.id : null;
      const host = $('.screen-host', phone);
      const key = r.screen + JSON.stringify(r.params) + (r.screen === 'today' ? U.day : '');
      const old = $('.scroll', host), top = old && key === lastKey ? old.scrollTop : 0;
      const view = (V[r.screen] || V.today)(r.params || {});
      host.replaceChildren(view);
      const sc = $('.scroll', view); if (sc && top) sc.scrollTop = top;
      if (sc) { const upd = () => phone.classList.toggle('scrolled', sc.scrollTop > 24); sc.addEventListener('scroll', upd, { passive: true }); upd(); } else phone.classList.remove('scrolled');
      if (r.screen === 'edit' && U.draft) phone.style.setProperty('--hd-c', U.draft.kind === 'group' ? '#4A2FDB' : '#B23614');
      U.animLanes = false;
      lastKey = key;
      $$('.dock, .snzbar', phone).forEach((n) => n.remove());
      const th = $('.toast-host', phone);
      if (!NO_DOCK.has(r.screen)) {
        phone.insertBefore(V.tabbar(r.screen === 'group' ? 'together' : r.screen), th);
        const sb = V.snzBar(); if (sb) phone.insertBefore(sb, th);
      }
      phone.dataset.screen = r.screen;
      if (fid && document.getElementById(fid)) document.getElementById(fid).focus({ preventScroll: true });
      requestAnimationFrame(() => { LA.placeNow(); tick(true); });
    }
    html.classList.toggle('is-web', web);
    $('.vmain').classList.toggle('wide', web);
    renderNotes(); writeHash(); fit();
  };
  function focusTitle() { const t = $('.scr-title', phone); if (t) t.focus({ preventScroll: true }); }
  LA.focusTitle = focusTitle;

  /* M5 화면 전환 */
  LA.go = function (screen, params = {}, mode = 'push', fromEl) {
    closeAll();
    if (mode === 'tab') {
      if (U.route.screen === screen && !U.stack.length) { const sc = $('.scroll', phone); if (sc) sc.scrollTo({ top: 0, behavior: LA.reduced() ? 'auto' : 'smooth' }); return; }
      U.stack = [];
      if (screen === 'today') U.day = LA.TODAY.wd;
    } else if (mode === 'push') U.stack.push(U.route);
    if (fromEl && screen === 'group') fromEl.style.viewTransitionName = 'grp-' + params.id;
    if (screen === 'group') U.animLanes = true;
    U.route = { screen, params };
    LA.vt(mode === 'tab' ? 'tab' : mode, () => LA.render(), () => $('.view', phone)).then(focusTitle);
    if (!LA.hasVT || LA.reduced()) focusTitle();
  };
  LA.back = function () {
    closeAll();
    const from = U.route;
    U.route = U.stack.pop() || { screen: 'today', params: {} };
    if (from.screen === 'group') U.vtGroup = from.params.id;
    LA.vt('pop', () => { LA.render(); const c = U.vtGroup && $('#gc-' + U.vtGroup, phone); if (c) c.style.viewTransitionName = 'grp-' + U.vtGroup; }, () => $('.view', phone))
      .then(() => { const c = U.vtGroup && $('#gc-' + U.vtGroup, phone); if (c) c.style.viewTransitionName = ''; U.vtGroup = null; focusTitle(); });
    if (!LA.hasVT || LA.reduced()) focusTitle();
  };

  /* M6 주간 날짜 바꾸기 */
  LA.pickDay = function (wd, keepFocus) {
    if (wd === U.day) return;
    const dir = wd > U.day ? 'day-next' : 'day-prev';
    U.day = wd;
    LA.vt(dir, () => LA.render(), () => $('#daysheet', phone)).then(() => { if (keepFocus) { const b = $('#wk-' + wd, phone); if (b) b.focus(); } });
    if (keepFocus) { const b = $('#wk-' + wd, phone); if (b) b.focus(); }
  };

  /* ───────── 지금 선(M1) ───────── */
  LA.placeNow = function (instant) {
    const wrap = $('#tl-wrap', phone), nl = $('#nowline', phone);
    if (!wrap || !nl) return;
    const now = LA.now(), sc = U.scale || 1, wr = wrap.getBoundingClientRect();
    if (!wr.height) return;
    const pts = [];
    $$('.tl-row', wrap).forEach((row) => {
      if (row.classList.contains('tl-gap')) return;
      const p = $('.pill, .edge-dot', row); if (!p) return;
      const r = p.getBoundingClientRect();
      const top = (r.top - wr.top) / sc, bot = (r.bottom - wr.top) / sc, half = Math.min(26, (bot - top) / 2);
      const s = +row.dataset.s, e = +row.dataset.e;
      pts.push([s, top + half]);
      if (e > s) pts.push([e, bot - half]);
    });
    pts.sort((a, b) => a[0] - b[0] || a[1] - b[1]);
    let y = pts.length ? pts[0][1] : 0;
    for (let i = 0; i < pts.length - 1; i++) {
      const [t0, y0] = pts[i], [t1, y1] = pts[i + 1];
      if (now >= t0 && now <= t1) { y = t1 === t0 ? y1 : y0 + (y1 - y0) * ((now - t0) / (t1 - t0)); break; }
      if (now > t1) y = y1;
    }
    nl.style.transform = 'translateY(' + y.toFixed(1) + 'px)';
    nl.classList.add('ready');
    const t = $('#now-t', phone); if (t) t.textContent = LA.m2hm(now);
  };

  /* ───────── 시트·대화상자·토스트 ───────── */
  function focusables(root) { return $$('button:not(:disabled), input:not(:disabled), select, a[href], [tabindex="0"]', root).filter((e) => e.offsetParent !== null); }
  function trapRoot() { if (U.layers.length) return U.layers[U.layers.length - 1].panel; if (U.ring && U.ring.phase === 'ringing') return $('#ring', phone); return null; }
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Tab') {
      const t = trapRoot(); if (!t) return;
      const f = focusables(t); if (!f.length) return;
      const i = f.indexOf(document.activeElement);
      if (e.shiftKey && i <= 0) { e.preventDefault(); f[f.length - 1].focus(); } else if (!e.shiftKey && (i === f.length - 1 || i === -1)) { e.preventDefault(); f[0].focus(); }
    } else if (e.key === 'Escape' && U.layers.length) { U.layers[U.layers.length - 1].close(); e.preventDefault(); }
  });

  /** 바텀 시트. opts.from(요소)가 있으면 그 자리에서 원형으로 펼쳐진다(M4) */
  LA.sheet = function (build, opts = {}) {
    const layer = h('div', { class: 'layer' });
    const scrim = h('button', { type: 'button', class: 'scrim', tabindex: '-1', 'aria-label': '닫기' });
    const sheet = h('div', { class: 'sheet' + (opts.cls ? ' ' + opts.cls : ''), role: 'dialog', 'aria-modal': 'true', 'aria-label': opts.label || '시트' });
    const grab = h('button', { type: 'button', class: 'grab-btn', 'aria-label': '시트 닫기' }, h('span'));
    const body = h('div', { class: 'sheet-body' });
    sheet.append(grab, body); layer.append(scrim, sheet);
    const prev = opts.returnFocus || document.activeElement;
    let closed = false;
    const ctx = {
      panel: sheet, key: opts.key,
      close(after) {
        if (closed) return; closed = true;
        U.layers = U.layers.filter((x) => x !== ctx);
        LA.anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 180, easing: 'linear', fill: 'forwards' });
        LA.anim(sheet, [{ transform: 'translateY(0)' }, { transform: 'translateY(105%)' }], { duration: 240, easing: 'cubic-bezier(.4,0,1,1)', fill: 'forwards' }).then(() => {
          layer.remove();
          if (prev && prev.isConnected) prev.focus({ preventScroll: true }); else focusTitle();
          if (typeof after === 'function') after();
          if (opts.onClose) opts.onClose();
          renderNotes(); writeHash();
        });
      },
    };
    scrim.addEventListener('click', () => ctx.close());
    body.append(...[].concat(build(ctx)).filter(Boolean));
    phone.appendChild(layer);
    U.layers.push(ctx);
    LA.anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 200, easing: 'linear', fadeOnly: true });
    const from = opts.from && opts.from.isConnected ? opts.from : null;
    if (from) {
      const pr = phone.getBoundingClientRect(), fr = from.getBoundingClientRect(), sr = sheet.getBoundingClientRect(), sc = U.scale || 1;
      const cx = (fr.left + fr.width / 2 - sr.left) / sc, cy = (fr.top + fr.height / 2 - sr.top) / sc, r0 = fr.width / 2 / sc;
      void pr;
      LA.anim(sheet, [{ clipPath: `circle(${r0}px at ${cx}px ${cy}px)`, borderRadius: '50%' }, { clipPath: `circle(${Math.hypot(sr.width, sr.height) / sc}px at ${cx}px ${cy}px)`, borderRadius: '28px 28px 0 0' }],
        { duration: 520, easing: 'cubic-bezier(.3,.9,.2,1)' });
      $$('.sheet-body > *', sheet).forEach((el, i) => LA.anim(el, [{ opacity: 0, transform: 'translateY(16px)' }, { opacity: 1, transform: 'none' }], { duration: 360, delay: 140 + i * 45, easing: 'cubic-bezier(.2,.8,.2,1)', fill: 'backwards' }));
    } else {
      LA.anim(sheet, [{ transform: 'translateY(100%)' }, { transform: 'translateY(0)' }], { spring: 'sheet' });
    }
    // 손잡이 끌어 닫기
    let y0 = null, dy = 0, t0 = 0, moved = false;
    grab.addEventListener('pointerdown', (e) => { y0 = e.clientY; t0 = performance.now(); moved = false; grab.setPointerCapture(e.pointerId); });
    grab.addEventListener('pointermove', (e) => { if (y0 == null) return; dy = Math.max(0, (e.clientY - y0) / U.scale); if (dy > 4) moved = true; sheet.style.transform = 'translateY(' + dy + 'px)'; });
    grab.addEventListener('pointerup', () => {
      if (y0 == null) return;
      const v = dy / Math.max(1, performance.now() - t0); y0 = null;
      if (!moved) { sheet.style.transform = ''; ctx.close(); return; }
      if (dy > 90 || v > 0.6) ctx.close();
      else { LA.anim(sheet, [{ transform: 'translateY(' + dy + 'px)' }, { transform: 'translateY(0)' }], { spring: 'sheet' }); sheet.style.transform = ''; }
      dy = 0;
    });
    const f = opts.focus ? $(opts.focus, sheet) : focusables(body)[0];
    (f || grab).focus({ preventScroll: true });
    renderNotes(); writeHash();
    return ctx;
  };

  LA.dialog = function ({ title, body, ok, cancel = '취소', onOk, onCancel, danger, id = 'dlg', extra }) {
    const layer = h('div', { class: 'layer' });
    const scrim = h('div', { class: 'scrim' });
    const prev = document.activeElement;
    let closed = false;
    const ctx = {
      panel: null,
      close(after) {
        if (closed) return; closed = true;
        U.layers = U.layers.filter((x) => x !== ctx);
        LA.anim(layer, [{ opacity: 1 }, { opacity: 0 }], { duration: 140, easing: 'linear', fill: 'forwards' }).then(() => {
          layer.remove(); if (prev && prev.isConnected) prev.focus({ preventScroll: true }); else focusTitle(); if (typeof after === 'function') after();
        });
      },
    };
    const dlg = h('div', { class: 'dialog', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': id + '-t', 'aria-describedby': id + '-b' },
      h('h2', { id: id + '-t' }, title), h('p', { id: id + '-b' }, body), extra || null,
      h('div', { class: 'dlg-actions' },
        cancel ? h('button', { type: 'button', class: 'btn tonal', id: id + '-no', onclick: () => ctx.close(onCancel) }, cancel) : null,
        h('button', { type: 'button', class: 'btn ' + (danger ? 'danger' : 'primary'), id: id + '-ok', onclick: () => ctx.close(onOk) }, ok)));
    ctx.panel = dlg;
    layer.append(scrim, h('div', { class: 'dialog-wrap' }, dlg));
    phone.appendChild(layer); U.layers.push(ctx);
    LA.anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 160, easing: 'linear', fadeOnly: true });
    LA.anim(dlg, [{ transform: 'scale(.92)', opacity: 0 }, { transform: 'scale(1)', opacity: 1 }], { spring: 'pop', fadeOnly: true });
    $('#' + id + '-ok').focus({ preventScroll: true });
    return ctx;
  };
  function closeAll() { U.layers.slice().forEach((l) => l.close()); }
  LA.closeAll = closeAll;

  let toastTimer = 0;
  LA.toast = function (msg, opts = {}) {
    const host = U.route.screen === 'web' ? $('.w-toast') : $('.toast-host', phone); if (!host) return;
    clearTimeout(toastTimer);
    const t = h('div', { class: 'toast' }, h('span', null, msg), opts.action ? h('button', { type: 'button', class: 'toast-act', onclick: () => { opts.action.fn(); host.replaceChildren(); } }, opts.action.label) : null);
    host.replaceChildren(t);
    LA.anim(t, [{ transform: 'translateY(24px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'pop', fadeOnly: true });
    toastTimer = setTimeout(() => { LA.anim(t, [{ opacity: 1 }, { opacity: 0 }], { duration: 200, fill: 'forwards', fadeOnly: true }).then(() => t.remove()); }, opts.ms || 3200);
  };

  /* ───────── 알람 토글(M7) ───────── */
  LA.toggleAlarm = function (id, v) {
    const a = LA.alarm(id); if (!a) return;
    if (a.kind === 'group') a.joined = v; else a.on = v;
    if (U.offline && (a.kind === 'group' || LA.S.signedIn)) a.syncPending = true;
    LA.commit();
    LA.toast(a.kind === 'group' ? a.name + (v ? ' · 참여를 켰어요 · 이 기기에 예약' : ' · 참여를 껐어요 · 나에게만 적용') : a.name + (v ? ' · 켰어요 · ' + LA.days(a.days) + ' ' + a.hm : ' · 껐어요'));
    setTimeout(() => {
      LA.render();
      $$('[data-pill="' + id + '"]', phone).forEach((p) => LA.anim(p, [{ transform: 'scale(.7)', opacity: 0.5 }, { transform: 'scale(1)', opacity: 1 }], { spring: 'pop' }));
    }, LA.reduced() ? 0 : 260);
  };

  /* ───────── 편집 ───────── */
  const BLANK = (m) => ({ id: 'n-' + LA.uid(), kind: 'personal', name: '', hm: LA.m2hm(m), days: [], on: true, icon: 'sun', snooze: 5, sound: '맑은 종', vib: true });
  LA.openEdit = function (id) {
    closeAll();
    const a = LA.alarm(id); if (!a) return;
    U.draft = JSON.parse(JSON.stringify(a));
    U.stack.push(U.route);
    U.route = { screen: 'edit', params: { id } };
    LA.vt('up', () => LA.render(), () => $('.view', phone)).then(focusTitle);
    if (!LA.hasVT || LA.reduced()) focusTitle();
  };
  LA.editDraft = function (d) {
    U.draft = d; U.stack.push(U.route); U.route = { screen: 'edit', params: { id: d.id } };
    LA.vt('up', () => LA.render(), () => $('.view', phone)).then(focusTitle);
  };
  LA.closeEdit = function () {
    U.draft = null;
    U.route = U.stack.pop() || { screen: 'today', params: {} };
    LA.vt('down', () => LA.render()).then(focusTitle);
    if (!LA.hasVT || LA.reduced()) focusTitle();
  };
  LA.patchEdit = function () {
    const ae = document.activeElement, fid = ae && ae.id;
    const sc = $('.scroll', phone), top = sc ? sc.scrollTop : 0;
    const host = $('.screen-host', phone);
    host.replaceChildren(V.edit());
    const s2 = $('.scroll', phone); if (s2) s2.scrollTop = top;
    if (fid && document.getElementById(fid)) document.getElementById(fid).focus({ preventScroll: true });
  };
  LA.saveEdit = function () {
    const d = U.draft; if (!d) return;
    d.name = (d.name || '').trim() || (d.kind === 'group' ? '그룹 알람' : '알람');
    const ex = LA.alarm(d.id);
    if (U.offline && (d.kind === 'group' || LA.S.signedIn)) d.syncPending = true;
    if (ex) Object.assign(ex, d); else LA.S.alarms.push(d);
    LA.commit();
    const isNew = !ex;
    U.draft = null;
    U.route = U.stack.pop() || { screen: 'today', params: {} };
    if (U.route.screen === 'today' && d.days.length && !d.days.includes(U.day)) U.day = d.days.includes(LA.TODAY.wd) ? LA.TODAY.wd : U.day;
    if (U.route.screen === 'today' && !d.days.length) U.day = LA.TODAY.wd;
    if (!d.days.length) d.days = [LA.hm2m(d.hm) > LA.now() ? LA.TODAY.wd : (LA.TODAY.wd + 1) % 7];
    LA.commit();
    LA.vt('down', () => LA.render()).then(() => { focusTitle(); popIn(d.id); });
    if (!LA.hasVT || LA.reduced()) { focusTitle(); popIn(d.id); }
    const nx = LA.nextThree(d)[0];
    LA.toast((isNew ? '추가했어요' : '저장했어요') + (nx ? ' · 다음 울림 ' + nx.label + ' ' + nx.hm : '') + (d.syncPending ? ' · 동기화 대기' : ''));
  };
  function popIn(id) {
    const row = $('#row-' + id, phone);
    if (!row) return;
    const sc = $('.scroll', phone);
    if (sc) { const r = row.getBoundingClientRect(), s = sc.getBoundingClientRect(); if (r.top < s.top + 80 || r.bottom > s.bottom - 120) sc.scrollTop += (r.top - s.top) / (U.scale || 1) - 240; }
    LA.anim(row, [{ opacity: 0, transform: 'translateX(24px)' }, { opacity: 1, transform: 'none' }], { duration: 420, easing: 'cubic-bezier(.2,.8,.2,1)' });
    const p = $('.pill', row); if (p) LA.anim(p, [{ transform: 'scale(0)' }, { transform: 'scale(1)' }], { spring: 'pop' });
    setTimeout(() => LA.placeNow(), 30);
  }
  LA.confirmDelete = function (id) {
    const a = LA.alarm(id) || U.draft;
    LA.dialog({ title: '‘' + a.name + '’을 삭제할까요?', body: a.kind === 'group' ? '그룹 알람 삭제는 모든 멤버의 앞으로의 회차에 적용돼요. 이미 울리는 회차는 각자 끝내요.' : '이 알람의 앞으로의 울림이 모두 사라져요. 기록은 남아요.', ok: '삭제', danger: true,
      onOk: () => { LA.S.alarms = LA.S.alarms.filter((x) => x.id !== id); LA.commit(); U.draft = null; U.route = U.stack.pop() || { screen: 'today', params: {} }; LA.vt('down', () => LA.render()).then(focusTitle); LA.toast('삭제했어요'); } });
  };

  /* 빠른 추가(M4) */
  LA.quickAdd = function (presetMin, fromEl) {
    closeAll();
    const now = LA.now();
    const d = BLANK(presetMin != null ? presetMin : Math.ceil((now + 25) / 15) * 15 % 1440);
    d.days = [];
    let wheel;
    const preview = h('div', { class: 'qa-head' },
      h('span', { class: 'qa-pill', 'aria-hidden': 'true' }, h('span', { class: 'qa-dash' }), LA.pill(d, null, 52)),
      h('div', { class: 'qa-txt' },
        h('p', { class: 'eh-meta', id: 'qa-meta' }),
        h('label', { class: 'sr', for: 'qa-name' }, '알람 이름'),
        h('input', { class: 'qa-name', id: 'qa-name', placeholder: '알람 이름 (예: 기상)', maxlength: '24', autocomplete: 'off', oninput: (e) => { d.name = e.target.value; } })));
    const meta = () => { const m = $('#qa-meta'); if (m) m.textContent = d.hm + ' · ' + (d.days.length ? LA.days(d.days) : (LA.hm2m(d.hm) > LA.now() ? '오늘 한 번' : '내일 한 번')) + (d.kind === 'group' ? ' · 그룹' : ' · 개인'); };
    const days = h('div', { class: 'qa-days' });
    const paintDays = () => days.replaceChildren(LA.dayPicker(d.days, (v) => { d.days = v; paintDays(); meta(); }));
    paintDays();
    const kind = h('div', { class: 'qa-kind' });
    const paintKind = () => {
      const admin = LA.S.groups.filter((g) => g.role !== 'Member');
      kind.replaceChildren(seg({ label: '알람 종류', id: 'qa-kind', value: d.kind, cls: 'seg-kind', onChange: (v) => {
        if (v === 'group' && !LA.S.signedIn) { LA.toast('그룹 알람은 로그인(만 16세 이상)이 필요해요'); return; }
        if (v === 'group' && !admin.length) { LA.toast('관리자인 그룹이 없어요'); return; }
        Object.assign(d, v === 'group' ? { kind: 'group', gid: admin[0].id, joined: false, dScope: 'self', sScope: 'self', allowD: false, allowS: false, icon: 'book' } : { kind: 'personal', on: true, gid: null, icon: 'sun' });
        paintKind(); meta(); $('.qa-pill', preview).replaceChildren(h('span', { class: 'qa-dash' }), LA.pill(d, null, 52)); $('.wh-band', wheelBox).className = 'wh-band k-' + LA.KC(d);
      }, options: [{ v: 'personal', label: '개인', icon: 'user' }, { v: 'group', label: '그룹', icon: 'users' }] }),
      ...[d.kind === 'group' ? h('p', { class: 'hint' }, icon('info', 16), LA.group(d.gid).name + ' · 저장해도 내 참여는 꺼진 상태로 시작해요(기본).') : !LA.S.signedIn ? h('p', { class: 'hint' }, icon('phone', 16), '로그인 없이 이 기기에 저장돼요.') : null].filter(Boolean));
    };
    paintKind();
    const wheelBox = h('div', { class: 'qa-wheel' });
    wheel = LA.wheel({ value: LA.hm2m(d.hm), label: '알람 시각', id: 'qa-wheel', kind: 'ember', onChange: (v) => { d.hm = LA.m2hm(v); meta(); } });
    wheelBox.append(wheel);
    LA.sheet((ctx) => [
      h('h2', { class: 'sheet-t' }, '새 알람'),
      preview, wheelBox, days, kind,
      h('div', { class: 'qa-actions' },
        h('button', { type: 'button', class: 'btn tonal', id: 'qa-more', onclick: () => ctx.close(() => LA.editDraft(d)) }, '자세히'),
        h('button', { type: 'button', class: 'btn primary grow', id: 'qa-add', onclick: () => ctx.close(() => { U.draft = d; U.stack.push(U.route); LA.saveEdit(); }) }, icon('plus', 20), '추가')),
    ], { label: '새 알람 빠르게 추가', from: fromEl || $('#fab', phone), key: 'quick', cls: 'qa', focus: '#qa-name' });
    meta();
  };

  LA.timeSheet = function (m, cb) {
    let w;
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, '시각'), (w = LA.wheel({ value: m, label: '알람 시각', id: 'ts-wheel', kind: LA.KC(U.draft || {}) })),
      h('button', { type: 'button', class: 'btn primary xl', id: 'ts-ok', onclick: () => ctx.close(() => cb(w.get())) }, '확인')], { label: '시각 고르기', focus: '#ts-wheel' });
  };
  LA.tzSheet = function (d, cb) {
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, '시간대'),
      h('div', { class: 'list' }, [[null, '서울 · 내 시간대', 'Asia/Seoul'], ['America/Los_Angeles', '로스앤젤레스', 'America/Los_Angeles · 서머타임 규칙 적용'], ['Asia/Kolkata', '콜카타', 'Asia/Kolkata · +5:30']].map(([v, l, s]) =>
        h('button', { type: 'button', class: 'row', 'aria-pressed': (d.tz || null) === v ? 'true' : 'false', onclick: () => ctx.close(() => cb(v)) }, icon('globe', 20), h('span', { class: 'row-l' }, l, h('small', null, s)), (d.tz || null) === v ? icon('check', 20) : null))),
      h('p', { class: 'hint' }, '알람 계획은 고른 시간대 기준이에요. 언어나 표시 형식을 바꿔도 시각은 바뀌지 않아요.')], { label: '시간대' });
  };
  LA.soundSheet = function (d, cb) {
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, '소리'),
      h('div', { class: 'list' }, ['맑은 종', '새벽 종', '경쾌한 박자', '저녁 바람', '부드러운 파도'].map((s) =>
        h('button', { type: 'button', class: 'row', 'aria-pressed': d.sound === s ? 'true' : 'false', onclick: () => ctx.close(() => cb(s)) }, icon('volume', 20), h('span', { class: 'row-l' }, s), d.sound === s ? icon('check', 20) : null))),
      h('p', { class: 'hint' }, '소리·진동·음량은 기기마다 따로예요.')], { label: '소리' });
  };
  LA.rulesSheet = function () {
    LA.sheet(() => [h('h2', { class: 'sheet-t' }, '원격 스누즈 규칙'),
      h('ul', { class: 'rules' },
        h('li', null, h('b', null, '지금 울리는 알람만'), ' — 이미 스누즈 중이면 연쇄되지 않아요'),
        h('li', null, h('b', null, '다른 멤버는 최대 2회'), ' — 한 회차 총 3회 중 내가 직접 쓸 1회는 남겨둬요'),
        h('li', null, h('b', null, '같은 사람은 60초에 한 번'), ' — 연타해도 한 번만'),
        h('li', null, h('b', null, '허용을 끄면 바로 철회'), ' — 다른 기기에 닿기 전 명령은 막지 못할 수 있어요')),
      h('p', { class: 'hint' }, '그룹 전체라도 수신을 허용한 멤버에게만 가고, 즉시 반영을 보장하지 않아요.')], { label: '원격 스누즈 규칙' });
  };
  /** 수신 허용: 켤 때 위험 시트(이해 체크 전 비활성), 끌 때 즉시 철회 + 범위 SELF 복귀 */
  LA.consent = function (d, type, v, btn) {
    const key = type === 'D' ? 'allowD' : 'allowS', scope = type === 'D' ? 'dScope' : 'sScope';
    const saved = LA.alarm(d.id);
    const apply = (val) => { d[key] = val; if (!val) d[scope] = 'self'; if (saved) { saved[key] = val; if (!val) saved[scope] = 'self'; LA.commit(); } LA.patchEdit(); };
    if (!v) { apply(false); LA.toast((type === 'D' ? '해제' : '스누즈') + ' 허용을 철회했어요 · 이 기기에 바로 적용'); return true; }
    let ok;
    LA.sheet((ctx) => {
      const chk = h('input', { type: 'checkbox', id: 'risk-chk', onchange: (e) => { ok.disabled = !e.target.checked; } });
      ok = h('button', { type: 'button', class: 'btn primary xl k-iris', id: 'risk-ok', disabled: true, onclick: () => ctx.close(() => { apply(true); LA.toast('허용했어요 · 언제든 끌 수 있어요'); }) }, '허용');
      return [h('div', { class: 'risk-art', 'aria-hidden': 'true' }, icon(type === 'D' ? 'hand' : 'zzz', 30)),
        h('h2', { class: 'sheet-t' }, '다른 멤버가 내 알람을 ' + (type === 'D' ? '해제' : '스누즈') + '할 수 있어요'),
        h('ul', { class: 'rules' },
          h('li', null, '‘그룹 전체’로 누른 멤버의 행동이 ', h('b', null, '내 기기 알람도 멈출 수 있어요'), '.'),
          h('li', null, h('b', null, '늦잠 위험'), '이 있어요. 중요한 날엔 끄세요.'),
          type === 'S' ? h('li', null, '원격 스누즈는 지금 울릴 때만, 최대 2회예요.') : null,
          h('li', null, '해제 허용과 스누즈 허용은 따로예요.')),
        h('label', { class: 'check-row', for: 'risk-chk' }, chk, h('span', null, '늦잠 위험을 이해했어요')),
        ok, h('button', { type: 'button', class: 'linkbtn center', onclick: () => ctx.close() }, '취소')];
    }, { label: '수신 허용 확인', onClose: () => { if (btn && btn.isConnected) btn.setAttribute('aria-checked', String(!!d[key])); } });
    return false;
  };

  /* ───────── 준비 상태·설정·로그인 ───────── */
  const READY = [['exact', '정확한 알람', 'clock', '정확한 시각에 울리려면 필요해요'], ['notif', '알림', 'bell', '울림 화면과 스누즈 표시에 필요해요'], ['full', '전체 화면 알림', 'fullscreen', '잠금 화면 위에 울림 화면을 띄워요'],
    ['volume', '알람 음량', 'volume', '알람 음량이 0이면 소리가 나지 않아요'], ['battery', '배터리 최적화 예외', 'battery', '제조사 절전이 예약을 막을 수 있어요'], ['dnd', '방해 금지 예외', 'moonOff', '방해 금지 중에도 알람은 울려요']];
  LA.readinessSheet = function () {
    const S = LA.S;
    LA.sheet((ctx) => {
      const n = Object.values(S.ready).filter((v) => !v).length;
      return [h('h2', { class: 'sheet-t' }, '울림 준비 상태', h('span', { class: 'sheet-ts' }, n ? '확인 ' + n + '개' : '모두 정상')),
        h('div', { class: 'list ready-list' }, READY.map(([k, l, ic, why]) => h('div', { class: 'row r-' + (S.ready[k] ? 'ok' : 'bad') },
          h('span', { class: 'rd-ic', 'aria-hidden': 'true' }, icon(S.ready[k] ? 'check' : ic, 18)), h('span', { class: 'row-l' }, l, h('small', null, S.ready[k] ? '정상' : why)),
          S.ready[k] ? null : h('button', { type: 'button', class: 'btn small', id: 'fix-' + k, onclick: () => { if (k === 'notif') { ctx.close(() => systemDialog()); return; } S.ready[k] = true; LA.commit(); ctx.close(() => { LA.render(); LA.readinessSheet(); LA.toast(l + ' · 해결했어요(모사)'); }); } }, '해결')))),
        h('button', { type: 'button', class: 'btn primary xl', id: 'test-ring', onclick: () => ctx.close(() => LA.testRing()) }, icon('play', 18), '1분 시험 울림 (시안 5초)'),
        h('p', { class: 'hint' }, '예약 성공이 실제 울림을 뜻하지는 않아요. 시험 울림 뒤 “실제로 들렸나요?”를 확인해요.')];
    }, { label: '울림 준비 상태' });
  };
  function systemDialog() {
    LA.dialog({ id: 'sys', title: 'Let’s alarm에서 알림을 보내도록 허용하시겠습니까?', body: 'Android 시스템 대화상자(모사)', ok: '허용', cancel: '허용 안함',
      onOk: () => { LA.S.ready.notif = true; LA.commit(); LA.render(); LA.toast('알림을 허용했어요'); }, onCancel: () => LA.toast('알림 없이도 편집은 돼요. 울림 표시가 제한될 수 있어요') });
  }
  LA.profileSheet = function () {
    const S = LA.S;
    LA.sheet((ctx) => S.signedIn ? [
      h('div', { class: 'prof-head' }, avatar({ name: S.me.name, c: 0 }, 56), h('div', null, h('p', { class: 'ph-n' }, S.me.name), h('p', { class: 'ph-s' }, 'Google 계정 · 만 16세 이상 확인'))),
      h('p', { class: 'card-k' }, '알람 받을 기기', h('span', { class: 'card-k-s' }, S.devices.filter((x) => x.recv).length + ' / 5대')),
      h('div', { class: 'list' }, S.devices.map((dv) => h('div', { class: 'row sw-row' }, icon('phone', 20), h('span', { class: 'row-l' }, dv.name + (dv.me ? ' · 이 기기' : ''), h('small', null, '적용 ' + dv.rev + ' · 접속 ' + dv.seen)),
        sw({ checked: dv.recv, id: 'dev-' + dv.id, label: dv.name + ' 알람 받기', onChange: (v) => { dv.recv = v; LA.commit(); LA.toast(dv.name + (v ? ' · 알람을 받아요' : ' · 알람을 받지 않아요')); } }))),
      h('div', { class: 'row' }, icon('laptop', 20), h('span', { class: 'row-l' }, '웹 브라우저', h('small', null, '관리만 해요 · 알람 기기가 아니에요')))),
      h('p', { class: 'card-k' }, '그룹별 응답 공개'),
      h('div', { class: 'list' }, S.groups.map((g) => h('div', { class: 'row sw-row' }, icon('eyeOff', 20), h('span', { class: 'row-l' }, g.name, h('small', null, g.myShare ? '공개 중' : '꺼짐 · 기본')),
        sw({ checked: g.myShare, id: 'ps-' + g.id, label: g.name + ' 응답 공개', onChange: (v, b) => LA.shareToggle(g.id, v, b) })))),
      h('p', { class: 'card-k' }, '데이터'),
      h('div', { class: 'list' },
        h('button', { type: 'button', class: 'row', id: 'export', onclick: () => exportJson() }, icon('download', 20), h('span', { class: 'row-l' }, '내 데이터 JSON 내보내기', h('small', null, '내 정의·설정·응답만 · 다른 멤버 정보 제외'))),
        h('button', { type: 'button', class: 'row', id: 'logout', onclick: () => ctx.close(() => confirmLogout()) }, icon('logout', 20), h('span', { class: 'row-l' }, '로그아웃', h('small', null, '계정 알람 예약은 이 기기에서 지워져요'))),
        h('button', { type: 'button', class: 'row danger', onclick: () => LA.toast('계정 삭제는 재인증 후 단계별로 진행돼요(모사)') }, icon('trash', 20), h('span', { class: 'row-l' }, '계정 삭제'))),
    ] : [
      h('h2', { class: 'sheet-t' }, '로그인하지 않았어요'),
      h('p', { class: 'hint' }, '알람은 이 기기에만 저장돼요. 그룹·여러 기기 동기화는 계정이 필요해요.'),
      h('button', { type: 'button', class: 'btn primary xl', id: 'ps-login', onclick: () => ctx.close(() => LA.ageSheet()) }, '계정·그룹으로 시작 (만 16세 이상)'),
    ], { label: '내 정보·설정' });
  };
  function exportJson() {
    const S = LA.S;
    const mine = { exportedAt: '2026-10-20', me: { name: S.me.name }, alarms: S.alarms, myResponses: S.history, groupSettings: S.groups.map((g) => ({ group: g.name, shareResponse: g.myShare })) };
    const blob = new Blob([JSON.stringify(mine, null, 2)], { type: 'application/json' });
    const a = h('a', { href: URL.createObjectURL(blob), download: 'letsalarm-my-data.json' });
    document.body.appendChild(a); a.click(); a.remove();
    LA.toast('내 데이터만 담은 JSON을 만들었어요');
  }
  function confirmLogout() {
    LA.dialog({ title: '로그아웃할까요?', body: '이 기기에서 계정 알람 예약이 바로 지워져요. 로그인 전 로컬 알람은 남아요.', ok: '로그아웃', danger: true,
      onOk: () => { LA.S.signedIn = false; LA.S.groups = []; LA.S.alarms = LA.S.alarms.filter((a) => a.kind === 'personal'); LA.commit(); U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); LA.toast('로그아웃했어요'); } });
  }
  LA.ageSheet = function (after) {
    LA.sheet((ctx) => [h('div', { class: 'risk-art age', 'aria-hidden': 'true' }, h('b', null, '16+')),
      h('h2', { class: 'sheet-t' }, '만 16세 이상인가요?'),
      h('p', { class: 'hint' }, '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 받지 않아요.'),
      h('button', { type: 'button', class: 'btn primary xl', id: 'age-yes', onclick: () => ctx.close(() => googleSheet(after)) }, '네, 만 16세 이상이에요'),
      h('button', { type: 'button', class: 'btn tonal xl', id: 'age-no', onclick: () => ctx.close(() => { LA.toast('로그인 없이 이 기기 알람은 계속 쓸 수 있어요'); if (U.route.screen === 'welcome') LA.startLocal(); }) }, '아니요 · 로컬로 계속')], { label: '연령 확인' });
  };
  function googleSheet(after) {
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, '계정 선택', h('span', { class: 'sheet-ts' }, 'Google 로그인(모사)')),
      h('div', { class: 'list' }, h('button', { type: 'button', class: 'row', id: 'g-acct', onclick: () => ctx.close(() => afterLogin(after)) }, avatar({ name: '지우', c: 0 }, 36), h('span', { class: 'row-l' }, '지우', h('small', null, '이 기기의 Google 계정')), icon('chevR', 18))),
      h('p', { class: 'hint' }, 'Credential Manager 계정 선택기를 흉내 냈어요. 실제 요청은 없어요.')], { label: 'Google 계정 선택' });
  }
  function afterLogin(after) {
    const S = LA.S, local = S.alarms.filter((a) => a.kind === 'personal');
    const finish = () => {
      S.signedIn = true; LA.commit();
      if (typeof after === 'function') { after(); return; }
      if (U.route.screen === 'welcome') U.route = { screen: 'today', params: {} };
      LA.render(); LA.toast('로그인했어요');
    };
    if (!local.length) { finish(); return; }
    const pick = {}; local.forEach((a) => { pick[a.id] = true; });
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, '이 기기 알람을 계정으로 옮길까요?'),
      h('div', { class: 'list' }, local.map((a) => h('div', { class: 'row sw-row' }, icon(a.icon, 20), h('span', { class: 'row-l' }, a.hm + ' ' + a.name, h('small', null, LA.days(a.days))),
        sw({ checked: true, id: 'mig-' + a.id, label: a.name + ' 옮기기', onChange: (v) => { pick[a.id] = v; } })))),
      h('p', { class: 'hint' }, '옮기지 않은 알람은 이 기기에만 남아요. 그룹에는 보이지 않아요.'),
      h('button', { type: 'button', class: 'btn primary xl', id: 'mig-ok', onclick: () => ctx.close(finish) }, '계속')], { label: '로컬 알람 이전' });
  }
  LA.startLocal = function () {
    U.route = { screen: 'today', params: {} }; U.stack = [];
    LA.S.firstRun = false; LA.commit();
    LA.vt('up', () => LA.render()).then(() => { focusTitle(); LA.quickAdd(); });
    if (!LA.hasVT || LA.reduced()) setTimeout(() => LA.quickAdd(), 0);
  };

  /* ───────── 그룹·초대 ───────── */
  LA.shareToggle = function (gid, v, btn) {
    const g = LA.group(gid); if (!g) return false;
    if (!v) { g.myShare = false; LA.commit(); LA.render(); LA.toast('응답 공개를 껐어요 · 지난 기록도 그룹에서 숨겨요'); return true; }
    LA.sheet((ctx) => [h('div', { class: 'risk-art', 'aria-hidden': 'true' }, icon('eyeOff', 30)),
      h('h2', { class: 'sheet-t' }, '‘' + g.name + '’에 내 응답을 공개할까요?'),
      h('ul', { class: 'rules' }, h('li', null, '멤버 레인에 내 ', h('b', null, '해제·스누즈 시각'), '이 보여요.'), h('li', null, '다른 멤버 명령으로 꺼진 건 ‘그룹 명령 적용’으로 따로 보여요.'), h('li', null, '원격 해제·스누즈 허용과는 별개예요.'), h('li', null, '끄면 지난 기록도 다시 숨겨요.')),
      h('button', { type: 'button', class: 'btn primary xl k-iris', id: 'share-ok', onclick: () => ctx.close(() => { g.myShare = true; LA.commit(); LA.render(); LA.toast('응답 공개를 켰어요'); }) }, '공개하기'),
      h('button', { type: 'button', class: 'linkbtn center', onclick: () => ctx.close() }, '취소')], { label: '응답 공개', onClose: () => { if (btn && btn.isConnected) btn.setAttribute('aria-checked', String(!!g.myShare)); } });
    return false;
  };
  LA.inviteSheet = function (gid) {
    const g = LA.group(gid); if (!g) return;
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, '초대하기'),
      h('div', { class: 'inv-card' }, h('span', { class: 'band-lanes', 'aria-hidden': 'true' }, [0, 1, 2, 3].map((i) => h('span', { style: { '--i': i } }))),
        h('p', { class: 'ivc-k' }, LA.S.me.name + '님의 초대'), h('p', { class: 'ivc-n' }, g.name), h('p', { class: 'ivc-s' }, '멤버 ' + g.members.length + '명 · 알람 ' + LA.S.alarms.filter((a) => a.gid === g.id).length + '개')),
      h('div', { class: 'link-row' }, icon('link', 18), h('span', { class: 'lr-t' }, 'letsalarm.app/i/' + gid + '•••••'), h('button', { type: 'button', class: 'btn small', id: 'inv-copy', onclick: () => LA.toast('링크를 복사했어요(시안)') }, icon('copy', 16), '복사')),
      h('div', { class: 'share-row' }, [['send', '메시지'], ['mail', '이메일'], ['share', '더 보기']].map(([ic, l]) => h('button', { type: 'button', class: 'share-b', onclick: () => LA.toast(l + '로 공유(시안)') }, h('span', null, icon(ic, 22)), l))),
      h('ul', { class: 'rules small' }, h('li', null, '링크는 7일 뒤 만료, 그룹은 최대 20명'), h('li', null, '링크를 눌러도 바로 가입되지 않아요 — 미리보기 후 확인'), h('li', null, '가입해도 모든 알람은 꺼진 채로 시작해요')),
      h('button', { type: 'button', class: 'linkbtn center danger', onclick: () => ctx.close(() => LA.toast('기존 초대 링크를 회수했어요')) }, '링크 회수')], { label: '초대하기', key: 'invite' });
  };
  LA.groupMenu = function (gid) {
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, '그룹 메뉴'), h('div', { class: 'list' },
      h('button', { type: 'button', class: 'row', onclick: () => ctx.close(() => LA.inviteSheet(gid)) }, icon('link', 20), h('span', { class: 'row-l' }, '초대하기')),
      h('button', { type: 'button', class: 'row', onclick: () => ctx.close(() => LA.shareToggle(gid, !LA.group(gid).myShare)) }, icon('eyeOff', 20), h('span', { class: 'row-l' }, '응답 공개 바꾸기')),
      h('button', { type: 'button', class: 'row danger', onclick: () => ctx.close(() => LA.confirmLeave(gid)) }, icon('logout', 20), h('span', { class: 'row-l' }, '그룹 나가기')))], { label: '그룹 메뉴' });
  };
  LA.confirmLeave = function (gid) {
    const g = LA.group(gid);
    LA.dialog({ title: '‘' + g.name + '’에서 나갈까요?', body: '이 그룹 알람 예약이 이 기기에서 바로 취소돼요. 내 개인 알람은 그대로예요.', ok: '나가기', danger: true,
      onOk: () => { LA.S.groups = LA.S.groups.filter((x) => x.id !== gid); LA.S.alarms = LA.S.alarms.filter((a) => a.gid !== gid); LA.commit(); U.stack = []; LA.go('together', {}, 'tab'); LA.toast('그룹에서 나왔어요'); } });
  };
  LA.acceptInvite = function (invId) {
    const go = () => { U.route = { screen: 'join', params: { inv: invId, step: 2 } }; U.joinPick = {}; LA.vt('push', () => LA.render()).then(focusTitle); };
    if (!LA.S.signedIn) { LA.ageSheet(() => { LA.S.signedIn = true; LA.commit(); go(); }); return; }
    go();
  };
  LA.finishJoin = function (invId) {
    const S = LA.S, iv = S.invites.find((x) => x.id === invId); if (!iv) return;
    const gid = 'g' + LA.uid();
    S.groups.push({ id: gid, name: iv.gname, hue: 'iris', role: 'Member', myShare: false, members: [{ id: 'm-es', name: iv.from, role: 'Owner', share: true, c: 3 }, { id: 'me', name: U.joinName || S.me.name, role: 'Member', me: true, c: 0 }, { id: 'm-x1', name: '태오', role: 'Member', share: false, c: 5 }, { id: 'm-x2', name: '유나', role: 'Member', share: true, c: 1 }] });
    iv.alarms.forEach((a, i) => S.alarms.push({ id: gid + '-' + i, kind: 'group', gid, name: a.name, hm: a.hm, days: a.days, joined: !!(U.joinPick || {})[i], icon: ['run', 'sun', 'bag'][i % 3], snooze: 5, sound: '맑은 종', vib: true, dScope: 'self', sScope: 'self', allowD: false, allowS: false }));
    S.invites = S.invites.filter((x) => x.id !== invId);
    LA.commit();
    const n = Object.values(U.joinPick || {}).filter(Boolean).length;
    U.stack = [{ screen: 'together', params: {} }];
    U.route = { screen: 'group', params: { id: gid } };
    LA.vt('push', () => LA.render()).then(focusTitle);
    LA.toast('가입했어요 · ' + (n ? n + '개 알람에 참여' : '참여한 알람 없음'));
  };

  /* ───────── 울림 시뮬레이션(M1 → M2 → M3) ───────── */
  const key = (aid) => aid + '@' + LA.todayKey;
  function hist(e) { LA.S.history.unshift(Object.assign({ id: 'h' + LA.uid(), date: LA.todayKey, src: 'device' }, e)); }

  LA.simulate = async function () {
    closeAll();
    if (U.ring) { if (U.ring.phase === 'snoozed') reRing(); return; }
    if (U.route.screen !== 'today' || U.day !== LA.TODAY.wd) { U.stack = []; U.day = LA.TODAY.wd; U.route = { screen: 'today', params: {} }; LA.render(); }
    const nx = LA.next();
    if (!nx) { LA.toast('켜진 알람이 없어요 — 알람을 켜고 다시 시도해요'); return; }
    if (nx.off === 0) {
      const row = $('#row-' + nx.a.id, phone), sc = $('.scroll', phone);
      if (row && sc) {
        const r = row.getBoundingClientRect(), s = sc.getBoundingClientRect();
        const target = sc.scrollTop + (r.top - s.top) / U.scale - 300;
        if (Math.abs(target - sc.scrollTop) > 20) { sc.scrollTo({ top: target, behavior: LA.reduced() ? 'auto' : 'smooth' }); await wait(LA.reduced() ? 0 : 420); }
      }
      await glide(nx.m);
    } else { LA.setClock(nx.m); }
    LA.startRing(nx.a.id);
  };
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  /** M1: 지금 선이 다음 알람까지 미끄러진다(시계도 함께) */
  function glide(target) {
    const from = LA.now();
    if (LA.reduced() || target - from < 0.2) { LA.setClock(target); LA.placeNow(true); return Promise.resolve(); }
    const dur = Math.min(1400, 500 + (target - from) * 18);
    const nl = $('#nowline', phone); if (nl) nl.classList.add('gliding');
    return new Promise((res) => {
      const t0 = performance.now();
      const step = (t) => {
        const k = Math.min(1, (t - t0) / dur), e = k < 0.5 ? 4 * k * k * k : 1 - Math.pow(-2 * k + 2, 3) / 2;
        LA.setClock(from + (target - from) * e); LA.placeNow(true); tick(true);
        if (k < 1) requestAnimationFrame(step); else { if (nl) nl.classList.remove('gliding'); res(); }
      };
      requestAnimationFrame(step);
    });
  }

  LA.startRing = function (aid, opts = {}) {
    const S = LA.S;
    const a = aid ? LA.alarm(aid) : null;
    if (aid && !a) return;
    const prev = aid ? S.occ[key(aid)] : null;
    U.ring = { aid, test: !!opts.test, phase: 'ringing', startM: LA.now(), snoozes: prev && prev.snoozes ? prev.snoozes.length : 0, again: !!opts.again };
    if (a) {
      const o = S.occ[key(aid)] = S.occ[key(aid)] || { snoozes: [] };
      o.res = 'ringing'; delete o.until;
      if (a.kind === 'group') {
        const L = S.lanes[key(aid)] = S.lanes[key(aid)] || {};
        const g = LA.group(a.gid);
        if (g && !opts.again) g.members.forEach((m) => { if (!m.me && m.share && !L[m.id]) L[m.id] = { res: 'ringing', snoozes: [] }; });
        if (g && !opts.again) setTimeout(() => { const d = g.members.find((m) => !m.me && m.share && L[m.id] && L[m.id].res === 'ringing' && m.id === 'm-dy'); if (d) { L[d.id] = { res: 'dismiss', at: LA.m2hm(LA.now()), snoozes: [] }; LA.commit(); if (U.route.screen === 'group') LA.render(); } }, 2600);
      }
    }
    LA.commit();
    LA.setSpeed(20);
    LA.render();
    const el = V.ring();
    phone.appendChild(el);
    phone.classList.add('ringing');
    // M2: 알약에서 원형으로 피어남
    const pill = aid && $('#row-' + aid + ' .pill', phone);
    const { cx, cy, r0 } = anchorOf(pill);
    const big = Math.hypot(412, 915);
    LA.anim(el, [{ clipPath: `circle(${r0}px at ${cx}px ${cy}px)` }, { clipPath: `circle(${big}px at ${cx}px ${cy}px)` }], { spring: 'bloom', duration: 620 });
    $$('.ring-in > *', el).forEach((c, i) => LA.anim(c, [{ opacity: 0, transform: 'translateY(26px) scale(.96)' }, { opacity: 1, transform: 'none' }], { duration: 520, delay: 160 + i * 55, easing: 'cubic-bezier(.2,.9,.25,1)', fill: 'backwards' }));
    const t = $('#ring-t', el); if (t) t.focus({ preventScroll: true });
    renderNotes(); writeHash(); tick(true);
  };
  function anchorOf(pill) {
    const pr = phone.getBoundingClientRect(), sc = U.scale || 1;
    if (pill) { const r = pill.getBoundingClientRect(); return { cx: (r.left + r.width / 2 - pr.left) / sc, cy: (r.top + 26 * sc - pr.top) / sc, r0: 26 }; }
    return { cx: 206, cy: 420, r0: 30 };
  }
  function refreshRing() {
    const old = $('#ring', phone);
    if (!old || !U.ring || U.ring.phase !== 'ringing') return;
    const n = V.ring(); old.replaceWith(n); tick(true);
  }
  function closeRing(instant) {
    const el = $('#ring', phone);
    phone.classList.remove('ringing');
    if (instant) { if (el) el.remove(); U.ring = null; LA.setSpeed(1); }
    return el;
  }
  /** M3: 울림 화면이 알약으로 접힌다 */
  function collapseTo(el, aid) {
    if (!el) return Promise.resolve();
    const pill = aid && $('#row-' + aid + ' .pill', phone);
    const { cx, cy, r0 } = anchorOf(pill);
    const big = Math.hypot(412, 915);
    phone.classList.remove('ringing');
    return LA.anim(el, [{ clipPath: `circle(${big}px at ${cx}px ${cy}px)`, opacity: 1 }, { clipPath: `circle(${r0}px at ${cx}px ${cy}px)`, opacity: 0.9 }], { duration: 460, easing: 'cubic-bezier(.5,0,.75,0)', fill: 'forwards' })
      .then(() => { el.remove(); });
  }
  function lanesAfterMine(a, kind, at) {
    // 다른 공개 멤버의 스크립트 응답(시연). 순위·경쟁 없이 각자 상태만
    if (a.kind !== 'group') return;
    const L = LA.S.lanes[key(a.id)] = LA.S.lanes[key(a.id)] || {};
    const g = LA.group(a.gid); if (!g) return;
    g.members.forEach((m) => {
      if (m.me || !m.share) return;
      const cur = L[m.id];
      if (cur && cur.res !== 'ringing') return;
      if (kind === 'group-dismiss' && m.id === 'm-mj') L[m.id] = { res: 'groupApplied', at, snoozes: [] };
      else if (m.id === 'm-jn') L[m.id] = { res: 'snoozed', since: a.hm, until: LA.m2hm(LA.hm2m(a.hm) + 5), snoozes: [] };
      else L[m.id] = { res: 'dismiss', at: LA.m2hm(LA.hm2m(at) + 1), snoozes: [] };
    });
  }
  function deliver(aid, kind, at) {
    const a = LA.alarm(aid); if (!a) return;
    U.delivery = { aid };
    LA.toast('그룹에 ' + (kind === 'group-dismiss' ? '해제' : '스누즈') + ' 전달 중…', { ms: 1600 });
    setTimeout(() => {
      lanesAfterMine(a, kind, at);
      a.remoteUnconfirmed = false; U.delivery = null; LA.commit();
      if (TABS.has(U.route.screen)) LA.render();
      LA.toast('전달했어요 · 허용한 멤버에게만 적용돼요. 비공개 멤버 결과는 보이지 않아요', { ms: 4200, action: { label: '레인 보기', fn: () => { U.laneAid = aid; LA.go('group', { id: a.gid }, 'push'); } } });
    }, LA.reduced() ? 300 : 1500);
  }

  LA.dismiss = function (scope, btn, fromBar, all) {
    const r = U.ring; if (!r) return;
    const S = LA.S, at = LA.m2hm(LA.now());
    const el = $('#ring', phone);
    if (btn && !LA.reduced()) LA.anim(btn, [{ transform: 'scale(1)' }, { transform: 'scale(.94)' }, { transform: 'scale(1.04)' }, { transform: 'scale(1)' }], { duration: 260 });
    if (r.test) {
      U.ring = null; LA.setSpeed(1);
      collapseTo(el, null).then(() => LA.dialog({ id: 'heard', title: '실제로 들렸나요?', body: '예약이 됐다고 실제로 울린 건 아니에요. 소리·진동이 났는지 알려 주세요.', ok: '들렸어요', cancel: '안 들렸어요',
        onOk: () => { hist({ hm: at, aid: null, name: '시험 울림', kind: 'test', res: 'test', scope: 'self', heard: true }); LA.commit(); LA.toast('기록에 남겼어요 · 들렸어요'); },
        onCancel: () => { hist({ hm: at, aid: null, name: '시험 울림', kind: 'test', res: 'test', scope: 'self', heard: false }); LA.commit(); LA.readinessSheet(); } }));
      return;
    }
    const a = LA.alarm(r.aid);
    const o = S.occ[key(a.id)];
    o.res = 'dismiss'; o.at = at; o.scope = scope; delete o.until;
    if (o.snoozes.length) { const last = o.snoozes[o.snoozes.length - 1]; if (LA.hm2m(last[1]) > LA.hm2m(at)) last[1] = at; }
    hist({ hm: at, aid: a.id, name: a.name, kind: a.kind, res: 'dismiss', scope });
    U.ring = null; LA.setSpeed(1);
    const groupSend = a.kind === 'group' && scope === 'group';
    if (a.kind === 'group' && !groupSend) lanesAfterMine(a, 'self', at);
    LA.commit();
    const wasSnoozed = r.phase === 'snoozed';
    if (!TABS.has(U.route.screen)) { U.route = { screen: 'today', params: {} }; U.stack = []; }
    LA.render();
    const after = () => {
      const p = $('#row-' + a.id + ' .pill-mark', phone);
      if (p) LA.anim(p, [{ transform: 'scale(0) rotate(-40deg)' }, { transform: 'scale(1) rotate(0)' }], { spring: 'pop' });
      if (groupSend) { if (U.offline) { a.remoteUnconfirmed = true; U.pendingGroup = { aid: a.id, kind: 'group-dismiss', at }; LA.commit(); LA.render(); LA.toast('해제했어요 · 오프라인이라 그룹 전달은 연결되면 보내요', { ms: 4200 }); } else deliver(a.id, 'group-dismiss', at); }
      else LA.toast((all ? '내 현재 알람을 모두 해제했어요 · 이 기기만' : '해제했어요 · 내 기기만') + ' · 기록에 남겼어요', { action: { label: '기록', fn: () => LA.go('history', {}, 'tab') } });
    };
    if (wasSnoozed || fromBar) after(); else collapseTo(el, a.id).then(after);
  };
  LA.snooze = function (btn) {
    const r = U.ring; if (!r || r.phase !== 'ringing' || r.test) return;
    const S = LA.S, a = LA.alarm(r.aid), o = S.occ[key(a.id)];
    if ((o.snoozes || []).length >= 3) return;
    const now = LA.now(), at = LA.m2hm(now), until = LA.m2hm(now + a.snooze);
    o.snoozes.push([at, until]); o.res = 'snoozed'; o.until = until; o.since = at;
    r.snoozes = o.snoozes.length; r.phase = 'snoozed'; r.until = now + a.snooze;
    hist({ hm: at, aid: a.id, name: a.name, kind: a.kind, res: 'snooze', scope: a.kind === 'group' ? a.sScope : 'self', n: o.snoozes.length });
    LA.commit();
    if (btn && !LA.reduced()) LA.anim(btn, [{ transform: 'scale(1)' }, { transform: 'scale(.95)' }, { transform: 'scale(1)' }], { duration: 220 });
    const el = $('#ring', phone);
    if (!TABS.has(U.route.screen)) { U.route = { screen: 'today', params: {} }; U.stack = []; }
    LA.render();
    collapseTo(el, a.id).then(() => {
      // 캡슐이 아래로 늘어난다(스누즈 구간)
      const p = $('#row-' + a.id + ' .pill', phone);
      if (p) LA.anim(p, [{ height: (52 + (o.snoozes.length - 1) * 34) + 'px' }, { height: (52 + o.snoozes.length * 34) + 'px' }], { spring: 'stretch' }).then(() => LA.placeNow());
      LA.toast(a.snooze + '분 스누즈 · ' + until + '에 다시 울려요 · 남은 ' + (3 - o.snoozes.length) + '회' + (a.kind === 'group' && a.sScope === 'group' ? ' · 그룹에도 전달' : ' · 내 기기만'));
      if (U.route.screen === 'group') LA.render();
    });
  };
  function reRing() {
    const r = U.ring; if (!r) return;
    LA.setClock(Math.max(LA.now(), r.until || LA.now()));
    const aid = r.aid;
    U.ring = null;
    LA.startRing(aid, { again: true });
  }
  LA.snoozeSheet = function () {
    const r = U.ring; if (!r) return;
    const a = LA.alarm(r.aid);
    LA.sheet((ctx) => [h('h2', { class: 'sheet-t' }, a.name + ' · 스누즈 중'),
      h('p', { class: 'hint' }, LA.m2hm(r.until) + '에 다시 울려요 · 남은 스누즈 ' + (3 - r.snoozes) + '회'),
      h('button', { type: 'button', class: 'btn primary xl', id: 'snz-end', onclick: () => ctx.close(() => LA.dismiss('self', null, true)) }, '스누즈 끝내고 해제 (이 기기만)'),
      h('button', { type: 'button', class: 'btn tonal xl', id: 'snz-now', onclick: () => ctx.close(() => reRing()) }, '지금 다시 울리기 (시연)')], { label: '스누즈 중' });
  };
  LA.testRing = function () {
    LA.toast('5초 뒤 시험 울림이 울려요');
    setTimeout(() => { if (!U.ring) LA.startRing(null, { test: true }); }, LA.reduced() ? 800 : 5000);
  };

  /* ───────── 틱: 시계·지금 선·카운트다운·자동 종료 ───────── */
  let lastMin = -1;
  function tick(force) {
    const now = LA.now(), r = U.ring;
    const hm = LA.m2hm(now);
    const sb = $('#sb-time'); if (sb) sb.textContent = hm;
    const vc = $('#v-clock'); if (vc) vc.textContent = '시연 시각 10/20 ' + hm + (LA.speed() > 1 ? ' · ×' + LA.speed() : '');
    if (r && r.phase === 'ringing') {
      const left = Math.max(0, 10 - (now - r.startM));
      const lt = $('#ring-left', phone); if (lt) lt.textContent = Math.floor(left) + ':' + LA.pad(Math.floor((left % 1) * 60));
      const pg = $('#ring-prog', phone); if (pg) pg.style.transform = 'scaleX(' + (1 - left / 10).toFixed(3) + ')';
      if (left <= 0 && !r.test) {
        const a = LA.alarm(r.aid), o = LA.S.occ[key(a.id)], at = LA.m2hm(now);
        o.res = 'timeout'; o.at = at;
        hist({ hm: at, aid: a.id, name: a.name, kind: a.kind, res: 'timeout', scope: 'self' });
        U.ring = null; LA.setSpeed(1); LA.commit();
        const el = $('#ring', phone); LA.render(); collapseTo(el, a.id).then(() => LA.toast('10분이 지나 자동으로 멈췄어요 · 기록: 자동 종료(미응답)'));
        return;
      }
      if (left <= 0 && r.test) { LA.dismiss('self'); return; }
    }
    if (r && r.phase === 'snoozed') {
      const left = Math.max(0, r.until - now);
      const st = $('#snz-left', phone); if (st) st.textContent = Math.floor(left) + ':' + LA.pad(Math.floor((left % 1) * 60));
      if (left <= 0) { reRing(); return; }
    }
    // 실제 시간으로 알람 시각을 지나면 스스로 울린다
    if (!r && !force && U.route.screen !== 'web') {
      const due = LA.alarmsOn(LA.TODAY.wd).find((a) => LA.active(a) && !LA.S.occ[key(a.id)] && LA.hm2m(a.hm) <= now && LA.hm2m(a.hm) > now - 1);
      if (due && !U.layers.length) { LA.startRing(due.id); return; }
    }
    const nxt = $('#next-in', phone);
    if (nxt) { const nx = LA.next(); if (nx) nxt.textContent = LA.dur(nx.inMin) + ' 후'; const gs = $('.g-fill', phone); if (gs && nx) gs.style.strokeDasharray = (100 - Math.min(60, nx.inMin) / 60 * 100).toFixed(1) + ' 100'; }
    const gl = $('#gap-left', phone); if (gl) gl.textContent = LA.dur(+gl.dataset.e - now);
    const mm = Math.floor(now);
    if (mm !== lastMin) {
      lastMin = mm;
      const sky = $('.sky', phone); if (sky) { const g = LA.sunGeom(now); sky.style.setProperty('--sun-x', g.x); sky.style.setProperty('--sun-y', g.y); sky.dataset.sky = LA.skyOf(now); }
      if (!force && U.route.screen === 'today') { const gap = $('.tl-gap.is-now', phone); if (gap && now >= +gap.dataset.e) LA.render(); }
    }
    LA.placeNow();
  }
  LA.tick = tick;

  /* ───────── 해시·부팅 ───────── */
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    const t = p.get('theme'); U.theme = t === 'dark' ? 'dark' : 'light'; html.dataset.theme = U.theme;
    U.offline = p.get('offline') === '1'; U.locked = p.get('lock') === '1'; U.multi = p.get('multi') === '1';
    if (p.get('motion') === 'reduce') html.dataset.motion = 'reduce';
    if (p.get('bare') === '1') html.classList.add('bare');
    if (p.get('demo')) { LA.reset(p.get('demo') === 'first' ? 'first' : 'demo'); }
    return p;
  }
  function boot() {
    const p = applyHash();
    buildViewer(); syncBar();
    const s = p.get('screen') || (LA.S.firstRun ? 'welcome' : 'today');
    if (s === 'ring' || s === 'quick' || s === 'edit' || s === 'invite' || s === 'group' || s === 'join' || s === 'web' || s === 'welcome' || s === 'together' || s === 'history') {
      U.route = { screen: 'today', params: {} }; LA.render();
      if (s === 'ring') setTimeout(() => LA.simulate(), 300); else jump(s);
      if (s === 'group' && p.get('id') && LA.group(p.get('id'))) { U.route = { screen: 'group', params: { id: p.get('id') } }; LA.render(); }
    } else LA.render();
    setInterval(() => tick(false), 250);
    // M1: 지금 선은 매 프레임 위치를 다시 잡는다(×20 시연에서도 부드럽게)
    const loop = () => { if (U.route.screen === 'today' && !document.hidden) LA.placeNow(); requestAnimationFrame(loop); };
    requestAnimationFrame(loop);
    window.addEventListener('hashchange', () => {
      const p2 = applyHash(); syncBar();
      const s2 = p2.get('screen') || 'today';
      if (s2 === 'today') { closeAll(); U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); } else jump(s2);
    });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot); else boot();
})();
