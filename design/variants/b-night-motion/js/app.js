/* 시안 B 앱 셸: 뷰어, 라우터, 시트, 울림 시뮬레이션, 포커스 관리.
   모션 버전: 라우팅·그리기·울림 결과에 B.motion(js/motion.js) 훅만 더했다. 기능·정책 분기는 원본과 같다. */
(function () {
  'use strict';
  const B = window.B;
  const h = B.h, icon = B.icon, S = B.S;
  const MO = B.motion;

  B.state = B.load();
  B.stack = [];
  B.draft = null;
  B.sheet = null;
  let toastTimer = null;
  let toastMsg = '';
  let bare = false;

  const SCREENS = [
    ['welcome', '01 첫 시작'], ['today', '02 오늘'], ['edit', '03 알람 편집'], ['ring', '04 울림'],
    ['together', '05 함께'], ['group', '06 그룹 상세'], ['invite', '07 초대 미리보기'], ['join', '08 가입 후 참여 선택'],
    ['history', '09 기록'], ['settings', '10 설정·기기'], ['web', '11 웹 관리']
  ];
  const MOBBIN = {
    hatchList: ['Hatch Sleep — 루틴 섹션 카드·일출 알약', 'https://mobbin.com/screens/291b743a-0fa4-4689-aa21-73ba3e255287'],
    hatchEdit: ['Hatch Sleep — 편집 시트(카드 묶음·요일 원)', 'https://mobbin.com/screens/6a7a3d7c-14fc-44d6-8676-8f7e9c636740'],
    hatchLight: ['Hatch Sleep — 그라데이션 원 선택', 'https://mobbin.com/screens/809b2c58-0ab0-4c69-8448-33a7a697e728'],
    hatchRef: ['Hatch Sleep (지정 참고)', 'https://mobbin.com/screens/fa462e6b-fae9-4698-9f94-0fd77d741c79'],
    pillowSheet: ['Pillow — 보라 그라데이션 편집 시트', 'https://mobbin.com/screens/11069d1e-d5c7-422d-b705-4a01d245cf00'],
    pillowClock: ['Pillow — 침대 옆 시계(남은 시간)', 'https://mobbin.com/screens/7dada5ea-5d2f-49c7-a52b-081a197be339'],
    meplus: ['Me+ — “Ring in 12h 24m” 헤드라인', 'https://mobbin.com/screens/cf524f17-bbf9-4bcf-bb91-7664e91a56a1'],
    meplusCard: ['Me+ (지정 참고)', 'https://mobbin.com/screens/938e0261-4a82-4665-a98f-1edfa8726fed'],
    tide: ['TIDE — 하늘 그라데이션 울림 화면', 'https://mobbin.com/screens/951a907e-fbcd-4ba4-8e7f-c2ccec28ba5f'],
    lumy: ['Lumy — 별 하늘 + “Sunrise in …”', 'https://mobbin.com/screens/e37f48a3-fb38-43c3-86b4-2ba29608408d']
  };
  const NOTES = {
    welcome: { pts: ['무연령 ‘바로 알람 만들기’를 가장 위에, 계정·그룹은 만 16세 확인 뒤 Google 로그인(PRD 4절 첫 시작).', '지평선 위로 뜨는 해 = 브랜드 모티프. 별은 CSS로 그린 장식.'], refs: ['lumy'] },
    today: { pts: ['큰 카운트다운 헤드라인(“7시간 12분 후 울려요”)과 다음 알람·울릴 기기 수.', '알람마다 일출 그라데이션 카드, 어두운 시각 알약. 꺼진 카드는 밤색으로 가라앉음.', '그룹/개인 섹션 카드 분리. 그룹 스위치는 ‘내 참여’(가입 ≠ 울림).', '배지: 참여 안 함·꺼짐·동기화 대기·원격 미확인·다른 시간대·스누즈 중·범위.', '지평선 빛은 다음 알람이 가까울수록 밝아짐(12시간 기준).'], refs: ['hatchList', 'meplus', 'hatchRef'] },
    edit: { pts: ['보라 그라데이션 하단 시트 + 반투명 카드 묶음, 상단 취소/저장 + 하단 큰 저장 알약.', '큰 얇은 숫자 시각, ▲▼ 48dp, 요일 원 7개(aria-pressed).', '그룹 알람: ‘내 설정’ 카드에 참여·해제 범위·스누즈 범위·받기 동의 2종을 분리. 받기 동의가 꺼져 있으면 ‘그룹 전체’ 비활성.', '받기 동의를 켤 때만 위험 설명 시트, 끄면 즉시 철회(이 기기).', 'Member는 그룹 일정 정의를 읽기 전용으로 봄.'], refs: ['pillowSheet', 'hatchEdit', 'hatchLight'] },
    ring: { pts: ['밤하늘 → 지평선 해돋이 → 어두운 땅. 버튼은 어두운 땅 위에 놓아 대비 확보.', '해제(104dp) / 스누즈(76dp) 크기·모양 분리, 버튼 안에 현재 범위 표기.', '항상 ‘이 기기만 해제’ 탈출. 남은 스누즈 점 3개, 10분 자동 종료 카운트다운.', '잠금 화면에서는 이름을 ‘알람’으로만, 그룹·범위는 숨김.', '오프라인·그룹 전달 한계 문구(즉시 반영 보장 없음).'], refs: ['tide', 'pillowClock'] },
    together: { pts: ['그룹 = 별자리. 멤버 수만큼 별을 그린 자체 엠블럼(상태 표시 아님).', '받은 초대는 보라 카드로 위에. 그룹 카드에 다음 참여 알람 알약과 참여 수·응답 공개 상태.', '랭킹·미응답 비난 문구 없음.'], refs: ['meplusCard', 'hatchList'] },
    group: { pts: ['현재 회차: 공개를 켠 멤버만 + “N명 현황 비공개”.', '본인 행동(해제함·스누즈)과 ‘그룹 명령 적용’을 다른 칩으로 구분. 울리는 중은 기기 보고가 있을 때만.', '알람별 내 참여 스위치, 응답 공개 토글(기본 꺼짐, 켤 때 설명 시트).', '원격 해제·스누즈 버튼은 없음 — 그룹 전달은 울림 화면의 범위로만.'], refs: ['hatchList'] },
    invite: { pts: ['그룹 이름·초대자·멤버 수·만료·공유 정보·표시 이름을 가입 전에 설명.', '링크를 연 것만으로는 가입/울림 없음. 로그인 전이면 16+ 확인 → Google(모사).'], refs: ['lumy'] },
    join: { pts: ['가입 직후 모든 그룹 알람 OFF. 원하는 것만 켬(자동 참여 옵션 없음).'], refs: [] },
    history: { pts: ['날짜별 섹션 카드. 해제·스누즈·자동 종료·결과 미확인·그룹 명령 적용·시험 울림을 아이콘·문구로 구분.', '‘그룹 명령 적용’은 “내 응답 아님”을 명시. 출처(이 기기/다른 기기/계정) 표시.'], refs: [] },
    settings: { pts: ['울림 준비 상태 항목별 이유·해결 버튼, 시험 울림 → “실제로 들렸나요?” 확인.', '알람 받을 기기(5대 제한), 웹은 알람 기기가 아님.', '테마(밤/새벽)·24/12시간.'], refs: [] },
    web: { pts: ['같은 밤하늘 토큰의 데스크톱 관리 화면. 상단 고정 배너 “이 브라우저는 알람을 울리지 않아요”.', '일정 표: 서버 계산 다음 울림·Android 적용 상태, 편집 서랍 저장 → 적용 대기 → 적용됨.', '그룹 현황은 조회 전용. 해제·스누즈 UI 없음, 받기 동의 변경은 Android 앱에서만.'], refs: ['hatchList'] }
  };

  const MOTION_NOTES = {
    welcome: ['해가 지평선 아래에서 떠오르고(1.2s 임계 감쇠 스프링) 이후 7초 주기로 숨 쉬듯 움직임.', '별 두 겹이 5.2s·7.4s로 엇갈려 반짝임(보일 때만).'],
    today: ['들어올 때 카운트다운 숫자가 아래에서 차례로 굴러 올라오고 지평선 빛이 떠오름. 분이 바뀌면 바뀐 숫자만 롤링.', '켜기 = 하늘 피부가 아래에서 떠오르며 빛, 끄기 = 아래로 가라앉아 밤색으로. 높이가 바뀌면 아래 카드가 스프링으로 따라옴.', '켜진 카드의 일출 그라데이션은 18초 주기로 은은하게 흐름(보일 때만).', '카드를 누르면 카드가 편집 시트로 커지고 시각 칩이 큰 시각으로 날아감.'],
    edit: ['카드 → 시트 공유 요소 전환(새 알람은 + 버튼에서 커지거나 아래에서 올라옴). 닫으면 원래 카드로 줄어듦.', '▲▼로 바꾼 숫자는 올라가거나 내려오며 바뀜. 세그먼트 선택은 썸이 미끄러지고, 요일·하늘 선택은 살짝 튐.', '저장한 새 알람은 시트가 그 카드 자리로 줄어든 뒤 빛이 한 번 떠오름. 삭제는 카드가 저물고 자리가 접힘.'],
    ring: ['등장: 깊은 밤 → 지평선 해돋이(1.2s), 시각·이름이 차례로 떠오름. 버튼은 처음부터 보이고 누를 수 있음.', '울리는 동안 해가 숨 쉬고 해제 버튼에 후광이 퍼짐(2.6초 주기).', '해제: 해가 솟고 하늘이 아침빛으로 밝아진 뒤 걷히며 빛 한 점이 ‘기록’ 탭으로. 스누즈: 해가 다시 지평선 아래로 지고 스누즈 띠가 내려옴.'],
    together: ['탭 전환은 페이드 스루 + 탭 알약이 미끄러짐. 그룹 카드 → 상세는 오른쪽에서 밀려 들어옴.'],
    group: ['하위 화면 푸시/팝. 응답 공개·참여 스위치 손잡이는 스프링.', '설명 시트는 아래에서 스프링으로 올라오고, 닫히면 가라앉음.'],
    invite: ['초대 미리보기 별 하늘이 반짝임. 16+·계정 선택 시트는 내용만 교체되며 살짝 떠오름.'],
    join: ['참여 스위치를 켜면 카드 하늘이 떠오름.'],
    history: ['해제 직후 이 화면이면 새 기록 줄이 아침빛으로 한 번 밝아짐. 필터를 바꾸면 섹션이 자리를 옮김.'],
    settings: ['시험 울림 → 해제하면 아침빛 뒤로 ‘실제로 들렸나요?’ 시트가 올라옴.'],
    web: ['웹은 짧은 교차 페이드와 편집 서랍(오른쪽에서 스프링)만. 울림 연출 없음.']
  };

  /* ── 라우팅 ── */
  function cur() { return B.state.route || { name: 'today', params: {} }; }
  B.go = function (name, params, opts) {
    opts = opts || {};
    params = params || {};
    const st = B.state;
    if (name === 'edit') {
      if (params.id === 'new' || !params.id) {
        const gid = params.group || null;
        const now = new Date();
        B.draft = B.newAlarm({ _new: true, hour: (now.getHours() + 8) % 24, minute: 0, kind: gid ? 'group' : 'personal', groupId: gid,
          sync: st.loggedIn ? 'synced' : 'local', sky: 'sunrise' });
      } else {
        const al = B.alarmById(params.id);
        if (!al) return;
        B.draft = JSON.parse(JSON.stringify(al));
      }
    }
    const from = MO.domRoute();
    if (!opts.replace && cur().name !== name) { rememberScroll(cur()); B.stack.push(cur()); }
    if (opts.replace && name !== 'edit') B.draft = null;
    st.route = { name, params };
    B.sheet = null;
    /* 상태는 바로 바꾸고, 그리기만 화면 전환(View Transitions)으로 감싼다. */
    MO.navigate(MO.kindFor(from, name, false), { from, to: name, id: name === 'edit' && B.draft ? B.draft.id : null, isNew: name === 'edit' && !!(B.draft && B.draft._new) },
      () => B.render({ focusTitle: true, newRoute: true }));
  };
  B.back = function () {
    const prev = B.stack.pop();
    const from = MO.domRoute();
    const leavingEdit = cur().name === 'edit';
    B.sheet = null;
    if (cur().name === 'edit') B.draft = null;
    B.state.route = prev && prev.name !== 'ring' && prev.name !== 'edit' ? prev : { name: B.state.onboarded ? 'today' : 'welcome', params: {} };
    const to = B.state.route.name;
    /* 편집에서 돌아올 때: 원래 스크롤 위치와 연 카드로 포커스를 되돌린다(공유 요소 전환이 같은 카드로 돌아가게). */
    const ro = leavingEdit && MO.editId
      ? { newRoute: true, focusKey: 'card-' + MO.editId, titleFallback: true, restoreTop: scrollMemo.get(B.state.route) }
      : { focusTitle: true, newRoute: true };
    MO.navigate(MO.kindFor(from, to, true), { from, to, id: leavingEdit ? MO.editId : null }, () => B.render(ro));
  };
  const scrollMemo = new WeakMap();
  function rememberScroll(route) {
    const sc = viewer.querySelector('.phone-screen > .scroll');
    if (sc && route) scrollMemo.set(route, sc.scrollTop);
  }

  /* ── 알람 동작 ── */
  B.toggleAlarm = function (id) {
    const al = B.alarmById(id);
    if (!al) return;
    if (al.kind === 'group') {
      al.joined = !al.joined;
      B.toast(al.joined ? '참여했어요 · 해제·스누즈 범위는 ' + (al.dismissScope === 'group' ? '설정대로' : '기본 ‘내 기기만’') + '이에요'
        : '참여를 껐어요 · 이 기기 예약을 바로 취소했어요');
    } else {
      al.enabled = !al.enabled;
      const nx = al.enabled && B.nextOccurrence(al);
      B.toast(al.enabled ? '켰어요 · ' + (nx ? B.countdown(nx - new Date()) + ' 후 울려요' : '') : '껐어요 · 앞으로의 울림을 멈춰요');
    }
    B.save(); B.render();
  };
  B.cancelEdit = function () { B.draft = null; B.back(); };
  B.saveEdit = function () {
    const st = B.state, d = B.draft;
    if (!d) return;
    const isNew = !!d._new;
    delete d._new;
    d.name = (d.name || '').trim().slice(0, 40);
    if (isNew) {
      if (d.kind === 'group') { d.sync = st.online ? 'synced' : 'pending'; d.revision = 1; }
      else { d.enabled = true; d.sync = st.loggedIn ? (st.online ? 'synced' : 'pending') : 'local'; }
      st.alarms.push(d);
    } else {
      const i = st.alarms.findIndex(a => a.id === d.id);
      const old = st.alarms[i];
      const defChanged = ['name', 'hour', 'minute', 'tz'].some(k => old[k] !== d[k]) || old.days.join() !== d.days.join();
      if (defChanged) {
        if (d.kind === 'group' && !st.online) d.sync = 'pending';
        else if (d.kind === 'personal' && st.loggedIn && !st.online) d.sync = 'pending';
        else d.revision = (d.revision || 1) + 1;
      }
      st.alarms[i] = d;
    }
    const nx = B.isActive(d) && B.nextOccurrence(d);
    if (isNew) MO.pendingAdd = d.id;
    B.draft = null;
    B.toast('저장했어요 · ' + (nx ? B.countdown(nx - new Date()) + ' 후 울려요' : d.kind === 'group' ? '참여는 꺼져 있어요' : '꺼져 있어요') +
      (d.sync === 'pending' && d.kind === 'group' ? ' · 공유는 연결 후' : ''));
    B.save();
    B.back();
  };
  B.deleteAlarm = function (id) {
    const gone = B.alarmById(id);
    if (gone) MO.pendingDelete = JSON.parse(JSON.stringify(gone));
    B.state.alarms = B.state.alarms.filter(a => a.id !== id);
    B.draft = null;
    B.toast('삭제했어요 · 앞으로의 회차만 취소돼요');
    B.save(); B.back();
  };
  B.revokeConsent = function (type) {
    const key = type === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
    const scope = type === 'dismiss' ? 'dismissScope' : 'snoozeScope';
    const targets = [B.draft, B.draft && B.alarmById(B.draft.id)].filter(Boolean);
    targets.forEach(t => { t[key] = false; t[scope] = 'self'; });
    B.toast('받기 동의를 껐어요 · 이 기기에서 바로 차단했어요');
    B.save(); B.render();
  };
  B.setShare = function (gid, on) {
    const g = B.state.groups.find(x => x.id === gid);
    if (!g) return;
    g.shareResponse = on;
    const me = g.members.find(m => m.me);
    if (me) me.share = on;
    B.toast(on ? '내 응답을 이 그룹에 공개해요' : '공개를 껐어요 · 지난 기록도 그룹에서 숨겨요');
    B.save(); B.render();
  };
  B.fixReady = function (k) {
    B.state.readiness[k] = 'ok';
    B.toast('시스템 설정을 열었어요(모사) · 허용됨으로 표시');
    B.save(); B.render();
  };
  B.toggleDevice = function (id) {
    const st = B.state;
    const dv = st.devices.find(x => x.id === id);
    if (!dv) return;
    if (!dv.receive && st.devices.filter(x => x.kind === 'android' && x.receive).length >= 5) {
      B.toast('알람 받을 기기는 5대까지예요 · 다른 기기를 먼저 끄세요');
      return;
    }
    dv.receive = !dv.receive;
    B.toast(dv.receive ? dv.name + '에서도 알람을 받아요' : dv.name + ' 수신을 껐어요 · 그 기기 예약을 취소해요');
    B.save(); B.render();
  };
  B.setTheme = function (v) {
    B.state.theme = v;
    B.save();
    MO.navigate(MO.domRoute() ? 'theme' : 'none', { to: MO.domRoute() }, () => B.render());
  };
  B.setOnline = function (on) {
    const st = B.state;
    st.online = on;
    if (on) {
      const pend = st.alarms.filter(a => a.pendingFanout);
      pend.forEach(a => { const g = B.groupOf(a); const kind = a.pendingFanout; delete a.pendingFanout; if (g) deliver(a, g, kind); });
      st.alarms.forEach(a => { if (a.sync === 'pending') { a.sync = 'synced'; a.revision = (a.revision || 1) + 1; } });
      B.toast(pend.length ? '연결됐어요 · 대기 중인 그룹 전달을 보냈어요' : '연결됐어요 · 대기 중인 변경을 보냈어요');
    } else {
      B.toast('오프라인 · 이 기기 알람은 그대로 울려요');
    }
    B.save(); B.render();
  };

  /* ── 울림 시뮬레이션 ── */
  B.ring = function (alarmId) {
    const st = B.state;
    let id = alarmId;
    if (!id) {
      const up = B.upcoming();
      id = up.length ? up[0].a.id : (st.alarms[0] && st.alarms[0].id);
    }
    if (!id) { B.toast('울릴 알람이 없어요 · 먼저 알람을 만들어 주세요'); return; }
    const al = B.alarmById(id);
    al.occ.state = 'ringing';
    st.ringing = { alarmId: id, start: Date.now(), test: false };
    const g = B.groupOf(al);
    if (g && (!g.round || g.round.alarmId !== id)) g.round = { alarmId: id, updated: Date.now(), resp: {} };
    if (cur().name === 'ring') { B.render({ focusTitle: true }); return; }
    B.go('ring');
  };
  B.testRing = function () {
    B.toast('3초 뒤 시험 울림이 시작돼요');
    setTimeout(() => {
      const st = B.state;
      st.ringing = { test: true, start: Date.now(), testAlarm: B.newAlarm({ id: 'test', name: '시험 울림', occ: { state: 'ringing', snoozeCount: 0, until: null } }) };
      B.go('ring');
    }, 3000);
  };
  function nowHM() { return B.fmtClock(new Date()); }
  function hist(e) { B.state.history.push(Object.assign({ id: B.uid(), ts: Date.now(), source: '이 기기' }, e)); }
  B.act = function (type, scope) {
    const st = B.state;
    const r = st.ringing;
    if (!r) return;
    MO.ringExit = r.test ? 'test' : type === 'dismiss' ? 'dismiss' : 'snooze';
    if (r.test) {
      st.ringing = null;
      B.back();
      B.openSheet('heard', {});
      return;
    }
    const al = B.alarmById(r.alarmId);
    if (!al) { st.ringing = null; B.back(); return; }
    const g = B.groupOf(al);
    const base = { alarmId: al.id, name: al.name || '알람', group: g ? g.name : null };
    const round = g && g.round && g.round.alarmId === al.id ? g.round : null;
    if (type === 'dismiss') {
      hist(Object.assign({ result: 'dismiss', scope }, base));
      al.occ = { state: 'idle', snoozeCount: 0, until: null };
      if (round && g.shareResponse) { round.resp.me = { type: 'dismiss', at: nowHM() }; round.updated = Date.now(); }
      if (scope === 'group' && g) fanout(al, g, 'dismiss');
      else B.toast(scope === 'device' ? '이 기기에서만 해제했어요' : '해제했어요 · 내 기기만');
    } else {
      const n = (al.occ.snoozeCount || 0) + 1;
      al.occ = { state: 'snoozed', snoozeCount: n, until: Date.now() + al.snoozeMin * 60000 };
      hist(Object.assign({ result: 'snooze', n, min: al.snoozeMin, scope }, base));
      if (round && g.shareResponse) { round.resp.me = { type: 'snooze', n, at: nowHM() }; round.updated = Date.now(); }
      if (scope === 'group' && g) fanout(al, g, 'snooze');
      else B.toast(al.snoozeMin + '분 뒤 다시 울려요 · 남은 스누즈 ' + (3 - n) + '회');
    }
    st.ringing = null;
    B.save();
    B.back();
  };
  function fanout(al, g, kind) {
    if (!B.state.online) {
      al.pendingFanout = kind;
      B.toast('이 기기는 멈췄어요 · 그룹 전달은 연결되면 시도해요');
      return;
    }
    deliver(al, g, kind);
  }
  function deliver(al, g, kind) {
    if (!g.round || g.round.alarmId !== al.id) g.round = { alarmId: al.id, updated: Date.now(), resp: {} };
    const round = g.round;
    const meName = (g.members.find(m => m.me) || {}).name || '나';
    const targets = g.members.filter(m => {
      if (m.me) return false;
      const cur = round.resp[m.id] || {};
      if (kind === 'dismiss') return m.recvDismiss && ['dismiss', 'missed', 'applied'].indexOf(cur.type) < 0;
      return m.recvSnooze && cur.type === 'ringing' && (m.remoteSnoozed || 0) < 2; /* 현재 RINGING만·원격 최대 2회 */
    });
    targets.forEach(m => { round.resp[m.id] = { type: 'pending' }; });
    /* 발신자에게도 비공개 멤버의 수신 여부·인원을 알려주지 않는다. */
    B.toast(kind === 'dismiss' ? '그룹 전체로 해제를 보냈어요 · 받기 동의를 켠 참여 멤버에게만 적용돼요' : '그룹 전체로 스누즈를 보냈어요 · 지금 울리는 동의 멤버에게만 적용돼요');
    setTimeout(() => {
      targets.forEach(m => {
        round.resp[m.id] = { type: kind === 'dismiss' ? 'applied' : 'appliedSnooze', by: meName, at: nowHM() };
        if (kind === 'snooze') m.remoteSnoozed = (m.remoteSnoozed || 0) + 1;
      });
      round.updated = Date.now();
      B.save(); B.render();
    }, 1500);
  }

  /* ── 로그인·그룹 ── */
  function login(migrate) {
    const st = B.state;
    st.loggedIn = true; st.age16 = true; st.onboarded = true;
    st.user = { name: '하늘', email: 'ha•••@gmail.com' };
    if (st.accountCache) {
      st.alarms = st.alarms.concat(st.accountCache.alarms.filter(a => !B.alarmById(a.id)));
      st.groups = st.accountCache.groups;
      st.accountCache = null;
    }
    const local = st.alarms.filter(a => a.sync === 'local');
    if (migrate) local.forEach(a => { a.sync = 'synced'; });
    B.toast('로그인했어요' + (migrate && local.length ? ' · 이 기기 알람 ' + local.length + '개를 계정으로 옮겼어요' : ''));
    B.save();
  }
  B.joinInvite = function (invId) {
    const st = B.state;
    const inv = st.invites.find(x => x.id === invId);
    if (!inv) return;
    const display = ((B.inviteName != null ? B.inviteName : st.user.name) || st.user.name).trim().slice(0, 20) || st.user.name;
    const others = ['지호', '유나', '태민', '소율', '도현', '예린'].slice(0, Math.max(0, inv.memberCount - 1));
    const g = {
      id: inv.groupId, name: inv.name, role: 'member', shareResponse: false, admin: inv.inviter,
      members: [{ id: 'me', name: display, ini: display.slice(0, 1), me: true, role: 'member', share: false },
        { id: 'o0', name: inv.inviter, ini: inv.inviter.slice(0, 1), role: 'owner', share: true, recvDismiss: true }]
        .concat(others.map((n, i) => ({ id: 'o' + (i + 1), name: n, ini: n.slice(0, 1), role: 'member', share: false }))),
      round: null
    };
    st.groups.push(g);
    inv.alarms.forEach(a => st.alarms.push(B.newAlarm({ id: 'a-' + B.uid(), name: a.name, hour: a.hour, minute: a.minute, days: a.days.slice(),
      kind: 'group', groupId: g.id, joined: false, sky: a.sky })));
    st.invites = st.invites.filter(x => x.id !== invId);
    B.inviteName = null;
    B.toast('‘' + g.name + '’에 가입했어요 · 알람은 모두 꺼져 있어요');
    B.save();
    B.go('join', { id: g.id }, { replace: true });
  };

  /* ── 시트 ── */
  B.openSheet = function (type, params) {
    const ae = document.activeElement;
    B.sheet = { type, params: params || {}, opener: ae && ae.dataset ? ae.dataset.k : null, fresh: true, ok: false, migrate: false };
    B.render();
  };
  B.closeSheet = function () {
    const op = B.sheet && B.sheet.opener;
    B.sheet = null;
    B.render({ focusKey: op });
  };
  function sheetFrame(title, sub, ...kids) {
    return h('div', { class: 'msheet sheet-scope', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'ms-title', 'aria-describedby': sub ? 'ms-sub' : null },
      h('div', { class: 'grabber', 'aria-hidden': 'true' }),
      h('h2', { class: 'ms-title', id: 'ms-title' }, title),
      sub ? h('p', { class: 'ms-sub', id: 'ms-sub' }, sub) : null,
      kids);
  }
  function checkRow(label, on, onToggle, k) {
    return h('button', { type: 'button', class: 'check-row' + (on ? ' on' : ''), role: 'checkbox', 'aria-checked': String(on), 'data-k': k, on: { click: onToggle } },
      h('span', { class: 'cbox', 'aria-hidden': 'true' }, on ? icon('check', 18) : null), h('span', null, label));
  }
  const SHEETS = {
    age: (p) => sheetFrame('만 16세 이상인가요?', '계정과 그룹 기능은 만 16세 이상만 쓸 수 있어요. 생년월일·신분증은 받지 않고, Google 연령 추정도 하지 않아요.',
      S.note('info', 'phone', '아니어도 이 기기의 알람은 그대로 쓸 수 있어요.'),
      h('div', { class: 'ms-actions' },
        S.primary('네, 만 16세 이상이에요', () => { B.sheet = { type: 'google', params: p, fresh: true, migrate: false }; B.render(); }, 'age-yes'),
        S.secondary('아니요', () => { B.sheet = null; if (!B.state.onboarded) { B.state.onboarded = true; B.go('today', {}, { replace: true }); } else B.render(); B.toast('로컬 알람은 계속 쓸 수 있어요'); }, 'age-no'))),
    google: (p) => {
      const local = B.state.alarms.filter(a => a.sync === 'local').length;
      return sheetFrame('계정 선택', 'Google 로그인 모사예요. 실제 앱은 Google 공식 버튼과 Android 계정 선택기를 써요.',
        h('button', { type: 'button', class: 'acct-pick', 'data-k': 'g-acct', on: { click: () => {
          const mig = B.sheet.migrate; B.sheet = null; login(mig);
          if (p.then === 'invite') B.go('invite', { id: p.inviteId }, { replace: true });
          else if (cur().name === 'welcome' || p.then === 'today') B.go('today', {}, { replace: true });
          else B.render();
        } } },
        h('span', { class: 'avatar me', 'aria-hidden': 'true' }, '하'), h('span', { class: 'rr-text' }, h('span', { class: 'e-strong' }, '하늘'), h('span', { class: 'e-help' }, 'ha•••@gmail.com')), icon('chevR', 20)),
        local ? checkRow('이 기기 알람 ' + local + '개를 내 계정으로 옮기기 (안 옮기면 이 기기에만 남아요)', B.sheet.migrate, () => { B.sheet.migrate = !B.sheet.migrate; B.render(); }, 'g-migrate') : null,
        h('div', { class: 'ms-actions' }, S.secondary('취소', () => B.closeSheet(), 'g-cancel')));
    },
    consent: (p) => {
      const dis = p.type === 'dismiss';
      return sheetFrame(dis ? '다른 멤버의 해제를 받을까요?' : '다른 멤버의 스누즈를 받을까요?', null,
        h('ul', { class: 'bullets risk' },
          h('li', null, icon('users', 18), dis ? '이 알람에 참여한 다른 멤버가 ‘그룹 전체 해제’를 하면 내 알람도 멈춰요.' : '다른 멤버가 ‘그룹 전체 스누즈’를 하면 내 알람이 미뤄져요. 지금 울리는 중일 때만, 회차당 최대 2번이에요.'),
          h('li', null, icon('alert', 18), dis ? '내가 아직 깨지 않았어도 멈출 수 있어요. 늦잠 위험이 있어요.' : '내가 직접 할 스누즈 1번은 항상 남겨둬요. 같은 사람의 요청은 60초에 한 번만 받아요.'),
          h('li', null, icon('shield', 18), '언제든 끌 수 있어요. 끄면 이 기기에서 바로 차단돼요. 다만 꺼진 사실이 닿기 전의 오프라인 기기에는 이미 받은 명령이 적용될 수 있어요.'),
          h('li', null, icon('check', 18), dis ? '이 동의를 켜야 나도 ‘그룹 전체 해제’를 쓸 수 있어요. 스누즈 동의와는 별개예요.' : '이 동의를 켜야 나도 ‘그룹 전체 스누즈’를 쓸 수 있어요. 해제 동의와는 별개예요.')),
        checkRow('위험을 이해했어요', B.sheet.ok, () => { B.sheet.ok = !B.sheet.ok; B.render({ focusKey: 'cs-ok' }); }, 'cs-ok'),
        h('div', { class: 'ms-actions' },
          S.primary('받기 허용', () => {
            const key = dis ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
            if (B.draft) B.draft[key] = true;
            B.sheet = null;
            B.toast('허용했어요 · 저장하면 새 동의로 적용돼요');
            B.render({ focusKey: 'c-' + p.type });
          }, 'cs-allow', { disabled: !B.sheet.ok }),
          S.secondary('취소', () => B.closeSheet(), 'cs-cancel')));
    },
    share: (p) => {
      const g = B.state.groups.find(x => x.id === p.groupId);
      return sheetFrame('내 응답을 ‘' + (g ? g.name : '') + '’에 공개할까요?', null,
        h('ul', { class: 'bullets' },
          h('li', null, icon('check', 18), '공개되는 것: 이 그룹 알람에서 내가 해제·스누즈한 시각, 그룹 명령이 적용됐는지.'),
          h('li', null, icon('eyeOff', 18), '공개되지 않는 것: 수면 상태, 위치, 다른 그룹·개인 알람.'),
          h('li', null, icon('shield', 18), '받기 동의(다른 멤버의 해제·스누즈)와는 별개예요. 끄면 지난 기록도 그룹 화면에서 숨겨요.')),
        h('div', { class: 'ms-actions' },
          S.primary('공개하기', () => { B.sheet = null; B.setShare(p.groupId, true); }, 'sh-yes'),
          S.secondary('취소', () => B.closeSheet(), 'sh-no')));
    },
    inviteLink: (p) => {
      const g = B.state.groups.find(x => x.id === p.groupId);
      const code = B.sheet.code || (B.sheet.code = Math.random().toString(36).slice(2, 6).toUpperCase());
      return sheetFrame('‘' + (g ? g.name : '') + '’ 초대 링크', '링크를 받은 사람은 미리보기를 보고 직접 가입해요. 가입해도 알람은 꺼진 상태로 시작해요.',
        h('div', { class: 'link-box' }, icon('link', 20), h('span', { class: 'link-text' }, 'letsalarm.example/i/' + code)),
        h('p', { class: 'e-help' }, '7일 뒤 만료 · 그룹 멤버는 최대 20명'),
        h('div', { class: 'ms-actions' },
          S.primary('링크 복사', () => {
            const t = 'https://letsalarm.example/i/' + code;
            try { navigator.clipboard && navigator.clipboard.writeText(t).catch(() => {}); } catch (e) { /* file:// */ }
            B.closeSheet(); B.toast('링크를 복사했어요');
          }, 'il-copy', { ic: 'link' }),
          S.secondary('새 링크 만들기 (이전 링크 회수)', () => { B.sheet.code = null; B.render(); B.toast('이전 링크는 더 이상 쓸 수 없어요'); }, 'il-new')));
    },
    heard: () => sheetFrame('실제로 들렸나요?', '예약이 된 것만으로는 성공이라고 하지 않아요. 직접 확인한 결과를 기록해요.',
      h('div', { class: 'ms-actions' },
        S.primary('네, 들렸어요', () => { hist({ alarmId: 'test', name: '시험 울림', result: 'testOk' }); B.save(); B.closeSheet(); B.toast('기록했어요 · 울림 준비 완료'); }, 'hd-yes'),
        S.secondary('아니요, 안 들렸어요', () => { hist({ alarmId: 'test', name: '시험 울림', result: 'testFail' }); B.state.readiness.volume = 'check'; B.save(); B.closeSheet(); B.toast('음량·방해 금지 설정을 확인해 주세요'); }, 'hd-no'))),
    leave: (p) => {
      const g = B.state.groups.find(x => x.id === p.groupId);
      return sheetFrame('‘' + (g ? g.name : '') + '’에서 나갈까요?', '이 그룹 알람의 예약이 이 기기에서 바로 취소돼요. 그룹 일정은 다른 멤버에게 그대로 남아요.',
        h('div', { class: 'ms-actions' },
          S.primary('나가기', () => {
            const st = B.state;
            st.groups = st.groups.filter(x => x.id !== p.groupId);
            st.alarms = st.alarms.filter(a => a.groupId !== p.groupId);
            B.sheet = null; B.save();
            B.toast('그룹에서 나갔어요 · 예약을 취소했어요');
            B.stack = B.stack.filter(r => !(r.name === 'group' && r.params.id === p.groupId));
            B.go('together', {}, { replace: true });
          }, 'lv-yes', { cls: 'danger' }),
          S.secondary('취소', () => B.closeSheet(), 'lv-no')));
    },
    logout: () => {
      const st = B.state;
      const acct = st.alarms.filter(a => a.sync !== 'local');
      return sheetFrame('로그아웃할까요?', '계정에 저장된 알람 ' + acct.length + '개의 예약이 이 기기에서 지워져요. 다시 로그인하면 돌아와요. 이 기기에만 저장한 알람은 남아요.',
        h('div', { class: 'ms-actions' },
          S.primary('로그아웃', () => {
            st.accountCache = { alarms: acct, groups: st.groups };
            st.alarms = st.alarms.filter(a => a.sync === 'local');
            st.groups = []; st.loggedIn = false; st.user = null;
            B.sheet = null; B.save(); B.toast('로그아웃했어요 · 계정 알람 예약을 지웠어요'); B.render();
          }, 'lo-yes', { cls: 'danger' }),
          S.secondary('취소', () => B.closeSheet(), 'lo-no')));
    },
    newGroup: () => sheetFrame('새 그룹 만들기', '그룹을 만들면 내가 소유자가 돼요. 멤버는 초대 링크로 직접 가입해요.',
      h('label', { class: 'e-label', for: 'ng-name' }, '그룹 이름'),
      h('input', { id: 'ng-name', class: 'e-input', type: 'text', maxlength: '30', placeholder: '예: 우리 집', 'data-k': 'ng-name', autocomplete: 'off',
        value: B.sheet.name || '', on: { input: (e) => { B.sheet.name = e.target.value; } } }),
      h('div', { class: 'ms-actions' },
        S.primary('만들기', () => {
          const st = B.state;
          const name = (B.sheet.name || '').trim().slice(0, 30);
          if (!name) { B.toast('그룹 이름을 입력해 주세요'); return; }
          const g = { id: 'g-' + B.uid(), name, role: 'owner', shareResponse: false, admin: st.user.name,
            members: [{ id: 'me', name: st.user.name, ini: st.user.name.slice(0, 1), me: true, role: 'owner', share: false }], round: null };
          st.groups.push(g); B.sheet = null; B.save();
          B.toast('그룹을 만들었어요 · 초대 링크로 멤버를 불러요');
          B.go('group', { id: g.id });
        }, 'ng-ok'),
        S.secondary('취소', () => B.closeSheet(), 'ng-no')))
  };

  /* ── 토스트 ── */
  let toastSerial = 0, toastAt = 0;
  B.toast = function (msg) {
    toastMsg = msg;
    toastSerial++;
    toastAt = performance.now();
    paintToast();
    clearTimeout(toastTimer);
    const serial = toastSerial;
    toastTimer = setTimeout(() => {
      const el = document.querySelector('.toast-layer .toast');
      (el ? MO.toastOut(el) : Promise.resolve()).then(() => { if (serial === toastSerial) { toastMsg = ''; paintToast(); } });
    }, 3600);
  };
  function paintToast() {
    document.querySelectorAll('.toast-layer').forEach(l => {
      l.textContent = '';
      if (toastMsg) {
        const t = h('div', { class: 'toast' }, toastMsg);
        l.appendChild(t);
        /* 새 메시지는 떠오른다. 그 사이 화면을 다시 그려도 같은 진행 시점에서 이어진다. */
        const age = performance.now() - toastAt;
        if (age < 600) { const a = MO.toastIn(t); if (a) a.currentTime = age; }
      }
    });
  }

  /* ── 렌더 ── */
  const viewer = document.getElementById('viewer');
  B.render = function (opts) {
    opts = opts || {};
    const st = B.state;
    const before = MO.capture(viewer);
    document.documentElement.setAttribute('data-theme', st.theme || 'dark');
    const ae = document.activeElement;
    const focusKey = opts.focusKey || (ae && ae.dataset && ae.dataset.k) || null;
    const oldScroll = viewer.querySelector('.scroll');
    const scrollTop = oldScroll ? oldScroll.scrollTop : 0;
    const oldRoute = viewer.getAttribute('data-route');
    const r = cur();
    const routeKey = r.name + ':' + (r.params.id || '');

    viewer.textContent = '';
    viewer.className = bare ? 'bare' : '';
    document.documentElement.classList.toggle('bare-view', bare); /* 전환 그룹 모서리(프레임 없음 = 0) */
    if (!bare) viewer.appendChild(toolbar());
    const stage = h('main', { class: 'vstage' });
    const isWeb = r.name === 'web';
    stage.appendChild(h('div', { class: 'stage' + (isWeb ? ' web' : '') }, isWeb ? B.webFrame() : phone(r)));
    if (!bare) stage.appendChild(notes(r.name));
    viewer.appendChild(stage);
    viewer.setAttribute('data-route', routeKey);

    const sc = viewer.querySelector('.scroll');
    if (sc && oldRoute === routeKey && !opts.newRoute) sc.scrollTop = scrollTop;
    else if (sc && opts.restoreTop != null) sc.scrollTop = opts.restoreTop;
    paintToast();

    /* 포커스 */
    let target = null;
    const sheetEl = viewer.querySelector('.msheet');
    if (sheetEl && B.sheet && B.sheet.fresh) {
      B.sheet.fresh = false;
      target = sheetEl.querySelector('button:not([disabled]), input, select');
    } else if (opts.focusTitle) {
      target = viewer.querySelector('.stage h1[tabindex="-1"]');
    }
    if (!target && focusKey) target = viewer.querySelector('[data-k="' + (window.CSS && CSS.escape ? CSS.escape(focusKey) : focusKey) + '"]');
    if (!target && opts.titleFallback) target = viewer.querySelector('.stage h1[tabindex="-1"]');
    if (target) try { target.focus({ preventScroll: !opts.focusTitle }); } catch (e) { target.focus(); }
    MO.after(before, viewer);
  };

  function statusBar(light) {
    const st = B.state;
    return h('div', { class: 'status-bar' + (light ? ' on-dark' : ''), 'aria-hidden': 'true' },
      h('span', { class: 'sb-time', 'data-live': 'clock' }, B.fmtClock(new Date())),
      h('span', { class: 'sb-icons' }, st.online ? icon('globe', 16) : icon('wifiOff', 16), h('span', { class: 'sb-batt' })));
  }
  function tabbar(active) {
    const tabs = [['today', '오늘', 'moon'], ['together', '함께', 'users'], ['history', '기록', 'history']];
    return h('nav', { class: 'tabbar', 'aria-label': '주 메뉴' }, tabs.map(([k, l, ic]) =>
      h('button', { type: 'button', class: 'tab' + (active === k ? ' on' : ''), 'aria-current': active === k ? 'page' : null, 'data-k': 'tab-' + k,
        on: { click: () => { B.stack = []; B.go(k, {}, { replace: true }); } } },
      h('span', { class: 'tab-ic' }, active === k ? h('span', { class: 'tab-pill', 'aria-hidden': 'true' }) : null, icon(ic, 24)), h('span', { class: 'tab-l' }, l))));
  }
  function phone(r) {
    const fn = S[r.name] || S.today;
    const scr = fn(r.params || {});
    const kids = [];
    const inert = !!(B.sheet && SHEETS[B.sheet.type]);
    kids.push(statusBar(scr.full || scr.sheet || scr.darkTop || (B.state.theme !== 'light')));
    kids.push(h('div', { class: 'scroll' + (scr.nav ? ' has-nav' : ''), inert }, scr.body));
    if (scr.nav) { const tb = tabbar(scr.nav); if (inert) tb.setAttribute('inert', ''); kids.push(tb); }
    kids.push(h('div', { class: 'gesture', 'aria-hidden': 'true' }));
    if (B.sheet && SHEETS[B.sheet.type]) {
      kids.push(h('div', { class: 'sheet-layer', 'data-type': B.sheet.type },
        h('div', { class: 'scrim', 'aria-hidden': 'true', on: { click: () => B.closeSheet() } }),
        SHEETS[B.sheet.type](B.sheet.params)));
    }
    kids.push(h('div', { class: 'toast-layer', role: 'status', 'aria-live': 'polite' }));
    return h('div', { class: 'phone' }, h('div', { class: 'phone-screen ' + scr.cls }, kids));
  }

  /* 뷰어·해시에서 화면으로 바로 이동: 탭 화면은 스택 없이, 나머지는 '오늘' 위에 쌓는다. */
  function jump(name, id) {
    const st = B.state;
    B.sheet = null;
    B.draft = null;
    B.stack = [];
    if (name !== 'ring') st.ringing = null;
    st.route = { name: 'today', params: {} };
    if (name === 'ring') { B.ring(id); return; }
    if (['today', 'together', 'history', 'welcome', 'web'].indexOf(name) >= 0) { B.go(name, {}, { replace: true }); return; }
    if (name === 'group' || name === 'join') {
      const g = (id && st.groups.find(x => x.id === id)) || (name === 'join' ? st.groups[st.groups.length - 1] : st.groups[0]);
      if (!g) { B.go('together', {}, { replace: true }); return; }
      B.go(name, { id: g.id }); return;
    }
    if (name === 'invite') { B.go('invite', { id: id || (st.invites[0] ? st.invites[0].id : null) }); return; }
    if (name === 'edit') { const al = (id && B.alarmById(id)) || st.alarms.find(a => a.kind === 'group') || st.alarms[0]; B.go('edit', { id: al ? al.id : 'new' }); return; }
    B.go(name, {});
  }
  B.jump = jump;

  function toolbar() {
    const st = B.state;
    const r = cur();
    const tbtn = (label, pressed, onClick, k, ic) => h('button', { type: 'button', class: 'vbtn' + (pressed ? ' on' : ''), 'aria-pressed': pressed == null ? null : String(!!pressed), 'data-k': k, on: { click: onClick } }, ic ? icon(ic, 18) : null, label);
    const sel = h('select', { class: 'vselect', 'aria-label': '화면 이동', 'data-k': 'v-screen', on: { change: (e) => jump(e.target.value) } },
      SCREENS.map(([v, l]) => h('option', { value: v, selected: r.name === v }, l)));
    return h('header', { class: 'vbar dark-scope' },
      h('div', { class: 'vbrand' }, B.logo(30), h('div', null, h('p', { class: 'vb-title' }, 'Let’s alarm · 시안 B 모션'), h('p', { class: 'vb-sub' }, 'Night sky cards · 밤에서 아침으로'))),
      h('div', { class: 'vctrls', role: 'toolbar', 'aria-label': '시안 제어' },
        sel,
        tbtn(st.theme === 'light' ? '새벽(라이트)' : '밤(다크)', null, () => B.setTheme(st.theme === 'light' ? 'dark' : 'light'), 'v-theme', st.theme === 'light' ? 'sun' : 'moon'),
        tbtn('오프라인', !st.online, () => B.setOnline(!st.online), 'v-offline', 'wifiOff'),
        tbtn('잠금 화면', st.locked, () => { st.locked = !st.locked; B.save(); B.render(); }, 'v-lock', 'lock'),
        tbtn(MO.system() ? '모션 줄이기 (시스템)' : '모션 줄이기', MO.reduced(), () => {
          if (MO.system()) { B.toast('시스템 ‘동작 줄이기’가 켜져 있어요 · 짧은 페이드만 보여요'); return; }
          MO.setReduced(!MO.forced()); B.render(); B.toast(MO.reduced() ? '모션 줄이기 · 이동·반복 없이 짧은 페이드만' : '모션을 다시 켰어요');
        }, 'v-motion'),
        tbtn('울림 시뮬레이션', null, () => { if (r.name === 'web') { B.toast('웹은 알람을 울리지 않아요'); B.state.route = { name: 'today', params: {} }; } B.ring(); }, 'v-ring', 'bell'),
        tbtn('데모 데이터', null, () => { B.state = B.seedDemo(); B.state.theme = st.theme; B.stack = []; B.draft = null; B.save(); jump('today'); }, 'v-demo'),
        tbtn('첫 실행부터', null, () => { B.state = B.seedFirst(); B.state.theme = st.theme; B.stack = []; B.draft = null; B.save(); B.go('welcome', {}, { replace: true }); }, 'v-first')));
  }
  function notes(name) {
    const n = NOTES[name] || NOTES.today;
    return h('aside', { class: 'vnotes dark-scope', 'aria-label': '디자인 노트' },
      h('h2', { class: 'vn-title' }, (SCREENS.find(s => s[0] === name) || ['', ''])[1] || '화면'),
      h('ul', { class: 'vn-list' }, n.pts.map(p => h('li', null, p))),
      MOTION_NOTES[name] ? h('p', { class: 'vn-sub' }, '이 화면의 모션') : null,
      MOTION_NOTES[name] ? h('ul', { class: 'vn-list' }, MOTION_NOTES[name].map(p => h('li', null, p))) : null,
      n.refs.length ? h('p', { class: 'vn-sub' }, '참고한 Mobbin 화면(패턴만 차용)') : null,
      n.refs.length ? h('ul', { class: 'vn-refs' }, n.refs.map(k => h('li', null, h('a', { href: MOBBIN[k][1], target: '_blank', rel: 'noopener noreferrer' }, MOBBIN[k][0])))) : null,
      h('p', { class: 'vn-foot' }, '기능·정책은 기존 시안(design/index.html)·시안 B와 같고 시각 언어와 모션만 다르다. 시간 계산은 시연용(DST 없음). 모션 수치는 README ‘모션 스펙’.'));
  }

  /* ── 키보드: 시트 포커스 가두기·Esc ── */
  document.addEventListener('keydown', (e) => {
    const sheetEl = document.querySelector('.sheet-layer:not(.fx-ghost) .msheet, .w-drawer-layer:not(.fx-ghost) .msheet');
    if (sheetEl) {
      if (e.key === 'Escape') {
        e.preventDefault();
        if (sheetEl.classList.contains('wdrawer')) { const id = B.webEdit && B.webEdit.id; B.webEdit = null; B.render({ focusKey: 'wed-' + id }); }
        else B.closeSheet();
        return;
      }
      if (e.key === 'Tab') {
        const f = Array.from(sheetEl.querySelectorAll('button:not([disabled]), input, select, a[href]'));
        if (!f.length) return;
        const first = f[0], last = f[f.length - 1];
        if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
        else if (!sheetEl.contains(document.activeElement)) { e.preventDefault(); first.focus(); }
      }
      return;
    }
    if (e.key === 'Escape' && cur().name === 'edit') { e.preventDefault(); B.cancelEdit(); }
  });

  /* ── 1초 틱: 카운트다운·자동 종료·스누즈 만료 ── */
  setInterval(() => {
    const st = B.state;
    const now = new Date();
    document.querySelectorAll('[data-live="clock"]').forEach(el => { el.textContent = B.fmtClock(now); });
    const cd = document.querySelector('[data-live="countdown"]');
    if (cd) { const up = B.upcoming()[0]; if (up) { const t = B.countdown(up.at - now) + ' 후 울려요'; if ((cd.dataset.rollText != null ? cd.dataset.rollText : cd.textContent) !== t) MO.rollText(cd, t); } }
    if (st.ringing) {
      const left = Math.max(0, 600 - Math.floor((Date.now() - st.ringing.start) / 1000));
      const as = document.querySelector('[data-live="autostop"]');
      if (as) as.textContent = Math.floor(left / 60) + ':' + B.pad(left % 60) + ' 뒤 자동으로 멈춰요 · 미응답으로 기록';
      const fill = document.querySelector('[data-live="asfill"]');
      if (fill) fill.style.transform = 'scaleX(' + (left / 600).toFixed(4) + ')';
      if (left === 0 && !st.ringing.test) {
        const al = B.alarmById(st.ringing.alarmId);
        if (al) { hist({ alarmId: al.id, name: al.name || '알람', result: 'missed' }); al.occ = { state: 'idle', snoozeCount: 0, until: null }; }
        MO.ringExit = 'missed';
        st.ringing = null; B.save(); B.back(); B.toast('10분 동안 응답이 없어 자동으로 멈췄어요');
      }
    } else {
      const due = st.alarms.find(a => a.occ.state === 'snoozed' && a.occ.until && a.occ.until <= Date.now());
      if (due && cur().name !== 'edit') B.ring(due.id);
    }
  }, 1000);

  /* ── 해시로 바로 열기: #screen=ring&theme=light&offline=1&lock=1&bare=1&demo=first ── */
  function applyHash() {
    const p = new URLSearchParams(location.hash.replace(/^#/, ''));
    bare = p.get('bare') === '1';
    if (p.get('demo') === 'first') { B.state = B.seedFirst(); }
    else if (p.get('demo') === '1') { B.state = B.seedDemo(); }
    const st = B.state;
    if (p.has('theme')) st.theme = p.get('theme') === 'light' ? 'light' : 'dark';
    if (p.has('offline')) st.online = p.get('offline') !== '1';
    if (p.has('lock')) st.locked = p.get('lock') === '1';
    if (p.has('rm')) MO.setReduced(p.get('rm') === '1');
    const screen = p.get('screen');
    if (screen) { jump(screen, p.get('id')); return; }
    B.render({ focusTitle: false });
  }
  window.addEventListener('hashchange', applyHash);

  if (!B.state.route) B.state.route = { name: B.state.onboarded ? 'today' : 'welcome', params: {} };
  if (B.state.route.name === 'edit' || B.state.route.name === 'ring') { B.state.route = { name: 'today', params: {} }; B.state.ringing = null; }
  if (location.hash.length > 1) applyHash(); else B.render();
})();
