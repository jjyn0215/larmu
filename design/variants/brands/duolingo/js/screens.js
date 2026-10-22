/* Android 앱 화면 렌더러. 사용자 입력은 모두 텍스트 노드(h())로만 렌더한다. */
(function () {
  'use strict';
  const { h, icon, mark } = window.LA;
  const ui = window.LA.ui;
  const S = window.LA.store;
  const M = window.LA.motion;
  const A = () => window.LA.app;
  const st = () => S.state;

  /* ───────────── 첫 시작: 질문형 단계 온보딩 ───────────── */
  const TIME_CHOICES = [[6, 0, '이른 아침'], [6, 30, '여유 있게'], [7, 0, '보통'], [7, 30, '느긋하게']];
  const DAY_CHOICES = [['평일', [1, 2, 3, 4, 5], '월요일부터 금요일까지'], ['매일', [0, 1, 2, 3, 4, 5, 6], '주말도 같은 시각'], ['주말', [0, 6], '토요일·일요일']];

  function onboard(p) {
    const step = p.step || 0;
    const d = A().ui.ob;
    const go = (n) => A().go('onboard', { step: n }, n > step ? 'push' : 'pop');
    if (step === 0) {
      const logo = h('div', { class: 'ob-hero' }, mark(112));
      requestAnimationFrame(() => M.pop(logo, 80));
      return h('section', { class: 'scr scr-full ob ob-welcome' },
        h('div', { class: 'ob-center' }, logo,
          h('h1', { class: 'ob-title', tabindex: '-1' }, '알람, 이제 함께 맞춰요'),
          h('p', { class: 'ob-sub' }, '로그인 없이 바로 시작해요. 그룹은 원할 때 나중에.')),
        h('div', { class: 'ob-actions' },
          ui.btn('바로 알람 만들기', { tone: 'brand', size: 'l', onClick: () => go(1), fkey: 'ob-start' }),
          ui.btn('계정·그룹으로 시작 (만 16세 이상)', { tone: 'ghost', onClick: () => A().ageGate(() => A().go('groups', {}, 'push')) }),
          ui.link('초대 링크로 왔어요', () => A().go('invite', { step: 1 }, 'push'), { ic: 'link' })));
    }
    const total = 4;
    const head = ui.stepHeader(step, total, () => go(step - 1));
    if (step === 1) {
      const custom = d.custom;
      return h('section', { class: 'scr scr-full ob' }, head,
        ui.bubble('몇 시에 깨워 드릴까요?'),
        h('div', { class: 'choices', role: 'radiogroup', 'aria-label': '울릴 시각' },
          TIME_CHOICES.map(([hh, mm, sub]) => ui.choice(S.fmtTime(hh, mm), {
            aside: sub, selected: !custom && d.h === hh && d.m === mm, fkey: 'ob-t' + hh + mm,
            onClick: () => { Object.assign(d, { h: hh, m: mm, custom: false, picked: true }); A().rerender(); },
          })),
          ui.choice('직접 정할게요', { ic: 'clock', selected: custom, fkey: 'ob-tc', onClick: () => { Object.assign(d, { custom: true, picked: true }); A().rerender(); } })),
        custom ? timeEditor(d, () => A().rerender()) : null,
        h('div', { class: 'ob-foot' }, ui.btn('계속', { tone: 'brand', size: 'l', disabled: !d.picked, onClick: () => go(2), fkey: 'ob-next' })));
    }
    if (step === 2) {
      return h('section', { class: 'scr scr-full ob' }, head,
        ui.bubble('어떤 날 울릴까요?'),
        h('div', { class: 'choices', role: 'radiogroup', 'aria-label': '반복' },
          DAY_CHOICES.map(([label, days, sub]) => ui.choice(label, {
            sub, selected: !d.customDays && d.days.join() === days.join(), fkey: 'ob-d' + label,
            onClick: () => { Object.assign(d, { days: days.slice(), customDays: false }); A().rerender(); },
          })),
          ui.choice('요일 직접 고르기', { ic: 'history', selected: d.customDays, fkey: 'ob-dc', onClick: () => { d.customDays = true; A().rerender(); } })),
        d.customDays ? dayChips(d.days, (days) => { d.days = days; A().rerender(); }) : null,
        h('div', { class: 'ob-foot' }, ui.btn('계속', { tone: 'brand', size: 'l', onClick: () => go(3), fkey: 'ob-next' })));
    }
    if (step === 3) {
      const granted = st().notif === 'granted';
      return h('section', { class: 'scr scr-full ob' }, head,
        ui.bubble('알람이 울릴 때 화면을 띄우려면 알림 권한이 필요해요.'),
        h('div', { class: 'perm-demo', 'aria-hidden': 'true' },
          h('div', { class: 'perm-card' },
            h('span', { class: 'perm-app' }, mark(28)),
            h('b', null, 'Let’s alarm에서 알림을 보내도록 허용하시겠습니까?'),
            h('span', { class: 'perm-btns' }, h('span', null, '허용 안함'), h('span', { class: 'perm-allow' }, '허용'))),
          h('span', { class: 'perm-arrow' }, icon('up', 32))),
        ui.note(granted ? '알림이 허용돼 있어요.' : '거부해도 알람은 만들고 고칠 수 있어요. 대신 울림 화면이 늦게 뜰 수 있어요.', granted ? 'mint' : 'plain', granted ? 'check' : 'info'),
        h('div', { class: 'ob-foot' },
          granted ? ui.btn('계속', { tone: 'brand', size: 'l', onClick: () => finishOnboard(), fkey: 'ob-next' })
            : ui.btn('알림 허용하기', { tone: 'brand', size: 'l', ic: 'bell', fkey: 'ob-allow', onClick: () => A().systemDialog((ok) => { st().notif = ok ? 'granted' : 'denied'; S.save(); finishOnboard(); }) }),
          granted ? null : ui.link('나중에 할게요', () => { st().notif = 'denied'; S.save(); finishOnboard(); })));
    }
    if (step === 4) return obDone();
    return h('section', { class: 'scr' });
  }

  function finishOnboard() {
    const d = A().ui.ob;
    if (!d.created) {
      st().alarms.push({ id: S.uid('a'), kind: 'personal', h: d.h, m: d.m, days: d.days.slice(), label: '첫 알람', on: true, snoozeMin: 5, sync: 'local' });
      st().firstRun = false; d.created = true; S.save();
    }
    A().go('onboard', { step: 4 }, 'push');
  }

  function obDone() {
    const a = st().alarms[st().alarms.length - 1];
    const nf = a ? S.nextFire(a) : null;
    const title = h('h1', { class: 'cele-title', tabindex: '-1' }, '첫 알람이 예약됐어요!');
    const stats = statRow([
      ['brand', '다음 울림', nf ? S.whenText(nf) : '—', 'bell'],
      ['sun', '반복', a ? S.daysLabel(a.days) : '—', 'history'],
      ['mint', '남은 시간', nf ? S.untilText(nf).replace(' 후', '') : '—', 'clock'],
    ]);
    const scr = h('section', { class: 'scr scr-full cele' },
      ui.stepHeader(4, 4, null),
      h('div', { class: 'cele-body' }, h('div', { class: 'cele-badge' }, icon('check', 56)), title, stats,
        ui.note('예약에 성공해도 실제로 울리는지는 기기 설정에 따라 달라요. 1분 시험 울림으로 소리를 확인해 보세요.', 'sky', 'info')),
      h('div', { class: 'ob-foot' },
        ui.btn('1분 시험 울림 해보기', { tone: 'sky', size: 'l', ic: 'bell', onClick: () => A().testRing(), fkey: 'ob-test' }),
        ui.link('오늘 화면으로', () => A().go('today', {}, 'tab'))));
    requestAnimationFrame(() => {
      M.pop(scr.querySelector('.cele-badge'), 0, 0.3); M.pop(title, 120);
      scr.querySelectorAll('.stat').forEach((s, i) => M.pop(s, 220 + i * 90));
      M.confetti(scr, { originY: 0.26 });
    });
    return scr;
  }

  /* 큰 숫자 시각 입력 + 입체 ▲▼ */
  function timeEditor(d, onChange, disabled) {
    const setH = (v) => { d.h = (v + 24) % 24; onChange(); };
    const setM = (v) => { d.m = (v + 60) % 60; onChange(); };
    const field = (val, label, set, step, key) => h('div', { class: 'tfield' },
      h('button', { type: 'button', class: 'tstep', 'aria-label': label + ' 올리기', disabled, onClick: () => set(val + step), 'data-fkey': key + 'u' }, icon('up', 26)),
      h('input', { class: 'tnum', type: 'number', inputmode: 'numeric', min: '0', max: label === '시' ? '23' : '59', value: String(val).padStart(2, '0'),
        'aria-label': label, disabled, 'data-fkey': key + 'i',
        onChange: (e) => { const n = parseInt(e.target.value, 10); if (!Number.isNaN(n)) set(n); },
        onKeydown: (e) => { if (e.key === 'ArrowUp') { e.preventDefault(); set(val + step); } if (e.key === 'ArrowDown') { e.preventDefault(); set(val - step); } } }),
      h('button', { type: 'button', class: 'tstep', 'aria-label': label + ' 내리기', disabled, onClick: () => set(val - step), 'data-fkey': key + 'd' }, icon('down', 26)));
    return h('div', { class: 'tedit', role: 'group', 'aria-label': '시각' }, field(d.h, '시', setH, 1, 'th'), h('span', { class: 'tcolon', 'aria-hidden': 'true' }, ':'), field(d.m, '분', setM, 5, 'tm'));
  }

  function dayChips(days, onChange, disabled) {
    return h('div', { class: 'daychips', role: 'group', 'aria-label': '요일' }, S.WEEK_ORDER.map((wd) => {
      const on = days.includes(wd);
      return h('button', { type: 'button', class: ['dchip', on && 'is-on', (wd === 0 || wd === 6) && 'is-weekend'], 'aria-pressed': on ? 'true' : 'false', 'aria-label': S.DAY_FULL[wd], disabled, 'data-fkey': 'day' + wd,
        onClick: () => onChange(on ? days.filter((x) => x !== wd) : [...days, wd]) }, S.DAY_KO[wd]);
    }));
  }

  function statRow(items) {
    return h('div', { class: 'stats' }, items.map(([tone, label, value, ic, extra]) =>
      h('div', { class: ['stat', 'stat-' + tone] }, h('span', { class: 'stat-h' }, label),
        h('span', { class: 'stat-v' }, icon(ic, 20), h('b', { class: 'stat-num' }, value)), extra || null)));
  }

  /* ───────────── 오늘 ───────────── */
  function topCounters() {
    const s = st();
    const issues = (s.notif !== 'granted' ? 1 : 0) + (s.battery === 'warn' ? 1 : 0);
    const n = S.streak();
    return h('div', { class: 'counters' },
      h('button', { type: 'button', class: ['ctr', issues ? 'ctr-sun' : 'ctr-mint'], onClick: () => A().readiness(), 'aria-label': issues ? '울림 준비 상태: 확인 필요 ' + issues + '개' : '울림 준비 상태: 준비 완료' },
        icon(issues ? 'shieldwarn' : 'shield', 22), h('b', null, issues ? '확인 ' + issues : '준비 완료')),
      h('button', { type: 'button', class: 'ctr ctr-flame', onClick: () => A().go('history', {}, 'tab'), 'aria-label': '직접 해제 연속 ' + n + '일(내 기록, 제안 기능)' },
        icon('flame', 22), h('b', null, String(n))),
      h('span', { class: 'ctr-sp' }),
      h('button', { type: 'button', class: 'ctr-av', onClick: () => A().go('profile', {}, 'push'), 'aria-label': '프로필·설정' }, ui.avatar(s.me.display || '나', { tone: 'brand' })));
  }

  function hero() {
    const nx = S.nextActive();
    if (!nx) {
      return h('div', { class: 'banner banner-ghost' },
        h('span', { class: 'banner-kick' }, '다음 울림'),
        h('p', { class: 'banner-empty' }, '아직 켜진 알람이 없어요'),
        ui.btn('알람 추가', { tone: 'brand', ic: 'plus', full: false, onClick: () => A().editAlarm(null) }));
    }
    const a = nx.alarm; const g = S.groupOf(a);
    const snoozed = a.snoozedUntil && a.snoozedUntil > Date.now();
    return h('div', { class: ['banner', snoozed ? 'banner-sun' : g ? 'banner-' + g.tone : 'banner-brand'] },
      h('div', { class: 'banner-main' },
        h('span', { class: 'banner-kick' }, snoozed ? '스누즈 중 · 다시 울림' : '다음 울림 · ' + (g ? '그룹 ' + g.name : '개인 알람')),
        h('span', { class: 'banner-time' }, S.fmtTime(nx.at.getHours(), nx.at.getMinutes())),
        h('span', { class: 'banner-sub' }, (snoozed ? '' : S.whenText(nx.at).split(' ')[0] + ' · ') + S.untilText(nx.at) + ' · ' + (a.label || '알람')),
        h('span', { class: 'banner-dev' }, icon('phone', 16), '이 기기(Pixel 8)에서 울려요')),
      h('div', { class: 'banner-side' },
        h('button', { type: 'button', class: 'banner-btn', 'aria-label': (a.label || '알람') + ' 편집', onClick: () => A().editAlarm(a.id) }, icon('edit', 24)),
        snoozed ? h('button', { type: 'button', class: 'banner-btn', 'aria-label': '지금 다시 울리기(시연)', onClick: () => A().startRing(a.id) }, icon('bell', 24)) : null));
  }

  /* 울림 경로: 오늘 0시부터 앞으로 24시간 안의 회차를 입체 원형 노드로 잇는다(Duolingo 홈 경로 원리) */
  function todayPath() {
    const now = new Date();
    const start = new Date(now); start.setHours(0, 0, 0, 0);
    const end = new Date(now.getTime() + 24 * 3600e3);
    const occ = [];
    for (const a of st().alarms) {
      if (!S.active(a)) continue;
      for (let i = 0; i < 2; i++) {
        const d = new Date(start); d.setDate(d.getDate() + i); d.setHours(a.h, a.m, 0, 0);
        if (d > end || (a.days.length && !a.days.includes(d.getDay()))) continue;
        occ.push({ a, at: d, tomorrow: i === 1, key: a.id + '@' + S.dayKey(d) });
      }
    }
    occ.sort((x, y) => x.at - y.at);
    if (!occ.length) return h('div', { class: 'path path-empty' }, h('p', null, '앞으로 24시간 동안 울릴 알람이 없어요.'));
    const nx = S.nextActive();
    const sel = A().ui.pathSel;
    const nodes = occ.map((o) => {
      const a = o.a;
      const recs = st().history.filter((e) => e.alarmId === a.id && S.dayKey(new Date(e.ts)) === S.dayKey(o.at));
      const snoozed = a.snoozedUntil && a.snoozedUntil > Date.now() && o.at <= now;
      const passed = o.at <= now;
      let state = 'later', ic = 'bell', txt = '예정';
      if (recs.some((e) => e.type === 'dismiss' || e.type === 'groupApplied')) { state = 'done'; ic = 'check'; txt = '해제함'; }
      else if (recs.some((e) => e.type === 'timeout')) { state = 'past'; ic = 'clock'; txt = '자동 종료'; }
      else if (snoozed) { state = 'snooze'; ic = 'snooze'; txt = '스누즈 중'; }
      else if (nx && nx.alarm.id === a.id && !passed) { state = 'next'; ic = 'bell'; txt = '다음'; }
      else if (passed) { state = 'past'; ic = 'clock'; txt = '지남'; }
      const day = o.tomorrow ? '내일' : '오늘';
      return h('li', { class: 'path-item' },
        h('button', { type: 'button', class: ['node', 'node-' + state, sel === o.key && 'is-sel'], 'aria-expanded': sel === o.key ? 'true' : 'false',
          'aria-label': day + ' ' + S.fmtTime(a.h, a.m) + ' ' + (a.label || '알람') + ', ' + txt, 'data-fkey': 'node' + o.key,
          onClick: () => { A().ui.pathSel = sel === o.key ? null : o.key; A().rerender(); } }, icon(ic, 26)),
        h('span', { class: 'node-t' }, S.fmtTime(a.h, a.m)),
        h('span', { class: 'node-s' }, day + ' · ' + txt));
    });
    const selO = occ.find((o) => o.key === sel);
    let pop = null;
    if (selO) {
      const g = S.groupOf(selO.a);
      pop = h('div', { class: ['pathpop', g ? 'pathpop-' + g.tone : 'pathpop-brand'] },
        h('div', { class: 'pathpop-txt' }, h('b', null, selO.a.label || '알람'), h('span', null, (g ? '그룹 ' + g.name : '개인 알람') + ' · ' + S.daysLabel(selO.a.days))),
        ui.btn('편집', { tone: 'white', size: 's', full: false, onClick: () => A().editAlarm(selO.a.id) }));
      requestAnimationFrame(() => M.pop(pop, 0, 0.85));
    }
    return h('div', { class: 'pathwrap' }, h('ol', { class: 'path', 'aria-label': '울림 경로, 앞으로 24시간' }, nodes), pop);
  }

  function alarmBadges(a) {
    const g = S.groupOf(a); const out = [];
    out.push(g ? ui.badge(g.name, g.tone, 'group') : ui.badge('개인', 'plain', 'user'));
    if (!a.on) out.push(ui.badge('꺼짐', 'mute'));
    else if (a.kind === 'group' && !a.joined) out.push(ui.badge('참여 안 함', 'mute'));
    if (a.sync === 'pending') out.push(ui.badge('동기화 대기', 'sun', 'clock'));
    if (a.remotePending) out.push(ui.badge('원격 미확인', 'sky', 'info'));
    if (a.snoozedUntil && a.snoozedUntil > Date.now()) out.push(ui.badge('스누즈 중 ' + S.fmtTs(a.snoozedUntil), 'sun', 'snooze'));
    return out;
  }

  function alarmCard(a) {
    const isGroup = a.kind === 'group';
    const on = isGroup ? a.joined : a.on;
    const dim = !S.active(a);
    return h('li', { class: ['acard', dim && 'is-dim'] },
      h('button', { type: 'button', class: 'acard-main', onClick: () => A().editAlarm(a.id), 'aria-label': S.fmtTime(a.h, a.m) + ' ' + (a.label || '알람') + ' 편집' },
        h('span', { class: 'acard-time' }, S.fmtTime(a.h, a.m)),
        h('span', { class: 'acard-label' }, (a.label || '알람') + ' · ' + S.daysLabel(a.days)),
        h('span', { class: 'acard-badges' }, alarmBadges(a))),
      h('div', { class: 'acard-sw' },
        ui.sw(on, isGroup ? (a.label || '알람') + ' 내 참여' : (a.label || '알람') + ' 켜기', (v) => A().toggleAlarm(a.id, v), { fkey: 'sw-' + a.id }),
        h('span', { class: 'acard-swl', 'aria-hidden': 'true' }, isGroup ? '내 참여' : '켜기')));
  }

  function today() {
    const s = st();
    const list = s.alarms.slice().sort((x, y) => x.h * 60 + x.m - (y.h * 60 + y.m));
    return h('section', { class: 'scr scr-tab' },
      topCounters(),
      h('h1', { class: 'disp', tabindex: '-1' }, '오늘'),
      hero(),
      ui.sectionHead('울림 경로 · 앞으로 24시간'),
      todayPath(),
      ui.sectionHead('알람 ' + list.length + '개', ui.btn('추가', { tone: 'brand', size: 's', ic: 'plus', full: false, aria: '알람 추가', onClick: () => A().editAlarm(null), fkey: 'add' })),
      list.length ? h('ul', { class: 'alist' }, list.map(alarmCard))
        : h('div', { class: 'empty' }, h('div', { class: 'empty-art' }, icon('bell', 48)), h('p', { class: 'empty-t' }, '아직 알람이 없어요'), h('p', { class: 'empty-s' }, '로그인 없이 바로 만들 수 있어요.')),
      h('button', { type: 'button', class: 'dashed', onClick: () => A().editAlarm(null) }, h('span', { class: 'dashed-ic' }, icon('plus', 24)), '새 알람 만들기'));
  }

  /* ───────────── 알람 편집 ───────────── */
  function edit() {
    const d = A().ui.draft; const s = st();
    if (!d) return h('section', { class: 'scr' });
    const isNew = !d.id || !s.alarms.some((a) => a.id === d.id);
    const g = d.kind === 'group' ? s.groups.find((x) => x.id === d.groupId) : null;
    const lockDef = !isNew && g && g.role === 'member';
    const set = (patch) => { Object.assign(d, patch); A().rerender(); };
    const preview = S.upcoming({ ...d, snoozedUntil: null }, 3);

    const scopeBlock = (kind) => {
      const allowKey = kind === 'dismiss' ? 'allowDismiss' : 'allowSnooze';
      const scopeKey = kind === 'dismiss' ? 'dismissScope' : 'snoozeScope';
      const verb = kind === 'dismiss' ? '해제' : '스누즈';
      return h('div', { class: 'scope' },
        h('h3', { class: 'scope-t' }, verb + '할 때 멈추는 범위'),
        h('div', { class: 'choices choices-2', role: 'radiogroup', 'aria-label': verb + ' 범위' },
          ui.choice('내 기기만', { sub: '기본값', ic: 'phone', selected: d[scopeKey] !== 'group', fkey: scopeKey + 's', onClick: () => set({ [scopeKey]: 'self' }) }),
          ui.choice('그룹 전체', { sub: '동의한 참여 멤버만', ic: 'group', selected: d[scopeKey] === 'group', disabled: !d[allowKey], fkey: scopeKey + 'g',
            onClick: () => set({ [scopeKey]: 'group' }) })),
        !d[allowKey] ? h('p', { class: 'hint' }, '‘그룹 전체’는 아래에서 다른 멤버의 ' + verb + ' 받기를 허용해야 쓸 수 있어요.') : null);
    };

    const groupSection = d.kind === 'group' ? [
      ui.sectionHead('그룹'),
      s.groups.length ? h('div', { class: 'choices', role: 'radiogroup', 'aria-label': '그룹 선택', id: 'grp-choices' }, s.groups.map((gr) => ui.choice(gr.name, {
        sub: '멤버 ' + (gr.members.length + 1) + '명 · ' + (gr.role === 'admin' ? '관리자' : '멤버'), lead: ui.avatar(gr.name, { tone: gr.tone }), selected: d.groupId === gr.id,
        disabled: !isNew && d.groupId !== gr.id, fkey: 'grp' + gr.id, onClick: () => set({ groupId: gr.id }) })))
        : ui.note('가입한 그룹이 없어요. 함께 탭에서 그룹을 만들거나 초대를 받아요.', 'sun', 'info'),
      lockDef ? ui.note('이 그룹 일정(시각·요일·이름)은 관리자만 바꿀 수 있어요. 아래 내 설정만 바꿀 수 있어요.', 'plain', 'lock') : null,
      h('div', { class: 'card' },
        ui.swRow('내 참여', '그룹 알람은 각자 켜야 내 기기에서 울려요. 기본은 꺼짐이에요.', !!d.joined, (v) => set({ joined: v }), { fkey: 'd-join' })),
      ui.sectionHead('해제·스누즈 범위'),
      h('div', { class: 'card card-pad' }, scopeBlock('dismiss'), scopeBlock('snooze')),
      ui.sectionHead('다른 멤버의 요청 받기'),
      h('div', { class: 'card' },
        ui.swRow('다른 멤버가 내 알람을 해제하는 것 허용', '기본 꺼짐. 켜면 늦잠 위험이 있어요.', !!d.allowDismiss, (v) => A().consent('dismiss', v), { fkey: 'd-ad' }),
        ui.swRow('다른 멤버가 내 알람을 스누즈하는 것 허용', '지금 울리는 회차에만, 다른 멤버는 최대 2회. 내가 직접 쓸 1회는 남겨 둬요.', !!d.allowSnooze, (v) => A().consent('snooze', v), { fkey: 'd-as' })),
      ui.note('끄면 이 기기에서 바로 막혀요. 꺼져 있던 다른 내 기기에는 늦게 닿을 수 있어요.', 'plain', 'info'),
    ] : [];

    const kindChoices = h('div', { class: 'choices choices-2', role: 'radiogroup', 'aria-label': '알람 종류', id: 'kind-choices' },
      ui.choice('개인', { sub: '내 기기들에서만', ic: 'user', selected: d.kind === 'personal', disabled: !isNew && d.kind !== 'personal', fkey: 'k-p', onClick: () => set({ kind: 'personal' }) }),
      ui.choice('그룹', { sub: s.signedIn ? '참여는 각자 선택' : '계정 필요(16+)', ic: 'group', selected: d.kind === 'group', disabled: !isNew && d.kind !== 'group', fkey: 'k-g',
        onClick: () => { if (!s.signedIn) { A().ageGate(() => set({ kind: 'group', groupId: (st().groups[0] || {}).id })); return; } set({ kind: 'group', groupId: d.groupId || (s.groups[0] || {}).id }); } }));

    return h('section', { class: 'scr scr-sub' },
      ui.appBar(isNew ? '새 알람' : '알람 편집', { onBack: () => A().back(), close: true }),
      h('div', { class: 'scr-body' },
        h('div', { class: ['card', 'card-pad', 'time-card', lockDef && 'is-locked'] }, timeEditor(d, () => A().rerender(), lockDef),
          dayChips(d.days, (days) => set({ days }), lockDef),
          h('div', { class: 'presets' }, [['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['매일', [0, 1, 2, 3, 4, 5, 6]]].map(([l, ds]) =>
            h('button', { type: 'button', class: 'pchip', disabled: lockDef, onClick: () => set({ days: ds.slice() }) }, l)))),
        h('label', { class: 'field' }, h('span', { class: 'field-l' }, '이름'),
          h('input', { class: 'input', type: 'text', maxlength: '40', value: d.label || '', placeholder: '예: 스터디 출석', disabled: lockDef, 'data-fkey': 'd-label',
            onInput: (e) => { d.label = e.target.value; } })),
        h('div', { class: 'row-info' }, icon('globe', 20), h('span', null, '시간대 Asia/Seoul (기기 기본)')),
        ui.sectionHead('종류'),
        kindChoices,
        groupSection,
        ui.sectionHead('소리·스누즈'),
        h('div', { class: 'card card-pad' },
          h('h3', { class: 'scope-t' }, '스누즈 길이 · 회차당 최대 3회'),
          h('div', { class: 'seg', role: 'radiogroup', 'aria-label': '스누즈 길이' }, [5, 10, 15].map((n) =>
            h('button', { type: 'button', role: 'radio', 'aria-checked': d.snoozeMin === n ? 'true' : 'false', class: ['segb', d.snoozeMin === n && 'is-on'], 'data-fkey': 'sn' + n, onClick: () => set({ snoozeMin: n }) }, n + '분'))),
          h('p', { class: 'hint' }, '소리·진동은 기기마다 따로 정해요(이 기기: 기본 알람음 · 진동 켬).')),
        ui.sectionHead('다음 울림 미리보기'),
        h('div', { class: 'card card-pad preview' },
          preview.length ? h('ol', { class: 'pv' }, preview.map((dt, i) => h('li', { class: i === 0 && 'pv-first' }, h('b', null, S.whenText(dt)), i === 0 ? h('span', null, S.untilText(dt)) : null)))
            : h('p', { class: 'hint' }, '울릴 날이 없어요.'),
          h('p', { class: 'pv-dev' }, icon('phone', 18), d.kind === 'group' && !d.joined ? '참여를 켜야 이 기기에 예약돼요' : '적용 기기: 이 기기(Pixel 8)')),
        !isNew && d.kind === 'personal' ? ui.link('알람 삭제', () => A().deleteAlarm(d.id), { tone: 'rose', ic: 'trash' }) : null),
      h('div', { class: 'sticky-foot' }, ui.btn('저장', { tone: 'brand', size: 'l', onClick: () => A().saveDraft(), fkey: 'd-save' })));
  }

  /* ───────────── 울림 ───────────── */
  function ring() {
    const r = st().ringing; if (!r) return h('section', { class: 'scr' });
    const a = st().alarms.find((x) => x.id === r.alarmId) || { label: '1분 시험 울림', kind: 'personal', h: new Date().getHours(), m: new Date().getMinutes(), snoozeMin: 5, test: true };
    const g = S.groupOf(a);
    const left = 3 - r.snoozeUsed;
    const dScope = a.kind === 'group' && a.dismissScope === 'group' && a.allowDismiss ? 'group' : 'self';
    const sScope = a.kind === 'group' && a.snoozeScope === 'group' && a.allowSnooze ? 'group' : 'self';
    const scopeTxt = (sc) => sc === 'group' ? '그룹 전체(동의한 멤버만)' : '내 기기만';
    const timeEl = h('p', { class: 'ring-time' }, S.fmtTime(a.h, a.m));
    const bell = h('span', { class: 'ring-bell' }, icon('bell', 56));
    const offline = A().ui.offline;
    const scr = h('section', { class: 'scr scr-full ring', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title', 'aria-describedby': 'ring-sub' },
      h('div', { class: 'ring-sky', 'aria-hidden': 'true' }),
      h('div', { class: 'ring-top' },
        h('span', { class: 'ring-chip' }, icon(r.test ? 'sparkle' : g ? 'group' : 'user', 16), r.test ? '시험 울림' : g ? '그룹 · ' + g.name : '개인 알람'),
        bell, timeEl,
        h('h1', { class: 'ring-label', id: 'ring-title', tabindex: '-1' }, a.label || '알람'),
        h('p', { class: 'ring-sub', id: 'ring-sub' }, r.snoozeUsed ? '스누즈 ' + r.snoozeUsed + '회 후 다시 울림' : '지금 울리는 중')),
      h('div', { class: 'ring-auto' },
        h('div', { class: 'ring-auto-row' }, h('span', null, '응답이 없으면 자동 종료'), h('b', { class: 'ring-count' }, '10:00')),
        ui.progress(600, 600, { tone: 'glow', size: 's', label: '자동 종료까지 남은 시간', key: 'ring-auto' })),
      h('div', { class: 'ring-actions' },
        h('div', { class: 'ring-act' },
          ui.btn('해제', { tone: 'dismiss', size: 'xl', ic: 'check', onClick: () => A().act('dismiss'), fkey: 'r-dismiss', aria: '해제, 범위 ' + scopeTxt(dScope) }),
          h('span', { class: 'ring-scope' }, icon(dScope === 'group' ? 'group' : 'phone', 16), '범위 · ' + scopeTxt(dScope))),
        h('div', { class: 'ring-act' },
          ui.btn(r.test ? '시험 울림은 스누즈 없음' : left > 0 ? '스누즈 ' + a.snoozeMin + '분' : '스누즈를 모두 썼어요', { tone: 'snooze', size: 'l', ic: 'snooze', disabled: r.test || left <= 0, onClick: () => A().act('snooze'), fkey: 'r-snooze',
            aria: r.test ? '시험 울림은 스누즈 없음' : left > 0 ? '스누즈 ' + a.snoozeMin + '분, 남은 ' + left + '회, 범위 ' + scopeTxt(sScope) : '스누즈를 모두 썼어요' }),
          h('span', { class: 'ring-scope' },
            h('span', { class: 'dots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('i', { class: i < left ? 'on' : '' }))),
            '남은 ' + left + '회 · ' + scopeTxt(sScope))),
        ui.link('이 기기만 해제', () => A().act('dismiss-device'), { cls: 'ring-escape', fkey: 'r-escape' }),
        (dScope === 'group' || sScope === 'group') ? h('p', { class: 'ring-note' }, icon(offline ? 'wifioff' : 'info', 18),
          offline ? '오프라인이에요. 이 기기는 바로 멈추고, 그룹 전달은 연결되면 보내요(확인 전까지 ‘원격 미확인’).' : '그룹 전달은 동의한 멤버의 기기에만, 네트워크 상태에 따라 늦을 수 있어요.') : null));
    requestAnimationFrame(() => {
      if (M.reduced()) return;
      M.animate(timeEl, [{ transform: 'translateY(-28px) scale(.86)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: M.dur('pop'), easing: M.ease('pop'), fill: 'none' });
      scr.querySelectorAll('.ring-act').forEach((el, i) => M.animate(el, [{ transform: 'translateY(48px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: M.dur('sheet'), easing: M.ease('sheet'), delay: 120 + i * 80 }));
    });
    return scr;
  }

  /* ───────────── 해제 축하(레슨 완료 화면 패턴) ───────────── */
  function done(p) {
    const n = S.streak();
    const g = p.groupId ? st().groups.find((x) => x.id === p.groupId) : null;
    const title = h('h1', { class: 'cele-title', tabindex: '-1' }, p.scope === 'device' ? '이 기기에서 해제했어요' : '해제했어요!');
    const numEl = h('b', { class: 'stat-num' }, String(n));
    const stats = h('div', { class: 'stats' },
      h('div', { class: 'stat stat-mint' }, h('span', { class: 'stat-h' }, '해제 시각'), h('span', { class: 'stat-v' }, icon('check', 20), h('b', { class: 'stat-num' }, p.at || '—'))),
      h('div', { class: 'stat stat-sun' }, h('span', { class: 'stat-h' }, '스누즈'), h('span', { class: 'stat-v' }, icon('snooze', 20), h('b', { class: 'stat-num' }, (p.snoozes || 0) + '회'))),
      h('div', { class: 'stat stat-brand' }, h('span', { class: 'stat-h' }, '연속 해제'), h('span', { class: 'stat-v' }, icon('flame', 20), numEl, h('b', { class: 'stat-unit' }, '일'))));
    const week = h('ol', { class: 'week', 'aria-label': '이번 주 직접 해제한 날' }, S.weekDots().map((w) =>
      h('li', { class: ['wk', w.done && 'is-done', w.today && 'is-today', w.future && 'is-future'] },
        h('span', { class: 'wk-l' }, w.label), h('span', { class: 'wk-c', role: 'img', 'aria-label': w.label + (w.done ? ' 해제함' : ' 기록 없음') }, w.done ? icon('check', 18) : null))));
    let groupState = null;
    if (p.scope === 'group' && g) {
      const sent = A().ui.sendState === 'sent';
      groupState = h('div', { class: ['sendbox', sent ? 'is-sent' : 'is-sending'], role: 'status' },
        h('span', { class: 'sendbox-ic' }, icon(sent ? 'check' : 'send', 20)),
        h('span', null, sent ? '그룹 ' + g.name + '에 전달했어요 · 동의한 멤버에게만 적용' : (A().ui.offline ? '오프라인 · 연결되면 그룹에 보내요(원격 미확인)' : '그룹 ' + g.name + '에 전달 중…')));
    }
    const shareMsg = g && g.myShare ? '응답 공개가 켜져 있어 그룹 공개 멤버에게 ‘해제함’이 보여요.' : '이 기록은 나만 봐요. 그룹에는 공개되지 않아요.';
    const scr = h('section', { class: 'scr scr-full cele' },
      h('div', { class: 'cele-body' },
        h('div', { class: 'cele-badge cele-badge-mint' }, icon('check', 56)),
        title,
        h('p', { class: 'cele-sub' }, '좋은 하루 보내요.'),
        stats, week, groupState,
        ui.note('해제는 기상 증명이 아니에요. ' + shareMsg, 'plain', 'info'),
        h('p', { class: 'tag-suggest' }, ui.badge('제안', 'sun', 'sparkle'), ' ‘연속 해제’·주간 체크는 PRD에 없는 내 기록 표시 제안이에요.')),
      h('div', { class: 'ob-foot' },
        ui.btn('계속', { tone: 'brand', size: 'l', onClick: () => A().go('today', {}, 'tab'), fkey: 'c-next' }),
        ui.link('기록 보기', () => A().go('history', {}, 'tab'))));
    if (!A().ui.celebrated) {
      A().ui.celebrated = true;
      requestAnimationFrame(() => {
        M.pop(scr.querySelector('.cele-badge'), 0, 0.3); M.pop(title, 120);
        scr.querySelectorAll('.stat').forEach((s, i) => M.pop(s, 240 + i * 90));
        scr.querySelectorAll('.wk.is-done .wk-c').forEach((c, i) => M.pop(c, 560 + i * 70, 0.2));
        M.countUp(numEl, n, 700);
        M.confetti(scr, { originY: 0.2 });
      });
    }
    return scr;
  }

  /* 시험 울림 결과: 실제로 들렸는지 사용자 확인으로만 기록 */
  function testDone() {
    return h('section', { class: 'scr scr-full ob' },
      h('div', { class: 'ob-pad' }),
      ui.bubble('실제로 소리가 들렸나요?'),
      h('div', { class: 'choices', role: 'group', 'aria-label': '시험 울림 결과' },
        ui.choice('네, 잘 들렸어요', { ic: 'check', onClick: () => A().testResult(true), fkey: 'tr-y' }),
        ui.choice('아니요, 안 들렸어요', { ic: 'x', onClick: () => A().testResult(false), fkey: 'tr-n' })),
      ui.note('예약이 됐다고 해서 울린 것은 아니에요. 들렸다고 확인한 경우에만 ‘시험 성공’으로 기록해요.', 'sky', 'info'));
  }

  /* ───────────── 함께 ───────────── */
  /* 협동 진행 바: 공개 멤버(내가 공개 중이면 나 포함)의 '본인 행동'만 센다. 그룹 명령 적용·자동 종료는 응답으로 세지 않는다 */
  const OWN = new Set(['dismiss', 'snooze']);
  function groupResp(g) {
    const r = (st().round || {})[g.id] || {};
    const pub = g.members.filter((m) => m.share);
    const ids = pub.map((m) => m.id).concat(g.myShare ? ['me'] : []);
    const responded = ids.filter((id) => OWN.has(r[id])).length;
    return { r, pub, total: ids.length, responded, priv: g.members.length - pub.length };
  }

  function groups() {
    const s = st();
    if (!s.signedIn) {
      return h('section', { class: 'scr scr-tab' },
        h('h1', { class: 'disp', tabindex: '-1' }, '함께'),
        h('div', { class: 'locked' },
          h('div', { class: 'locked-art' }, icon('group', 64), h('span', { class: 'locked-lock' }, icon('lock', 26))),
          h('p', { class: 'locked-t' }, '그룹은 계정이 있어야 써요'),
          h('p', { class: 'locked-s' }, '만 16세 이상이면 Google 계정으로 시작할 수 있어요. 내 알람은 로그인 없이 계속 쓸 수 있어요.'),
          ui.btn('계정으로 시작하기', { tone: 'brand', size: 'l', onClick: () => A().ageGate(() => A().rerender()), fkey: 'g-login' }),
          ui.link('초대 링크로 왔어요', () => A().go('invite', { step: 1 }, 'push'), { ic: 'link' })));
    }
    return h('section', { class: 'scr scr-tab' },
      h('h1', { class: 'disp', tabindex: '-1' }, '함께'),
      s.invite ? h('div', { class: 'invcard' },
        h('span', { class: 'invcard-ic' }, icon('message', 26)),
        h('div', { class: 'invcard-txt' }, h('b', null, '초대가 왔어요'), h('span', null, s.invite.from + '님 · ' + s.invite.group)),
        ui.btn('보기', { tone: 'sun', size: 's', full: false, onClick: () => A().go('invite', { step: 1 }, 'push') })) : null,
      ui.sectionHead('내 그룹 ' + s.groups.length + '개'),
      h('ul', { class: 'glist' }, s.groups.map((g) => {
        const ga = s.alarms.filter((a) => a.groupId === g.id);
        const joined = ga.filter((a) => a.joined).length;
        const nxt = ga.filter((a) => a.on).map((a) => ({ a, at: S.nextFire(a) })).filter((x) => x.at).sort((x, y) => x.at - y.at)[0];
        const { total, responded } = groupResp(g);
        const all = [{ name: s.me.display || '나' }, ...g.members];
        return h('li', null, h('button', { type: 'button', class: ['gcard', 'gcard-' + g.tone], onClick: () => A().go('group', { id: g.id }, 'push'), 'aria-label': g.name + ' 그룹 열기' },
          h('span', { class: 'gcard-head' }, h('b', null, g.name), h('span', null, '멤버 ' + all.length + '명 · ' + (g.role === 'admin' ? '관리자' : '멤버'))),
          h('span', { class: 'gcard-body' },
            h('span', { class: 'gcard-row' }, icon('bell', 18), nxt ? '다음 ' + S.whenText(nxt.at) + ' · ' + nxt.a.label : '예정된 알람 없음'),
            h('span', { class: 'gcard-row' }, icon('check', 18), '내 참여 ' + joined + ' / ' + ga.length + ' 알람'),
            h('span', { class: 'stack' }, all.slice(0, 4).map((m) => ui.avatar(m.name, { size: 's', ring: true })), all.length > 4 ? h('span', { class: 'stack-more' }, '+' + (all.length - 4)) : null),
            total ? h('span', { class: 'gcard-prog' }, h('span', { class: 'gcard-pl' }, '지금 회차 · 공개 멤버 ' + responded + '/' + total + ' 응답'),
              ui.progress(responded, total, { tone: g.tone, size: 's', label: g.name + ' 공개 멤버 응답', key: 'gl-' + g.id })) : null),
          h('span', { class: 'gcard-chev', 'aria-hidden': 'true' }, icon('chev', 22))));
      })),
      h('button', { type: 'button', class: 'dashed', onClick: () => A().createGroup() }, h('span', { class: 'dashed-ic' }, icon('plus', 24)), '새 그룹 만들기'));
  }

  const RESP = {
    dismiss: ['해제함', 'mint', 'check'], snooze: ['스누즈 중', 'sun', 'snooze'], groupApplied: ['그룹 명령 적용', 'brand-line', 'send'],
    pending: ['응답 전', 'mute', 'clock'], timeout: ['자동 종료', 'mute', 'clock'],
  };

  function group(p) {
    const s = st(); const g = s.groups.find((x) => x.id === p.id);
    if (!g) return h('section', { class: 'scr' }, ui.appBar('그룹', { onBack: () => A().back() }), h('p', { class: 'hint' }, '그룹을 찾을 수 없어요.'));
    const ga = s.alarms.filter((a) => a.groupId === g.id);
    const { r, total: pubTotal, responded, priv } = groupResp(g);
    const ra = s.alarms.find((a) => a.id === r.alarmId);
    const total = g.members.length + 1;
    const allDone = pubTotal > 0 && responded === pubTotal;
    const meState = r.me || 'pending';
    const rows = [
      h('li', { class: 'mrow' }, ui.avatar(g.myName || s.me.display || '나', { tone: 'brand' }),
        h('span', { class: 'mrow-n' }, h('b', null, (g.myName || s.me.display || '나') + ' (나)'), h('span', null, g.myShare ? '그룹에 공개 중' : '그룹에는 비공개 · 나만 보여요')),
        ui.badge(RESP[meState][0], RESP[meState][1], RESP[meState][2])),
      ...g.members.slice().sort((x, y) => (y.share ? 1 : 0) - (x.share ? 1 : 0) || x.name.localeCompare(y.name, 'ko')).map((m) => {
        if (!m.share) return h('li', { class: 'mrow is-private' }, ui.avatar(m.name, { lock: true, tone: 'mute' }), h('span', { class: 'mrow-n' }, h('b', null, m.name), h('span', null, '응답 공개 안 함')), ui.badge('비공개', 'mute', 'eyeoff'));
        const v = r[m.id] || 'pending';
        return h('li', { class: 'mrow' }, ui.avatar(m.name), h('span', { class: 'mrow-n' }, h('b', null, m.name), h('span', null, v === 'groupApplied' ? '다른 멤버의 그룹 해제가 적용됨(본인 응답 아님)' : '공개 멤버')),
          ui.badge(RESP[v][0], RESP[v][1], RESP[v][2]));
      }),
    ];
    const head = h('header', { class: ['ghead', 'ghead-' + g.tone] },
      h('div', { class: 'ghead-bar' }, ui.iconBtn('back', '뒤로', () => A().back(), { cls: 'ibtn-on', fkey: 'appbar-back' }),
        ui.iconBtn('link', '멤버 초대', () => A().go('invite-send', { id: g.id }, 'push'), { cls: 'ibtn-on' })),
      h('h1', { class: 'ghead-t', tabindex: '-1' }, g.name),
      h('p', { class: 'ghead-s' }, '멤버 ' + total + '명 · ' + (20 - total) + '자리 남음 · 내 역할 ' + (g.role === 'admin' ? '관리자' : '멤버')));
    return h('section', { class: 'scr scr-sub scr-group' }, head,
      h('div', { class: 'scr-body' },
        ui.sectionHead(ra ? '지금 회차 · ' + S.fmtTime(ra.h, ra.m) + ' ' + ra.label : '지금 회차', h('span', { class: 'sech-aside' }, icon('clock', 16), '업데이트 07:03')),
        h('div', { class: 'card quest' },
          h('div', { class: 'quest-head' },
            h('b', null, pubTotal ? '공개 멤버 ' + pubTotal + '명 중 ' + responded + '명 응답' : '공개한 멤버가 없어요'),
            allDone ? h('span', { class: 'quest-done' }, icon('sparkle', 18), '모두 응답 (제안)') : null),
          pubTotal ? ui.progress(responded, pubTotal, { tone: g.tone, label: '공개 멤버 응답', text: responded + ' / ' + pubTotal, key: 'gd-' + g.id }) : null,
          h('ul', { class: 'mlist' }, rows),
          h('p', { class: 'quest-foot' }, icon('eyeoff', 16), priv + '명은 현황 비공개예요. 그룹 명령 적용은 응답으로 세지 않고, 순위·늦은 사람 표시는 하지 않아요.')),
        ui.sectionHead('그룹 알람'),
        h('ul', { class: 'card rows' }, ga.map((a) => h('li', { class: 'grow' },
          h('button', { type: 'button', class: 'grow-main', onClick: () => A().editAlarm(a.id), 'aria-label': a.label + ' 내 설정' },
            h('b', { class: 'grow-time' }, S.fmtTime(a.h, a.m)), h('span', null, a.label + ' · ' + S.daysLabel(a.days)),
            h('span', { class: 'grow-badges' }, a.sync === 'pending' ? ui.badge('동기화 대기', 'sun', 'clock') : null, a.joined ? null : ui.badge('참여 안 함', 'mute'))),
          ui.sw(!!a.joined, a.label + ' 내 참여', (v) => A().toggleAlarm(a.id, v), { fkey: 'gsw-' + a.id })))),
        g.role === 'admin' ? ui.btn('그룹 알람 추가', { tone: 'ghost', ic: 'plus', onClick: () => A().editAlarm(null, { kind: 'group', groupId: g.id }) }) : ui.note('그룹 알람 추가·일정 수정은 관리자만 할 수 있어요.', 'plain', 'lock'),
        ui.sectionHead('내 공개 설정'),
        h('div', { class: 'card' }, ui.swRow('내 해제·스누즈를 그룹에 공개', '기본 꺼짐. 끄면 지난 기록도 그룹에서 숨겨요.', !!g.myShare, (v) => A().setShare(g.id, v), { fkey: 'share-' + g.id })),
        h('div', { class: 'gactions' },
          ui.btn('멤버 초대', { tone: 'ghost', ic: 'link', onClick: () => A().go('invite-send', { id: g.id }, 'push') }),
          ui.link('그룹 나가기', () => A().leaveGroup(g.id), { tone: 'rose', ic: 'door' }))));
  }

  /* ───────────── 초대 보내기 ───────────── */
  function inviteSend(p) {
    const s = st(); const g = s.groups.find((x) => x.id === p.id) || s.groups[0];
    if (!g) return h('section', { class: 'scr' });
    const total = g.members.length + 1;
    const shareBtn = (ic, label, msg) => h('div', { class: 'sharebtn' },
      h('button', { type: 'button', class: 'b3 b3-ghost b3-round', 'aria-label': label, onClick: () => A().toast(msg) }, icon(ic, 28)), h('span', { 'aria-hidden': 'true' }, label));
    return h('section', { class: 'scr scr-sub' },
      ui.appBar('멤버 초대', { onBack: () => A().back(), close: true }),
      h('div', { class: 'scr-body' },
        h('h2', { class: 'big-q' }, g.name + '에 함께할 멤버를 초대해요'),
        h('p', { class: 'muted' }, (20 - total) + '자리 남았어요 · 초대 링크는 7일 뒤 만료'),
        h('div', { class: 'sharerow' }, shareBtn('copy', '링크 복사', '초대 링크를 복사했어요(시안)'), shareBtn('message', '메시지', '메시지 앱을 열어요(시안)'), shareBtn('share', '공유', '공유 시트를 열어요(시안)')),
        h('div', { class: 'linkbox' }, icon('link', 20), h('span', { class: 'linkbox-t' }, 'letsalarm.example/i/7KQ2-M9XD')),
        ui.note('링크를 눌러도 바로 가입되지 않아요. 미리보기 → 만 16세 확인·로그인 → 가입 순서이고, 가입해도 알람은 모두 꺼진 채로 시작해요.', 'brand', 'info'),
        ui.sectionHead('멤버 ' + total + '명'),
        h('ul', { class: 'card rows' },
          h('li', { class: 'mrow' }, ui.avatar(s.me.display || '나', { tone: 'brand' }), h('span', { class: 'mrow-n' }, h('b', null, (s.me.display || '나') + ' (나)'), h('span', null, g.role === 'admin' ? '관리자' : '멤버'))),
          g.members.map((m) => h('li', { class: 'mrow' }, ui.avatar(m.name), h('span', { class: 'mrow-n' }, h('b', null, m.name), h('span', null, '멤버')))),
          [0, 1].map(() => h('li', { class: 'mrow is-slot' }, h('span', { class: 'av av-slot', 'aria-hidden': 'true' }, icon('plus', 20)), h('span', { class: 'mrow-n' }, h('b', null, '빈 자리'), h('span', null, '초대를 기다려요')))))));
  }

  /* ───────────── 초대 미리보기 → 참여 고르기 ───────────── */
  function invite(p) {
    const s = st(); const inv = s.invite;
    if (!inv) return h('section', { class: 'scr scr-sub' }, ui.appBar('초대', { onBack: () => A().back(), close: true }), h('div', { class: 'scr-body' }, h('p', { class: 'muted' }, '받은 초대가 없어요.')));
    const step = p.step || 1;
    const d = A().ui.join;
    if (step === 2) {
      const n = d.picked.length;
      return h('section', { class: 'scr scr-full ob' },
        ui.stepHeader(2, 2, () => A().go('invite', { step: 1 }, 'pop')),
        ui.bubble('어떤 알람에 참여할까요? 고른 알람만 이 기기에서 울려요.'),
        h('div', { class: 'choices', role: 'group', 'aria-label': '참여할 알람' }, inv.alarms.map((a) => ui.choice(S.fmtTime(a.h, a.m) + ' ' + a.label, {
          role: 'checkbox', sub: S.daysLabel(a.days), selected: d.picked.includes(a.id), fkey: 'j-' + a.id,
          onClick: () => { d.picked = d.picked.includes(a.id) ? d.picked.filter((x) => x !== a.id) : [...d.picked, a.id]; A().rerender(); } }))),
        ui.note('처음엔 모두 꺼져 있어요. 나중에 그룹 화면에서 언제든 바꿀 수 있어요.', 'plain', 'info'),
        h('div', { class: 'ob-foot' },
          ui.btn(n ? n + '개 알람 참여하기' : '참여할 알람을 골라요', { tone: 'brand', size: 'l', disabled: !n, onClick: () => A().joinInvite(), fkey: 'j-go' }),
          ui.link('나중에 고를게요', () => A().joinInvite(true))));
    }
    return h('section', { class: 'scr scr-sub' },
      ui.appBar('초대 미리보기', { onBack: () => A().back(), close: true }),
      h('div', { class: 'scr-body' },
        h('div', { class: 'invhero' }, ui.avatar(inv.group, { size: 'xl', tone: 'sky' }),
          h('h2', { class: 'big-q' }, inv.group), h('p', { class: 'muted' }, inv.from + '님이 초대했어요')),
        h('div', { class: 'stats' },
          h('div', { class: 'stat stat-sky' }, h('span', { class: 'stat-h' }, '멤버'), h('span', { class: 'stat-v' }, icon('group', 20), h('b', { class: 'stat-num' }, inv.members + '명'))),
          h('div', { class: 'stat stat-brand' }, h('span', { class: 'stat-h' }, '알람'), h('span', { class: 'stat-v' }, icon('bell', 20), h('b', { class: 'stat-num' }, inv.alarms.length + '개'))),
          h('div', { class: 'stat stat-sun' }, h('span', { class: 'stat-h' }, '만료'), h('span', { class: 'stat-v' }, icon('clock', 20), h('b', { class: 'stat-num' }, '7일')))),
        ui.sectionHead('가입하면 멤버에게 보이는 것'),
        h('ul', { class: 'card rows bullets' },
          h('li', null, icon('user', 20), h('span', null, '표시 이름')),
          h('li', null, icon('check', 20), h('span', null, '알람별 참여 여부')),
          h('li', null, icon('eyeoff', 20), h('span', null, '해제·스누즈는 ‘응답 공개’를 켤 때만(기본 꺼짐)'))),
        h('label', { class: 'field' }, h('span', { class: 'field-l' }, '그룹에서 쓸 표시 이름'),
          h('input', { class: 'input', type: 'text', maxlength: '20', value: d.name, placeholder: '예: 지우', 'data-fkey': 'j-name', onInput: (e) => { d.name = e.target.value; } }))),
      h('div', { class: 'sticky-foot' },
        ui.btn('가입하기', { tone: 'brand', size: 'l', fkey: 'j-join', onClick: (e) => {
          if (!d.name.trim()) { M.shake(e.currentTarget.closest('.scr').querySelector('.field')); A().toast('표시 이름을 적어 주세요'); return; }
          A().ageGate(() => A().go('invite', { step: 2 }, 'push'));
        } }),
        ui.link('거절', () => { st().invite = null; S.save(); A().toast('초대를 거절했어요'); A().go('groups', {}, 'pop'); })));
  }

  /* ───────────── 기록 ───────────── */
  const HT = {
    dismiss: ['해제', 'mint', 'check'], snooze: ['스누즈', 'sun', 'snooze'], timeout: ['자동 종료(미응답)', 'mute', 'clock'],
    groupApplied: ['그룹 명령 적용', 'brand-line', 'send'], test: ['시험 울림', 'sky', 'sparkle'], unknown: ['결과 미확인', 'mute', 'info'],
  };
  function history() {
    const s = st(); const f = A().ui.histFilter || 'all';
    const items = s.history.filter((e) => f === 'all' || e.type === f).sort((x, y) => y.ts - x.ts);
    const byDay = new Map();
    for (const e of items) { const k = S.dayKey(new Date(e.ts)); if (!byDay.has(k)) byDay.set(k, []); byDay.get(k).push(e); }
    const dayTitle = (ts) => {
      const d = new Date(ts); const t = new Date(); const y = new Date(); y.setDate(t.getDate() - 1);
      if (S.dayKey(d) === S.dayKey(t)) return '오늘';
      if (S.dayKey(d) === S.dayKey(y)) return '어제';
      return (d.getMonth() + 1) + '월 ' + d.getDate() + '일 ' + S.DAY_FULL[d.getDay()];
    };
    const n = S.streak();
    const filters = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '자동 종료'], ['groupApplied', '그룹 명령'], ['test', '시험']];
    return h('section', { class: 'scr scr-tab' },
      h('h1', { class: 'disp', tabindex: '-1' }, '기록'),
      h('div', { class: 'card streak' },
        h('div', { class: 'streak-top' },
          h('span', { class: 'streak-flame' }, icon('flame', 34)),
          h('div', { class: 'streak-n' }, h('b', null, n + '일'), h('span', null, '직접 해제 연속')),
          ui.badge('제안', 'sun', 'sparkle')),
        h('ol', { class: 'week', 'aria-label': '이번 주 직접 해제한 날' }, S.weekDots().map((w) =>
          h('li', { class: ['wk', w.done && 'is-done', w.today && 'is-today', w.future && 'is-future'] },
            h('span', { class: 'wk-l' }, w.label), h('span', { class: 'wk-c', role: 'img', 'aria-label': w.label + (w.done ? ' 해제함' : ' 기록 없음') }, w.done ? icon('check', 18) : null)))),
        h('p', { class: 'hint' }, '나만 보는 기록이에요. 해제는 기상 증명이 아니고, 그룹 명령 적용은 세지 않아요.')),
      h('div', { class: 'fchips', role: 'radiogroup', 'aria-label': '기록 종류' }, filters.map(([k, l]) =>
        h('button', { type: 'button', role: 'radio', 'aria-checked': f === k ? 'true' : 'false', class: ['fchip', f === k && 'is-on'], 'data-fkey': 'hf-' + k,
          onClick: () => { A().ui.histFilter = k; A().rerender(); } }, l))),
      items.length ? [...byDay.values()].map((list) => h('div', { class: 'hday' },
        ui.sectionHead(dayTitle(list[0].ts)),
        h('ul', { class: 'card rows' }, list.map((e) => {
          const [t, tone, ic] = HT[e.type] || HT.unknown;
          const sub = e.type === 'groupApplied' ? (e.by || '다른 멤버') + '님의 그룹 해제가 적용됨 · 내 응답으로 세지 않아요'
            : e.type === 'test' ? (e.heard === true ? '들렸다고 확인함' : e.heard === false ? '안 들렸다고 답함 · 준비 상태 확인 필요' : '결과 미확인')
              : e.type === 'timeout' ? '10분 동안 응답이 없어 이 기기에서 멈춤'
                : (e.scope === 'group' ? '범위 그룹 전체(동의한 멤버)' : e.scope === 'device' ? '이 기기만' : '범위 내 기기만');
          return h('li', { class: 'hrow' }, h('span', { class: ['htile', 'htile-' + tone] }, icon(ic, 22)),
            h('span', { class: 'hrow-n' }, h('b', null, (e.label || '알람') + ' · ' + t), h('span', null, sub)),
            h('span', { class: 'hrow-r' }, h('b', null, S.fmtTs(e.ts)), ui.badge(e.src === 'account' ? '계정' : '이 기기', 'plain')));
        })))) : h('div', { class: 'locked' },
        h('div', { class: 'locked-art' }, icon('history', 60), h('span', { class: 'locked-lock' }, icon('lock', 24))),
        h('p', { class: 'locked-t' }, f === 'all' ? '아직 기록이 없어요' : '이 종류의 기록이 없어요'),
        h('p', { class: 'locked-s' }, '알람이 울리고 해제·스누즈하면 여기에 남아요.')));
  }

  /* ───────────── 프로필·설정 ───────────── */
  function profile() {
    const s = st();
    const issues = [['정확한 알람', 'ok'], ['알림', s.notif === 'granted' ? 'ok' : 'warn'], ['전체 화면 알림', 'ok'], ['알람 음량', 'ok'], ['배터리 최적화 예외', s.battery === 'warn' ? 'warn' : 'ok']];
    return h('section', { class: 'scr scr-sub' },
      h('header', { class: 'phead' },
        h('div', { class: 'ghead-bar' }, ui.iconBtn('back', '뒤로', () => A().back(), { fkey: 'appbar-back' }), h('span', { class: 'ibtn-ph' })),
        ui.avatar(s.me.display || '나', { tone: 'brand', size: 'xl' }),
        h('h1', { class: 'phead-t', tabindex: '-1' }, s.signedIn ? (s.me.display || '나') : '로그인 없이 사용 중'),
        h('p', { class: 'muted' }, s.signedIn ? 'Google 계정 · 만 16세 이상 확인함' : '알람은 이 기기에만 저장돼요')),
      h('div', { class: 'scr-body' },
        h('div', { class: 'ovgrid' },
          h('div', { class: 'ov' }, icon('bell', 22), h('b', null, String(s.alarms.length)), h('span', null, '알람')),
          h('div', { class: 'ov' }, icon('group', 22), h('b', null, String(s.groups.length)), h('span', null, '그룹')),
          h('div', { class: 'ov' }, icon('phone', 22), h('b', null, '1 / 5'), h('span', null, '알람 기기'))),
        !s.signedIn ? ui.btn('계정으로 시작하기 (만 16세 이상)', { tone: 'brand', onClick: () => A().ageGate(() => A().rerender()) }) : null,
        ui.sectionHead('울림 준비 상태'),
        h('ul', { class: 'card rows' }, issues.map(([l, v]) => h('li', { class: 'crow' }, h('span', { class: ['htile', v === 'ok' ? 'htile-mint' : 'htile-sun'] }, icon(v === 'ok' ? 'check' : 'warn', 20)),
          h('span', { class: 'hrow-n' }, h('b', null, l), h('span', null, v === 'ok' ? '정상' : '확인 필요')),
          v === 'ok' ? null : ui.btn('해결', { tone: 'sun', size: 's', full: false, onClick: () => A().fixIssue(l) })))),
        ui.btn('1분 시험 울림', { tone: 'sky', ic: 'bell', onClick: () => A().testRing() }),
        s.signedIn ? [ui.sectionHead('그룹별 응답 공개'),
          h('div', { class: 'card' }, s.groups.map((g) => ui.swRow(g.name, '내 해제·스누즈를 공개 멤버에게 보여 줘요', !!g.myShare, (v) => A().setShare(g.id, v), { fkey: 'pshare-' + g.id })))] : null,
        ui.sectionHead('기기'),
        h('ul', { class: 'card rows' },
          h('li', { class: 'crow' }, h('span', { class: 'htile htile-brand' }, icon('phone', 20)), h('span', { class: 'hrow-n' }, h('b', null, 'Pixel 8 · 이 기기'), h('span', null, '알람 받음 · 적용 revision 12 · 방금'))),
          h('li', { class: 'crow' }, h('span', { class: 'htile htile-mute' }, icon('laptop', 20)), h('span', { class: 'hrow-n' }, h('b', null, '웹 브라우저'), h('span', null, '관리 전용 · 알람 기기 아님')))),
        ui.sectionHead('계정·데이터'),
        h('ul', { class: 'card rows' },
          h('li', { class: 'crow' }, h('span', { class: 'hrow-n' }, h('b', null, '언어 · 형식'), h('span', null, '한국어 · 24시간 · Asia/Seoul'))),
          h('li', { class: 'crow' }, h('span', { class: 'hrow-n' }, h('b', null, '내 데이터 내보내기(JSON)'), h('span', null, '내 정의·설정·응답만. 다른 사람 데이터 제외')), ui.btn('내보내기', { tone: 'ghost', size: 's', full: false, onClick: () => A().toast('내보내기 파일을 준비했어요(시안)') })),
          h('li', { class: 'crow' }, h('span', { class: 'hrow-n' }, h('b', null, '운영자·문의'), h('span', null, '출시 전 입력')))),
        s.signedIn ? ui.link('로그아웃', () => A().signOut(), { tone: 'rose', ic: 'door' }) : null));
  }

  window.LA.screens = { onboard, today, edit, ring, done, testDone, groups, group, 'invite-send': inviteSend, invite, history, profile, timeEditor, dayChips };
})();
