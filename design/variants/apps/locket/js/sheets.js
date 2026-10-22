/* sheets.js — 바텀 시트 내용: 동의 위험 설명 · 응답 공개 · 그룹 메뉴 · 나가기 · 로그아웃 · 삭제 · 기록 상세 · 위젯 설정 · 16+/로그인 · 시험 울림 확인 */
'use strict';
(function () {
  const { h, icon, avatar } = LA;
  const C = LA.c, U = LA.ui;
  const SH = (LA.sheets = {});
  const store = () => LA.store;
  const st = () => LA.store.state;
  const head = (ic, title, sub, tone) => [
    h('span', { class: 'sh-medal' + (tone ? ' sh-medal--' + tone : ''), 'aria-hidden': 'true' }, icon(ic, 30)),
    h('h2', { class: 'sh-title', id: 'sh-title' }, title),
    sub ? h('p', { class: 'sh-sub' }, sub) : null
  ];

  /* 수신 허용(원격 해제/스누즈) — 효과·늦잠 위험 → ‘이해했어요’ 체크해야 허용 */
  SH.consent = function consent(type, onOk) {
    LA.app.sheet((close) => {
      const chk = h('input', { type: 'checkbox', id: 'cs-ok' });
      const ok = C.btn(type === 'dismiss' ? '해제 받기 허용' : '스누즈 받기 허용', () => { close(); onOk(); }, { kind: 'primary', cls: 'btn--block', disabled: true });
      chk.addEventListener('change', () => { ok.disabled = !chk.checked; });
      return [
        head(type === 'dismiss' ? 'users' : 'zz', type === 'dismiss' ? '다른 멤버가 내 알람을 해제해도 될까요?' : '다른 멤버가 내 알람을 스누즈해도 될까요?'),
        h('ul', { class: 'facts', role: 'list' },
          h('li', { class: 'fact' }, h('span', { class: 'fact-ic', 'aria-hidden': 'true' }, icon('check', 18)), h('span', null, type === 'dismiss' ? '같은 행동을 허용하고 ‘그룹 전체’로 해제한 멤버의 해제만 내 기기에 적용돼요.' : '내 알람이 울리는 중일 때만, 다른 멤버 몫은 최대 2회예요. 내가 직접 쓸 1회는 남겨요.')),
          h('li', { class: 'fact fact--warn' }, h('span', { class: 'fact-ic', 'aria-hidden': 'true' }, icon('warn', 18)), h('span', null, type === 'dismiss' ? '내가 아직 안 일어났는데 멈출 수 있어요(늦잠 위험).' : '스누즈가 겹치면 예상보다 늦게 다시 울릴 수 있어요.')),
          h('li', { class: 'fact' }, h('span', { class: 'fact-ic', 'aria-hidden': 'true' }, icon('lock', 18)), h('span', null, '언제든 끌 수 있고, 끄면 이 기기에서 바로 막아요. 오프라인 기기에는 늦게 닿을 수 있어요.'))),
        h('label', { class: 'check', for: 'cs-ok' }, chk, h('span', { class: 'check-box', 'aria-hidden': 'true' }, icon('check', 16)), h('span', null, '이해했어요')),
        h('div', { class: 'sh-actions' }, ok, C.btn('그대로 두기', close, { kind: 'ghost', cls: 'btn--block' }))
      ];
    }, { label: '수신 허용 설명' });
  };

  /* 응답 공개 켜기 설명(끄기는 즉시) */
  SH.share = function share(g) {
    if (g.share) {
      LA.app.sheet((close) => [
        head('eye', '‘' + g.name + '’에 응답 공개 중', '끄면 바로 숨겨지고, 지난 기록도 그룹에서 보이지 않아요.'),
        h('div', { class: 'sh-actions' },
          C.btn('공개 끄기', () => { store().setShare(g.id, false); close(); LA.app.toast('공개를 껐어요 · 지난 기록도 숨겨요'); LA.app.render('none'); }, { kind: 'primary', cls: 'btn--block' }),
          C.btn('닫기', close, { kind: 'ghost', cls: 'btn--block' }))
      ], { label: '응답 공개' });
      return;
    }
    LA.app.sheet((close) => [
      head('eye', '내 해제·스누즈를 공개할까요?', '‘' + g.name + '’ 멤버에게만 보여요.'),
      h('div', { class: 'sh-preview' },
        h('span', { class: 'shp-col' }, avatar(store().me(), { size: 56, state: 'private' }), h('span', { class: 'shp-cap' }, '지금: 비공개')),
        icon('right', 22, 'shp-arrow'),
        h('span', { class: 'shp-col' }, avatar(store().me(), { size: 56, state: 'dismiss' }), h('span', { class: 'shp-cap' }, '켜면: 해제했어요 06:31'))),
      h('ul', { class: 'facts', role: 'list' },
        h('li', { class: 'fact' }, h('span', { class: 'fact-ic', 'aria-hidden': 'true' }, icon('check', 18)), h('span', null, '보이는 것: 해제·스누즈·그룹 명령 적용과 그 시각')),
        h('li', { class: 'fact' }, h('span', { class: 'fact-ic', 'aria-hidden': 'true' }, icon('eyeOff', 18)), h('span', null, '보이지 않는 것: 수면 상태·순위·위치·사진')),
        h('li', { class: 'fact' }, h('span', { class: 'fact-ic', 'aria-hidden': 'true' }, icon('info', 18)), h('span', null, '해제는 기상 증명이 아니에요. 원격 해제·스누즈 허용과는 따로예요.'))),
      h('div', { class: 'sh-actions' },
        C.btn('공개 켜기', () => { store().setShare(g.id, true); close(); LA.app.toast('공개를 켰어요 · 다음 응답부터 보여요'); LA.app.render('none'); }, { kind: 'primary', cls: 'btn--block' }),
        C.btn('비공개 유지', close, { kind: 'ghost', cls: 'btn--block' }))
    ], { label: '응답 공개 설명' });
  };

  SH.groupMenu = function groupMenu(g) {
    LA.app.sheet((close) => [
      h('h2', { class: 'sh-title sh-title--left', id: 'sh-title' }, g.name),
      h('div', { class: 'sh-list' },
        C.rowLink('초대하기', '링크 7일 · 최대 20명', () => { close(); LA.app.go('invite', { id: g.id }); }, { icon: 'userPlus' }),
        C.rowLink('응답 공개', g.share ? '켬' : '꺼짐(기본)', () => { close(); SH.share(g); }, { icon: 'eye' }),
        C.rowLink('웹에서 일정 관리', '웹은 알람을 울리지 않아요', () => { close(); LA.app.setView('web'); }, { icon: 'globe' }),
        C.rowLink('그룹 나가기', '내 예약은 이 기기에서 바로 취소', () => { close(); SH.leave(g); }, { icon: 'door', tone: 'danger' }))
    ], { label: g.name + ' 메뉴' });
  };
  SH.leave = function leave(g) {
    LA.app.sheet((close) => [
      head('door', '‘' + g.name + '’에서 나갈까요?', '내 기기의 이 그룹 알람 예약은 바로 취소돼요. 그룹 일정은 남은 멤버에게 그대로 있어요.', 'danger'),
      h('div', { class: 'sh-actions' },
        C.btn('나가기', () => { store().leaveGroup(g.id); close(); LA.app.toast('그룹에서 나왔어요'); LA.app.reset('together'); }, { kind: 'danger', cls: 'btn--block' }),
        C.btn('취소', close, { kind: 'ghost', cls: 'btn--block' }))
    ], { label: '그룹 나가기' });
  };
  SH.signOut = function signOut() {
    LA.app.sheet((close) => [
      head('door', '로그아웃할까요?', '계정 알람 예약은 이 기기에서 바로 지워요. 로그인 없이 만든 개인 알람은 남아요.'),
      h('div', { class: 'sh-actions' },
        C.btn('로그아웃', () => { store().signOut(); close(); LA.app.toast('로그아웃했어요'); LA.app.reset('today'); }, { kind: 'primary', cls: 'btn--block' }),
        C.btn('취소', close, { kind: 'ghost', cls: 'btn--block' }))
    ], { label: '로그아웃' });
  };
  SH.confirmDelete = function confirmDelete(a) {
    LA.app.sheet((close) => [
      head('trash', '‘' + a.name + '’을 삭제할까요?', a.kind === 'group' ? '그룹 일정에서 사라져요. 이미 울리는 회차는 각자 끝낼 때까지 유지돼요.' : '이 기기와 내 기기들에서 사라져요.', 'danger'),
      h('div', { class: 'sh-actions' },
        C.btn('삭제', () => { store().deleteAlarm(a.id); U.draft = null; close(); LA.app.toast('삭제했어요'); LA.app.reset('today'); }, { kind: 'danger', cls: 'btn--block' }),
        C.btn('취소', close, { kind: 'ghost', cls: 'btn--block' }))
    ], { label: '알람 삭제' });
  };

  /* 기록 상세(기록 사진 상세 응용) */
  SH.historyDetail = function historyDetail(e) {
    const R = LA.screens.RES[e.result];
    const d = new Date(e.at);
    LA.app.sheet((close) => [
      h('p', { class: 'hd-date' }, LA.dayLabel(d)),
      h('div', { class: 'hd-card', 'data-sky': R.sky || null, 'data-res': e.result },
        R.sky ? C.art() : null,
        h('span', { class: 'hd-res' }, icon(R.icon, 18), R.full),
        h('span', { class: 'hd-time' }, LA.fmtDate(d)),
        h('span', { class: 'vf-cap' }, e.name)),
      h('dl', { class: 'hd-dl' },
        h('div', null, h('dt', null, '결과'), h('dd', { id: 'sh-title' }, R.full)),
        e.scope ? h('div', null, h('dt', null, '범위'), h('dd', null, e.scope === 'group' ? '그룹 전체(허용한 멤버)' : '내 기기만')) : null,
        h('div', null, h('dt', null, '스누즈'), h('dd', null, (e.snoozes || 0) + '회')),
        e.result === 'test' ? h('div', null, h('dt', null, '실제로 들렸나요'), h('dd', null, e.heard ? '들렸어요' : '안 들렸어요')) : null,
        h('div', null, h('dt', null, '출처'), h('dd', null, e.source === 'account' ? '계정 기록' + (e.note ? ' · ' + e.note : '') : '이 기기'))),
      C.note(e.result === 'group' ? '다른 멤버의 그룹 해제가 내 알람에 적용된 기록이에요. 내 응답이 아니에요.' : (e.result === 'unknown' ? '기기가 꺼져 있었거나 결과 보고가 오지 않았어요.' : '해제는 기상 증명이 아니에요.')),
      h('div', { class: 'sh-actions' }, C.btn('닫기', close, { kind: 'ghost', cls: 'btn--block' }))
    ], { label: '기록 상세' });
  };

  /* 위젯 설정(위젯 꾸미기 패턴 응용) */
  SH.widgetSettings = function widgetSettings() {
    const w = st().widget;
    const upd = () => { store().patch(() => {}, 'widget'); LA.app.refreshWidgets(); };
    LA.app.sheet((close) => [
      h('h2', { class: 'sh-title sh-title--left', id: 'sh-title' }, '위젯 설정'),
      h('div', { class: 'sh-sec' }, h('span', { class: 'row-title' }, '보여 줄 그룹'),
        C.seg('보여 줄 그룹', [{ value: null, label: '다음 알람' }].concat(st().groups.map((g) => ({ value: g.id, label: g.name }))), w.groupId || null, (v) => { w.groupId = v; upd(); })),
      C.rowSwitch('알람 이름 표시', '끄면 ‘그룹 알람’처럼 일반 이름만', w.showName, (v) => { w.showName = v; upd(); }),
      C.rowSwitch('멤버는 이니셜만', '홈 화면을 보는 다른 사람에게 이름을 덜 드러내요', w.initials, (v) => { w.initials = v; upd(); }),
      C.rowSwitch('공개 응답 표시', '공개를 켠 멤버만 · 비공개 멤버는 ‘비공개’로만', w.showResponses, (v) => { w.showResponses = v; upd(); }),
      h('div', { class: 'sh-sec' }, h('span', { class: 'row-title' }, '테두리'),
        h('div', { class: 'frames', role: 'radiogroup', 'aria-label': '위젯 테두리' }, [['none', '없음'], ['sunrise', '해돋이'], ['lilac', '라일락'], ['mint', '민트'], ['ink', '먹색']].map(([k, n]) => {
          const b = h('button', { type: 'button', role: 'radio', class: 'frame-opt', 'data-frame': k, 'aria-checked': w.frame === k ? 'true' : 'false', tabindex: w.frame === k ? '0' : '-1', 'aria-label': n },
            h('span', { class: 'frame-sw', 'aria-hidden': 'true' }), h('span', { class: 'frame-name', 'aria-hidden': 'true' }, n));
          b.addEventListener('click', () => { w.frame = k; LA.$$('.frame-opt', b.parentNode).forEach((x) => { x.setAttribute('aria-checked', x === b ? 'true' : 'false'); x.tabIndex = x === b ? 0 : -1; }); upd(); });
          return b;
        }))),
      C.note('위젯은 이 기기에 저장된 정보로만 그려요. 서버로 따로 보내는 것은 없어요.', { icon: 'lock' }),
      h('div', { class: 'sh-actions' }, C.btn('완료', close, { kind: 'primary', cls: 'btn--block' }))
    ], { label: '위젯 설정' });
  };

  /* 16+ 자기 확인 → Google 계정 선택(모사) → 로컬 알람 이전 선택 */
  SH.account = function account(after) {
    LA.app.sheet((close) => {
      const step1 = () => [
        head('user', '만 16세 이상인가요?', '그룹과 계정 기능은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.'),
        h('div', { class: 'sh-actions' },
          C.btn('네, 만 16세 이상이에요', () => swap(step2()), { kind: 'primary', cls: 'btn--block' }),
          C.btn('아니요', () => swap(no()), { kind: 'ghost', cls: 'btn--block' }))
      ];
      const no = () => [
        head('phone', '이 기기에서 계속 써요', '로그인 없이 만든 알람은 그대로 울려요. 그룹은 쓸 수 없어요.'),
        h('div', { class: 'sh-actions' }, C.btn('알겠어요', close, { kind: 'primary', cls: 'btn--block' }))
      ];
      const step2 = () => [
        h('h2', { class: 'sh-title', id: 'sh-title' }, '계정 선택'),
        h('p', { class: 'sh-sub' }, 'Google 계정으로 계속(시스템 계정 선택기 모사)'),
        h('div', { class: 'sh-list' },
          h('button', { type: 'button', class: 'row row--link acct', onclick: () => swap(step3()) },
            avatar(store().me(), { size: 44, decorative: true }),
            h('span', { class: 'row-text' }, h('span', { class: 'row-title' }, '지우'), h('span', { class: 'row-sub' }, 'Google 계정 · 이메일은 그룹에 보이지 않아요')), icon('right', 20, 'row-chev')),
          C.rowLink('다른 계정 사용', null, () => LA.app.toast('시안에서는 계정 하나만'), { icon: 'userPlus' }))
      ];
      const step3 = () => {
        const locals = st().alarms.filter((a) => a.kind === 'personal');
        const picks = new Set(locals.map((a) => a.id));
        return [
          head('refresh', '이 기기 알람을 계정으로 옮길까요?', '옮긴 알람은 내 다른 기기에도 동기화돼요. 안 옮긴 알람은 이 기기에만 남아요.'),
          h('div', { class: 'sh-list' }, locals.map((a) => C.rowSwitch(LA.fmt(a.h, a.m) + ' ' + a.name, LA.daysText(a.days), true, (v) => { if (v) picks.add(a.id); else picks.delete(a.id); return true; }, { icon: 'bell' }))),
          h('div', { class: 'sh-actions' }, C.btn('계속', () => {
            store().signIn();
            st().alarms.forEach((a) => { if (a.kind === 'personal' && !picks.has(a.id)) a.localOnly = true; });
            store().patch(() => {}, 'migrate');
            close(); LA.app.toast('로그인했어요 · 알람 ' + picks.size + '개를 옮겼어요');
            if (after) after(); else LA.app.render('fade');
          }, { kind: 'primary', cls: 'btn--block' }))
        ];
      };
      let body;
      const swap = (kids) => {
        body.replaceChildren(); LA.append(body, kids);
        if (!LA.motion.reduced()) LA.motion.anim(body, [{ opacity: 0, transform: 'translateX(24px)' }, { opacity: 1, transform: 'none' }], { spring: 'nav' });
        const f = body.querySelector('button, input'); if (f) f.focus();
      };
      body = h('div', { class: 'sh-steps' }, step1());
      return body;
    }, { label: '계정 연결' });
  };

  /* 시험 울림 뒤 확인 */
  SH.heard = function heard() {
    LA.app.sheet((close) => {
      const rec = (ok) => { store().addHistory({ alarmId: null, name: '1분 시험 울림', at: Date.now(), result: 'test', source: 'device', heard: ok }); store().patch(() => {}, 'test'); close(); LA.app.toast(ok ? '좋아요 · 기록에 남겼어요' : '음량·방해 금지·배터리 설정을 확인해 주세요'); };
      return [
        head('sound', '실제로 들렸나요?', '예약 성공과 실제로 울린 것은 달라요. 직접 확인해야 기록에 ‘들렸어요’로 남아요.'),
        h('div', { class: 'sh-actions' }, C.btn('들렸어요', () => rec(true), { kind: 'primary', cls: 'btn--block' }), C.btn('안 들렸어요', () => rec(false), { kind: 'ghost', cls: 'btn--block' }))
      ];
    }, { label: '시험 울림 확인' });
  };
})();
