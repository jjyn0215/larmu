/* 시안 뷰어 + 라우터 + 인터랙션. 상태는 store(메모리+localStorage). */
(function () {
  const s = () => store.s;
  const ui = store.ui;
  const UI_KEY = 'letsalarm-design-ui';
  try { Object.assign(ui, JSON.parse(localStorage.getItem(UI_KEY) || '{}')); } catch (e) { /* noop */ }
  ui.route = null; ui.stack = []; ui.sheet = null; ui.sysdialog = null; ui.toasts = []; ui.editDraft = null; ui.testCountdown = null; ui.webDrawer = null;
  function saveUi() { try { localStorage.setItem(UI_KEY, JSON.stringify({ view: ui.view, theme: ui.theme, lang: ui.lang, textScale: ui.textScale, rtl: ui.rtl })); } catch (e) { /* noop */ } }

  /* ---------- 화면 목록(뷰어 인덱스) ---------- */
  function needDemo() { if (!s().loggedIn || !store.alarm('a-fam') || !store.group('g-family')) store.reset('demo'); }
  function firstRunWithLocal() {
    store.reset('first');
    const st = s(); st.onboarded = true;
    st.alarms = [store.baseAlarm({ id: 'a-local1', name: '기상', nameEn: 'Wake up', hour: 6, minute: 50 }), store.baseAlarm({ id: 'a-local2', name: '약 먹기', nameEn: 'Take vitamins', hour: 8, minute: 15, days: [0, 1, 2, 3, 4, 5, 6] })];
    st.loggedIn = true; st.age16 = true; st.user = { name: '지윤', nameEn: 'Jiyun', email: 'ji•••@gmail.com', initial: '지', initialEn: 'J' };
    st.devices = [{ id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 1, applied: true, seen: 0, current: true }];
  }
  const SCREENS = [
    { g: 'app', id: 'welcome', ko: '첫 시작', run() { ui.view = 'mobile'; reset('welcome'); } },
    { g: 'app', id: 'age', ko: '만 16세 확인 → Google 로그인', run() { ui.view = 'mobile'; reset('welcome'); openSheet('age', { then: 'together' }); } },
    { g: 'app', id: 'migrate', ko: '로그인 후 로컬 알람 이전', run() { ui.view = 'mobile'; firstRunWithLocal(); ui.migrateSel = {}; reset('migrate'); } },
    { g: 'app', id: 'today', ko: '오늘 탭', run() { ui.view = 'mobile'; needDemo(); reset('today'); } },
    { g: 'app', id: 'edit-new', ko: '알람 편집 · 새 알람', run() { ui.view = 'mobile'; needDemo(); reset('today'); newAlarm(); } },
    { g: 'app', id: 'edit-group', ko: '알람 편집 · 그룹(범위·동의)', run() { ui.view = 'mobile'; needDemo(); reset('today'); editAlarm('a-fam'); } },
    { g: 'app', id: 'risk', ko: '동의 위험 설명 시트', run() { ui.view = 'mobile'; needDemo(); reset('today'); editAlarm('a-study'); openSheet('risk', { kind: 'dismiss' }); } },
    { g: 'app', id: 'ring', ko: '울림 화면(그룹 범위)', run() { ui.view = 'mobile'; needDemo(); ui.ringLocked = false; reset('today'); startRing('a-fam'); } },
    { g: 'app', id: 'ring-lock', ko: '울림 화면 · 잠금 상태', run() { ui.view = 'mobile'; needDemo(); ui.ringLocked = true; reset('today'); startRing('a-work'); } },
    { g: 'app', id: 'together', ko: '함께 탭', run() { ui.view = 'mobile'; needDemo(); reset('together'); } },
    { g: 'app', id: 'group', ko: '그룹 상세 · 현재 회차 응답', run() { ui.view = 'mobile'; needDemo(); reset('together'); push('group', { id: 'g-family' }); } },
    { g: 'app', id: 'invite', ko: '초대 미리보기', run() { ui.view = 'mobile'; needDemo(); if (!s().invites.length) s().invites = store.seedDemo().invites; reset('together'); push('invite'); } },
    { g: 'app', id: 'join', ko: '가입 후 원하는 알람만 참여', run() { ui.view = 'mobile'; needDemo(); if (!s().invites.length) s().invites = store.seedDemo().invites; reset('together'); joinInvite(true); } },
    { g: 'app', id: 'devices', ko: '기기·준비 상태 · 시험 울림', run() { ui.view = 'mobile'; needDemo(); reset('today'); push('devices'); } },
    { g: 'app', id: 'history', ko: '기록 탭', run() { ui.view = 'mobile'; needDemo(); reset('history'); } },
    { g: 'app', id: 'settings', ko: '계정·설정', run() { ui.view = 'mobile'; needDemo(); reset('today'); push('settings'); } },
    { g: 'app', id: 'data', ko: '데이터 열람·JSON·삭제', run() { ui.view = 'mobile'; needDemo(); reset('today'); push('settings'); push('data'); } },
    { g: 'web', id: 'web-login', ko: '웹 로그인', run() { ui.view = 'web'; store.reset('first'); } },
    { g: 'web', id: 'web-schedules', ko: '웹 · 일정', run() { ui.view = 'web'; needDemo(); s().webRoute = { page: 'schedules' }; } },
    { g: 'web', id: 'web-edit', ko: '웹 · 일정 편집 서랍', run() { ui.view = 'web'; needDemo(); s().webRoute = { page: 'schedules' }; webEdit('a-work'); } },
    { g: 'web', id: 'web-group', ko: '웹 · 그룹 상세', run() { ui.view = 'web'; needDemo(); s().webRoute = { page: 'group', groupId: 'g-family' }; } },
    { g: 'web', id: 'web-devices', ko: '웹 · 기기', run() { ui.view = 'web'; needDemo(); s().webRoute = { page: 'devices' }; } },
    { g: 'web', id: 'web-account', ko: '웹 · 계정·데이터', run() { ui.view = 'web'; needDemo(); s().webRoute = { page: 'account' }; } }
  ];

  const NOTES = {
    welcome: { prd: 'PRD 4 첫 시작 · FR-001 · FR-026', pts: ['무연령 “바로 알람 만들기”를 1순위 CTA로 둔다. 로그인 없이 로컬 원장에 저장.', '계정·그룹 진입 때만 16+ 자기 확인. 생년월일·신분증·Google 연령 추정 없음.', '초대 링크로 들어온 경우도 미리보기부터(링크만으로 가입·울림 활성화 금지).'], ios: 'iOS(P1)도 동일 흐름. AlarmKit 권한 요청은 첫 알람 저장 맥락에서.' },
    age: { prd: 'PRD 4 첫 시작 · FR-003 · FR-026', pts: ['OAuth 전에 16+ 안내/확인. “아니요”는 로컬로 돌아가며 로컬 알람 유지.', 'Google 버튼·계정 선택기는 시안용 모사. 실제는 Google 브랜딩 가이드·시스템 계정 선택기(Credential Manager) 사용.'], ios: 'iOS는 같은 문구, 로그인 UI는 시스템 시트.' },
    migrate: { prd: 'FR-003 안전 이전 · 5.3 “동의받은 알람만 업로드”', pts: ['로그인 직후 로컬 알람을 고른 것만 업로드. 기본 전체 선택이지만 해제 가능.', '옮기지 않은 알람은 이 기기에만 남는다(삭제하지 않음).'] },
    today: { prd: 'PRD 4 오늘 · FR-013/015', pts: ['다음 울림 시각·남은 시간·개인/그룹·참여 기기·준비 상태를 한 화면에.', '배지: 꺼짐 / 참여 안 함 / 동기화 대기 / 원격 미확인 / 다른 시간대 / 스누즈 중.', '그룹 알람의 스위치는 “내 참여”(opt-in)이며 그룹 정의 활성화가 아니다.', '설정·기기 진단은 상단 방패·프로필 아이콘.'], ios: 'iOS: 탭 바는 플랫폼 기본 탭 바(하단 고정, 블러) 사용, FAB 대신 내비게이션 바 “+”.' },
    'edit-new': { prd: 'PRD 4 알람 편집 · FR-001/017', pts: ['시간·요일·이름·시간대 → 종류 → 다음 울림 미리보기 → 이 기기 소리/스누즈.', '편집으로 비활성 알람이 자동 활성화되지 않는다(활성 상태 보존).', '다른 시간대 알람은 내 기본 시간대 환산 시각도 표시.', '시간 입력: 큰 숫자 입력 + ▲▼(48dp). 12/24시간은 설정을 따름.'], ios: 'iOS: 휠 피커(UIDatePicker) 관례. 반복 요일은 동일 칩.' },
    'edit-group': { prd: '3.1 행동별 전파 범위·수신 동의 · FR-010/011/025', pts: ['해제 범위와 스누즈 범위를 따로 고른다(SELF 기본).', '“그룹 전체”는 같은 유형의 수신 동의를 켠 경우에만 선택 가능(동의 OFF면 GROUP 거부).', '수신 동의(다른 멤버의 해제/스누즈 허용)는 기본 OFF, 켤 때 위험 설명 시트.', '멤버 역할이면 정의(시간·요일·이름)는 잠금, 내 설정만 변경.'] },
    risk: { prd: '3.1 수신 동의·늦잠 안전장치 · FR-025', pts: ['효과·늦잠 위험을 설명하고 “이해했어요” 확인 후에만 허용 버튼 활성.', '철회는 이 기기 즉시, 서버 수락 즉시 이후 명령 차단. 오프라인 기기 한계를 고지.', '재동의는 새 epoch — 과거 명령이 되살아나지 않는다.'] },
    ring: { prd: 'PRD 4 울림 화면 원칙 · FR-009~011', pts: ['큰 “해제”와 “스누즈”를 크기·모양·간격으로 분리. 각 버튼 아래 현재 범위 표시.', '범위는 설정 단계에서 정하며 울림 화면에서 몰래 바꾸지 않는다.', '항상 “이 기기만 해제” 탈출 동작. 동시 울림 시 “내 현재 알람 모두 해제(이 기기만)” — 그룹 전파 없음.', '남은 스누즈(회차 총 3회)·10분 자동 종료 표시. 오프라인이면 그룹 전달 한계 표시.'], ios: 'iOS(AlarmKit): 시스템 울림 UI의 제목/버튼만 구성 가능. 이 전용 화면을 강제하지 않고, 앱 안에서 “원격 정지 미확인” 상태를 보여준다. 스누즈 횟수·자동 종료는 P1 PoC 게이트.', opts: true },
    'ring-lock': { prd: 'PRD 4 울림 화면 원칙(잠금화면)', pts: ['잠금 상태에서는 일반 이름 “알람”만, 그룹명·알람 이름은 잠금 해제 후.', '버튼·범위 표시는 동일(잠금 해제 없이 해제/스누즈 가능).', 'Direct Boot(첫 잠금 해제 전)에는 그룹 범위 행동을 보류하고 SELF로 기록(M2 결정).'], ios: 'iOS: 잠금화면은 시스템 UI.', opts: true },
    together: { prd: 'PRD 4 함께', pts: ['그룹 목록·그룹별 다음 알람·내 참여 현황. 사진 카드로 그룹을 구분.', '받은 초대는 상단 카드로, 누르면 미리보기.', '비로그인: 가치 설명 + 16+ 로그인 / 초대 링크 입력.'] },
    group: { prd: 'PRD 4 함께 상세 · FR-012', pts: ['현재 회차 응답은 “내 응답 공개”를 켠 멤버만. 나머지는 “현황 비공개 N명”으로 집계.', '본인 해제/스누즈와 “그룹 명령 적용”을 구분. 타인 명령 수신을 기상으로 표현하지 않음.', '기기 울림은 최근 실행 보고가 있을 때만 표시. 랭킹·미응답 비난 문구 없음.', '알람별 참여 스위치는 기본 OFF.'] },
    invite: { prd: 'PRD 4 초대 미리보기 · FR-005', pts: ['그룹 이름·초대자·멤버 수·공유 정보 설명 → 가입 확인.', '가입 전 표시 이름과 공개 범위를 설명. 응답 공개는 기본 비공개.', '링크 클릭만으로 가입/울림 활성화 금지.'] },
    join: { prd: 'FR-005/008 · 3.1 참여', pts: ['가입 직후 모든 알람 참여 OFF. 원하는 알람만 켠다.', '“앞으로 생성되는 알람 자동 참여” 옵션은 제공하지 않는다.'] },
    devices: { prd: 'PRD 4 기기/준비 상태 · 5.2 · FR-002/004', pts: ['정확 알람·알림·전체 화면·음량·배터리·방해 금지를 각각 진단, 문제별 해결 버튼.', '배터리 최적화 직접 면제 요청 없음 — 제조사 설정 페이지 안내만(5.2).', '시험 울림 뒤 “실제로 들렸나요?”를 묻는다 — 예약 성공을 울림 성공으로 기록하지 않음.', '기기별 수신 ON/OFF·마지막 적용 revision·접속, 알람 기기 5대 제한. 웹은 울림 없음.'], ios: 'iOS: 진단 항목은 AlarmKit 권한·알림·집중 모드로 바뀐다(정확 알람/FGS/배터리 항목 없음).' },
    history: { prd: 'PRD 4 기록 · FR-013', pts: ['날짜별 해제·스누즈·자동 종료(미응답)·결과 미확인·그룹 명령 적용·시험 울림.', '출처 배지: 이 기기(로컬) / 계정(서버). 30일 보관.', '미구현 탭 없음.'] },
    settings: { prd: 'PRD 4 계정·설정 · 3.1 · 5.3', pts: ['언어(ko/en)와 12/24시간·지역 형식·기본 시간대를 분리.', '그룹별 응답 공개 기본 OFF, 알람별 원격 허용 목록, 철회·원격 미확인 설명.', '운영자·문의 이메일은 발행 전 입력값(임의 생성 금지)으로 자리만 둠.'] },
    data: { prd: 'FR-019 · 5.3 삭제', pts: ['로컬(이 기기)과 계정(서버) 데이터 범위를 나눠 표시.', 'JSON 내보내기는 본인 데이터만(타인 응답·토큰 제외).', '계정 삭제는 재인증 후, 진행 상태를 단계로: 접수 → 세션·기기 철회 → 서버 삭제(7일 이내) → 단말 정리(기기별).'] },
    'web-login': { prd: '6.5 Web(MVP) · FR-026', pts: ['웹도 16+ 확인 후 Google 로그인.', '비로그인 로컬 알람은 휴대폰에만 있어 웹에 보이지 않음을 고지.'] },
    'web-schedules': { prd: '6.5 · FR-029', pts: ['일정·참여·그룹·계정 관리와 현황 조회만. 해제/스누즈 버튼 없음.', '상단 고정 배너 “이 브라우저는 기상용 알람 기기가 아닙니다”.', '다음 울림은 서버 projection 표시(웹은 계획 계산 안 함), Android 적용 상태 표시.'] },
    'web-edit': { prd: '6.5 · FR-007/015', pts: ['저장은 서버 확정 후 Android에 배포 — 저장 직후 “적용 대기”, 기기 ACK 뒤 “적용됨”.', '멤버는 그룹 정의를 바꿀 수 없음(잠금).'] },
    'web-group': { prd: '6.5 · FR-012/029', pts: ['현재 회차 응답(공개 멤버만) 조회 전용. 원격 해제/스누즈 요청 UI 없음.', '참여 스위치·응답 공개 토글은 관리 행위라 웹에서도 가능.'] },
    'web-devices': { prd: 'FR-004', pts: ['알람 받을 기기 5대 제한·자동 축출 없음·명시 철회.', '이 브라우저는 “알람 기기 아님”으로 별도 표시.'] },
    'web-account': { prd: 'FR-019 · 5.3', pts: ['앱 없이도 웹에서 재인증 후 계정 삭제·JSON 이전 가능(Play 계정 삭제 요구).'] }
  };

  function currentScreenId() {
    if (ui.view === 'web') {
      if (!s().loggedIn) return 'web-login';
      if (ui.webDrawer) return 'web-edit';
      const p = s().webRoute.page; return p === 'group' ? 'web-group' : p === 'groups' ? 'web-group' : 'web-' + p;
    }
    const r = ui.route ? ui.route.name : 'today';
    if (r === 'welcome') return (ui.sheet && (ui.sheet.type === 'age' || ui.sheet.type === 'google')) ? 'age' : 'welcome';
    if (r === 'edit') { if (ui.sheet && ui.sheet.type === 'risk') return 'risk'; return ui.editDraft && ui.editDraft.kind === 'group' ? 'edit-group' : 'edit-new'; }
    if (r === 'ring') return ui.ringLocked ? 'ring-lock' : 'ring';
    return r;
  }

  /* ---------- 라우터 ---------- */
  function push(name, params) { if (ui.route) ui.stack.push(ui.route); ui.route = { name, params: params || {} }; ui._navigated = true; }
  function reset(name, params) { ui.stack = []; ui.route = { name, params: params || {} }; ui.sheet = null; ui.sysdialog = null; ui._navigated = true; }
  function back() {
    if (ui.route && ui.route.name === 'ring') return; // 울림 화면은 Back 무시(Android 계약)
    ui.route = ui.stack.pop() || { name: s().onboarded ? 'today' : 'welcome', params: {} };
    if (ui.route.name !== 'edit') ui.editDraft = ui.route.name === 'edit' ? ui.editDraft : null;
    ui._navigated = true;
  }
  function openSheet(type, extra) { ui._opener = focusKey(document.activeElement); ui.sheet = Object.assign({ type }, extra || {}); ui._sheetOpened = true; }
  function closeSheet() { ui.sheet = null; ui._sheetClosed = true; }

  /* ---------- 토스트 ---------- */
  function toast(text, ic) {
    const id = store.uid();
    ui.toasts.push({ id, text, ic: ic || 'checkCircle' });
    renderToasts();
    setTimeout(() => { ui.toasts = ui.toasts.filter((x) => x.id !== id); renderToasts(); }, 3600);
  }
  function renderToasts() {
    document.querySelectorAll('.toast-layer').forEach((el) => {
      el.innerHTML = ui.toasts.map((x) => '<div class="toast" role="status">' + icon(x.ic) + '<span>' + Mobile.esc(x.text) + '</span></div>').join('');
    });
  }

  /* ---------- 도메인 동작(시연용) ---------- */
  function syncLater(a) {
    if (!s().loggedIn || a.owner === 'local') { a.sync = 'local'; return; }
    a.sync = 'pending';
    if (!s().online) return;
    setTimeout(() => { if (store.alarm(a.id) && s().online) { a.sync = 'synced'; store.save(); render(); } }, 1500);
  }
  function newAlarm(kind, groupId) {
    const d = store.baseAlarm({ _new: true, owner: s().loggedIn ? 'account' : 'local', kind: kind || 'personal', groupId: groupId || null, participating: kind !== 'group' });
    if (kind === 'group') d.owner = 'group';
    ui.editDraft = d; push('edit');
  }
  function editAlarm(id) {
    const a = store.alarm(id); if (!a) return;
    ui.editDraft = JSON.parse(JSON.stringify(a)); push('edit');
  }
  function nextText(a) {
    const n = store.nextOcc(a);
    return n ? t('toast.nextRing', { when: Mobile.dayWord(n, a.tz) + ' ' + Mobile.timeText(n.hour, n.minute), in: Mobile.fmtIn(n.minutes) }) : '';
  }
  function saveDraft() {
    const d = ui.editDraft; const st = s();
    if (d.kind === 'group' && !d.groupId) { toast(t('toast.pickGroup'), 'alert'); return; }
    const wasFirst = !st.alarms.length && !st.onboarded;
    const clean = JSON.parse(JSON.stringify(d)); delete clean._new;
    const idx = st.alarms.findIndex((a) => a.id === d.id);
    if (idx >= 0) {
      const old = st.alarms[idx];
      if (old.hour !== clean.hour || old.minute !== clean.minute || old.days.join() !== clean.days.join() || old.tz !== clean.tz) clean.revision = (old.revision || 1) + 1;
      st.alarms[idx] = clean;
    } else { st.alarms.push(clean); }
    syncLater(clean);
    st.onboarded = true;
    ui.editDraft = null;
    back(); if (ui.route.name === 'welcome') reset('today');
    const willRing = store.armed(clean);
    if (!st.online && clean.kind === 'group') toast(t('toast.savedDraft'), 'cloud');
    else toast(willRing ? t('toast.saved') + ' · ' + nextText(clean) : t('toast.savedNotRinging'), willRing ? 'checkCircle' : 'info');
    if (wasFirst) setTimeout(() => { openSheet('ready-first'); render(); }, 450);
  }
  function startRing(id) {
    const a = store.alarm(id); if (!a) return;
    a.occ.state = 'ringing'; a.occ.ringStart = Date.now();
    closeSheet(); push('ring', { id });
  }
  function endRing(kind, scope) {
    const r = ui.route.params; const st = s();
    if (r.test) {
      ui.route = ui.stack.pop() || { name: 'today', params: {} }; ui._navigated = true;
      openSheet('test-confirm'); return;
    }
    const a = store.alarm(r.id);
    if (kind === 'snooze') {
      a.occ.snoozeCount = (a.occ.snoozeCount || 0) + 1; a.occ.state = 'snoozed'; a.occ.snoozeUntil = Date.now() + a.snoozeMin * 60000;
      st.history.push({ id: store.uid(), at: Date.now(), alarmId: a.id, kind: 'snooze', snoozeN: a.occ.snoozeCount, mins: a.snoozeMin, source: 'local' });
    } else {
      a.occ.state = 'idle'; a.occ.snoozeCount = 0; a.occ.snoozeUntil = null;
      st.history.push({ id: store.uid(), at: Date.now(), alarmId: a.id, kind: 'dismiss', scope, source: 'local' });
    }
    ui.route = ui.stack.pop() || { name: 'today', params: {} }; ui._navigated = true;
    const sc = kind === 'snooze' ? a.snoozeScope : scope;
    const base = kind === 'snooze' ? t('toast.snoozed', { m: a.snoozeMin, n: 3 - a.occ.snoozeCount }) : t('toast.dismissed');
    if (sc === 'group' && a.kind === 'group') {
      if (!st.online) { toast(base + ' · ' + t('toast.groupOffline'), 'wifiOff'); a.remoteUnconfirmed = true; }
      else {
        toast(base + ' · ' + t('toast.groupPending'), 'sync');
        setTimeout(() => {
          const occ = st.groupOcc && st.groupOcc[a.groupId];
          if (occ) { occ.updated = Date.now(); const g = store.group(a.groupId); occ.responses.me = { kind: kind === 'snooze' ? 'snooze' : 'dismiss', self: true, n: a.occ.snoozeCount, at: Mobile.fmtClock(Date.now()) };
            g.members.forEach((m) => { if (m.id !== 'me' && m.share && !(occ.responses[m.id] && occ.responses[m.id].kind === 'dismiss')) occ.responses[m.id] = { kind: 'applied', by: [ '지윤', 'Jiyun' ], at: Mobile.fmtClock(Date.now()) }; }); }
          store.save(); render(); toast(t('toast.groupApplied'), 'users');
        }, 1800);
      }
    } else {
      toast(base + ' · ' + (scope === 'device' ? t('scope.device') : t('scope.self')));
    }
  }
  function joinInvite(skipLoginCheck) {
    const st = s(); const iv = st.invites[0] || store.seedDemo().invites[0];
    if (!st.loggedIn && !skipLoginCheck) { openSheet('age', { then: 'invite-join' }); return; }
    if (!store.group(iv.group.id)) {
      st.groups.push({ id: iv.group.id, name: iv.group.name, photo: iv.group.photo, role: 'member', shareResponse: false,
        members: [{ id: 'me', name: ['지윤 (나)', 'Jiyun (me)'], ini: ['지', 'J'], role: 'member', share: false }, { id: 'c-s', name: iv.inviter, ini: [iv.inviter[0][0], iv.inviter[1][0]], role: 'owner', share: true },
          { id: 'c-2', name: ['유나', 'Yuna'], ini: ['유', 'Y'], role: 'member', share: false }, { id: 'c-3', name: ['현우', 'Hyunwoo'], ini: ['현', 'H'], role: 'member', share: true }, { id: 'c-4', name: ['보라', 'Bora'], ini: ['보', 'B'], role: 'admin', share: false }] });
      iv.alarms.forEach((x) => st.alarms.push(store.baseAlarm({ id: 'a-' + x.id, name: x.name[0], nameEn: x.name[1], hour: x.hour, minute: x.minute, days: x.days, kind: 'group', groupId: iv.group.id, participating: false, owner: 'group', sync: 'synced' })));
    }
    st.invites = st.invites.filter((x) => x.id !== iv.id);
    if (ui.route && ui.route.name === 'invite') ui.route = ui.stack.pop() || { name: 'together', params: {} };
    push('join', { id: iv.group.id });
  }
  function login() {
    const st = s(); const then = (ui.sheet && ui.sheet.then) || 'together';
    st.loggedIn = true; st.age16 = true; st.onboarded = true;
    st.user = { name: '지윤', nameEn: 'Jiyun', email: 'ji•••@gmail.com', initial: '지', initialEn: 'J' };
    if (!st.devices.length) st.devices = [{ id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 1, applied: true, seen: 0, current: true }];
    if (!st.invites.length && !st.groups.length) st.invites = store.seedDemo().invites;
    closeSheet();
    ui.afterLogin = then;
    const locals = st.alarms.filter((a) => a.owner === 'local');
    if (locals.length) { ui.migrateSel = {}; push('migrate'); }
    else continueAfterLogin();
    toast(t('toast.loggedIn'));
  }
  function continueAfterLogin() {
    const then = ui.afterLogin; ui.afterLogin = null;
    if (then === 'invite-join') { joinInvite(); return; }
    if (then === 'edit-group' && ui.editDraft) { ui.editDraft.kind = 'group'; ui.editDraft.owner = 'group'; ui.editDraft.participating = false; if (ui.route.name !== 'edit') push('edit'); return; }
    if (ui.route.name === 'welcome' || ui.route.name === 'migrate') reset(then === 'together' ? 'together' : 'today');
    else if (then === 'together' && ui.route.name !== 'together') reset('together');
  }
  function exportJson() {
    const st = s();
    const data = {
      format: 'letsalarm-export', version: 1, exportedAt: new Date().toISOString(), scope: 'self-only',
      profile: st.loggedIn ? { displayName: st.user.name, email: st.user.email, age16ConfirmedAt: 'yyyy-mm-dd(서버 값)' } : null,
      settings: st.settings,
      alarms: st.alarms.map((a) => ({ id: a.id, name: a.name, time: String(a.hour).padStart(2, '0') + ':' + String(a.minute).padStart(2, '0'), days: a.days, tz: a.tz, enabled: a.enabled, kind: a.kind, groupId: a.groupId,
        mySettings: { participating: a.participating, sound: a.sound, snoozeMin: a.snoozeMin, dismissScope: a.dismissScope, snoozeScope: a.snoozeScope, allowRemoteDismiss: a.allowRemoteDismiss, allowRemoteSnooze: a.allowRemoteSnooze } })),
      groups: st.groups.map((g) => ({ id: g.id, name: g.name[0], myRole: g.role, shareResponse: g.shareResponse })),
      history: st.history.map((x) => ({ at: new Date(x.at).toISOString(), alarmId: x.alarmId, kind: x.kind, scope: x.scope || null, source: x.source })),
      excluded: ['다른 멤버의 응답·표시 이름', 'FCM 토큰·세션', '서버 보안 로그']
    };
    try {
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob); const a = document.createElement('a');
      a.href = url; a.download = 'letsalarm-export.json'; document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) { /* 내려받기 차단 환경 */ }
    toast(t('toast.exported'), 'download');
  }
  function webEdit(id) {
    const a = id ? store.alarm(id) : null;
    ui.webDrawer = a ? JSON.parse(JSON.stringify(a)) : Object.assign(store.baseAlarm({ owner: 'account', sync: 'pending' }), { _new: true });
    ui._opener = focusKey(document.activeElement); ui._sheetOpened = true;
  }

  /* 12시간제: 1~12 안에서 돌고 오전/오후는 유지(12 AM=0시, 12 PM=12시). 24시간제: 0~23 순환. */
  function stepHour(d, delta) {
    if (s().settings.hourCycle === '12') {
      const isPm = d.hour >= 12; const h12 = (d.hour % 12) || 12;
      const n = (((h12 - 1 + delta) % 12) + 12) % 12 + 1;
      d.hour = (n % 12) + (isPm ? 12 : 0);
    } else d.hour = (((d.hour + delta) % 24) + 24) % 24;
  }

  /* ---------- 액션 ---------- */
  const A = {
    tab(el) { const v = el.dataset.v; reset(v); },
    go(el) { const v = el.dataset.v; closeSheet(); push(v); },
    back() { back(); },
    noop() {},
    'start-local'() { newAlarm(); },
    'start-account'() { if (s().loggedIn) reset('together'); else openSheet('age', { then: 'together' }); },
    'open-invite'() { if (!s().invites.length) s().invites = store.seedDemo().invites; push('invite'); },
    'age-yes'() { s().age16 = true; ui.sheet = { type: 'google', then: ui.sheet.then }; ui._sheetOpened = true; },
    'age-no'() { ui.sheet = { type: 'age-no' }; ui._sheetOpened = true; if (ui.editDraft && ui.editDraft.kind !== 'personal') ui.editDraft.kind = 'personal'; },
    'google-pick'() { login(); },
    'migrate-do'() {
      const st = s(); const sel = ui.migrateSel || {}; let n = 0;
      st.alarms.forEach((a) => { if (a.owner === 'local' && sel[a.id] !== false) { a.owner = 'account'; a.sync = 'pending'; syncLater(a); n++; } });
      toast(t('toast.migrated', { n }), 'cloud'); continueAfterLogin();
    },
    'migrate-skip'() { toast(t('toast.migrateSkipped'), 'info'); continueAfterLogin(); },
    'new-alarm'() { newAlarm(); },
    'new-group-alarm'(el) { newAlarm('group', el.dataset.id); },
    edit(el) { editAlarm(el.dataset.id); },
    'edit-cancel'() { ui.editDraft = null; back(); },
    'edit-save'() { saveDraft(); },
    draft(el) {
      const k = el.dataset.k; let v = el.dataset.v; if (k === 'snoozeMin') v = +v;
      ui.editDraft[k] = v;
    },
    'draft-kind'(el) {
      const v = el.dataset.v; const d = ui.editDraft;
      if (v === 'group' && !s().loggedIn) { openSheet('age', { then: 'edit-group' }); return; }
      d.kind = v;
      if (v === 'group') { const g = s().groups.find((x) => x.role !== 'member'); d.groupId = g ? g.id : null; d.participating = false; d.owner = 'group'; }
      else { d.groupId = null; d.participating = true; d.dismissScope = 'self'; d.snoozeScope = 'self'; d.owner = s().loggedIn ? 'account' : 'local'; }
    },
    'draft-toggle'(el) { const k = el.dataset.id; ui.editDraft[k] = !ui.editDraft[k]; },
    consent(el) {
      const k = el.dataset.id; const d = ui.editDraft; const prop = k === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
      if (!d[prop]) { openSheet('risk', { kind: k }); return; }
      d[prop] = false; const sc = k === 'dismiss' ? 'dismissScope' : 'snoozeScope'; if (d[sc] === 'group') d[sc] = 'self';
      toast(t('toast.revoked'), 'shield');
    },
    'risk-allow'() { const k = ui.sheet.kind; ui.editDraft[k === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze'] = true; closeSheet(); toast(t('toast.consentOn'), 'hand'); },
    tp(el) {
      const d = ui.editDraft; const k = el.dataset.k; const v = +el.dataset.v;
      if (k === 'h') stepHour(d, v); else { let m = d.minute + v; if (v > 0) m = Math.floor(m / 5) * 5; else m = Math.ceil(m / 5) * 5; d.minute = (m + 60) % 60; }
    },
    ampm(el) { const d = ui.editDraft; if (el.dataset.v === 'am' && d.hour >= 12) d.hour -= 12; if (el.dataset.v === 'pm' && d.hour < 12) d.hour += 12; },
    'days-preset'(el) { ui.editDraft.days = { every: [0, 1, 2, 3, 4, 5, 6], weekdays: [1, 2, 3, 4, 5], weekend: [0, 6], once: [] }[el.dataset.v]; },
    day(el) { const d = ui.editDraft; const i = +el.dataset.v; const p = d.days.indexOf(i); if (p >= 0) d.days.splice(p, 1); else d.days.push(i); d.days.sort(); },
    'toggle-alarm'(el) {
      const a = store.alarm(el.dataset.id); a.enabled = !a.enabled; a.revision++; if (!a.enabled) { a.occ.state = 'idle'; a.occ.snoozeUntil = null; } syncLater(a);
      toast(a.enabled ? t('toast.on') + ' · ' + nextText(a) : t('toast.off'), a.enabled ? 'alarm' : 'bellOff');
    },
    'toggle-join'(el) {
      const a = store.alarm(el.dataset.id); a.participating = !a.participating; if (!a.participating) { a.occ.state = 'idle'; a.occ.snoozeUntil = null; }
      if (s().loggedIn) { a.sync = 'pending'; setTimeout(() => { if (store.alarm(a.id)) { a.sync = 'synced'; store.save(); render(); } }, 1200); }
      toast(a.participating ? t('toast.joined') + (store.armed(a) ? ' · ' + nextText(a) : '') : t('toast.unjoined'), a.participating ? 'users' : 'bellOff');
    },
    'today-filter'(el) { ui.todayFilter = el.dataset.v; },
    'hist-filter'(el) { ui.histFilter = el.dataset.v; },
    ring(el) { startRing(el.dataset.id); },
    'ring-snooze'() { endRing('snooze'); },
    'ring-dismiss'() { const a = store.alarm(ui.route.params.id); endRing('dismiss', a ? a.dismissScope : 'self'); },
    'ring-dismiss-device'() { endRing('dismiss', 'device'); },
    'ring-dismiss-all'() { endRing('dismiss', 'device'); toast(t('toast.dismissAll'), 'stop'); },
    group(el) { push('group', { id: el.dataset.id }); },
    share(el) {
      const g = store.group(el.dataset.id);
      if (!g.shareResponse) { openSheet('share', { id: g.id }); return; }
      g.shareResponse = false; toast(t('toast.shareOff'), 'eyeOff');
    },
    'share-allow'() { const g = store.group(ui.sheet.id); g.shareResponse = true; closeSheet(); toast(t('toast.shareOn'), 'eye'); },
    sheet(el) { openSheet(el.dataset.v, { id: el.dataset.id }); },
    'sheet-close'() { closeSheet(); },
    'pick-tz'(el) { if (ui.sheet.type === 'tz') ui.editDraft.tz = el.dataset.v; else s().settings.tz = el.dataset.v; closeSheet(); },
    fix(el) {
      const k = el.dataset.v; closeSheet();
      if (k === 'notif') { ui._opener = focusKey(el); ui.sysdialog = { type: 'notif' }; ui._sheetOpened = true; return; }
      toast(t('toast.openedSettings'), 'external');
      setTimeout(() => { s().readiness[k] = 'ok'; store.save(); render(); toast(t('toast.backFromSettings'), 'checkCircle'); }, 1400);
    },
    'sys-allow'() { s().readiness.notif = 'ok'; ui.sysdialog = null; ui._sheetClosed = true; toast(t('toast.notifOn'), 'bell'); },
    'sys-deny'() { s().readiness.notif = 'off'; ui.sysdialog = null; ui._sheetClosed = true; toast(t('toast.notifOff'), 'bellOff'); },
    'test-start'() {
      ui.testCountdown = 5;
      const tick = () => {
        if (ui.testCountdown == null) return;
        ui.testCountdown--;
        if (ui.testCountdown <= 0) {
          ui.testCountdown = null; const z = store.zonedNow(s().settings.tz);
          push('ring', { test: true, hour: z.h, minute: z.mi }); render(); return;
        }
        const el = document.querySelector('[data-tick="test"]'); if (el) el.textContent = ui.testCountdown;
        ui._testTimer = setTimeout(tick, 1000);
      };
      ui._testTimer = setTimeout(tick, 1000);
    },
    'test-cancel'() { clearTimeout(ui._testTimer); ui.testCountdown = null; },
    'test-result'(el) {
      const ok = el.dataset.v === 'yes';
      s().history.push({ id: store.uid(), at: Date.now(), alarmId: null, kind: 'test', ok, source: 'local' });
      if (ok) { closeSheet(); toast(t('toast.testOk'), 'checkCircle'); } else { ui.sheet = { type: 'test-no' }; ui._sheetOpened = true; }
    },
    'device-receive'(el) {
      const d = s().devices.find((x) => x.id === el.dataset.id);
      if (!d.receive && s().devices.filter((x) => !x.web && x.receive).length >= 5) { toast(t('toast.deviceLimit'), 'alert'); return; }
      d.receive = !d.receive; toast(d.receive ? t('toast.deviceOn', { name: d.name }) : t('toast.deviceOff', { name: d.name }), 'phone');
    },
    export() { exportJson(); },
    'delete-account'() {
      ui.deleteStatus = true; closeSheet();
      const st = s(); st.alarms = st.alarms.filter((a) => a.owner === 'local'); st.groups = []; st.devices = []; st.invites = []; st.loggedIn = false; st.user = null; st.groupOcc = {};
      st.history = st.history.filter((x) => x.source === 'local');
      reset('today'); push('settings'); push('data');
      toast(t('toast.deleteRequested'), 'trash');
    },
    'delete-local'() { const st = s(); st.alarms = []; st.history = []; closeSheet(); reset('today'); toast(t('toast.localDeleted'), 'trash'); },
    'delete-alarm'() {
      const id = ui.editDraft.id; s().alarms = s().alarms.filter((a) => a.id !== id); ui.editDraft = null; closeSheet(); back(); toast(t('toast.deleted'), 'trash');
    },
    'leave-group'() {
      const id = ui.route.params.id; const st = s();
      st.groups = st.groups.filter((g) => g.id !== id); st.alarms = st.alarms.filter((a) => a.groupId !== id); closeSheet(); reset('together'); toast(t('toast.left'), 'logout');
    },
    logout() {
      const st = s(); st.alarms = st.alarms.filter((a) => a.owner === 'local'); st.groups = []; st.devices = []; st.invites = []; st.loggedIn = false; st.user = null;
      closeSheet(); reset('today'); toast(t('toast.loggedOut'), 'logout');
    },
    'join-group'() { joinInvite(); },
    'decline-invite'() { back(); toast(t('toast.inviteLater'), 'info'); },
    'join-done'(el) { const id = el.dataset.id; reset('together'); push('group', { id }); toast(t('toast.joinDone'), 'users'); },
    'copy-link'() { closeSheet(); toast(t('toast.copied'), 'link'); },
    'create-group'() {
      const inp = document.getElementById('f-gname'); const name = (inp && inp.value.trim()) || t('ng.default');
      s().groups.push({ id: 'g-' + store.uid(), name: [name, name], photo: store.PHOTO('coffee-window'), role: 'owner', shareResponse: false, members: [{ id: 'me', name: ['지윤 (나)', 'Jiyun (me)'], ini: ['지', 'J'], role: 'owner', share: false }] });
      closeSheet(); toast(t('toast.groupCreated'), 'users');
    },
    'set-lang'(el) { ui.lang = el.dataset.v; saveUi(); },
    'set-hc'(el) { s().settings.hourCycle = el.dataset.v; },
    /* 웹 */
    'web-page'(el) { s().webRoute = { page: el.dataset.v }; },
    'web-group'(el) { s().webRoute = { page: 'group', groupId: el.dataset.id }; },
    'web-filter'(el) { ui.webFilter = el.dataset.v; },
    'web-new'() { webEdit(null); },
    'web-edit'(el) { webEdit(el.dataset.id); },
    'web-drawer-close'() { ui.webDrawer = null; ui._sheetClosed = true; },
    'w-day'(el) { const d = ui.webDrawer; const i = +el.dataset.v; const p = d.days.indexOf(i); if (p >= 0) d.days.splice(p, 1); else d.days.push(i); d.days.sort(); },
    'w-enabled'() { ui.webDrawer.enabled = !ui.webDrawer.enabled; },
    'web-save'() {
      const d = ui.webDrawer; const st = s(); const clean = JSON.parse(JSON.stringify(d)); delete clean._new;
      const idx = st.alarms.findIndex((a) => a.id === d.id);
      if (idx >= 0) st.alarms[idx] = Object.assign(st.alarms[idx], clean, { revision: (st.alarms[idx].revision || 1) + 1 }); else st.alarms.push(clean);
      const a = store.alarm(clean.id); a.sync = 'pending';
      ui.webDrawer = null; ui._sheetClosed = true;
      toast(t('toast.webSaved'), 'cloud');
      setTimeout(() => { if (store.alarm(a.id)) { a.sync = 'synced'; store.save(); render(); toast(t('toast.webApplied'), 'phone'); } }, 2000);
    },
    'web-revoke'(el) { const d = s().devices.find((x) => x.id === el.dataset.id); d.receive = false; toast(t('toast.revokedDevice', { name: d.name }), 'phone'); },
    'web-delete'() { ui.deleteStatus = true; toast(t('toast.deleteRequested'), 'trash'); },
    'web-login'() { if (!ui.webAge) return; store.reset('demo'); toast(t('toast.loggedIn')); },
    /* 뷰어 */
    'vw-view'(el) { ui.view = el.dataset.v; saveUi(); },
    'vw-theme'(el) { ui.theme = el.dataset.v; saveUi(); },
    'vw-lang'(el) { ui.lang = el.dataset.v; saveUi(); },
    'vw-rtl'() { ui.rtl = !ui.rtl; saveUi(); },
    'vw-net'() { s().online = !s().online; toast(s().online ? t('toast.online') : t('toast.offline'), s().online ? 'wifi' : 'wifiOff');
      if (s().online) s().alarms.forEach((a) => { if (a.sync === 'pending') syncLater(a); }); },
    'vw-ring'() {
      ui.view = 'mobile'; needDemo();
      const armed = s().alarms.filter(store.armed); let nx = null;
      armed.forEach((a) => { const n = store.nextOcc(a); if (n && (!nx || n.minutes < nx.n.minutes)) nx = { a, n }; });
      if (!ui.route || ui.route.name === 'welcome') reset('today');
      if (ui.route.name === 'ring') return;
      startRing((nx ? nx.a : armed[0] || s().alarms[0]).id);
    },
    'vw-reset'(el) { store.reset(el.dataset.v); ui.todayFilter = 'all'; ui.histFilter = 'all'; ui.deleteStatus = false; reset(el.dataset.v === 'demo' ? 'today' : 'welcome'); toast(t('toast.reset'), 'sync'); },
    'vw-screen'(el) { const sc = SCREENS.find((x) => x.id === el.dataset.v); ui.sheet = null; ui.sysdialog = null; ui.webDrawer = null; ui.editDraft = null; ui.deleteStatus = false; sc.run(); saveUi(); },
    'vw-lock'() { ui.ringLocked = !ui.ringLocked; },
    'vw-multi'() { ui.ringMulti = !ui.ringMulti; }
  };

  /* ---------- 렌더 ---------- */
  function focusKey(el) {
    if (!el || !el.dataset) return null;
    if (el.id) return '#' + el.id;
    if (!el.dataset.act && !el.dataset.bind) return null;
    return ['act', 'bind', 'id', 'v', 'k'].map((k) => (el.dataset[k] ? '[data-' + k + '="' + el.dataset[k] + '"]' : '')).join('');
  }
  function findKey(root, key) { try { return key ? root.querySelector(key) : null; } catch (e) { return null; } }

  function viewerBar() {
    const seg = (act, cur, items) => '<div class="vw-seg">' + items.map(([v, l]) => '<button data-act="' + act + '" data-v="' + v + '" aria-pressed="' + (cur === v) + '">' + l + '</button>').join('') + '</div>';
    return '<div class="vw-brand">' + logoMark('') .replace('<svg', '<svg style="width:26px;height:26px"') + '<span>Let’s alarm</span><small>' + 'UI 시안 v0.1' + '</small></div>' +
      '<div class="vw-group"><span>화면</span>' + seg('vw-view', ui.view, [['mobile', 'Android 앱'], ['web', '웹 관리']]) + '</div>' +
      '<div class="vw-group"><span>테마</span>' + seg('vw-theme', ui.theme, [['light', '라이트'], ['dark', '다크']]) + '</div>' +
      '<div class="vw-group"><span>언어</span>' + seg('vw-lang', ui.lang, [['ko', '한국어'], ['en', 'English']]) + '</div>' +
      '<div class="vw-group"><label for="vw-scale"><span style="color:var(--c-ink-3);font-weight:600;font-size:12px">글자</span></label><select id="vw-scale" class="vw-select" data-bind="vw-scale">' +
      [[1, '100%'], [1.3, '130%'], [1.5, '150%'], [2, '200%']].map(([v, l]) => '<option value="' + v + '"' + (+ui.textScale === v ? ' selected' : '') + '>' + l + '</option>').join('') + '</select></div>' +
      '<button class="vw-btn" data-act="vw-net" aria-pressed="' + (!s().online) + '">' + (s().online ? '● 온라인' : '○ 오프라인') + '</button>' +
      '<button class="vw-btn" data-act="vw-rtl" aria-pressed="' + !!ui.rtl + '">RTL ' + (ui.rtl ? '켜짐' : '꺼짐') + '</button>' +
      '<span class="vw-spacer"></span>' +
      '<button class="vw-btn primary" data-act="vw-ring">울림 시뮬레이션</button>' +
      '<button class="vw-btn" data-act="vw-reset" data-v="demo">데모 데이터</button>' +
      '<button class="vw-btn" data-act="vw-reset" data-v="first">첫 실행부터</button>';
  }
  function viewerIndex(cur) {
    let h = '<h2>Android 앱 (412×915dp)</h2>'; let n = 0;
    SCREENS.forEach((sc, i) => {
      if (i > 0 && sc.g !== SCREENS[i - 1].g) h += '<h2>웹 관리 (데스크톱)</h2>';
      n++; h += '<button data-act="vw-screen" data-v="' + sc.id + '" aria-current="' + (sc.id === cur) + '"><span class="n">' + String(n).padStart(2, '0') + '</span><span>' + sc.ko + '</span></button>';
    });
    return h;
  }
  function viewerNotes(cur) {
    const nt = NOTES[cur] || NOTES.today; const sc = SCREENS.find((x) => x.id === cur);
    let h = '<h2>디자인 노트</h2><h3>' + (sc ? sc.ko : cur) + '</h3><span class="tag">' + nt.prd + '</span><ul>' + nt.pts.map((p) => '<li>' + p + '</li>').join('') + '</ul>';
    if (nt.ios) h += '<div class="ios"><strong>iOS 차이</strong><br>' + nt.ios + '</div>';
    if (nt.opts || cur === 'ring' || cur === 'ring-lock') {
      h += '<h2>울림 시연 옵션</h2><div class="opts"><label><input type="checkbox" data-act="vw-lock"' + (ui.ringLocked ? ' checked' : '') + '> 잠금 상태로 보기</label>' +
        '<label><input type="checkbox" data-act="vw-multi"' + (ui.ringMulti ? ' checked' : '') + '> 동시에 울리는 알람 있음</label>' +
        '<label><input type="checkbox" data-act="vw-net"' + (!s().online ? ' checked' : '') + '> 오프라인</label></div>';
    }
    h += '<h2>공통</h2><ul><li>터치 영역 48dp 이상, 포커스 링 3px, 대비 AA(README 표).</li><li>글자 확대는 상단 “글자”로 확인. 시간 표시처럼 큰 글자는 Android 14 비선형 확대처럼 상한을 둔다.</li><li>사진: Wikimedia Commons CC0/PD/CC BY — assets/CREDITS.md.</li></ul>';
    return h;
  }

  let built = false;
  function build() {
    document.getElementById('viewer').innerHTML =
      '<div class="vw"><header class="vw-bar" id="vw-bar"></header><div class="vw-main" id="vw-main"><nav class="vw-index" id="vw-index" aria-label="화면 목록"></nav>' +
      '<main class="vw-stage" id="vw-stage"></main><aside class="vw-notes" id="vw-notes" aria-label="디자인 노트"></aside></div></div>';
    built = true;
  }

  function render() {
    if (!built) build();
    const root = document.documentElement;
    root.dataset.theme = ui.theme; root.lang = ui.lang; root.dataset.large = String((+ui.textScale || 1) >= 1.5); root.style.fontSize = (16 * (+ui.textScale || 1)) + 'px';
    const active = document.activeElement; const fk = focusKey(active);
    const inStage = active && document.getElementById('vw-stage').contains(active);
    const scrollEl = document.querySelector('#vw-stage [data-scroll]'); const sTop = scrollEl ? scrollEl.scrollTop : 0;
    const routeKey = ui.view + ':' + (ui.route && ui.route.name) + ':' + JSON.stringify(ui.route && ui.route.params) + ':' + (s().webRoute && s().webRoute.page);
    const sameRoute = routeKey === ui._lastRouteKey;

    document.getElementById('vw-bar').innerHTML = viewerBar();
    const cur = currentScreenId();
    document.getElementById('vw-index').innerHTML = viewerIndex(cur);
    document.getElementById('vw-notes').innerHTML = viewerNotes(cur);
    document.getElementById('vw-main').className = 'vw-main' + (ui.view === 'web' ? ' web' : '');
    const stage = document.getElementById('vw-stage');
    const dir = ui.rtl ? 'rtl' : 'ltr';
    if (ui.view === 'web') {
      stage.innerHTML = '<div class="browser" dir="' + dir + '"><div class="browser-bar"><div class="browser-dots"><i></i><i></i><i></i></div><div class="browser-url">https://app.letsalarm.example/' + (s().loggedIn ? s().webRoute.page : 'login') + '</div></div>' + Web.render() + '</div>';
    } else {
      const light = Mobile.lightStatus();
      const z = store.zonedNow(s().settings.tz);
      stage.innerHTML = '<div class="device-wrap"><div class="device"><div class="device-screen" dir="' + dir + '"><div class="app" id="app">' +
        '<div class="statusbar' + (light ? ' light' : '') + '" aria-hidden="true"><span data-tick="clock">' + String(z.h).padStart(2, '0') + ':' + String(z.mi).padStart(2, '0') + '</span><span class="sb-icons">' + (s().online ? icon('wifi') : icon('wifiOff')) + icon('signal') + icon('batteryFull') + '</span></div>' +
        Mobile.render() + Mobile.sheet() + Mobile.sysdialog() +
        '<div class="toast-layer' + (ui.route && ['edit', 'migrate', 'join', 'devices', 'settings', 'data', 'invite', 'ring'].indexOf(ui.route.name) >= 0 ? ' low' : '') + '" aria-live="polite"></div>' +
        '<div class="gesturebar' + (light ? ' light' : '') + '" aria-hidden="true"></div></div></div></div>' +
        '<div class="device-caption">Android · 412×915dp · ' + (ui.lang === 'ko' ? '한국어' : 'English') + ' · ' + (ui.theme === 'dark' ? '다크' : '라이트') + ' · 글자 ' + Math.round(ui.textScale * 100) + '%</div></div>';
      fitDevice();
    }
    renderToasts();
    const newScroll = stage.querySelector('[data-scroll]');
    if (newScroll && sameRoute) newScroll.scrollTop = sTop;
    ui._lastRouteKey = routeKey;

    // 포커스 관리
    const layer = stage.querySelector('.sheet, .sysdialog, .web-drawer');
    if (ui._sheetOpened && layer) {
      const f = layer.querySelector('button:not([disabled]):not(.scrim), input, select'); if (f) f.focus();
    } else if (ui._sheetClosed) {
      const el = findKey(stage, ui._opener); if (el) el.focus();
    } else if (ui._navigated && inStage) {
      const h1 = stage.querySelector('.app h1, .ring-time, .web h1');
      if (h1) { h1.setAttribute('tabindex', '-1'); h1.focus({ preventScroll: true }); }
    } else if (fk) {
      const el = findKey(document, fk); if (el && el !== document.activeElement) el.focus({ preventScroll: true });
    }
    ui._sheetOpened = false; ui._sheetClosed = false; ui._navigated = false;
    store.save();
  }
  function fitDevice() {
    const stage = document.getElementById('vw-stage'); const wrap = stage.querySelector('.device-wrap'); if (!wrap) return;
    const avail = stage.clientHeight - 40; const need = 935 + 30;
    wrap.style.zoom = Math.min(1, Math.max(0.5, avail / need));
  }
  window.addEventListener('resize', fitDevice);

  /* ---------- 이벤트 ---------- */
  document.addEventListener('click', (ev) => {
    const el = ev.target.closest('[data-act]'); if (!el) return;
    if (el.disabled || el.getAttribute('aria-disabled') === 'true') return;
    const fn = A[el.dataset.act]; if (!fn) return;
    if (el.tagName === 'INPUT' && el.type === 'checkbox') { fn(el, ev); render(); return; }
    ev.preventDefault(); fn(el, ev); render();
  });
  document.addEventListener('input', (ev) => {
    const el = ev.target; const b = el.dataset && el.dataset.bind; if (!b) return;
    const d = ui.editDraft;
    if (b === 'name' && d) { d.name = el.value; d.nameEn = null; return; }
    if (b === 'w-name' && ui.webDrawer) { ui.webDrawer.name = el.value; ui.webDrawer.nameEn = null; return; }
  });
  document.addEventListener('change', (ev) => {
    const el = ev.target; const b = el.dataset && el.dataset.bind; if (!b) return;
    const d = ui.editDraft;
    if (b === 'hour' && d) {
      const v = parseInt(el.value, 10);
      if (s().settings.hourCycle === '12') {
        const isPm = d.hour >= 12;
        if (!isNaN(v)) d.hour = (Math.min(12, Math.max(1, v)) % 12) + (isPm ? 12 : 0);
      } else if (!isNaN(v)) d.hour = Math.min(23, Math.max(0, v));
    } else if (b === 'minute' && d) { let v = parseInt(el.value, 10); if (isNaN(v)) v = d.minute; d.minute = Math.min(59, Math.max(0, v)); }
    else if (b === 'mig') { ui.migrateSel = ui.migrateSel || {}; ui.migrateSel[el.dataset.id] = el.checked; }
    else if (b === 'risk-ack') { ui.sheet.ack = el.checked; }
    else if (b === 'web-age') { ui.webAge = el.checked; }
    else if (b === 'vw-scale') { ui.textScale = +el.value; saveUi(); }
    else if (b === 'w-time' && ui.webDrawer) { const [h, m] = el.value.split(':').map(Number); if (!isNaN(h)) { ui.webDrawer.hour = h; ui.webDrawer.minute = m; } }
    else if (b === 'w-tz' && ui.webDrawer) { ui.webDrawer.tz = el.value; }
    else return;
    render();
  });
  document.addEventListener('keydown', (ev) => {
    const el = ev.target;
    if ((ev.key === 'ArrowUp' || ev.key === 'ArrowDown') && el.dataset && (el.dataset.bind === 'hour' || el.dataset.bind === 'minute') && ui.editDraft) {
      ev.preventDefault(); const up = ev.key === 'ArrowUp'; const d = ui.editDraft;
      if (el.dataset.bind === 'hour') stepHour(d, up ? 1 : -1); else d.minute = (d.minute + (up ? 1 : -1) + 60) % 60;
      render(); return;
    }
    if (ev.key === 'Escape') {
      if (ui.sysdialog) { ui.sysdialog = null; ui._sheetClosed = true; render(); return; }
      if (ui.sheet) { closeSheet(); render(); return; }
      if (ui.webDrawer) { ui.webDrawer = null; ui._sheetClosed = true; render(); return; }
    }
    if (ev.key === 'Tab') { // 시트·대화상자 안에 포커스 가두기
      const layer = document.querySelector('#vw-stage .sysdialog, #vw-stage .sheet, #vw-stage .web-drawer, #vw-stage .ring');
      if (!layer) return;
      const f = Array.from(layer.querySelectorAll('button:not([disabled]), input:not([disabled]), select, [href]')).filter((x) => !x.classList.contains('scrim'));
      if (!f.length) return;
      const first = f[0], last = f[f.length - 1];
      if (ev.shiftKey && document.activeElement === first) { ev.preventDefault(); last.focus(); }
      else if (!ev.shiftKey && document.activeElement === last) { ev.preventDefault(); first.focus(); }
      else if (!layer.contains(document.activeElement) && document.getElementById('vw-stage').contains(document.activeElement)) { ev.preventDefault(); first.focus(); }
    }
  });

  /* ---------- 시계/카운트다운 ---------- */
  setInterval(() => {
    const z = store.zonedNow(s().settings.tz);
    document.querySelectorAll('[data-tick="clock"]').forEach((el) => { el.textContent = String(z.h).padStart(2, '0') + ':' + String(z.mi).padStart(2, '0'); });
    document.querySelectorAll('[data-tick="in"]').forEach((el) => { const a = store.alarm(el.dataset.id); if (a) { const n = store.nextOcc(a); if (n) el.textContent = Mobile.fmtIn(n.minutes); } });
    if (ui.route && ui.route.name === 'ring') {
      const a = ui.route.params.test ? null : store.alarm(ui.route.params.id);
      const start = a ? a.occ.ringStart : ui.route.params.start || (ui.route.params.start = Date.now());
      const left = Math.max(0, 600 - Math.floor((Date.now() - start) / 1000));
      const el = document.querySelector('[data-tick="autoend"]');
      if (el) el.textContent = t('ring.autoEndIn', { m: Math.floor(left / 60), s: String(left % 60).padStart(2, '0') });
    }
    // 스누즈 종료 → 다시 울림(시연)
    if (ui.view === 'mobile' && ui.route && ui.route.name !== 'ring' && !ui.sheet) {
      const due = s().alarms.find((a) => a.occ.state === 'snoozed' && a.occ.snoozeUntil && a.occ.snoozeUntil <= Date.now() && store.armed(a));
      if (due) { startRing(due.id); render(); }
    }
  }, 1000);

  /* ---------- 시작 ---------- */
  function boot() {
    const hash = new URLSearchParams(location.hash.slice(1));
    ['theme', 'lang', 'view'].forEach((k) => { if (hash.get(k)) ui[k] = hash.get(k); });
    if (hash.get('scale')) ui.textScale = +hash.get('scale');
    if (hash.get('rtl')) ui.rtl = hash.get('rtl') === '1';
    if (hash.get('offline')) s().online = hash.get('offline') === '0';
    ui.route = { name: s().onboarded ? 'today' : 'welcome', params: {} };
    const sc = hash.get('screen') && SCREENS.find((x) => x.id === hash.get('screen'));
    if (sc) { sc.run(); if (hash.get('lock')) ui.ringLocked = true; if (hash.get('multi')) ui.ringMulti = true; }
    if (hash.get('offline')) s().online = hash.get('offline') === '0';
    render();
    window.__app = { A, render, ui, store, SCREENS };
  }
  window.addEventListener('hashchange', () => {
    const hash = new URLSearchParams(location.hash.slice(1));
    const sc = hash.get('screen') && SCREENS.find((x) => x.id === hash.get('screen'));
    ['theme', 'lang', 'view'].forEach((k) => { if (hash.get(k)) ui[k] = hash.get(k); });
    if (hash.get('scale')) ui.textScale = +hash.get('scale');
    if (sc) { ui.sheet = null; ui.sysdialog = null; ui.webDrawer = null; ui.editDraft = null; sc.run(); }
    if (hash.get('lock')) ui.ringLocked = true;
    if (hash.get('multi')) ui.ringMulti = true;
    if (hash.get('offline')) s().online = hash.get('offline') === '0';
    render();
  });
  boot();
})();
