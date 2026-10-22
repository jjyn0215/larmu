/* app.js — 라우터·뷰어·시트·토스트·울림 시뮬레이션·스토리·모션 */
'use strict';
(function () {
  const { h, icon, $, $$ } = LA;
  const DEMO = 20; // 시연 가속: 5분 스누즈 = 15초, 10분 자동 종료 = 30초
  const DAY = LA.data.DAY;

  LA.S = LA.data.load();
  LA.ui = {
    route: { screen: LA.S.firstRun ? 'welcome' : 'today', params: {} }, stack: [], theme: 'dark', offline: false, locked: false, multi: false,
    ring: null, npOpen: false, delivery: null, draft: null, mine: { 'g-run': { state: 'dismissed', at: '06:31' } }, stagger: false, promoClosed: false,
    web: { view: 'schedules', sel: null, apply: {}, filter: 'all' }, scale: 1, layers: [],
  };
  const U = LA.ui;
  const NO_TAB = new Set(['welcome', 'edit', 'joinpick']);

  LA.commit = () => LA.data.save(LA.S);
  LA.later = (fn, ms = 280) => (LA.reduced() ? fn() : setTimeout(fn, ms));
  const nowHM = () => { const d = new Date(); return LA.fmtTime(d.getHours(), d.getMinutes()); };

  /* ── Mobbin 근거(README 패턴 카탈로그와 같은 링크) ── */
  const MB = 'https://mobbin.com/screens/';
  const M = {
    home: MB + 'df111c93-2570-4992-8d6c-831396630d7c', homeChips: MB + 'e456a7ac-30f8-4533-adfa-087efc769061', library: MB + 'ea3aa1f4-68fd-4890-b99c-29c84094f6b1',
    whatsNew: MB + 'f8a0fbb8-7f2c-450f-b1c7-a7bf881b8869', browse: MB + 'f1c26c55-d843-4c9d-a9cb-4653f1449c05', musicGrad: MB + 'f55540ce-24bd-43ac-a919-0908f07e3e09',
    playlist: MB + 'e64c32b5-563a-43b0-b073-a2452f5a2eae', npLyrics: MB + 'ff9f0bbc-a1da-490e-b875-8ac01e9300c7', npPodcast: MB + 'ff775fbc-a302-4fa2-a4b7-4008628ced33',
    npToast: MB + 'ea9de8a4-a66d-4915-8af8-2c10e3807cb6', npDJ: MB + 'e5a03920-10ee-4981-a704-7f90611987f3', jamDetails: MB + '04f42558-3330-46ce-acbf-2be4085dba65',
    jamRemove: MB + 'f09a6800-27bd-4bbf-8631-e362cdd3248a', jamInvite: MB + '4a8326c2-1e51-4ee6-ab43-ae67370d43ba', jamEmpty: MB + 'f414779b-caf4-4952-80e1-fda504e59bbd',
    jamQueue: MB + '438ac8ae-b4cc-4c9e-bfe1-d01c2dd67089', jamRecs: MB + '2b06300b-9042-40de-ad88-631027ccf175', blendStory: MB + 'de007fad-f122-4fc1-9f66-23e3d824c185',
    blendHead: MB + '5ea1fb94-b103-4765-ba85-bdcd23a3db52', blendTracks: MB + '3378c952-c80f-485d-a043-cf16e230b164', blendCreate: MB + 'e3e6b03f-c9c0-45ff-b32c-9930a4ba400a',
    wrapSong: MB + '0627a175-aa6a-4752-b950-11b9ff590a6b', wrapNum: MB + '9cc6cdc9-6c8f-49aa-99f7-1531de8b5017', wrapCard: MB + '6b681412-559a-4fbf-af3e-1e97b4207e84',
    wrapAge: MB + '1d44c2fa-99ed-4f63-acfa-0fbcf889d558', ctxSheet: MB + 'facdc774-78cf-4c5f-a873-b70201c92bed', artistSheet: MB + 'fafd2ec5-561a-484d-948e-53f0ff34c6dd',
    share: MB + 'f19fe4c3-cd4f-47d1-a112-7047c47e3d23', queue: MB + 'f86dc1c9-50a6-4dda-a162-85f41f167386', dlgPrivate: MB + '7b8e576e-cbef-4331-99ea-3eed0b83f3cc',
    dlgDark: MB + 'e39826a9-a980-4e98-91bf-e0e106290d58', webEmpty: MB + 'ff9901a2-78b3-44fb-a2ab-4125118089bc', webLib: MB + 'fd00bec6-299f-4a82-9b99-448f679233cc',
    webPlaylist: MB + 'f57cdb1b-d7af-416a-be72-b5d6d9b13fad', webBlend: MB + 'e39d3402-f51f-47ca-bd2f-a09a2e430640',
  };
  const NOTES = {
    welcome: ['첫 시작', ['무연령 ‘바로 알람 만들기’가 1순위(로그인 없음). 계정·그룹은 16+ 자기 확인 → Google(모사).', '굵은 대형 문장 + 흰/외곽선 알약 2단 — 빈 상태·초대 화면과 같은 문법.'], [['블렌드 만들기 빈 화면', M.blendCreate], ['잼 빈 대기열', M.jamEmpty]]],
    today: ['오늘', ['라이브러리식 머리(아바타=설정 진입 + 큰 제목 + 추가) + 가로 스크롤 필터 칩(선택은 채움).', '다음 울림은 둘러보기 타일(커버 색 면 + 비스듬한 커버). 상단 은은한 그라데이션은 다음 알람 커버에서 추출한 색.', '정렬 줄(↑↓ + 목록/격자 전환), 트랙 행(커버·제목·배지·스위치·⋯).', '스누즈 중이면 탭 바 위 미니 바(미니 플레이어 자리)에 남은 시간·진행선.'], [['홈 칩 + 미니 플레이어', M.home], ['라이브러리 칩·정렬', M.library], ['둘러보기 타일', M.browse], ['새 소식 목록', M.whatsNew]]],
    edit: ['알람 편집', ['아래에서 올라오는 전체 화면(만들기 흐름). 상단 그라데이션은 고른 커버 색에서 실시간 추출 → @property로 색이 부드럽게 바뀜.', '커버 색 견본 = 공유 시트의 배경 견본 패턴.', '그룹이면 참여(기본 꺼짐) · 해제/스누즈 범위 분리 · 수신 허용 2종(위험 시트) · 원격 스누즈 제한 고정 안내.', 'Member는 일정 잠금, 내 설정만 변경.'], [['플레이리스트 머리 그라데이션', M.playlist], ['공유 시트 색 견본', M.share]]],
    ring: ['울림', ['전체 화면 재생 화면 응용: 커버 색 배경, 큰 커버(호흡), 큰 시각, 진행선 = 10분 자동 종료.', '재생 버튼 자리 = 큰 해제(124dp), 그 아래 범위. 스누즈는 76dp 알약으로 분리, 남은 횟수 점 + 범위.', '항상 ‘이 기기만 해제’. 오프라인·원격 미확인 안내. 잠금 화면은 ‘알람’만.', '스누즈 → 미니 바로 접힘(공유 요소 전환), 미니 바 탭 → 다시 펼침.'], [['가사 화면(커버 색 전면)', M.npLyrics], ['재생 화면 진행선·컨트롤', M.npPodcast], ['재생 화면 + 토스트', M.npToast], ['DJ 전면 색', M.npDJ]]],
    together: ['함께', ['라이브러리 목록 문법: 칩(전체/내가 관리/참여 중) + 정사각 커버 행.', '그룹 커버 = 멤버 수만큼 겹친 원(블렌드 원리, 자체 일러스트).', '받은 초대는 닫을 수 있는 프로모 카드. 순위·미응답 표시 없음.'], [['라이브러리', M.library], ['블렌드 머리', M.blendHead]]],
    group: ['그룹 상세', ['블렌드/플레이리스트 머리: 커버 색 그라데이션 + 큰 커버 + 초대형 제목 + 액션 줄 + 큰 원형 주 버튼(+ 새 그룹 알람, 관리자만).', '스크롤하면 커버가 줄고 제목이 상단 바로 옮겨짐(스크롤 연동).', '지금 회차 = 잼 참여자 목록. 공개 OFF 멤버는 ‘비공개’ 자물쇠 칩, 내 행은 본인에게만 보임.', '알람 목록 = 트랙 목록(작성자 아바타 = 블렌드 기여자 아바타).'], [['블렌드 머리', M.blendHead], ['블렌드 트랙 기여자', M.blendTracks], ['잼 참여자', M.jamDetails], ['잼 대기열 기여자', M.jamQueue]]],
    invite: ['초대', ['블렌드 초대 화면: 겹친 원 + 큰 제목 + 설명 + 흰 알약.', '공유 시트: 미리보기 카드 + 색 견본 + 목적지 줄(자체 일반 아이콘, 타사 로고 없음).', '링크만으로 가입·울림 없음, 7일 만료·회수.'], [['블렌드 초대', M.blendCreate], ['잼 초대 시트', M.jamInvite], ['공유 시트', M.share]]],
    join: ['초대 미리보기', ['웹 ‘블렌드 참여’ 화면 구성: 겹친 원(초대자 + 그룹) + 큰 제목 + 하단 고지.', '공유되는 정보·멤버 수·알람 수 → 표시 이름 → 가입. 비로그인이면 16+ → Google.', '가입 후 모든 알람 꺼짐에서 골라 참여.'], [['웹 블렌드 참여', M.webBlend], ['블렌드 만들기', M.blendCreate]]],
    joinpick: ['참여할 알람 고르기', ['가입 직후 모든 그룹 알람 OFF. 켠 것만 이 기기에 예약.'], [['잼 그룹 추천', M.jamRecs]]],
    history: ['기록', ['날짜 머리 + 이벤트 아이콘 정사각(‘새 에피소드’ 타일 문법) 행 + 필터 칩.', '상단 스토리 타일 → 주간 요약 스토리(제안). 내 기록만 사용, 다른 멤버·비공개 멤버 정보 없음.', '그룹 명령 적용은 내 응답과 구분. ‘해제는 기상 증명이 아님’ 고정 문구.'], [['라이브러리 행', M.library], ['랩드 큰 숫자', M.wrapNum], ['랩드 요약 카드', M.wrapCard]]],
    story: ['주간 요약 스토리 (제안)', ['분절 진행 막대(5초) + 일시정지·닫기, 왼쪽/오른쪽 탭으로 이동, 길게 누르면 멈춤.', '큰 숫자는 스프링으로 튀어나오며 카운트업. 슬라이드마다 배경색 전환.', '공유 버튼은 PRD 밖 → ‘제안’ 표시만, 동작 안 함.'], [['블렌드 스토리(진행 막대)', M.blendStory], ['랩드 큰 숫자', M.wrapNum], ['랩드 대표 곡', M.wrapSong], ['랩드 요약 카드', M.wrapCard]]],
    settings: ['설정·기기', ['기기 목록 = 연결 기기 선택 목록 문법(이 기기 강조색, 아이콘 + 상태).', '준비 상태 체크 + 해결 + 1분 시험 울림 → “실제로 들렸나요?”.', '그룹별 응답 공개(기본 OFF), 원격 허용 목록·철회 설명.'], [['재생 대기열 시트', M.queue], ['아티스트 메뉴 시트', M.artistSheet]]],
    web: ['웹 관리', ['웹 플레이어 3단: 왼쪽 라이브러리 패널(칩 + 목록) · 본문(커버 색 머리 + 표) · 오른쪽 편집 패널.', '하단 재생 바 자리 = 현재 회차 조회 전용 바(해제·스누즈 버튼 없음).', '상단 고정 배너 “이 브라우저는 알람을 울리지 않아요”. 저장 → 적용 대기 → 적용됨.'], [['웹 빈 라이브러리', M.webEmpty], ['웹 라이브러리', M.webLib], ['웹 플레이리스트 표', M.webPlaylist]]],
  };
  LA.MOBBIN = M;

  /* ── 정렬 ── */
  LA.sortedAlarms = function (s) {
    const list = s.alarms.slice(), now = new Date();
    const k = s.prefs.sort;
    if (k === 'time') list.sort((a, b) => a.h * 60 + a.m - (b.h * 60 + b.m));
    else if (k === 'name') list.sort((a, b) => a.name.localeCompare(b.name, 'ko'));
    else if (k === 'recent') list.sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
    else list.sort((a, b) => {
      const x = LA.isOn(a) ? LA.nextOccurrence(a, now) : null, y = LA.isOn(b) ? LA.nextOccurrence(b, now) : null;
      return (x ? x.getTime() : 9e15) - (y ? y.getTime() : 9e15);
    });
    return list;
  };

  /* ── 주간 요약(내 기록만) ── */
  LA.weekly = function (s) {
    const since = Date.now() - 7 * DAY;
    const ev = s.history.filter((e) => e.ts >= since && e.type !== 'test');
    const occ = new Map();
    for (const e of ev) {
      const key = (e.alarmId || e.alarm) + '|' + LA.dayKey(new Date(e.ts));
      const o = occ.get(key) || { types: new Set(), alarm: e.alarm, alarmId: e.alarmId, snz: 0 };
      o.types.add(e.type); if (e.type === 'snooze') o.snz++;
      occ.set(key, o);
    }
    let direct = 0, afterSnooze = 0, timeout = 0, other = 0, snz = 0, snzOcc = 0;
    const per = new Map();
    for (const o of occ.values()) {
      const pk = o.alarmId || o.alarm;
      per.set(pk, { n: (per.get(pk) ? per.get(pk).n : 0) + 1, alarm: o.alarm, alarmId: o.alarmId });
      if (o.types.has('timeout')) timeout++;
      else if (o.types.has('dismiss') && o.snz) afterSnooze++;
      else if (o.types.has('dismiss')) direct++;
      else other++;
      if (o.snz) { snz += o.snz; snzOcc++; }
    }
    let top = null; for (const v of per.values()) if (!top || v.n > top.n) top = v;
    return { rings: occ.size, direct, afterSnooze, timeout, other, snoozes: ev.filter((e) => e.type === 'snooze').length,
      groupApplied: ev.filter((e) => e.type === 'groupApplied').length, snoozeAvg: snzOcc ? snz / snzOcc : 0, top };
  };

  /* ── 뷰어 ── */
  let phone, stage, notesEl, webEl = null;
  const SCREENS = [['welcome', '01 첫 시작'], ['today', '02 오늘'], ['edit', '03 알람 편집'], ['ring', '04 울림'], ['together', '05 함께'], ['group', '06 그룹 상세'],
    ['invite', '07 초대'], ['join', '08 초대 미리보기'], ['history', '09 기록'], ['story', '10 주간 요약(제안)'], ['settings', '11 설정·기기'], ['web', '12 웹 관리']];
  function buildViewer() {
    const root = $('#viewer');
    const tbtn = (id, label, on, fn) => h('button', { id, 'aria-pressed': String(!!on), onclick: fn }, label);
    const bar = h('div', { class: 'vbar', role: 'toolbar', 'aria-label': '시안 도구' },
      h('span', { class: 'brand' }, LA.logo(26), 'let’s alarm', h('small', null, '· Spotify 패턴 시안')),
      h('label', { class: 'sr', for: 'v-screen' }, '화면'),
      h('select', { id: 'v-screen', onchange: (e) => jump(e.target.value) }, SCREENS.map(([v, t]) => h('option', { value: v }, t))),
      tbtn('v-theme', '라이트', U.theme === 'light', () => LA.setTheme(U.theme === 'dark' ? 'light' : 'dark')),
      tbtn('v-off', '오프라인', U.offline, () => LA.setOffline(!U.offline)),
      tbtn('v-lock', '잠금 화면', U.locked, () => { U.locked = !U.locked; syncBar(); if (U.npOpen) LA.renderNP(); LA.render(); }),
      tbtn('v-multi', '동시 울림', U.multi, () => { U.multi = !U.multi; syncBar(); if (U.npOpen) LA.renderNP(); }),
      tbtn('v-motion', '모션 축소', document.documentElement.dataset.motion === 'reduce', () => { const r = document.documentElement.dataset.motion === 'reduce'; if (r) delete document.documentElement.dataset.motion; else document.documentElement.dataset.motion = 'reduce'; syncBar(); }),
      h('button', { class: 'primary', id: 'v-ring', onclick: () => LA.simulate() }, '울림 시뮬레이션'),
      h('button', { id: 'v-demo', onclick: () => resetTo('demo') }, '데모 데이터'),
      h('button', { id: 'v-first', onclick: () => resetTo('first') }, '첫 실행부터'));
    phone = h('div', { class: 'phone' },
      h('div', { class: 'statusbar', 'aria-hidden': 'true' }, h('span', { class: 'sb-time' }, nowHM()), h('span', { class: 'sb-icons' }, icon('offline', 14), h('span', { class: 'sb-bat' }))),
      h('div', { class: 'screen-host' }),
      h('div', { class: 'toast-host', 'aria-live': 'polite' }));
    stage = h('div', { class: 'stage' }, h('div', { class: 'frame-fit', id: 'fit' }, h('div', { class: 'phone-shell' }, phone)));
    notesEl = h('aside', { class: 'notes', 'aria-label': '디자인 노트' });
    root.append(bar, h('main', { class: 'vmain' }, stage, notesEl));
    window.addEventListener('resize', fit);
  }
  function syncBar() {
    const set = (id, v) => { const b = $('#' + id); if (b) b.setAttribute('aria-pressed', String(!!v)); };
    set('v-theme', U.theme === 'light'); set('v-off', U.offline); set('v-lock', U.locked); set('v-multi', U.multi);
    set('v-motion', document.documentElement.dataset.motion === 'reduce');
    const sb = $('.statusbar .sb-icons .ic'); if (sb) sb.style.display = U.offline ? '' : 'none';
  }
  function fit() {
    const f = $('#fit'); if (!f) return;
    const web = U.route.screen === 'web';
    const avail = stage.clientWidth || 800;
    const s = web ? Math.min(1, avail / 1180) : Math.min(1, (window.innerHeight - 96) / 935);
    U.scale = document.documentElement.classList.contains('bare') ? 1 : Math.max(0.5, s);
    f.style.transform = U.scale < 1 ? 'scale(' + U.scale + ')' : '';
    f.style.marginBottom = U.scale < 1 ? -(f.offsetHeight * (1 - U.scale)) + 'px' : '';
  }
  function renderNotes() {
    const k = U.storyOpen ? 'story' : U.npOpen ? 'ring' : U.route.screen;
    const n = NOTES[k] || NOTES.today;
    notesEl.replaceChildren(h('h2', null, n[0]), h('ul', null, n[1].map((t) => h('li', null, t))),
      h('h3', null, '근거 Mobbin 화면(Spotify iOS/web)'), h('ul', null, n[2].map(([t, u]) => h('li', null, h('a', { href: u, target: '_blank', rel: 'noopener noreferrer' }, t)))),
      h('h3', null, '정책 고정'), h('ul', null, h('li', null, '오늘/함께/기록 3탭 · 로그인 없는 로컬 알람 · 16+ 확인 + Google'), h('li', null, '참여·응답 공개·원격 허용 기본 꺼짐'), h('li', null, '해제는 기상 증명이 아님 · 웹은 울리지 않음')));
    const sel = $('#v-screen');
    if (sel) sel.value = SCREENS.some(([v]) => v === k) ? k : U.route.screen;
  }
  function writeHash() {
    const p = new URLSearchParams();
    p.set('screen', U.storyOpen ? 'story' : U.npOpen ? 'ring' : U.route.screen);
    if (U.route.params.id) p.set('id', U.route.params.id);
    if (U.theme !== 'dark') p.set('theme', U.theme);
    if (U.offline) p.set('offline', '1');
    if (U.locked) p.set('lock', '1');
    if (document.documentElement.classList.contains('bare')) p.set('bare', '1');
    history.replaceState(null, '', '#' + p.toString());
  }
  function resetTo(kind) {
    closeAllLayers(); closeStory(true); removeNP();
    LA.S = LA.data.reset(kind); LA.commit();
    Object.assign(U, { ring: null, npOpen: false, delivery: null, stack: [], mine: kind === 'first' ? {} : { 'g-run': { state: 'dismissed', at: '06:31' } }, promoClosed: false });
    U.route = { screen: kind === 'first' ? 'welcome' : 'today', params: {} };
    LA.render(); focusTitle();
  }
  function jump(v) {
    closeAllLayers(); closeStory(true);
    if (v === 'ring') { if (U.route.screen === 'web' || U.route.screen === 'welcome') { U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); } LA.simulate(); return; }
    if (v === 'story') { U.route = { screen: 'history', params: {} }; U.stack = []; LA.render(); if (LA.S.history.length) LA.openStory(null); return; }
    removeNP(); U.npOpen = false;
    if (v === 'edit') { U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); LA.openEdit(LA.S.alarms.find((a) => a.kind === 'group') ? LA.S.alarms.find((a) => a.kind === 'group').id : null); return; }
    const params = v === 'group' || v === 'invite' ? { id: (LA.S.groups[0] || {}).id } : v === 'join' ? { inv: (LA.S.invites[0] || {}).id } : {};
    if ((v === 'group' || v === 'invite') && !LA.S.groups.length) { LA.toast('그룹이 없어요 — 데모 데이터에서 볼 수 있어요'); return; }
    U.stack = ['today', 'together', 'history', 'web', 'welcome'].includes(v) ? [] : [{ screen: v === 'join' ? 'together' : v === 'settings' ? 'today' : 'together', params: {} }];
    U.route = { screen: v, params };
    LA.render(); focusTitle();
  }
  LA.setTheme = function (t) {
    U.theme = t; document.documentElement.dataset.theme = t; syncBar(); LA.render(); if (U.npOpen) LA.renderNP();
  };
  LA.setOffline = function (v) {
    U.offline = v; syncBar();
    if (!v) {
      let n = 0; LA.S.alarms.forEach((a) => { if (a.syncPending) { a.syncPending = false; n++; } }); LA.commit();
      if (U.delivery && U.delivery.phase === 'sending') finishDelivery();
      LA.toast(n ? '다시 연결됐어요 · ' + n + '개 동기화 완료' : '다시 연결됐어요');
    } else LA.toast('오프라인 — 이 기기 알람은 그대로 울려요');
    LA.render(); if (U.npOpen) LA.renderNP();
  };

  /* ── 렌더 ── */
  let lastKey = '';
  LA.render = function () {
    const r = U.route, web = r.screen === 'web';
    phone.parentNode.style.display = web ? 'none' : '';
    if (web) {
      const nw = LA.V.web();
      if (webEl) webEl.replaceWith(nw); else $('#fit').appendChild(nw);
      webEl = nw;
    } else if (webEl) { webEl.remove(); webEl = null; }
    if (!web) {
      const ae = document.activeElement, fid = ae && ae.id && phone.contains(ae) ? ae.id : null;
      const host = $('.screen-host', phone);
      const key = r.screen + JSON.stringify(r.params);
      const old = $('.scroll', host), top = old && key === lastKey ? old.scrollTop : 0;
      const view = (LA.V[r.screen] || LA.V.today)(r.params || {});
      host.replaceChildren(view);
      const sc = $('.scroll', view); if (sc && top) sc.scrollTop = top;
      if (sc) bindCollapse(view, sc);
      lastKey = key;
      $$('.tabbar, .mini', phone).forEach((n) => n.remove());
      const toastHost = $('.toast-host', phone);
      if (!NO_TAB.has(r.screen)) phone.insertBefore(LA.V.tabbar(['today', 'together', 'history'].includes(r.screen) ? r.screen : r.screen === 'group' || r.screen === 'invite' || r.screen === 'join' ? 'together' : r.screen === 'settings' ? 'today' : ''), toastHost);
      const mini = !NO_TAB.has(r.screen) ? LA.V.mini() : null;
      if (mini) phone.insertBefore(mini, toastHost);
      $('.statusbar', phone).classList.toggle('on-photo', U.npOpen || !!U.storyOpen || (r.screen === 'welcome' && U.theme === 'dark'));
      if (fid && !document.getElementById(fid)) { /* 사라진 컨트롤: 포커스 유지 안 함 */ } else if (fid) document.getElementById(fid).focus({ preventScroll: true });
      tick(true);
    }
    U.stagger = false;
    $('.vmain').classList.toggle('wide', web);
    renderNotes(); writeHash(); fit();
  };
  LA.rerenderKeep = () => LA.render();
  function focusTitle() {
    const t = $('.scr-title', phone);
    if (t) t.focus({ preventScroll: true });
  }

  /* 스크롤 연동 머리: 커버 축소·제목 이동·상단 바 채움 */
  function bindCollapse(view, sc) {
    const sub = $('.subhead:not(.solid)', view), art = $('.ghead .art', view), ttl = $('.ghead h1', view), eh = $('.edithead', view);
    if (!sub && !eh) return;
    let raf = 0;
    const upd = () => {
      raf = 0;
      const y = sc.scrollTop;
      const p = Math.min(1, Math.max(0, (y - 140) / 120)), p2 = Math.min(1, Math.max(0, (y - 230) / 50));
      if (sub) { sub.style.setProperty('--p', p.toFixed(3)); sub.style.setProperty('--p2', p2.toFixed(3)); }
      if (eh) eh.style.setProperty('--p', Math.min(1, y / 120).toFixed(3));
      if (art) { art.style.setProperty('--art-s', (1 - Math.min(0.3, y / 600)).toFixed(3)); art.style.setProperty('--art-o', (1 - Math.min(1, y / 260)).toFixed(3)); }
      if (ttl) ttl.style.setProperty('--ttl-o', (1 - p2).toFixed(3));
    };
    sc.addEventListener('scroll', () => { if (!raf) raf = requestAnimationFrame(upd); }, { passive: true });
    upd();
  }

  /* ── 내비게이션(View Transitions API) ── */
  let vtTok = 0;
  function transition(kind, fn) {
    if (LA.reduced() || !document.startViewTransition || U.route.screen === 'web') { fn(); return Promise.resolve(); }
    const tok = ++vtTok;
    document.documentElement.dataset.vt = kind;
    const t = document.startViewTransition(() => fn());
    // 앞선 전환이 늦게 끝나도 지금 전환의 방향 표시를 지우지 않게 토큰으로 구분
    return t.finished.catch(() => {}).finally(() => { if (tok === vtTok) delete document.documentElement.dataset.vt; });
  }
  LA.go = function (screen, params = {}, mode = 'push') {
    closeAllLayers();
    if (mode === 'push') U.stack.push(U.route);
    if (mode === 'tab') { if (U.route.screen === screen && !U.stack.length) { const sc = $('.scroll', phone); if (sc) sc.scrollTo({ top: 0, behavior: LA.reduced() ? 'auto' : 'smooth' }); return; } U.stack = []; }
    const kind = mode === 'tab' ? 'tab' : mode === 'replace' ? 'tab' : mode;
    U.route = { screen, params };
    transition(kind, () => LA.render()).then(focusTitle);
    focusTitle();
  };
  LA.back = function (mode = 'pop') {
    closeAllLayers();
    U.route = U.stack.pop() || { screen: 'today', params: {} };
    transition(mode, () => LA.render()).then(focusTitle);
    focusTitle();
  };

  /* ── 편집 ── */
  LA.openEdit = function (id, preset) {
    const s = LA.S, a = id && s.alarms.find((x) => x.id === id);
    U.draft = a ? JSON.parse(JSON.stringify(a)) : Object.assign({
      id: null, kind: 'personal', name: '', h: 7, m: 0, days: [1, 2, 3, 4, 5], enabled: true, cover: s.alarms.length % LA.PALETTES.length, snoozeMin: 5, sound: true, vibrate: true,
      joined: false, dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false, groupId: null,
    }, preset || {});
    LA.go('edit', { id: id || '' }, 'up');
  };
  LA.closeEdit = () => LA.back('down');
  LA.patchEdit = function (coverChanged) {
    const d = U.draft;
    const big = $('#ed-big'); if (big) big.textContent = LA.fmtTime(d.h, d.m);
    const pv = $('#ed-preview'); if (pv) pv.replaceChildren(...LA.V.previewItems(d));
    if (coverChanged) {
      const img = $('#ed-cover img'); if (img) img.src = LA.coverURL('sun', d.cover, d.h);
      const tone = LA.tone('sun', d.cover, d.h);
      const scr = $('.screen-host .scr'); if (scr) scr.style.setProperty('--tone', tone);
      const t = $('#ed-tint'); if (t) t.style.setProperty('--tone', tone);
    }
  };

  /* ── 동작 ── */
  LA.act = {
    toggle(id, v) {
      const s = LA.S, a = s.alarms.find((x) => x.id === id);
      if (!a) return;
      if (a.kind === 'group') a.joined = v; else a.enabled = v;
      if (U.offline && s.signedIn) a.syncPending = true;
      LA.commit();
      if (v) $$('[data-thumb="' + id + '"]').forEach((t) => { t.classList.remove('pop'); void t.offsetWidth; t.classList.add('pop'); });
      const n = LA.nextOccurrence(a);
      LA.toast(a.kind === 'group' ? (v ? '‘' + a.name + '’에 참여해요 · ' + (n ? LA.fmtLeft(n - Date.now()) + ' 울려요' : '') : '‘' + a.name + '’ 참여를 껐어요 · 이 기기 예약 취소')
        : (v ? LA.fmtTime(a.h, a.m) + ' 켜짐 · ' + (n ? LA.fmtLeft(n - Date.now()) + ' 울려요' : '') : LA.fmtTime(a.h, a.m) + ' 꺼짐'));
      LA.later(() => LA.render(), 300);
    },
    pref(k, v) {
      LA.S.prefs[k] = v; LA.commit(); U.stagger = true;
      LA.later(() => LA.render(), 120);
    },
    saveDraft() {
      const s = LA.S, d = U.draft;
      if (!(d.h >= 0 && d.h <= 23 && d.m >= 0 && d.m <= 59)) { LA.toast('시간을 확인해 주세요 (0–23시, 0–59분)'); return; }
      if (d.kind === 'group' && !d.groupId) { LA.toast('그룹을 골라 주세요'); return; }
      const wasEmpty = !s.alarms.length;
      d.name = (d.name || '').trim() || '알람';
      const offlineDraft = U.offline && (d.kind === 'group' || s.signedIn);
      if (d.id) {
        const a = s.alarms.find((x) => x.id === d.id);
        Object.assign(a, d, { syncPending: offlineDraft || a.syncPending });
      } else {
        const a = Object.assign({}, d, { id: (d.kind === 'group' ? 'g-' : 'a-') + Date.now().toString(36), createdAt: Date.now(), syncPending: offlineDraft, author: d.kind === 'group' ? 'me' : undefined });
        if (d.kind === 'personal') a.enabled = true;
        s.alarms.push(a); d.id = a.id;
      }
      LA.commit();
      const a = s.alarms.find((x) => x.id === d.id), n = LA.isOn(a) ? LA.nextOccurrence(a) : null;
      LA.back('down');
      LA.toast(offlineDraft && d.kind === 'group' ? '오프라인 — 그룹 일정은 초안으로 보관했어요. 연결되면 저장돼요'
        : '저장했어요 · ' + (n ? '다음 울림 ' + LA.fmtDate(n) + ' ' + LA.fmtTime(a.h, a.m) : a.kind === 'group' && !a.joined ? '참여를 켜야 울려요' : '꺼져 있어요'),
      { action: '보기', onAction: () => LA.openEdit(a.id) });
      if (wasEmpty && LA.readinessIssues(s).length) setTimeout(() => LA.readinessSheet(), LA.reduced() ? 0 : 520);
    },
    fix(k) {
      if (k === 'notif') { LA.systemDialog(); return; }
      LA.S.readiness[k] = true; LA.commit(); LA.render();
      LA.toast('시스템 설정에서 바꿨어요 (모사)');
    },
    join(invId) {
      const s = LA.S;
      if (!s.signedIn) { U.pendingJoin = invId; LA.ageSheet(); return; }
      const inv = s.invites.find((x) => x.id === invId);
      if (!inv) return;
      const gid = 'grp-' + invId;
      const nm = (U.joinName || s.me.name).trim() || s.me.name;
      const others = ['서아', '준서', '유나', '태민', '하윤'].slice(0, Math.max(0, inv.members - 2));
      s.groups.push({ id: gid, name: inv.group, cover: inv.cover, role: 'member', shareMine: false, updated: nowHM(),
        members: [{ id: 'm-inv', name: inv.inviter, role: 'Owner', share: false }, ...others.map((o, i) => ({ id: 'm-x' + i, name: o, role: 'Member', share: false })), { id: 'me', name: nm, role: 'Member', share: false, state: 'self' }] });
      inv.alarms.forEach((al, i) => s.alarms.push({ id: 'g-' + invId + i, kind: 'group', groupId: gid, author: 'm-inv', name: al.name, h: al.h, m: al.m, days: al.days, joined: false,
        cover: (inv.cover + i + 1) % LA.PALETTES.length, snoozeMin: 5, sound: true, vibrate: true, dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false, createdAt: Date.now() }));
      s.invites = s.invites.filter((x) => x.id !== invId);
      U.pendingJoin = null; LA.commit();
      LA.go('joinpick', { id: gid }, 'replace');
      LA.toast('‘' + inv.group + '’에 가입했어요 · 모든 알람은 꺼져 있어요');
    },
  };

  LA.consent = function (kind, v, btn) {
    const d = U.draft, field = kind === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze', scope = kind === 'dismiss' ? 'dismissScope' : 'snoozeScope';
    const stored = d.id && LA.S.alarms.find((x) => x.id === d.id);
    const word = kind === 'dismiss' ? '해제' : '스누즈';
    if (!v) {
      d[field] = false; if (d[scope] === 'group') d[scope] = 'self';
      if (stored) { stored[field] = false; if (stored[scope] === 'group') stored[scope] = 'self'; LA.commit(); }
      LA.toast(word + ' 허용을 철회했어요 · 이 기기에서 바로 막혀요. 꺼져 있던 기기에 닿기 전 도착한 명령은 막을 수 없어요');
      LA.later(LA.rerenderKeep, 260);
      return;
    }
    btn.setAttribute('aria-checked', 'false');
    LA.sheet((ctx) => {
      const ok = h('button', { class: 'pill accent block', id: 'risk-ok', disabled: true, onclick: () => {
        d[field] = true; if (stored) { stored[field] = true; LA.commit(); }
        ctx.close(); LA.toast(word + ' 수신을 허용했어요 · ‘그룹 전체’ 범위도 고를 수 있어요'); LA.later(LA.rerenderKeep, 200);
      } }, '허용');
      return [
        h('h2', { id: 'risk-ttl' }, '다른 멤버가 내 알람을 ' + word + '할 수 있게 할까요?'),
        h('p', { class: 'lead' }, kind === 'dismiss'
          ? '동의한 멤버가 ‘그룹 전체’로 해제하면 이 알람이 내 기기에서도 꺼져요. 내가 아직 깨지 않았어도 꺼질 수 있어 늦잠 위험이 있어요.'
          : '동의한 멤버가 ‘그룹 전체’로 스누즈하면, 지금 울리는 중일 때만 내 알람도 미뤄져요. 다른 멤버는 회차당 최대 2회, 내가 직접 쓸 1회는 남겨 둬요.'),
        h('div', { class: 'note warn' }, icon('warn'), h('span', null, h('b', null, '그룹 전체 성공을 보장하지 않아요. '), '오프라인 기기나 동의하지 않은 멤버에게는 적용되지 않아요. 언제든 끌 수 있어요.')),
        h('label', { class: 'checkrow' }, h('input', { type: 'checkbox', id: 'risk-chk', onchange: (e) => { ok.disabled = !e.target.checked; } }), '늦잠 위험을 이해했어요'),
        ok, h('button', { class: 'textbtn', style: { width: '100%', justifyContent: 'center' }, id: 'risk-no', onclick: () => ctx.close() }, '취소')];
    }, { label: word + ' 수신 허용' });
  };

  LA.shareToggle = function (gid, v, btn) {
    const g = LA.S.groups.find((x) => x.id === gid);
    if (!v) { g.shareMine = false; LA.commit(); LA.toast('비공개로 바꿨어요 · 지난 응답도 그룹에서 숨겨요'); LA.later(LA.render, 260); return; }
    btn.setAttribute('aria-checked', 'false');
    LA.sheet((ctx) => [
      h('h2', null, '‘' + g.name + '’에 내 응답을 공개할까요?'),
      h('p', { class: 'lead' }, '공개하면 멤버들이 현재 회차의 내 해제·스누즈와 시각, 내가 받은 그룹 명령 적용을 볼 수 있어요. 원격 해제·스누즈 허용과는 별개예요.'),
      h('div', { class: 'note' }, icon('info'), h('span', null, '해제는 기상 증명이 아니에요. 순위나 미응답 비교는 보여 주지 않아요. 끄면 지난 기록도 그룹에서 숨겨요.')),
      h('button', { class: 'pill accent block', id: 'share-ok', onclick: () => { g.shareMine = true; LA.commit(); ctx.close(); LA.toast('내 응답을 공개해요'); LA.later(LA.render, 200); } }, '공개하기'),
      h('button', { class: 'textbtn', style: { width: '100%', justifyContent: 'center' }, id: 'share-no', onclick: () => ctx.close() }, '취소')], { label: '응답 공개' });
  };

  /* ── 시트·대화상자·토스트 ── */
  function trapTarget() {
    if (U.storyOpen) return $('.story', phone);
    if (U.layers.length) return U.layers[U.layers.length - 1].panel;
    if (U.npOpen) return $('.np', phone);
    return null;
  }
  function focusables(root) { return $$('button:not(:disabled), input:not(:disabled), select, a[href], [tabindex="0"]', root).filter((e) => e.offsetParent !== null || e === document.activeElement); }
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Tab') {
      const t = trapTarget(); if (!t) return;
      const f = focusables(t); if (!f.length) return;
      const i = f.indexOf(document.activeElement);
      if (e.shiftKey && (i <= 0)) { e.preventDefault(); f[f.length - 1].focus(); }
      else if (!e.shiftKey && (i === f.length - 1 || i === -1)) { e.preventDefault(); f[0].focus(); }
    } else if (e.key === 'Escape') {
      if (U.layers.length) { U.layers[U.layers.length - 1].close(); e.preventDefault(); }
      else if (U.storyOpen) { closeStory(); e.preventDefault(); }
      else if (U.npOpen && U.ring && U.ring.phase === 'snoozed') { LA.collapseNP(); e.preventDefault(); }
    } else if (U.storyOpen && !U.layers.length && (e.key === 'ArrowRight' || e.key === 'ArrowLeft')) {
      storyStep(e.key === 'ArrowRight' ? 1 : -1); e.preventDefault();
    }
  });

  LA.sheet = function (build, opts = {}) {
    const layer = h('div', { class: 'layer' });
    const scrim = h('button', { class: 'scrim', tabindex: '-1', 'aria-label': '닫기' });
    const sheet = h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-label': opts.label || '시트' });
    const grab = h('button', { class: 'grab', 'aria-label': '시트 닫기' });
    const body = h('div', { class: 'body' });
    sheet.append(grab, body); layer.append(scrim, sheet);
    const prev = document.activeElement;
    let closed = false;
    const ctx = {
      panel: sheet,
      close(after) {
        if (closed) return; closed = true;
        U.layers = U.layers.filter((x) => x !== ctx);
        LA.anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 180, easing: 'linear' });
        LA.anim(sheet, [{ transform: getComputedStyle(sheet).transform === 'none' ? 'translateY(0)' : getComputedStyle(sheet).transform }, { transform: 'translateY(100%)' }], { duration: 220, easing: 'cubic-bezier(.4,0,1,1)' })
          .then(() => { layer.remove(); if (prev && prev.isConnected) prev.focus({ preventScroll: true }); else focusTitle(); if (typeof after === 'function') after(); if (opts.onClose) opts.onClose(); });
      },
    };
    scrim.addEventListener('click', () => ctx.close());
    body.append(...[].concat(build(ctx)).filter(Boolean));
    phone.appendChild(layer);
    U.layers.push(ctx);
    const sp = LA.spring({ stiffness: 380, damping: 36 });
    LA.anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 200, easing: 'linear' });
    LA.anim(sheet, [{ transform: 'translateY(100%)' }, { transform: 'translateY(0)' }], { duration: sp.duration, easing: sp.easing, fill: 'none' });
    // 끌어내려 닫기
    let y0 = null, dy = 0, t0 = 0, moved = false;
    grab.addEventListener('pointerdown', (e) => { y0 = e.clientY; t0 = performance.now(); moved = false; grab.setPointerCapture(e.pointerId); });
    grab.addEventListener('pointermove', (e) => { if (y0 == null) return; dy = Math.max(0, (e.clientY - y0) / U.scale); if (dy > 4) moved = true; sheet.style.transform = 'translateY(' + dy + 'px)'; });
    grab.addEventListener('pointerup', () => {
      if (y0 == null) return;
      const v = dy / Math.max(1, performance.now() - t0);
      y0 = null;
      if (!moved) { sheet.style.transform = ''; ctx.close(); return; }
      if (dy > 90 || v > 0.6) ctx.close();
      else { const s2 = LA.spring({ stiffness: 520, damping: 34 }); LA.anim(sheet, [{ transform: 'translateY(' + dy + 'px)' }, { transform: 'translateY(0)' }], { duration: s2.duration, easing: s2.easing, fill: 'none' }); sheet.style.transform = ''; }
      dy = 0;
    });
    const f = focusables(body)[0]; (f || grab).focus({ preventScroll: true });
    return ctx;
  };

  LA.dialog = function ({ title, body, ok, cancel = '취소', onOk, onCancel, id = 'dlg' }) {
    const layer = h('div', { class: 'layer' });
    const scrim = h('div', { class: 'scrim' });
    const prev = document.activeElement;
    let closed = false;
    const ctx = {
      panel: null,
      close(after) {
        if (closed) return; closed = true;
        U.layers = U.layers.filter((x) => x !== ctx);
        LA.anim(layer, [{ opacity: 1 }, { opacity: 0 }], { duration: 150, easing: 'linear' }).then(() => {
          layer.remove(); if (prev && prev.isConnected) prev.focus({ preventScroll: true }); else focusTitle(); if (typeof after === 'function') after();
        });
      },
    };
    const dlg = h('div', { class: 'dialog', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': id + '-t', 'aria-describedby': id + '-b' },
      h('h2', { id: id + '-t' }, title), h('p', { id: id + '-b' }, body),
      h('button', { class: 'pill primary', id: id + '-ok', onclick: () => ctx.close(onOk) }, ok),
      cancel ? h('button', { class: 'textbtn', id: id + '-no', onclick: () => ctx.close(onCancel) }, cancel) : null);
    ctx.panel = dlg;
    layer.append(scrim, h('div', { class: 'dialog-wrap' }, dlg));
    phone.appendChild(layer); U.layers.push(ctx);
    const sp = LA.spring({ stiffness: 520, damping: 30 });
    LA.anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 160, easing: 'linear' });
    LA.anim(dlg, [{ transform: 'scale(.9)', opacity: 0 }, { transform: 'scale(1)', opacity: 1 }], { duration: sp.duration, easing: sp.easing, fill: 'none' });
    $('#' + id + '-ok').focus({ preventScroll: true });
    return ctx;
  };
  function closeAllLayers() { U.layers.slice().forEach((l) => { l.close(); }); }

  let toastTimer = 0;
  LA.toast = function (msg, opts = {}) {
    const host = $('.toast-host', phone);
    if (!host) return;
    clearTimeout(toastTimer);
    const el = h('div', { class: 'toast' }, h('span', { class: 'msg' }, msg),
      opts.action ? h('button', { class: 'textbtn act', id: 'toast-act', onclick: () => { hide(); opts.onAction(); } }, opts.action) : null);
    host.replaceChildren(el);
    host.style.bottom = NO_TAB.has(U.route.screen) ? '24px' : $('.mini', phone) ? '152px' : '96px';
    const sp = LA.spring({ stiffness: 500, damping: 30 });
    LA.anim(el, [{ transform: 'translateY(24px)', opacity: 0 }, { transform: 'translateY(0)', opacity: 1 }], { duration: sp.duration, easing: sp.easing, fill: 'none' });
    const hide = () => LA.anim(el, [{ opacity: 1 }, { opacity: 0, transform: 'translateY(8px)' }], { duration: 160, easing: 'linear' }).then(() => el.remove());
    toastTimer = setTimeout(hide, opts.long ? 5200 : 3400);
  };

  /* ── 시트 모음 ── */
  LA.sortSheet = function () {
    const opts = [['next', '다음 울림 순'], ['time', '시각 순'], ['name', '이름 순'], ['recent', '최근 추가 순']];
    LA.sheet((ctx) => [h('h2', null, '정렬 기준'), h('ul', { class: 'menu radio-list', role: 'radiogroup', 'aria-label': '정렬 기준' }, opts.map(([v, t]) => h('li', null,
      h('button', { role: 'radio', 'aria-checked': String(LA.S.prefs.sort === v), id: 'so-' + v, onclick: () => ctx.close(() => LA.act.pref('sort', v)) }, t, h('span', { class: 'chk' }, icon('check'))))))], { label: '정렬 기준' });
  };
  LA.alarmMenu = function (id) {
    const a = LA.S.alarms.find((x) => x.id === id), g = a.kind === 'group' ? LA.groupOf(LA.S, a) : null;
    const canDel = a.kind === 'personal' || (g && g.role !== 'member');
    LA.sheet((ctx) => [
      h('div', { class: 'sheethead' }, h('span', { class: 'thumb' }, LA.alarmCover(a)), h('div', null, h('b', null, a.name + ' ' + LA.fmtTime(a.h, a.m)), h('span', null, LA.fmtDays(a.days) + ' · ' + (g ? g.name : '개인')))),
      h('ul', { class: 'menu' },
        h('li', null, h('button', { id: 'am-edit', onclick: () => ctx.close(() => LA.openEdit(id)) }, icon('edit'), a.kind === 'group' && g.role === 'member' ? '내 설정 열기' : '편집')),
        g ? h('li', null, h('button', { id: 'am-group', onclick: () => ctx.close(() => LA.go('group', { id: g.id })) }, icon('together'), '그룹 보기')) : null,
        h('li', null, h('button', { id: 'am-ring', onclick: () => ctx.close(() => LA.startRing(id)) }, icon('bell'), h('span', null, '지금 울려 보기', h('span', { class: 'sub' }, '시안 시연 · 기록에 남아요')))),
        g ? h('li', null, h('button', { id: 'am-invite', onclick: () => ctx.close(() => LA.go('invite', { id: g.id })) }, icon('userPlus'), '이 그룹에 초대')) : null,
        canDel ? h('li', null, h('button', { class: 'danger', id: 'am-del', onclick: () => ctx.close(() => LA.confirmDelete(id)) }, icon('trash'), '삭제')) : null)], { label: a.name + ' 메뉴' });
  };
  LA.togetherMenu = function () {
    LA.sheet((ctx) => [h('h2', null, '함께'), h('ul', { class: 'menu' },
      h('li', null, h('button', { id: 'tm-new', onclick: () => ctx.close(() => LA.toast('그룹 만들기는 이 시안 범위 밖이에요')) }, icon('plus'), '그룹 만들기')),
      h('li', null, h('button', { id: 'tm-link', onclick: () => ctx.close(() => LA.S.invites[0] ? LA.go('join', { inv: LA.S.invites[0].id }) : LA.toast('열 수 있는 초대가 없어요')) }, icon('link'), '초대 링크 열기')))], { label: '함께 메뉴' });
  };
  LA.groupMenu = function (gid) {
    const g = LA.S.groups.find((x) => x.id === gid);
    LA.sheet((ctx) => [
      h('div', { class: 'sheethead' }, h('span', { class: 'thumb' }, LA.groupCover(g)), h('div', null, h('b', null, g.name), h('span', null, '멤버 ' + g.members.length + '명'))),
      h('ul', { class: 'menu' },
        h('li', null, h('button', { id: 'gm-inv', onclick: () => ctx.close(() => LA.go('invite', { id: gid })) }, icon('userPlus'), '멤버 초대')),
        h('li', null, h('button', { id: 'gm-share', onclick: () => ctx.close(() => { const b = $('#gp-sw-share'); if (b) { b.scrollIntoView({ block: 'center' }); b.focus(); } }) }, icon('lock'), '내 응답 공개 설정')),
        g.role !== 'member' ? h('li', null, h('button', { id: 'gm-revoke', onclick: () => ctx.close(() => LA.toast('초대 링크를 회수했어요 · 새 링크를 만들 수 있어요')) }, icon('link'), '초대 링크 회수')) : null,
        h('li', null, h('button', { class: 'danger', id: 'gm-leave', onclick: () => ctx.close(() => LA.confirmLeave(gid)) }, icon('close'), '그룹 나가기')))], { label: g.name + ' 메뉴' });
  };
  LA.shareSheet = function (gid) {
    const g = LA.S.groups.find((x) => x.id === gid);
    const pal = LA.PALETTES[g.cover].c;
    const bgs = [LA.groupTone(g), pal[3], '#17141C', LA.headerTone(LA.hex(pal[0]), 'dark')];
    let pick = 0;
    LA.sheet(() => {
      const card = h('div', { class: 'sharecard', vars: { '--share-bg': bgs[0] }, 'aria-hidden': 'true' },
        h('span', { class: 'thumb' }, LA.groupCover(g)), h('b', null, g.name), h('span', null, '함께 일어나요 · let’s alarm 초대'));
      const sw = h('div', { class: 'swatches', role: 'radiogroup', 'aria-label': '미리보기 카드 배경' }, bgs.map((c, i) => h('button', { class: 'swatch', role: 'radio', 'aria-checked': String(i === pick), 'aria-label': '배경 ' + (i + 1), id: 'sb-' + i,
        onclick: (e) => { pick = i; card.style.setProperty('--share-bg', c); $$('.swatch', sw).forEach((x) => x.setAttribute('aria-checked', String(x === e.currentTarget))); } }, h('i', { vars: { '--c': c } }))));
      const dest = (id, ic, t, msg) => h('button', { class: 'dest', id, onclick: () => LA.toast(msg) }, h('span', { class: 'c' }, icon(ic)), t);
      return [h('h2', { style: { textAlign: 'center' } }, '초대 링크 공유'), card, sw,
        h('div', { class: 'dests', role: 'group', 'aria-label': '공유 대상' },
          dest('sd-copy', 'link', '링크 복사', '초대 링크를 복사했어요 (시안)'), dest('sd-msg', 'msg', '메시지', '메시지 앱으로 보내요 (시안)'),
          dest('sd-mail', 'mail', '이메일', '이메일로 보내요 (시안)'), dest('sd-more', 'more', '더 보기', '시스템 공유 시트를 열어요 (시안)')),
        h('p', { class: 'fine', style: { margin: '10px 0 0' } }, '링크를 연 사람은 미리보기 후 직접 가입해요 · 7일 뒤 만료')];
    }, { label: '초대 링크 공유' });
  };
  LA.ageSheet = function () {
    LA.sheet((ctx) => [
      h('h2', null, '만 16세 이상인가요?'),
      h('p', { class: 'lead' }, '계정과 그룹 기능은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 받지 않아요. 아니어도 로그인 없이 알람은 계속 쓸 수 있어요.'),
      h('div', { style: { display: 'grid', gap: '10px' } },
        h('button', { class: 'pill block', id: 'age-yes', onclick: () => ctx.close(() => LA.googleSheet()) }, '네, 만 16세 이상이에요'),
        h('button', { class: 'pill ghost block', id: 'age-no', onclick: () => ctx.close(() => { U.pendingJoin = null; LA.S.firstRun = false; LA.commit(); if (U.route.screen === 'welcome') LA.go('today', {}, 'tab'); LA.toast('로그인 없이 계속 써요 · 알람은 이 기기에 저장돼요'); }) }, '아니요'))], { label: '연령 확인' });
  };
  LA.googleSheet = function () {
    LA.sheet((ctx) => [
      h('h2', null, '계정 선택 (모사)'),
      h('p', { class: 'lead' }, '실제 앱은 Android Credential Manager의 Google 계정 선택기를 써요.'),
      h('button', { class: 'acct', id: 'g-acct', onclick: () => ctx.close(afterLogin) }, h('span', { class: 'avatar lg', vars: { '--av': '#FFB067' } }, '지'),
        h('span', null, h('b', null, '지우'), h('span', null, 'jiwoo.demo@example.com'))),
      h('button', { class: 'textbtn', id: 'g-other', onclick: () => LA.toast('다른 계정 추가 (모사)') }, icon('google', 20), '다른 계정 사용')], { label: 'Google 계정 선택' });
  };
  function afterLogin() {
    const s = LA.S;
    s.signedIn = true; s.ageOk = true; s.firstRun = false; LA.commit();
    const local = s.alarms.filter((a) => a.kind === 'personal' && !a.account);
    const next = () => {
      if (U.pendingJoin) { LA.act.join(U.pendingJoin); return; }
      if (U.route.screen === 'welcome') LA.go('together', {}, 'tab'); else LA.render();
      LA.toast('로그인했어요 · 그룹을 만들거나 초대로 가입할 수 있어요');
    };
    if (!local.length) { next(); return; }
    const picked = new Set(local.map((a) => a.id));
    LA.sheet((ctx) => [
      h('h2', null, '이 기기 알람 ' + local.length + '개를 계정으로 옮길까요?'),
      h('p', { class: 'lead' }, '옮긴 알람은 내 다른 알람 기기에도 동기화돼요. 옮기지 않은 알람은 이 기기에만 남아요. 그룹에는 보이지 않아요.'),
      local.map((a) => h('label', { class: 'checkrow' }, h('input', { type: 'checkbox', checked: true, id: 'mg-' + a.id, onchange: (e) => { if (e.target.checked) picked.add(a.id); else picked.delete(a.id); } }),
        LA.fmtTime(a.h, a.m) + ' ' + a.name)),
      h('button', { class: 'pill accent block', id: 'mg-ok', onclick: () => ctx.close(() => { s.alarms.forEach((a) => { if (picked.has(a.id)) a.account = true; }); LA.commit(); next(); LA.toast(picked.size + '개를 계정으로 옮겼어요'); }) }, '선택한 알람 옮기기'),
      h('button', { class: 'textbtn', style: { width: '100%', justifyContent: 'center' }, id: 'mg-no', onclick: () => ctx.close(next) }, '이 기기에만 두기')], { label: '로컬 알람 이전' });
  }
  LA.readinessSheet = function () {
    const issues = LA.readinessIssues(LA.S);
    LA.sheet((ctx) => [h('h2', null, '울릴 준비가 됐는지 확인할까요?'),
      h('p', { class: 'lead' }, '권한을 거부해도 알람 편집은 계속할 수 있어요. 다만 아래 항목이 꺼져 있으면 울림이 늦거나 보이지 않을 수 있어요.'),
      h('ul', { class: 'infolist', style: { margin: '0 0 14px' } }, issues.map((k) => h('li', null, icon('warn'), h('span', null, h('b', null, k === 'notif' ? '알림 권한' : k === 'battery' ? '배터리 최적화 제외' : k), k === 'notif' ? '잠금 화면에 울림을 보여 줘요' : '예약이 늦어지지 않게 해요')))),
      h('button', { class: 'pill accent block', id: 'rd-go', onclick: () => ctx.close(() => LA.go('settings')) }, '확인하러 가기'),
      h('button', { class: 'textbtn', style: { width: '100%', justifyContent: 'center' }, id: 'rd-later', onclick: () => ctx.close() }, '나중에')], { label: '준비 상태 확인' });
  };
  LA.systemDialog = function () {
    LA.dialog({ id: 'sys', title: 'let’s alarm에서 알림을 보내도록 허용할까요?', body: 'Android 시스템 대화상자 모사 · 알람 울림 화면과 스누즈 상태를 알림으로 보여 줘요.', ok: '허용', cancel: '허용 안 함',
      onOk: () => { LA.S.readiness.notif = true; LA.commit(); LA.render(); LA.toast('알림을 허용했어요'); }, onCancel: () => LA.toast('알림이 꺼져 있어도 알람 편집은 계속할 수 있어요') });
  };
  LA.confirmDelete = function (id) {
    const a = LA.S.alarms.find((x) => x.id === id);
    LA.dialog({ id: 'del', title: '‘' + a.name + '’을 삭제할까요?', body: '앞으로의 회차만 사라져요. 이미 울리고 있는 회차는 직접 해제해야 끝나요.', ok: '삭제',
      onOk: () => { LA.S.alarms = LA.S.alarms.filter((x) => x.id !== id); LA.commit(); if (U.route.screen === 'edit') LA.back('down'); else LA.render(); LA.toast('삭제했어요'); } });
  };
  LA.confirmLeave = function (gid) {
    const g = LA.S.groups.find((x) => x.id === gid);
    LA.dialog({ id: 'leave', title: '‘' + g.name + '’에서 나갈까요?', body: '이 그룹 알람 예약이 이 기기에서 바로 취소돼요. 다른 멤버의 일정은 그대로예요.', ok: '나가기',
      onOk: () => { LA.S.groups = LA.S.groups.filter((x) => x.id !== gid); LA.S.alarms = LA.S.alarms.filter((a) => a.groupId !== gid); LA.commit(); LA.go('together', {}, 'tab'); LA.toast('그룹에서 나갔어요'); } });
  };
  LA.confirmLogout = function () {
    LA.dialog({ id: 'out', title: '로그아웃할까요?', body: '계정 알람 예약과 토큰을 이 기기에서 바로 지워요. 이 기기에만 있던 로컬 알람은 남아요.', ok: '로그아웃',
      onOk: () => { const s = LA.S; s.signedIn = false; s.alarms = s.alarms.filter((a) => a.kind === 'personal' && !a.account); s.groups = []; LA.commit(); LA.go('today', {}, 'tab'); LA.toast('로그아웃했어요'); } });
  };

  /* ── 울림 시뮬레이션 ── */
  LA.simulate = function () {
    if (U.route.screen === 'web') { U.route = { screen: 'today', params: {} }; U.stack = []; LA.render(); }
    const s = LA.S;
    const pick = s.alarms.find((a) => a.id === 'g-run' && a.joined) || (LA.nextRing(s) || {}).alarm;
    if (!pick) { LA.toast('켜진 알람이 없어요 · 알람을 만들거나 켜 주세요'); return; }
    LA.startRing(pick.id);
  };
  LA.testRing = function () {
    LA.toast('5초 뒤 시험 울림이 시작돼요');
    setTimeout(() => LA.startRing('test', { test: true }), 5000);
  };
  LA.startRing = function (id, opts = {}) {
    if (U.ring && U.ring.phase === 'ringing' && U.npOpen) return;
    const s = LA.S, a = s.alarms.find((x) => x.id === id);
    if (!a && !opts.test) return;
    closeAllLayers(); closeStory(true);
    const th = $('.toast-host', phone); if (th) th.replaceChildren();
    const prev = U.ring && U.ring.id === id ? U.ring.snoozeUsed : 0;
    const fromMini = U.ring && U.ring.phase === 'snoozed' && !U.npOpen && !!$('.mini', phone);
    U.ring = { id, test: !!opts.test, phase: 'ringing', started: Date.now(), snoozeUsed: prev };
    U.delivery = null;
    if (a && a.kind === 'group') {
      const g = LA.groupOf(s, a);
      if (g && !prev) g.members.forEach((m) => { if (m.id !== 'me' && m.share) { m.state = 'ringing'; m.at = null; m.count = 0; } });
      if (g) g.updated = nowHM();
      U.mine[id] = { state: 'ringing' };
    }
    openNP(fromMini ? 'expand' : 'up');
  };
  LA.renderNP = function () {
    const old = $('.np', phone); if (!old || !U.ring) return;
    const nw = LA.V.np(); old.replaceWith(nw); tick(true);
  };
  function removeNP() { const o = $('.np', phone); if (o) o.remove(); }
  function openNP(mode) {
    removeNP();
    const sc = U.scale || 1;
    const mini = $('.mini', phone), th = mini && $('[data-mini-thumb]', mini);
    const from = mini ? { m: rectIn(mini, sc), t: th ? rectIn(th, sc) : null } : null; // 재렌더로 미니 바가 사라지기 전에 잰다
    U.npOpen = true;
    const el = LA.V.np();
    phone.insertBefore(el, $('.toast-host', phone));
    LA.render();
    tick(true);
    if (mode === 'expand') {
      flipFromMini(el, from);
    } else {
      const sp = LA.spring({ stiffness: 300, damping: 30 });
      LA.anim(el, [{ transform: 'translateY(100%)' }, { transform: 'translateY(0)' }], { duration: sp.duration, easing: sp.easing, fill: 'none' });
      if (U.ring.phase === 'ringing') {
        const pop = LA.spring({ stiffness: 420, damping: 18 });
        [$('.bigtime', el), $('.dismiss', el), $('.snz', el)].forEach((n, i) => n && LA.anim(n, [{ transform: 'scale(.82)', opacity: 0 }, { transform: 'scale(1)', opacity: 1 }], { duration: pop.duration, easing: pop.easing, delay: 160 + i * 70, fill: 'backwards' }));
      }
    }
    const f = $('#np-dismiss', el) || $('#np-collapse', el); if (f) f.focus({ preventScroll: true });
  }
  /* 공유 요소 전환: 미니 바 → 전체 화면(clip-path inset + 커버 이동) */
  function rectIn(el, sc) { const p = phone.getBoundingClientRect(), r = el.getBoundingClientRect(); return { x: (r.left - p.left) / sc, y: (r.top - p.top) / sc, w: r.width / sc, h: r.height / sc }; }
  function flipFromMini(el, from) {
    if (!from || LA.reduced()) return;
    const sc = U.scale || 1, m = from.m, W = 412, H = 915;
    const inset = 'inset(' + m.y + 'px ' + (W - m.x - m.w) + 'px ' + (H - m.y - m.h) + 'px ' + m.x + 'px round 10px)';
    const opt = { duration: 420, easing: 'cubic-bezier(.2,.9,.1,1)', fill: 'none' };
    LA.anim(el, [{ clipPath: inset }, { clipPath: 'inset(0px 0px 0px 0px round 0px)' }], opt);
    const art = $('.art', el);
    if (art && from.t) {
      const a = rectIn(art, sc), t = from.t;
      LA.anim(art, [{ transform: 'translate(' + (t.x - a.x) + 'px,' + (t.y - a.y) + 'px) scale(' + t.w / a.w + ')', transformOrigin: '0 0' }, { transform: 'none', transformOrigin: '0 0' }], opt);
    }
    $$('.npin > *:not(.art)', el).forEach((n, i) => LA.anim(n, [{ opacity: 0 }, { opacity: 1 }], { duration: 220, delay: 140 + i * 18, easing: 'linear', fill: 'backwards' }));
  }
  function flipToMini(el, sc) {
    const mini = $('.mini', phone);
    if (!mini || LA.reduced()) { el.remove(); return Promise.resolve(); }
    const m = rectIn(mini, sc), W = 412, H = 915;
    const inset = 'inset(' + m.y + 'px ' + (W - m.x - m.w) + 'px ' + (H - m.y - m.h) + 'px ' + m.x + 'px round 10px)';
    const opt = { duration: 340, easing: 'cubic-bezier(.3,0,.1,1)', fill: 'forwards' };
    const art = $('.art', el), th = $('[data-mini-thumb]', mini);
    if (art && th) {
      const a = rectIn(art, sc), t = rectIn(th, sc);
      art.style.animation = 'none';
      LA.anim(art, [{ transform: 'none', transformOrigin: '0 0' }, { transform: 'translate(' + (t.x - a.x) + 'px,' + (t.y - a.y) + 'px) scale(' + t.w / a.w + ')', transformOrigin: '0 0' }], opt);
    }
    $$('.npin > *:not(.art)', el).forEach((n) => LA.anim(n, [{ opacity: 1 }, { opacity: 0 }], { duration: 140, easing: 'linear', fill: 'forwards' }));
    mini.style.visibility = 'hidden';
    return LA.anim(el, [{ clipPath: 'inset(0px 0px 0px 0px round 0px)' }, { clipPath: inset }], opt).then(() => { el.remove(); mini.style.visibility = ''; });
  }
  function closeNPDown(el) {
    if (!el) return Promise.resolve();
    return LA.anim(el, [{ transform: 'translateY(0)' }, { transform: 'translateY(100%)' }], { duration: 300, easing: 'cubic-bezier(.4,0,1,1)', fill: 'forwards' }).then(() => el.remove());
  }
  LA.collapseNP = function () {
    const el = $('.np', phone); if (!el) return;
    U.npOpen = false;
    LA.render();
    flipToMini(el, U.scale || 1).then(() => { const b = $('#mini-open', phone); if (b) b.focus({ preventScroll: true }); });
  };
  LA.expandNP = function () { if (U.ring) openNP('expand'); };

  function hist(e) { LA.S.history.push(Object.assign({ id: 'h' + Date.now().toString(36) + Math.random().toString(36).slice(2, 5), ts: Date.now(), source: 'device' }, e)); }
  function burst(btn) {
    if (!btn || LA.reduced()) return Promise.resolve();
    return LA.anim(btn, [{ transform: 'scale(1)' }, { transform: 'scale(.9)', offset: 0.3 }, { transform: 'scale(1.18)', opacity: 0 }], { duration: 260, easing: 'cubic-bezier(.3,0,.2,1)', fill: 'forwards' });
  }
  LA.dismiss = function (scope, btn) {
    const r = U.ring; if (!r) return;
    const s = LA.S, a = r.test ? null : s.alarms.find((x) => x.id === r.id);
    const el = $('.np', phone);
    U.ring = null; U.npOpen = false;
    const finish = () => {
      LA.render();
      if (r.test) { heardDialog(); return; }
      const msg = scope === 'group' ? '해제했어요 · 이 기기는 바로 꺼졌어요' + (U.offline ? '. 그룹 전달은 연결되면 시도해요' : ' · 그룹에 전달 중')
        : scope === 'device' ? '이 기기만 해제했어요 · 내 다른 기기는 계속 울릴 수 있어요'
          : scope === 'all' ? '내 현재 알람 2개를 이 기기에서 해제했어요 · 그룹 전달 없음' : '해제했어요 · 내 기기만';
      LA.toast(msg, { action: '기록', onAction: () => LA.go('history', {}, 'tab') });
    };
    if (!r.test) {
      hist({ alarm: a.name, alarmId: a.id, type: 'dismiss', scope: scope === 'all' ? 'device' : scope });
      if (a.kind === 'group') {
        U.mine[a.id] = { state: 'dismissed', at: nowHM() };
        if (scope === 'group') { U.delivery = { id: a.id, phase: 'sending' }; if (!U.offline) setTimeout(finishDelivery, 1800); }
      }
      LA.commit();
    }
    burst(btn).then(() => closeNPDown(el)).then(finish);
  };
  function finishDelivery() {
    const d = U.delivery; if (!d || d.phase !== 'sending') return;
    const s = LA.S, a = s.alarms.find((x) => x.id === d.id), g = a && LA.groupOf(s, a);
    let n = 0;
    if (g) { g.members.forEach((m) => { if (m.id !== 'me' && m.share && (m.state === 'ringing' || m.state === 'snoozed')) { m.state = 'applied'; m.at = nowHM(); m.count = 0; n++; } }); g.updated = nowHM(); }
    LA.commit();
    d.phase = 'done';
    LA.render();
    LA.toast(n ? '공개 멤버 ' + n + '명에게 그룹 명령이 적용됐어요 · 비공개 멤버 결과는 보이지 않아요' : '전달을 마쳤어요 · 공개 멤버 중 적용 대상이 없어요', { long: true });
    setTimeout(() => { if (U.delivery === d) { U.delivery = null; LA.render(); } }, 4200);
  }
  LA.snooze = function () {
    const r = U.ring; if (!r || r.snoozeUsed >= 3) return;
    const s = LA.S, a = r.test ? { name: '시험 울림', snoozeMin: 5, kind: 'personal' } : s.alarms.find((x) => x.id === r.id);
    r.snoozeUsed++; r.phase = 'snoozed'; r.until = Date.now() + (a.snoozeMin * 60000) / DEMO; r.snzTotal = (a.snoozeMin * 60000) / DEMO;
    if (!r.test) {
      hist({ alarm: a.name, alarmId: r.id, type: 'snooze', scope: a.kind === 'group' && a.snoozeScope === 'group' ? 'group' : 'self' });
      if (a.kind === 'group') U.mine[r.id] = { state: 'snoozed', count: r.snoozeUsed };
      LA.commit();
    }
    const el = $('.np', phone);
    U.npOpen = false;
    LA.render();
    flipToMini(el, U.scale || 1).then(() => { const b = $('#mini-open', phone); if (b) b.focus({ preventScroll: true }); });
    const left = 3 - r.snoozeUsed;
    LA.toast(a.snoozeMin + '분 뒤 다시 울려요 · 남은 스누즈 ' + left + '회' + (a.kind === 'group' && a.snoozeScope === 'group' ? ' · 지금 울리는 동의 멤버에게만 전달' : ''));
  };
  LA.reRing = function () {
    const r = U.ring; if (!r) return;
    r.phase = 'ringing'; r.started = Date.now();
    if (U.npOpen) { LA.renderNP(); const f = $('#np-dismiss', phone); if (f) f.focus(); LA.render(); }
    else openNP($('.mini', phone) ? 'expand' : 'up');
  };
  function timeoutRing() {
    const r = U.ring; if (!r) return;
    const a = LA.S.alarms.find((x) => x.id === r.id);
    if (a) { hist({ alarm: a.name, alarmId: a.id, type: 'timeout' }); LA.commit(); }
    if (a && a.kind === 'group') U.mine[a.id] = { state: 'waiting' };
    const el = $('.np', phone);
    U.ring = null; U.npOpen = false;
    closeNPDown(el).then(() => { LA.render(); LA.toast('응답이 없어 10분 뒤 자동 종료했어요 (미응답으로 기록)'); });
  }
  function heardDialog() {
    LA.dialog({ id: 'heard', title: '실제로 들렸나요?', body: '예약이 성공해도 실제로 울렸는지는 기기만 알 수 있어요. 직접 확인해 기록해요.', ok: '네, 들렸어요', cancel: '아니요, 안 들렸어요',
      onOk: () => { hist({ alarm: '시험 울림', type: 'test', heard: true }); LA.commit(); LA.render(); LA.toast('시험 울림 성공으로 기록했어요'); },
      onCancel: () => { hist({ alarm: '시험 울림', type: 'test', heard: false }); LA.commit(); LA.render(); LA.toast('음량·방해 금지·배터리 설정을 확인해 보세요', { long: true }); } });
  }

  /* 틱: 남은 시간·진행선 갱신(재렌더 없이 텍스트 노드만) */
  let lastLeft = 0;
  function tick(force) {
    const r = U.ring, now = Date.now();
    if (r && r.phase === 'ringing') {
      const sim = ((now - r.started) * DEMO) / 1000;
      const p = Math.min(1, sim / 600);
      $$('[data-np="el"]', phone).forEach((n) => { n.textContent = LA.fmtClock(sim); });
      $$('[data-np="rm"]', phone).forEach((n) => { n.textContent = '-' + LA.fmtClock(600 - sim); });
      const sb = $('#np-scrub', phone);
      if (sb) { sb.style.setProperty('--p', p.toFixed(4)); sb.setAttribute('aria-valuenow', String(Math.round(Math.min(600, sim)))); sb.setAttribute('aria-valuetext', LA.fmtClock(sim) + ' 지남, 10분 뒤 자동 종료'); }
      if (sim >= 600 && !force) timeoutRing();
    } else if (r && r.phase === 'snoozed') {
      const rem = Math.max(0, ((r.until - now) * DEMO) / 1000);
      $$('[data-np="snz"]', phone).forEach((n) => { n.textContent = LA.fmtClock(rem) + (n.closest('.mini') ? ' 뒤 다시' : ''); });
      $$('[data-np="snzbar"]', phone).forEach((n) => n.parentNode.style.setProperty('--p', (1 - rem / ((r.snzTotal * DEMO) / 1000)).toFixed(4)));
      if (rem <= 0 && !force) LA.reRing();
    }
    if (force || now - lastLeft > 30000) {
      lastLeft = now;
      $$('[data-left]', phone).forEach((n) => { n.textContent = LA.fmtLeft(Number(n.dataset.left) - now); });
      const t = $('.sb-time', phone); if (t) t.textContent = nowHM();
    }
  }
  setInterval(() => tick(false), 250);

  /* ── 주간 요약 스토리(제안) ── */
  let storyIdx = 0, storySlides = [];
  LA.openStory = function (fromEl) {
    const s = LA.S, w = LA.weekly(s);
    const topA = w.top && s.alarms.find((a) => a.id === w.top.alarmId);
    storySlides = [
      { bg: '#2A1F52', num: w.rings, snum: '#FFB067', k: '이번 주, 내 알람은', h2: '번 울렸어요', p: '해제·스누즈·자동 종료를 회차 단위로 셌어요. 시험 울림은 빼고요.' },
      { bg: '#4A1630', bar: true, k: '어떻게 끝냈나요', h2: w.afterSnooze ? '스누즈는 한 번에 평균 ' + w.snoozeAvg.toFixed(1) + '회' : '스누즈 없이 끝냈어요', p: '' },
      { bg: '#12324A', art: topA, k: '가장 자주 울린 알람', h2: w.top ? w.top.alarm : '-', p: w.top ? (topA ? LA.fmtTime(topA.h, topA.m) + ' · ' : '') + '이번 주 ' + w.top.n + '번' : '' },
      { bg: '#3A2620', num: w.groupApplied, snum: '#9FE2E8', k: '그룹에서 받은 명령', h2: '번 그룹 명령으로 꺼졌어요', p: '다른 멤버의 해제로 꺼진 회차는 내 응답으로 세지 않아요. 해제는 기상 증명이 아니에요.' },
      { bg: '#17141C', sum: true },
    ];
    storyIdx = 0;
    const el = h('div', { class: 'story', role: 'dialog', 'aria-modal': 'true', 'aria-label': '이번 주 요약 (제안 기능)' },
      h('div', { class: 'bg' }),
      h('div', { class: 'bars', 'aria-hidden': 'true' }, storySlides.map(() => h('span', null, h('i')))),
      h('div', { class: 'top' }, h('span', { class: 'tag' }, LA.logo(20), '이번 주 요약 · 제안'),
        h('span', { class: 'r' }, h('button', { class: 'iconbtn', id: 'st-pause', 'aria-label': '일시정지', onclick: () => storyPause() }, icon('pause')),
          h('button', { class: 'iconbtn', id: 'st-close', 'aria-label': '요약 닫기', onclick: () => closeStory() }, icon('close')))),
      h('button', { class: 'tapzone prev', id: 'st-prev', 'aria-label': '이전 장', onclick: () => storyStep(-1) }),
      h('button', { class: 'tapzone next', id: 'st-next', 'aria-label': '다음 장', onclick: () => storyStep(1) }),
      h('div', { class: 'slide', 'aria-live': 'polite' }),
      h('div', { class: 'foot' }));
    // 길게 누르면 멈춤
    $$('.tapzone', el).forEach((z) => {
      let t = 0, held = false;
      z.addEventListener('pointerdown', () => { held = false; t = setTimeout(() => { held = true; el.classList.add('paused'); }, 260); });
      z.addEventListener('pointerup', (e) => { clearTimeout(t); if (held) { el.classList.remove('paused'); e.preventDefault(); z.dataset.skip = '1'; } });
      z.addEventListener('click', (e) => { if (z.dataset.skip) { delete z.dataset.skip; e.stopImmediatePropagation(); } }, true);
    });
    phone.insertBefore(el, $('.toast-host', phone));
    U.storyOpen = true;
    $('.statusbar', phone).classList.add('on-photo');
    if (fromEl && !LA.reduced()) {
      const sc = U.scale || 1, m = rectIn(fromEl, sc);
      LA.anim(el, [{ clipPath: 'inset(' + m.y + 'px ' + (412 - m.x - m.w) + 'px ' + (915 - m.y - m.h) + 'px ' + m.x + 'px round 14px)' }, { clipPath: 'inset(0 0 0 0 round 0px)' }], { duration: 420, easing: 'cubic-bezier(.2,.9,.1,1)', fill: 'none' });
    }
    showSlide(0);
    $('#st-close', el).focus({ preventScroll: true });
    renderNotes(); writeHash();
  };
  function showSlide(i) {
    const el = $('.story', phone); if (!el) return;
    storyIdx = i;
    const sl = storySlides[i], reduced = LA.reduced();
    el.style.setProperty('--sbg', sl.bg);
    $$('.bars span', el).forEach((b, j) => {
      b.className = j < i ? 'done' : j === i ? 'on' : '';
      const bar = b.firstChild; bar.style.animation = 'none'; void bar.offsetWidth; bar.style.animation = '';
    });
    const on = $('.bars span.on i', el);
    if (on && !reduced) on.onanimationend = () => { if (storyIdx === i) storyStep(1, true); };
    const box = $('.slide', el);
    const w = LA.weekly(LA.S);
    let numEl = null;
    const kids = [];
    if (sl.art) kids.push(h('div', { class: 'art' }, LA.alarmCover(sl.art)));
    if (sl.k) kids.push(h('div', { class: 'k' }, sl.k));
    if (sl.num != null) { numEl = h('div', { class: 'num', vars: { '--snum': sl.snum } }, reduced ? String(sl.num) : '0'); kids.push(numEl); }
    if (sl.h2) kids.push(h('h2', null, sl.h2));
    if (sl.bar) {
      const tot = Math.max(1, w.direct + w.afterSnooze + w.timeout + w.other);
      const parts = [['바로 해제', w.direct, '#FFB067'], ['스누즈 후 해제', w.afterSnooze, '#C3B1FF'], ['자동 종료(미응답)', w.timeout, '#9FE2E8'], ['그룹 명령·결과 미확인', w.other, '#F4D9C6']];
      kids.push(h('div', { class: 'bar3', role: 'img', 'aria-label': parts.map((p) => p[0] + ' ' + p[1]).join(', ') }, parts.map((p) => h('i', { style: { width: (p[1] / tot) * 100 + '%', background: p[2] } }))));
      kids.push(h('div', { class: 'legend' }, parts.map((p) => h('span', { vars: { '--c': p[2] } }, p[0] + ' ' + p[1] + '회'))));
    }
    if (sl.p) kids.push(h('p', null, sl.p));
    if (sl.sum) {
      kids.push(h('div', { class: 'sumcard' }, h('h3', null, '이번 주 요약'),
        h('div', { class: 'gridsum' }, [['울림', w.rings], ['스누즈', w.snoozes], ['자동 종료', w.timeout], ['그룹 명령 적용', w.groupApplied]].map(([t, v]) => h('div', null, h('span', null, t), h('b', null, String(v))))),
        h('p', { class: 'fp' }, '내 기기·내 계정 기록만 사용해요. 다른 멤버의 응답, 특히 응답을 공개하지 않은 멤버의 정보는 포함하지 않아요. 해제는 기상 증명이 아니에요.')));
    }
    box.replaceChildren(...kids);
    const foot = $('.foot', el);
    foot.replaceChildren(...(sl.sum ? [h('button', { class: 'pill', id: 'st-share', onclick: () => LA.toast('공유는 제안 기능이에요 · 출시 범위(PRD) 밖이라 동작하지 않아요') }, icon('share', 20), '요약 공유 ', h('span', { class: 'bdg' }, '제안'))] : []));
    if (!reduced) {
      LA.anim(box, [{ opacity: 0, transform: 'translateX(28px)' }, { opacity: 1, transform: 'none' }], { duration: 320, easing: 'cubic-bezier(.2,.9,.1,1)', fill: 'none' });
      if (numEl) {
        const sp = LA.spring({ stiffness: 260, damping: 15 });
        LA.anim(numEl, [{ transform: 'scale(.55)' }, { transform: 'scale(1)' }], { duration: sp.duration, easing: sp.easing, fill: 'none' });
        const t0 = performance.now(), target = sl.num;
        const step = (t) => { const k = Math.min(1, (t - t0) / 700); numEl.textContent = String(Math.round(target * (1 - Math.pow(1 - k, 3)))); if (k < 1 && numEl.isConnected) requestAnimationFrame(step); };
        requestAnimationFrame(step);
      }
    }
  }
  function storyStep(d, auto) {
    const n = storyIdx + d;
    if (n < 0) { showSlide(0); return; }
    if (n >= storySlides.length) { if (!auto) closeStory(); else { const el = $('.story', phone); if (el) el.classList.add('paused'); } return; }
    showSlide(n);
  }
  function storyPause() {
    const el = $('.story', phone); if (!el) return;
    const p = el.classList.toggle('paused');
    const b = $('#st-pause', el); b.replaceChildren(icon(p ? 'play' : 'pause')); b.setAttribute('aria-label', p ? '재생' : '일시정지');
  }
  function closeStory(instant) {
    const el = $('.story', phone); if (!el) { U.storyOpen = false; return; }
    U.storyOpen = false;
    $('.statusbar', phone).classList.toggle('on-photo', U.npOpen);
    if (instant) { el.remove(); return; }
    LA.anim(el, [{ opacity: 1, transform: 'scale(1)' }, { opacity: 0, transform: 'scale(.94)' }], { duration: 200, easing: 'cubic-bezier(.4,0,1,1)', fill: 'forwards' }).then(() => el.remove());
    const b = $('#story-open', phone); if (b) b.focus({ preventScroll: true });
    renderNotes(); writeHash();
  }

  /* ── 시작 ── */
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('demo') === 'first') LA.S = LA.data.reset('first');
    if (p.get('demo') === 'reset') LA.S = LA.data.reset('demo');
    U.theme = p.get('theme') === 'light' ? 'light' : 'dark';
    document.documentElement.dataset.theme = U.theme;
    if (p.has('offline')) U.offline = p.get('offline') === '1';
    U.locked = p.get('lock') === '1';
    U.multi = p.get('multi') === '1';
    if (p.get('motion') === 'reduce') document.documentElement.dataset.motion = 'reduce';
    document.documentElement.classList.toggle('bare', p.get('bare') === '1');
    return p;
  }
  function boot() {
    const p = applyHash();
    buildViewer(); syncBar();
    const sc = p.get('screen');
    U.route = { screen: LA.S.firstRun ? 'welcome' : 'today', params: {} };
    LA.render();
    if (sc && sc !== U.route.screen) {
      if (sc === 'group' || sc === 'invite') {
        const id = p.get('id') || (LA.S.groups[0] || {}).id;
        if (id) { U.stack = [{ screen: 'together', params: {} }]; U.route = { screen: sc, params: { id } }; LA.render(); }
      } else if (sc === 'edit') {
        LA.openEdit(p.get('id') || null);
      } else if (sc === 'ring') {
        const id = p.get('id');
        if (id) LA.startRing(id); else LA.simulate();
        if (p.get('phase') === 'snoozed') LA.snooze();
      } else jump(sc);
    }
    focusTitle();
  }
  window.addEventListener('hashchange', () => {
    const p = new URLSearchParams(location.hash.slice(1));
    const want = p.get('screen');
    const cur = U.storyOpen ? 'story' : U.npOpen ? 'ring' : U.route.screen;
    applyHash(); syncBar();
    if (want && want !== cur) jump(want); else LA.render();
  });
  document.addEventListener('DOMContentLoaded', boot);
})();
