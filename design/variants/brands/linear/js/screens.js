/* Android 앱 화면(시안) — Linear iOS의 패턴: 왼쪽 정렬 제목 + 오른쪽 원형 버튼 캡슐, 상태별 그룹 목록,
   원형 진행 상태 아이콘, 속성 칩 줄, 활동 타임라인, 떠 있는 탭 알약 + 분리된 원형 버튼. */
'use strict';

const Screens = (() => {
  const { h, icon, status, resp, sw, seg, avatar, chip, badge } = D;
  const S = () => Store.s;

  /* ---------- 공통 조각 ---------- */
  function iconBtn(name, label, onclick, opts) {
    const o = opts || {};
    return h('button', { class: 'ibtn' + (o.class ? ' ' + o.class : ''), type: 'button', 'aria-label': label, onclick, 'data-k': o.k || 'ib:' + label, 'aria-haspopup': o.popup ? 'menu' : null },
      h('span', { class: 'ibtn-face' }, icon(name, o.size || 20), o.dot ? h('span', { class: 'ibtn-dot dot-' + o.dot, 'aria-hidden': 'true' }) : null));
  }
  function appBar(title, o) {
    o = o || {};
    return h('header', { class: 'abar' + (o.back ? ' abar-back' : '') },
      o.back ? iconBtn('chevL', '뒤로', () => App.back(), { k: 'back' }) : null,
      h('div', { class: 'abar-titles' },
        o.kicker ? h('p', { class: 'abar-kicker', text: o.kicker }) : null,
        h('h1', { class: 'abar-title', tabindex: '-1', 'data-k': 'title' }, title),
        o.sub ? h('p', { class: 'abar-sub', text: o.sub }) : null),
      o.right && o.right.length ? h('div', { class: 'capsule' }, o.right) : null);
  }
  function sectionHead(title, o) {
    o = o || {};
    return h('div', { class: 'shead' },
      h('h2', { class: 'shead-title' }, o.icon ? status(o.icon, { size: 14, label: false }) : null, title, o.count != null ? h('span', { class: 'shead-count', text: String(o.count) }) : null),
      o.action || null);
  }
  function list(rows, o) { return h('div', { class: 'list' + (o && o.class ? ' ' + o.class : '') }, rows); }
  function note(text, tone, ic) {
    return h('p', { class: 'note note-' + (tone || 'mute') }, icon(ic || 'info', 16), h('span', { text }));
  }
  function empty(art, title, body, actions) {
    return h('div', { class: 'empty' }, emptyArt(art), h('p', { class: 'empty-title', text: title }), body ? h('p', { class: 'empty-body', text: body }) : null,
      actions ? h('div', { class: 'empty-actions' }, actions) : null);
  }
  /* 빈 상태 그림: 고유 일러스트 대신 1px 선으로 그린 단순 도형(자체 제작) */
  function emptyArt(kind) {
    const s = D.svg('svg', { viewBox: '0 0 120 80', width: 120, height: 80, class: 'empty-art', 'aria-hidden': 'true', fill: 'none' });
    const L = (d) => s.appendChild(D.svg('path', { d, 'stroke-width': 1.2 }));
    if (kind === 'clock') {
      s.appendChild(D.svg('circle', { cx: 60, cy: 42, r: 26, 'stroke-width': 1.2 }));
      s.appendChild(D.svg('circle', { cx: 60, cy: 42, r: 20, 'stroke-width': 1, 'stroke-dasharray': '2 3' }));
      L('M60 30v12l8 5'); L('M38 18l-6-5'); L('M82 18l6-5'); L('M44 70l-4 5'); L('M76 70l4 5');
    } else if (kind === 'group') {
      s.appendChild(D.svg('rect', { x: 22, y: 20, width: 44, height: 44, rx: 10, 'stroke-width': 1.2 }));
      s.appendChild(D.svg('rect', { x: 54, y: 14, width: 44, height: 44, rx: 10, 'stroke-width': 1.2, 'stroke-dasharray': '3 3' }));
      L('M36 46a8 8 0 0 1 16 0'); s.appendChild(D.svg('circle', { cx: 44, cy: 35, r: 5, 'stroke-width': 1.2 }));
    } else {
      L('M20 40l12-22h56l12 22v22a6 6 0 0 1-6 6H26a6 6 0 0 1-6-6z'); L('M20 40h24l4 8h24l4-8h24');
      L('M34 30h52'); L('M38 24h44');
    }
    return s;
  }
  function kindChip(a) {
    if (a.kind === 'group') { const g = Store.group(a.groupId); return chip([groupSquare(g, 'xs'), g ? g.name : '그룹'], { class: 'chip-group' }); }
    return chip([icon('user', 14), '개인']);
  }
  function groupSquare(g, size) {
    return h('span', { class: 'gsq gsq-' + ((g && g.tone) || 0) + ' gsq-' + (size || 'm'), 'aria-hidden': 'true', text: g ? g.name.slice(0, 1) : '?' });
  }
  function devIcon(d) { return icon(d.kind === 'tablet' ? 'tablet' : d.kind === 'web' ? 'globe' : 'phone', 18); }
  function statusLabel(st) { return status.meta[st] ? status.meta[st].label : st; }

  function alarmBadges(a) {
    const b = [];
    const st = Store.applyState(a);
    if (!a.enabled) b.push(badge('꺼짐'));
    else if (a.kind === 'group' && !a.participating) b.push(badge('참여 안 함'));
    if (a.occ.state === 'snoozed') b.push(badge('스누즈 중', 'amber'));
    if (Store.armed(a) && (st === 'queued' || st === 'saved')) b.push(badge(S().online ? '동기화 중' : '동기화 대기', 'amber'));
    if (Store.armed(a) && st === 'failed') b.push(badge('일부 기기 실패', 'red'));
    if (a.remoteUnconfirmed) b.push(badge('원격 미확인', 'amber'));
    if (a.tz !== 'Asia/Seoul') b.push(badge('다른 시간대 · ' + Store.zoneName(a.tz), 'cyan'));
    return b;
  }

  function alarmRow(a) {
    const st = Store.applyState(a);
    const g = a.kind === 'group' ? Store.group(a.groupId) : null;
    const on = a.kind === 'group' ? a.participating && a.enabled : a.enabled;
    const meta = [Store.days(a.days), g ? g.name : '개인'].join(' · ');
    return h('div', { class: 'row arow' + (Store.armed(a) ? '' : ' is-off'), 'data-stagger': '' },
      h('button', { class: 'row-main', type: 'button', 'data-k': 'alarm:' + a.id, onclick: () => App.go('edit', { id: a.id }),
        'aria-label': Store.time(a.hour, a.minute) + ' ' + (a.name || '알람') + ', ' + meta + ', ' + statusLabel(st) },
        status(st, { key: 'ar:' + a.id, label: false }),
        h('span', { class: 'arow-time', text: Store.time(a.hour, a.minute) }),
        h('span', { class: 'arow-body' },
          h('span', { class: 'arow-name', text: a.name || '알람' }),
          h('span', { class: 'arow-meta' }, h('span', { text: meta }), alarmBadges(a)))),
      sw(on, (a.kind === 'group' ? '내 참여: ' : '켜기: ') + (a.name || '알람'), () => Act.toggleAlarm(a.id), { k: 'sw:' + a.id }));
  }

  function liveStrip() {
    const s = S();
    if (!s.loggedIn) {
      return h('div', { class: 'live live-local' }, icon('phone', 16),
        h('span', { class: 'live-text', text: '로그인 없이 이 기기에서만 울려요' }),
        h('button', { class: 'link-btn', type: 'button', text: '계정·그룹(16+)', onclick: () => Act.startAccount() }));
    }
    if (!s.online) {
      return h('button', { class: 'live live-off', type: 'button', onclick: () => App.go('devices') }, icon('wifiOff', 16),
        h('span', { class: 'live-text', text: '오프라인 · 변경은 이 기기에 먼저 저장, 연결되면 전달' }), icon('chevR', 16));
    }
    const devs = Store.receivers();
    return h('button', { class: 'live', type: 'button', 'data-k': 'live', onclick: () => App.go('devices'), 'aria-label': '실시간 동기화 중, 알람 받을 기기 ' + devs.length + '대. 기기·준비 상태 열기' },
      h('span', { class: 'live-dot', 'aria-hidden': 'true' }),
      h('span', { class: 'live-text', text: '실시간 동기화 · 내 기기 ' + devs.length + '대' }),
      h('span', { class: 'av-stack' }, devs.map((d, i) => avatar(d.kind === 'tablet' ? 'T' : 'P', i + 4, { size: 's', live: d.current || d.seen < 5 }))),
      icon('chevR', 16));
  }

  function heroCard() {
    const n = Store.nextArmed();
    if (!n) return null;
    const { a, o } = n;
    const st = Store.applyState(a);
    const c = Store.applyCount(a);
    const conv = Store.inMyZone(a, o);
    return h('section', { class: 'hero card', 'aria-label': '다음 울림' },
      h('div', { class: 'hero-top' },
        h('span', { class: 'hero-kicker' }, h('span', { class: 'hero-pulse', 'aria-hidden': 'true' }), o.snoozed ? '스누즈 후 다시 울림' : '다음 울림'),
        h('span', { class: 'hero-left', text: Store.left(o.minutes) })),
      h('button', { class: 'hero-main', type: 'button', 'data-k': 'hero', onclick: () => App.go('edit', { id: a.id }), 'aria-label': '다음 울림 ' + Store.when(o) + ' ' + Store.time(o.hour, o.minute) + ' ' + (a.name || '알람') + ' 편집' },
        h('span', { class: 'hero-time', text: Store.time(o.hour, o.minute) }),
        h('span', { class: 'hero-name' }, h('strong', { text: a.name || '알람' }), ' · ' + Store.when(o) + ' · ' + Store.days(a.days))),
      conv ? h('p', { class: 'hero-conv', text: '내 시간대(서울) ' + Store.time(conv.hour, conv.minute) + ' · ' + Store.zoneName(a.tz) + ' 기준 ' + Store.time(o.hour, o.minute) }) : null,
      h('div', { class: 'chips' },
        kindChip(a),
        chip([icon('globe', 14), Store.zoneName(a.tz)]),
        chip([status(st, { size: 14, key: 'hero:' + a.id, label: false }), S().loggedIn ? '기기 ' + c.done + '/' + c.total + ' ' + statusLabel(st) : '이 기기에 예약'],
          { onclick: () => App.go('devices'), k: 'hero-dev', label: '적용 기기 ' + c.done + '/' + c.total + ', ' + statusLabel(st) + '. 기기 상태 보기' })));
  }

  function snoozedCards() {
    return S().alarms.filter((a) => a.occ.state === 'snoozed').map((a) => {
      const left = Math.max(0, a.occ.snoozeUntil - Date.now());
      return h('section', { class: 'snz card', 'aria-label': '스누즈 중' },
        h('div', { class: 'snz-head' }, resp('snooze'), h('span', { class: 'snz-title' }, h('strong', { text: a.name || '알람' }), ' 스누즈 중'),
          h('span', { class: 'snz-count mono', 'data-countdown': String(a.occ.snoozeUntil), text: mmss(left) })),
        h('p', { class: 'snz-meta', text: '스누즈 ' + a.occ.snoozeCount + '/3 · ' + (a.snoozeScope === 'group' ? '그룹 전체(동의한 멤버)' : '내 기기만') }),
        h('div', { class: 'snz-actions' },
          h('button', { class: 'btn btn-ghost', type: 'button', text: '지금 다시 울리기 (시연)', 'data-k': 'rering', onclick: () => Act.ring(a.id) }),
          h('button', { class: 'btn btn-quiet', type: 'button', text: '해제 (이 기기만)', onclick: () => Act.dismissSnoozed(a.id) })));
    });
  }
  function mmss(ms) { const t = Math.ceil(ms / 1000); return Math.floor(t / 60) + ':' + Store.pad(t % 60); }

  function readyStrip() {
    const issues = Store.readyIssues();
    const total = Object.keys(S().readiness).length;
    const st = issues.some((k) => S().readiness[k] === 'problem') ? 'problem' : issues.length ? 'limited' : 'ok';
    return h('button', { class: 'ready card', type: 'button', 'data-k': 'ready', onclick: () => App.go('devices') },
      status(st, { size: 18, label: false }),
      h('span', { class: 'ready-body' }, h('span', { class: 'ready-title', text: '울림 준비 ' + (total - issues.length) + '/' + total }),
        h('span', { class: 'ready-meta', text: issues.length ? '확인 필요 ' + issues.length + ' · 1분 시험 울림' : '모두 정상 · 1분 시험 울림' })),
      icon('chevR', 16));
  }

  /* ---------- 오늘 ---------- */
  function today() {
    const s = S();
    const ui = App.ui;
    const issues = Store.readyIssues();
    const right = [
      iconBtn('shield', '기기·준비 상태' + (issues.length ? ', 확인 필요 ' + issues.length : ''), () => App.go('devices'), { dot: issues.length ? 'amber' : null, k: 'top-ready' }),
      h('button', { class: 'ibtn', type: 'button', 'aria-label': '계정·설정', 'data-k': 'top-me', onclick: () => App.go('settings') },
        h('span', { class: 'ibtn-face' }, s.user ? avatar(s.user.initial, 1, { size: 's' }) : icon('user', 20)))
    ];
    const z = Store.zonedNow('Asia/Seoul');
    const body = [];
    body.push(appBar('오늘', { sub: z.m + '월 ' + z.d + '일 ' + Store.DOW_FULL[z.dow], right }));
    body.push(liveStrip());
    if (!s.alarms.length) {
      body.push(empty('clock', '아직 알람이 없어요', '로그인 없이 바로 만들 수 있어요. 계정은 그룹을 쓸 때만 필요해요.', [
        h('button', { class: 'btn btn-primary', type: 'button', 'data-k': 'first-create', onclick: () => App.go('edit', { id: null }) }, icon('plus', 18), '바로 알람 만들기'),
        h('button', { class: 'btn btn-ghost', type: 'button', text: '계정·그룹으로 시작 (16+)', onclick: () => Act.startAccount() }),
        h('button', { class: 'btn btn-quiet', type: 'button', text: '초대 링크로 참여', onclick: () => App.go('invite', { id: 'inv-camp' }) })
      ]));
      return body;
    }
    body.push(snoozedCards());
    body.push(heroCard());
    body.push(readyStrip());
    const groupBy = ui.groupBy;
    const showOff = ui.showOff;
    body.push(sectionHead('알람', {
      count: s.alarms.length,
      action: h('button', { class: 'tbtn', type: 'button', 'aria-haspopup': 'menu', 'data-k': 'display', onclick: (e) => displayMenu(e.currentTarget) }, icon('sliders', 16), '보기')
    }));
    const groups = [];
    if (groupBy === 'kind') {
      groups.push({ key: 'personal', title: '개인', items: s.alarms.filter((a) => a.kind === 'personal') });
      s.groups.forEach((g) => groups.push({ key: g.id, title: g.name, items: s.alarms.filter((a) => a.groupId === g.id), g }));
    } else {
      groups.push({ key: 'on', title: '켜짐', icon: 'applied', items: s.alarms.filter(Store.armed) });
      groups.push({ key: 'off', title: '꺼짐 · 참여 안 함', icon: 'off', items: s.alarms.filter((a) => !Store.armed(a)) });
    }
    groups.forEach((gr) => {
      let items = gr.items;
      if (!showOff) items = items.filter(Store.armed);
      if (!items.length) return;
      items = items.slice().sort((x, y) => (x.hour * 60 + x.minute) - (y.hour * 60 + y.minute));
      body.push(h('div', { class: 'ghead' }, gr.g ? groupSquare(gr.g, 'xs') : status(gr.icon || 'applied', { size: 14, label: false }), h('span', { text: gr.title }), h('span', { class: 'ghead-count', text: String(items.length) })));
      body.push(list(items.map(alarmRow)));
    });
    if (!showOff) body.push(h('button', { class: 'more-btn', type: 'button', text: '꺼진 알람도 보기', onclick: () => { ui.showOff = true; App.render(); } }));
    return body;
  }
  function displayMenu(anchor) {
    const ui = App.ui;
    App.menu(anchor, [
      { label: '묶기', header: true },
      { label: '켜짐 여부', checked: ui.groupBy === 'state', run: () => { ui.groupBy = 'state'; App.render(); } },
      { label: '개인 · 그룹별', checked: ui.groupBy === 'kind', run: () => { ui.groupBy = 'kind'; App.render(); } },
      { sep: true },
      { label: '꺼진 알람 표시', checked: ui.showOff, run: () => { ui.showOff = !ui.showOff; App.render(); } }
    ], { label: '보기 옵션' });
  }

  /* ---------- 알람 편집 ---------- */
  function edit(params) {
    const ui = App.ui;
    const d = ui.draft;
    const isNew = !d.existing;
    const canEdit = Store.canEditSchedule(d);
    const g = d.kind === 'group' ? Store.group(d.groupId) : null;
    const body = [];
    body.push(h('header', { class: 'ebar' },
      iconBtn('x', '닫기', () => Act.closeEdit(), { k: 'edit-close' }),
      h('div', { class: 'ebar-mid' }, h('h1', { class: 'ebar-title', tabindex: '-1', 'data-k': 'title', text: isNew ? '새 알람' : '알람 편집' }),
        d.existing ? h('span', { class: 'ebar-rev mono', text: 'rev ' + d.rev }) : null),
      h('button', { class: 'ibtn ibtn-accent', type: 'button', 'aria-label': '저장', 'data-k': 'save', onclick: () => Act.saveDraft() }, h('span', { class: 'ibtn-face' }, icon('arrowUp', 20)))));

    /* 시각 */
    if (canEdit) {
      body.push(h('div', { class: 'tpick', role: 'group', 'aria-label': '시각' },
        s12(d),
        numField('시', d.hour, 'hour', d),
        h('span', { class: 'tpick-colon', 'aria-hidden': 'true', text: ':' }),
        numField('분', d.minute, 'minute', d)));
    } else {
      body.push(h('div', { class: 'tpick tpick-ro' }, h('span', { class: 'tpick-ro-time', text: Store.time(d.hour, d.minute) }),
        note('그룹 일정은 관리자만 바꿀 수 있어요. 아래 내 설정만 바꿀 수 있어요.', 'mute', 'lock')));
    }
    body.push(h('label', { class: 'name-field' }, h('span', { class: 'vh', text: '알람 이름' }),
      h('input', { class: 'name-input', type: 'text', value: d.name, placeholder: '알람 이름 (선택)', maxlength: 40, 'data-k': 'name', readonly: canEdit ? null : true,
        oninput: (e) => { d.name = e.target.value; d.dirty = true; } })));

    /* 속성 칩(Linear 이슈 속성 줄) */
    const chips = [];
    chips.push(chip([icon('calendar', 14), Store.days(d.days)], canEdit ? { onclick: (e) => repeatMenu(e.currentTarget, d), popup: true, k: 'chip-repeat', label: '반복: ' + Store.days(d.days) } : {}));
    chips.push(chip([icon('globe', 14), Store.zoneName(d.tz)], canEdit ? { onclick: (e) => zoneMenu(e.currentTarget, d), popup: true, k: 'chip-tz', label: '시간대: ' + Store.zoneName(d.tz) } : {}));
    chips.push(isNew ? chip(d.kind === 'group' ? [groupSquare(g, 'xs'), g ? g.name : '그룹'] : [icon('user', 14), '개인'], { onclick: (e) => kindMenu(e.currentTarget, d), popup: true, k: 'chip-kind', label: '종류: ' + (d.kind === 'group' ? '그룹 ' + (g ? g.name : '') : '개인'), class: d.kind === 'group' ? 'chip-group' : '' }) : kindChip(d));
    chips.push(chip([icon('volume', 14), { both: '소리+진동', sound: '소리만', vibrate: '진동만' }[d.sound]], { onclick: (e) => soundMenu(e.currentTarget, d), popup: true, k: 'chip-sound', label: '소리: ' + { both: '소리+진동', sound: '소리만', vibrate: '진동만' }[d.sound] }));
    chips.push(chip([icon('snooze', 14), '스누즈 ' + d.snoozeMin + '분'], { onclick: (e) => snoozeMenu(e.currentTarget, d), popup: true, k: 'chip-snooze', label: '스누즈 간격 ' + d.snoozeMin + '분' }));
    body.push(h('div', { class: 'chips chips-props', role: 'group', 'aria-label': '알람 속성' }, chips));

    if (canEdit) {
      body.push(h('div', { class: 'days', role: 'group', 'aria-label': '반복 요일' },
        [0, 1, 2, 3, 4, 5, 6].map((i) => h('button', { type: 'button', class: 'day' + (d.days.includes(i) ? ' on' : ''), 'aria-pressed': d.days.includes(i) ? 'true' : 'false', 'aria-label': Store.DOW_FULL[i], 'data-k': 'day:' + i,
          onclick: () => { d.days = d.days.includes(i) ? d.days.filter((x) => x !== i) : d.days.concat(i).sort(); d.dirty = true; App.render(); } }, Store.DOW[i]))));
    }

    /* 다음 울림 미리보기 */
    const occs = Store.nextOccs(d, 3);
    body.push(sectionHead('다음 울림'));
    body.push(list(occs.map((o) => {
      const conv = Store.inMyZone(d, o);
      return h('div', { class: 'row prow' }, icon('clock', 16),
        h('span', { class: 'prow-main', text: Store.when(o) + ' ' + Store.time(o.hour, o.minute) }),
        h('span', { class: 'prow-meta', text: conv ? '서울 ' + Store.time(conv.hour, conv.minute) : Store.left(o.minutes) }));
    })));

    /* 적용 기기 */
    const devs = Store.receivers();
    body.push(sectionHead('적용 기기', { count: devs.length }));
    body.push(list(devs.map((dv) => {
      const live = d.existing ? Store.alarmById(d.id) : null;
      const st = live ? Store.devState(live, dv.id) : 'queued';
      return h('div', { class: 'row prow' }, devIcon(dv),
        h('span', { class: 'prow-main', text: dv.name + ' · ' + dv.model }),
        h('span', { class: 'prow-meta' }, status(st, { size: 16, key: 'ed:' + d.id + ':' + dv.id, label: false }), live ? statusLabel(st) + (live.apply[dv.id] ? ' · rev ' + live.apply[dv.id].rev : '') : '저장 후 적용'));
    })));
    body.push(h('p', { class: 'hint', text: S().loggedIn ? '적용됨 = 그 기기에 예약을 마쳤다는 뜻이에요. 실제로 들리는지는 1분 시험 울림으로 확인하세요.' : '로그인 전에는 이 기기에만 예약돼요.' }));

    if (d.kind === 'group') body.push(groupBlock(d, g));

    if (d.existing && d.kind === 'personal') {
      body.push(h('button', { class: 'btn btn-danger btn-block', type: 'button', 'data-k': 'del', onclick: () => App.dialog({
        title: '알람을 삭제할까요?', body: '이 알람과 앞으로의 회차가 내 모든 기기에서 사라져요. 이미 울리고 있는 회차는 직접 해제해야 해요.',
        actions: [{ label: '취소' }, { label: '삭제', tone: 'danger', run: () => Act.deleteAlarm(d.id) }]
      }) }, icon('trash', 18), '알람 삭제'));
    }
    return body;
  }
  function s12(d) {
    if (!S().h12) return null;
    return seg('오전/오후', d.hour < 12 ? 'am' : 'pm', [{ value: 'am', label: '오전' }, { value: 'pm', label: '오후' }], (v) => {
      d.hour = (d.hour % 12) + (v === 'pm' ? 12 : 0); d.dirty = true; App.render();
    }, { class: 'seg-ampm', k: 'ampm' });
  }
  function numField(label, val, key, d) {
    const max = key === 'hour' ? 23 : 59;
    const h12 = S().h12 && key === 'hour';
    const shown = h12 ? (val % 12 === 0 ? 12 : val % 12) : val;
    const set = (v) => {
      if (key === 'hour' && h12) { const pm = d.hour >= 12; v = ((v - 1 + 12) % 12) + 1; d.hour = (v % 12) + (pm ? 12 : 0); } else d[key] = (v + max + 1) % (max + 1);
      d.dirty = true; App.render();
    };
    return h('div', { class: 'num' },
      h('button', { class: 'num-step', type: 'button', 'aria-label': label + ' 올리기', 'data-k': key + '-up', onclick: () => set(shown + 1) }, icon('chevD', 20)),
      h('input', { class: 'num-input mono', type: 'text', inputmode: 'numeric', 'aria-label': label, value: Store.pad(shown), maxlength: 2, 'data-k': key,
        onkeydown: (e) => { if (e.key === 'ArrowUp') { e.preventDefault(); set(shown + 1); } else if (e.key === 'ArrowDown') { e.preventDefault(); set(shown - 1); } },
        onchange: (e) => { const v = parseInt(e.target.value, 10); if (!isNaN(v)) { if (h12) set(Math.min(12, Math.max(1, v))); else { d[key] = Math.min(max, Math.max(0, v)); d.dirty = true; App.render(); } } else App.render(); } }),
      h('button', { class: 'num-step', type: 'button', 'aria-label': label + ' 내리기', 'data-k': key + '-down', onclick: () => set(shown - 1) }, icon('chevD', 20)));
  }
  function groupBlock(d, g) {
    const part = d.participating;
    const remoteD = d.allowRemoteDismiss; const remoteS = d.allowRemoteSnooze;
    return h('div', { class: 'gblock' },
      sectionHead('그룹 알람 · 내 설정'),
      note('그룹에 가입해도 알람은 저절로 울리지 않아요. 참여·범위·수신 동의는 사람마다 따로예요.', 'mute', 'info'),
      list([
        h('div', { class: 'row srow' }, h('span', { class: 'srow-body' }, h('span', { class: 'srow-title', text: '내 참여' }), h('span', { class: 'srow-sub', text: part ? '내 알람 기기에서 울려요' : '꺼짐 — 이 기기에서 울리지 않아요' })),
          sw(part, '내 참여', (v) => { d.participating = v; d.dirty = true; App.render(); }, { k: 'd-part' })),
        h('div', { class: 'row srow srow-col' }, h('span', { class: 'srow-title', id: 'lbl-ds', text: '해제하면' }),
          seg('해제 범위', d.dismissScope, [{ value: 'self', label: '내 기기만' }, { value: 'group', label: '그룹 전체', sub: '동의한 멤버', disabled: !remoteD }], (v) => { d.dismissScope = v; d.dirty = true; App.render(); }, { k: 'ds' }),
          h('span', { class: 'srow-sub', text: remoteD ? '그룹 전체 = 이 회차에 참여하고 원격 해제를 허용한 멤버만. 모두에게 전달된다는 보장은 없어요.' : '그룹 전체는 아래 ‘원격 해제 받기’를 켠 사람만 쓸 수 있어요.' })),
        h('div', { class: 'row srow srow-col' }, h('span', { class: 'srow-title', text: '스누즈하면' }),
          seg('스누즈 범위', d.snoozeScope, [{ value: 'self', label: '내 기기만' }, { value: 'group', label: '그룹 전체', sub: '동의한 멤버', disabled: !remoteS }], (v) => { d.snoozeScope = v; d.dirty = true; App.render(); }, { k: 'ss' }),
          h('span', { class: 'srow-sub', text: '원격 스누즈는 지금 울리고 있는 멤버에게만, 한 회차에 최대 2번이에요. 각자 직접 1번은 항상 남겨 둬요.' }))
      ]),
      sectionHead('다른 멤버의 원격 동작 받기'),
      list([
        consentRow(d, 'allowRemoteDismiss', '원격 해제 받기', '다른 멤버가 그룹 전체로 해제하면 내 알람도 멈춰요'),
        consentRow(d, 'allowRemoteSnooze', '원격 스누즈 받기', '내 알람이 울리는 중일 때만 미뤄져요')
      ]),
      h('p', { class: 'hint', text: '기본은 꺼짐이에요. 끄면 이 기기에서 바로 막히고, 아직 연결되지 않은 다른 기기는 소식을 받기 전 도착한 명령을 막지 못할 수 있어요.' }));
  }
  function consentRow(d, key, title, sub) {
    return h('div', { class: 'row srow' }, h('span', { class: 'srow-body' }, h('span', { class: 'srow-title', text: title }), h('span', { class: 'srow-sub', text: sub })),
      sw(d[key], title, (v) => {
        if (v) Act.consentSheet(d, key);
        else { d[key] = false; if (key === 'allowRemoteDismiss') d.dismissScope = 'self'; else d.snoozeScope = 'self'; d.dirty = true; App.toast(title + ' 꺼짐 · 이 기기에서 바로 막혔어요'); App.render(); }
      }, { k: 'c-' + key }));
  }
  function menuOf(anchor, label, opts, cur, set) {
    App.menu(anchor, opts.map((o) => ({ label: o[1], checked: o[0] === cur, run: () => set(o[0]) })), { label });
  }
  function repeatMenu(anchor, d) {
    const presets = [['1,2,3,4,5', '평일'], ['0,6', '주말'], ['0,1,2,3,4,5,6', '매일'], ['', '한 번']];
    menuOf(anchor, '반복', presets, d.days.slice().sort().join(), (v) => { d.days = v ? v.split(',').map(Number) : []; d.dirty = true; App.render(); });
  }
  function zoneMenu(anchor, d) { menuOf(anchor, '시간대', Store.ZONES, d.tz, (v) => { d.tz = v; d.dirty = true; App.render(); }); }
  function soundMenu(anchor, d) { menuOf(anchor, '소리', [['both', '소리+진동'], ['sound', '소리만'], ['vibrate', '진동만']], d.sound, (v) => { d.sound = v; d.dirty = true; App.render(); }); }
  function snoozeMenu(anchor, d) { menuOf(anchor, '스누즈 간격', [[5, '5분'], [10, '10분'], [15, '15분']], d.snoozeMin, (v) => { d.snoozeMin = v; d.dirty = true; App.render(); }); }
  function kindMenu(anchor, d) {
    const items = [{ label: '개인', checked: d.kind === 'personal', run: () => { d.kind = 'personal'; d.groupId = null; App.render(); } }];
    if (!S().loggedIn) items.push({ label: '그룹 (계정 필요)', disabled: true });
    else {
      const admin = S().groups.filter((g) => ['owner', 'admin'].includes(g.role));
      admin.forEach((g) => items.push({ label: '그룹 · ' + g.name, checked: d.groupId === g.id, run: () => { d.kind = 'group'; d.groupId = g.id; d.participating = false; App.render(); } }));
      S().groups.filter((g) => !admin.includes(g)).forEach((g) => items.push({ label: '그룹 · ' + g.name + ' (관리자만)', disabled: true }));
    }
    App.menu(anchor, items, { label: '종류' });
  }

  /* ---------- 울림 ---------- */
  function ring(r) {
    const a = r.test ? { name: '시험 울림', kind: 'personal', snoozeMin: 5, snoozeScope: 'self', dismissScope: 'self', occ: { snoozeCount: 0 }, hour: new Date().getHours(), minute: new Date().getMinutes() } : Store.alarmById(r.id);
    const g = a.kind === 'group' ? Store.group(a.groupId) : null;
    const lock = App.ui.lock;
    const used = a.occ.snoozeCount || 0;
    const canSnooze = !r.test && used < 3;
    const scopeLabel = (sc) => (sc === 'group' ? '그룹 전체 (동의한 멤버)' : '내 기기만');
    const now = new Date();
    const elapsed = Math.floor((Date.now() - r.start) / 1000);
    const remain = Math.max(0, 600 - elapsed);
    const ringC = 2 * Math.PI * 17;
    const timer = D.svg('svg', { viewBox: '0 0 40 40', width: 40, height: 40, class: 'ring-timer', 'aria-hidden': 'true' },
      D.svg('circle', { cx: 20, cy: 20, r: 17, fill: 'none', 'stroke-width': 2.5, class: 'ring-timer-track' }),
      D.svg('circle', { cx: 20, cy: 20, r: 17, fill: 'none', 'stroke-width': 2.5, class: 'ring-timer-bar', 'stroke-dasharray': ringC.toFixed(2), 'stroke-dashoffset': (ringC * (1 - remain / 600)).toFixed(2), transform: 'rotate(-90 20 20)', 'stroke-linecap': 'round' }));
    return h('div', { class: 'ring-content' },
      h('div', { class: 'ring-top' },
        lock ? chip([icon('lock', 14), '잠금 화면']) : r.test ? chip([icon('play', 14), '시험 울림']) : g ? chip([groupSquare(g, 'xs'), g.name], { class: 'chip-group' }) : chip([icon('user', 14), '개인']),
        !S().online ? chip([icon('wifiOff', 14), '오프라인'], { tone: 'amber' }) : null),
      h('div', { class: 'ring-center' },
        h('p', { class: 'ring-time mono-num', text: Store.time(now.getHours(), now.getMinutes()) }),
        h('h1', { class: 'ring-name', id: 'ring-title', tabindex: '-1', 'data-k': 'ring-title', text: lock ? '알람' : (a.name || '알람') }),
        h('div', { class: 'ring-auto' }, timer, h('span', {}, h('span', { class: 'mono', 'data-ring-remain': '', text: mmss(remain * 1000) }), ' 후 자동 종료 (미응답으로 기록)'))),
      h('div', { class: 'ring-notes' },
        !S().online ? note('오프라인이에요. 해제·스누즈는 이 기기에 바로 적용돼요. 그룹 전체 범위는 연결 후 120초 안에 전달될 때만 다른 멤버에게 가요.', 'amber', 'wifiOff') : null,
        a.remoteUnconfirmed && !lock ? note('다른 기기에서 이 회차가 해제됐는지 아직 확인하지 못했어요.', 'amber', 'sync') : null),
      h('div', { class: 'ring-actions' },
        h('button', { class: 'ring-dismiss', type: 'button', 'data-k': 'ring-dismiss', onclick: () => Act.dismiss(a.dismissScope) },
          h('span', { class: 'ring-btn-label' }, icon('stop', 26), '해제'),
          h('span', { class: 'ring-btn-scope', text: '범위: ' + scopeLabel(a.dismissScope) })),
        !r.test ? h('button', { class: 'ring-snooze', type: 'button', 'data-k': 'ring-snooze', disabled: !canSnooze, onclick: () => Act.snooze() },
          h('span', { class: 'ring-btn-label' }, icon('snooze', 22), canSnooze ? a.snoozeMin + '분 스누즈' : '스누즈 다 씀'),
          h('span', { class: 'ring-btn-scope' }, '범위: ' + scopeLabel(a.snoozeScope) + ' · ', h('span', { class: 'snz-dots', role: 'img', 'aria-label': '남은 스누즈 ' + (3 - used) + '회' },
            [0, 1, 2].map((i) => h('span', { class: 'snz-dot' + (i < 3 - used ? ' on' : '') }))), ' 남음 ' + (3 - used))) : null,
        a.dismissScope === 'group' ? h('button', { class: 'ring-escape', type: 'button', 'data-k': 'ring-self', onclick: () => Act.dismiss('device') }, '이 기기만 해제') : h('button', { class: 'ring-escape', type: 'button', 'data-k': 'ring-self', onclick: () => Act.dismiss('device') }, '이 기기만 해제'),
        App.ui.multi ? h('button', { class: 'ring-escape', type: 'button', 'data-k': 'ring-all', onclick: () => Act.dismiss('device', { all: true }) }, '내 현재 알람 모두 해제 (이 기기만)') : null));
  }

  /* ---------- 함께 ---------- */
  function together() {
    const s = S();
    const body = [appBar('함께', { right: s.loggedIn ? [iconBtn('plus', '새 그룹', () => Act.newGroup(), { k: 'new-group' })] : [] })];
    if (s.invites.length) {
      body.push(sectionHead('받은 초대', { count: s.invites.length }));
      body.push(list(s.invites.map((inv) => h('button', { class: 'row inbox-row', type: 'button', 'data-stagger': '', 'data-k': 'inv:' + inv.id, onclick: () => App.go('invite', { id: inv.id }) },
        inv.unread ? h('span', { class: 'unread', role: 'img', 'aria-label': '새 초대' }) : h('span', { class: 'unread-sp' }),
        groupSquare(inv.group, 'm'),
        h('span', { class: 'inbox-body' }, h('span', { class: 'inbox-title' }, inv.inviter + '님이 ', h('strong', { text: inv.group.name }), '에 초대했어요'),
          h('span', { class: 'inbox-meta', text: '멤버 ' + inv.group.memberCount + ' · 알람 ' + inv.alarms.length + ' · ' + inv.expires + '일 후 만료' })),
        icon('chevR', 16)))));
    }
    if (!s.loggedIn) {
      body.push(empty('group', '그룹 알람은 계정이 필요해요', '만 16세 이상이면 Google 계정으로 시작할 수 있어요. 혼자 쓰는 알람은 로그인 없이 계속 쓸 수 있어요.', [
        h('button', { class: 'btn btn-primary', type: 'button', text: '계정·그룹으로 시작 (16+)', 'data-k': 'tg-start', onclick: () => Act.startAccount() })
      ]));
      return body;
    }
    body.push(sectionHead('내 그룹', { count: s.groups.length }));
    body.push(list(s.groups.map((g) => {
      const alarms = s.alarms.filter((a) => a.groupId === g.id);
      const mine = alarms.filter((a) => a.participating && a.enabled);
      const nx = mine.map((a) => ({ a, o: Store.nextOcc(a) })).filter((x) => x.o).sort((x, y) => x.o.minutes - y.o.minutes)[0];
      return h('button', { class: 'row grow', type: 'button', 'data-stagger': '', 'data-k': 'grp:' + g.id, onclick: () => App.go('group', { id: g.id }) },
        groupSquare(g, 'm'),
        h('span', { class: 'grow-body' }, h('span', { class: 'grow-name', text: g.name }),
          h('span', { class: 'grow-meta', text: '멤버 ' + g.members.length + ' · 내 참여 ' + mine.length + '/' + alarms.length + ' · ' + roleName(g.role) })),
        h('span', { class: 'grow-next' }, nx ? [status(Store.applyState(nx.a), { size: 14, key: 'tg:' + nx.a.id, label: false }), h('span', { class: 'mono', text: Store.time(nx.o.hour, nx.o.minute) })] : h('span', { class: 'muted', text: '참여 없음' })),
        icon('chevR', 16));
    })));
    body.push(h('button', { class: 'more-btn', type: 'button', 'data-k': 'shared-info', onclick: () => Act.sharedInfoSheet() }, icon('eye', 16), '그룹에 공유되는 정보 보기'));
    return body;
  }
  function roleName(r) { return { owner: '소유자', admin: '관리자', member: '멤버' }[r] || r; }

  /* ---------- 그룹 상세 ---------- */
  function group(params) {
    const s = S();
    const g = Store.group(params.id);
    if (!g) return [appBar('그룹', { back: true }), empty('group', '그룹을 찾을 수 없어요', '나갔거나 삭제된 그룹이에요.')];
    const alarms = s.alarms.filter((a) => a.groupId === g.id);
    const occ = s.groupOcc[g.id];
    const body = [appBar(g.name, { back: true, kicker: '그룹', right: [
      iconBtn('link', '멤버 초대', () => Act.inviteSheet(g), { k: 'g-invite' }),
      iconBtn('more', '그룹 메뉴', (e) => App.menu(e.currentTarget, [
        { label: '응답 공개 설정', run: () => Act.toggleShare(g, !g.shareResponse) },
        { label: '공유되는 정보 보기', run: () => Act.sharedInfoSheet() },
        { sep: true },
        { label: '그룹 나가기', tone: 'danger', run: () => Act.leaveGroup(g) }
      ], { label: '그룹 메뉴' }), { k: 'g-more', popup: true })
    ] })];
    body.push(h('div', { class: 'chips' },
      chip([icon('users', 14), '멤버 ' + g.members.length]),
      chip([icon('user', 14), '내 역할 ' + roleName(g.role)]),
      chip([icon(g.shareResponse ? 'eye' : 'lock', 14), '내 응답 ' + (g.shareResponse ? '공개' : '비공개')], { onclick: () => Act.toggleShare(g, !g.shareResponse), k: 'g-share-chip', label: '내 응답 공개: ' + (g.shareResponse ? '켜짐' : '꺼짐') + '. 바꾸기' })));

    if (occ) {
      const a = Store.alarmById(occ.alarmId);
      body.push(sectionHead('지금 회차', { action: h('span', { class: 'live-mini' }, h('span', { class: 'live-dot', 'aria-hidden': 'true' }), h('span', { 'data-ago': String(occ.updated), text: Store.ago(occ.updated) + ' 업데이트' })) }));
      const rows = g.members.map((m) => {
        let kind; let text; let at = '';
        if (m.me) {
          const r = occ.responses.me || { kind: 'none' };
          kind = r.kind; text = respText(r); at = r.at || '';
          if (!g.shareResponse) text += ' · 그룹에는 비공개';
        } else if (!m.share) { kind = 'private'; text = '비공개'; }
        else { const r = occ.responses[m.id] || { kind: 'none' }; kind = r.kind; text = respText(r); at = r.at || ''; }
        return h('div', { class: 'row mrow', 'data-stagger': '' }, avatar(m.ini, toneOf(m.id), { size: 's' }),
          h('span', { class: 'mrow-name' }, m.name, m.me ? h('span', { class: 'muted', text: ' (나)' }) : null),
          h('span', { class: 'mrow-resp' }, resp(kind), h('span', { text })), h('span', { class: 'mrow-at mono', text: at }));
      });
      body.push(h('div', { class: 'card occ' },
        h('div', { class: 'occ-head' }, h('span', { class: 'mono occ-time', text: a ? Store.time(a.hour, a.minute) : '' }), h('span', { text: a ? a.name : '' })),
        list(rows, { class: 'list-flat' }),
        h('p', { class: 'occ-foot', text: '해제는 기상 증명이 아니에요. ‘그룹 명령 적용’은 그 사람이 직접 응답한 게 아니에요. 응답을 공개한 멤버만 보여요.' })));
    }

    body.push(sectionHead('알람', { count: alarms.length }));
    body.push(alarms.length ? list(alarms.map((a) => h('div', { class: 'row arow' + (Store.armed(a) ? '' : ' is-off'), 'data-stagger': '' },
      h('button', { class: 'row-main', type: 'button', 'data-k': 'galarm:' + a.id, onclick: () => App.go('edit', { id: a.id }), 'aria-label': Store.time(a.hour, a.minute) + ' ' + a.name + ' 설정' },
        status(Store.applyState(a), { key: 'gd:' + a.id, label: false }),
        h('span', { class: 'arow-time', text: Store.time(a.hour, a.minute) }),
        h('span', { class: 'arow-body' }, h('span', { class: 'arow-name', text: a.name }), h('span', { class: 'arow-meta' }, h('span', { text: Store.days(a.days) + ' · rev ' + a.rev }), alarmBadges(a)))),
      sw(a.participating, '내 참여: ' + a.name, () => Act.toggleAlarm(a.id), { k: 'gsw:' + a.id })))) : note('아직 그룹 알람이 없어요.'));

    body.push(sectionHead('멤버', { count: g.members.length }));
    body.push(list(g.members.map((m) => h('div', { class: 'row mrow' }, avatar(m.ini, toneOf(m.id), { size: 's' }),
      h('span', { class: 'mrow-name' }, m.name, m.me ? h('span', { class: 'muted', text: ' (나)' }) : null), h('span', { class: 'mrow-role', text: roleName(m.role) })))
      .concat(h('button', { class: 'row add-row', type: 'button', 'data-k': 'g-invite-row', onclick: () => Act.inviteSheet(g) }, icon('plus', 18), '멤버 초대'))));

    body.push(sectionHead('활동'));
    body.push(h('ol', { class: 'timeline' }, groupActivity(g, alarms).map((t) => h('li', { class: 'tl' }, h('span', { class: 'tl-dot' }, t.st ? status(t.st, { size: 14, label: false }) : null),
      h('span', { class: 'tl-body' }, h('span', { class: 'tl-text', text: t.text }), h('span', { class: 'tl-at', text: t.at }))))));

    body.push(sectionHead('내 설정'));
    body.push(list([
      h('div', { class: 'row srow' }, h('span', { class: 'srow-body' }, h('span', { class: 'srow-title', text: '내 해제·스누즈를 그룹에 공개' }), h('span', { class: 'srow-sub', text: '기본 꺼짐. 끄면 지난 기록도 그룹에서 숨겨요.' })),
        sw(g.shareResponse, '내 해제·스누즈를 그룹에 공개', (v) => Act.toggleShare(g, v), { k: 'g-share' })),
      h('button', { class: 'row danger-row', type: 'button', 'data-k': 'g-leave', onclick: () => Act.leaveGroup(g) }, icon('logout', 18), '그룹 나가기')
    ]));
    return body;
  }
  function respText(r) {
    return { dismiss: '해제함', snooze: '스누즈 ' + (r.n || 1) + '/3', applied: '그룹 명령 적용', ringing: '울리는 중', none: '아직 기록 없음', timeout: '자동 종료' }[r.kind] || '아직 기록 없음';
  }
  function toneOf(id) { let n = 0; for (const c of id) n += c.charCodeAt(0); return n % 6; }
  function groupActivity(g, alarms) {
    const a = alarms[0];
    if (!a) return [{ text: '그룹을 만들었어요', at: '방금' }];
    const c = Store.applyCount(a);
    const admin = g.members.find((m) => m.role !== 'member' && !m.me) || g.members[0];
    return [
      { st: Store.applyState(a), text: '내 기기 ' + c.done + '/' + c.total + '대에 rev ' + a.rev + ' ' + statusLabel(Store.applyState(a)), at: '방금' },
      { text: admin.name + '님이 ‘' + a.name + '’ 시간을 ' + Store.time(a.hour, Math.max(0, a.minute - 10)) + ' → ' + Store.time(a.hour, a.minute) + '로 바꿈 · rev ' + a.rev, at: '2일 전' },
      { text: '내가 ‘' + a.name + '’에 ' + (a.participating ? '참여함' : '참여하지 않음'), at: '5일 전' }
    ];
  }

  /* ---------- 초대 미리보기 → 참여 선택 ---------- */
  function invite(params) {
    const s = S();
    const inv = s.invites.find((x) => x.id === params.id);
    const ui = App.ui;
    if (!inv) return [appBar('초대', { back: true }), empty('group', '초대가 만료됐거나 회수됐어요', '초대한 사람에게 새 링크를 요청하세요.')];
    if (ui.inviteStep === 'pick') {
      const pick = ui.invitePick;
      return [appBar('참여할 알람', { back: true, kicker: inv.group.name }),
        note('가입했지만 알람은 모두 꺼져 있어요. 내 기기에서 울릴 알람만 켜세요.', 'accent', 'info'),
        list(inv.alarms.map((x) => h('div', { class: 'row arow', 'data-stagger': '' },
          h('span', { class: 'row-main row-static' }, status(pick[x.id] ? 'queued' : 'off', { label: false }), h('span', { class: 'arow-time', text: Store.time(x.hour, x.minute) }),
            h('span', { class: 'arow-body' }, h('span', { class: 'arow-name', text: x.name }), h('span', { class: 'arow-meta', text: Store.days(x.days) }))),
          sw(!!pick[x.id], '참여: ' + x.name, (v) => { pick[x.id] = v; App.render(); }, { k: 'pick:' + x.id })))),
        h('p', { class: 'hint', text: '해제·스누즈 범위는 ‘내 기기만’, 원격 동작 받기는 ‘꺼짐’으로 시작해요. 알람마다 나중에 바꿀 수 있어요.' }),
        h('button', { class: 'btn btn-primary btn-block', type: 'button', 'data-k': 'pick-done', text: '완료', onclick: () => Act.finishJoin(inv) })];
    }
    return [appBar('초대', { back: true }),
      h('section', { class: 'card invite' },
        groupSquare(inv.group, 'l'),
        h('h2', { class: 'invite-name', text: inv.group.name }),
        h('p', { class: 'invite-by', text: inv.inviter + '님이 초대했어요' }),
        h('div', { class: 'chips chips-c' }, chip([icon('users', 14), '멤버 ' + inv.group.memberCount]), chip([icon('clock', 14), '알람 ' + inv.alarms.length]), chip([icon('calendar', 14), inv.expires + '일 후 만료']))),
      sectionHead('가입하면'),
      h('dl', { class: 'props' },
        prop('그룹에 보이는 것', '표시 이름 · 역할(멤버)'),
        prop('내 해제·스누즈', '기본 비공개 — 그룹 설정에서 켤 수 있어요'),
        prop('알람', '모두 꺼진 상태로 시작 — 원하는 것만 켜요'),
        prop('원격 해제·스누즈 받기', '기본 꺼짐 — 알람마다 직접 동의')),
      h('label', { class: 'field' }, h('span', { class: 'field-label', text: '그룹에 보일 표시 이름' }),
        h('input', { class: 'input', type: 'text', value: ui.joinName != null ? ui.joinName : (s.user ? s.user.name : ''), placeholder: '예: 지윤', maxlength: 20, 'data-k': 'join-name', oninput: (e) => { ui.joinName = e.target.value; } })),
      h('div', { class: 'btn-row' },
        h('button', { class: 'btn btn-ghost', type: 'button', text: '거절', 'data-k': 'inv-decline', onclick: () => Act.declineInvite(inv) }),
        h('button', { class: 'btn btn-primary', type: 'button', text: s.loggedIn ? '가입' : '가입 (16+ 확인 · Google)', 'data-k': 'inv-join', onclick: () => Act.joinInvite(inv) })),
      h('p', { class: 'hint', text: '초대 링크를 연 것만으로는 가입되지 않고, 어떤 알람도 울리지 않아요.' })];
  }
  function prop(k, v) { return h('div', { class: 'prop' }, h('dt', { text: k }), h('dd', { text: v })); }

  /* ---------- 기록 ---------- */
  function history() {
    const s = S();
    const f = App.ui.histFilter;
    const filters = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '자동 종료'], ['applied', '그룹 명령'], ['test', '시험']];
    const items = s.history.filter((x) => f === 'all' || x.kind === f || (f === 'timeout' && x.kind === 'unknown')).slice().sort((a, b) => b.at - a.at);
    const body = [appBar('기록')];
    body.push(h('div', { class: 'tabs-scroll' }, seg('기록 필터', f, filters.map(([v, l]) => ({ value: v, label: l })), (v) => { App.ui.histFilter = v; App.render(); }, { class: 'seg-tabs', k: 'hf' })));
    body.push(note('해제는 기상 증명이 아니에요. ‘그룹 명령 적용’은 내가 직접 한 응답이 아니에요.', 'mute', 'info'));
    if (!items.length) { body.push(empty('tray', s.history.length ? '이 조건의 기록이 없어요' : '아직 기록이 없어요', '알람이 울리고 해제·스누즈하면 여기에 남아요.')); return body; }
    const byDay = new Map();
    items.forEach((x) => { const d = new Date(x.at); const key = d.getFullYear() + '-' + d.getMonth() + '-' + d.getDate(); if (!byDay.has(key)) byDay.set(key, { d, list: [] }); byDay.get(key).list.push(x); });
    const todayKey = new Date(); todayKey.setHours(0, 0, 0, 0);
    byDay.forEach(({ d, list: xs }) => {
      const d0 = new Date(d); d0.setHours(0, 0, 0, 0);
      const diff = Math.round((todayKey - d0) / 86400000);
      body.push(h('div', { class: 'ghead' }, h('span', { text: diff === 0 ? '오늘' : diff === 1 ? '어제' : (d.getMonth() + 1) + '월 ' + d.getDate() + '일 ' + Store.DOW_FULL[d.getDay()] }), h('span', { class: 'ghead-count', text: String(xs.length) })));
      body.push(list(xs.map(histRow)));
    });
    return body;
  }
  function histRow(x) {
    const a = x.alarmId ? Store.alarmById(x.alarmId) : null;
    const name = x.kind === 'test' ? '1분 시험 울림' : a ? a.name : '삭제된 알람';
    const t = new Date(x.at);
    const time = Store.time(t.getHours(), t.getMinutes());
    const scope = (sc) => ({ self: '내 기기만', group: '그룹 전체 (동의한 멤버)', device: '이 기기만' }[sc] || '');
    const map = {
      dismiss: ['dismiss', '해제', time + ' · ' + scope(x.scope)],
      snooze: ['snooze', '스누즈 ' + (x.n || 1) + '/3', time + ' · ' + (x.mins || 5) + '분 · ' + scope(x.scope)],
      timeout: ['timeout', '자동 종료 (미응답)', time + ' · 10분 동안 응답이 없어 멈춤'],
      unknown: ['none', '결과 미확인', time + ' · ' + (x.device || '다른 기기') + '의 실행 보고가 없어요'],
      applied: ['applied', '그룹 명령 적용 · 내 응답 아님', time + ' · ' + (x.by ? x.by + '님의 ' : '') + (x.action === 'snooze' ? '그룹 스누즈' : '그룹 해제')],
      test: ['dismiss', x.ok ? '들림 확인' : '안 들림', time + ' · 사용자 확인으로 기록']
    };
    const m = map[x.kind] || map.unknown;
    return h('div', { class: 'row hrow', 'data-stagger': '' }, resp(x.kind === 'test' && !x.ok ? 'none' : m[0]),
      h('span', { class: 'hrow-body' }, h('span', { class: 'hrow-title' }, h('strong', { text: name }), ' — ' + m[1]), h('span', { class: 'hrow-meta', text: m[2] })),
      badge(x.source === 'account' ? '계정' : '이 기기', x.source === 'account' ? 'cyan' : 'mute'));
  }

  /* ---------- 기기·준비 상태 ---------- */
  const CHECKS = [
    ['exact', '정확한 알람', 'clock', '정해진 시각에 정확히 울리려면 필요해요. 꺼져 있으면 몇 분 늦게 울릴 수 있어요.'],
    ['notif', '알림', 'bell', '울림 화면과 스누즈 카운트다운을 보여 주려면 필요해요.'],
    ['fullscreen', '전체 화면 알림', 'screen', '잠금 화면 위에 울림 화면을 띄워요. 제한되면 알림으로만 보여요.'],
    ['volume', '알람 음량', 'volume', '알람 음량이 0이면 진동만 울려요.'],
    ['battery', '배터리 최적화', 'battery', '일부 제조사는 절전 때문에 예약을 늦춰요. 이 앱을 제외해 주세요.'],
    ['dnd', '방해 금지', 'moonOff', '방해 금지에서 알람을 허용하는지 확인해요.']
  ];
  const READY_VAL = { ok: '정상', limited: '제한됨', problem: '확인 필요', ask: '아직 확인 안 함' };
  function devices() {
    const s = S();
    const r = s.readiness;
    const ok = Object.values(r).filter((v) => v === 'ok').length;
    const total = CHECKS.length;
    const C = 2 * Math.PI * 22;
    const ringSvg = D.svg('svg', { viewBox: '0 0 52 52', width: 52, height: 52, class: 'big-ring', 'aria-hidden': 'true' },
      D.svg('circle', { cx: 26, cy: 26, r: 22, fill: 'none', 'stroke-width': 4, class: 'big-ring-track' }),
      D.svg('circle', { cx: 26, cy: 26, r: 22, fill: 'none', 'stroke-width': 4, class: 'big-ring-bar', 'stroke-dasharray': C.toFixed(2), 'stroke-dashoffset': (C * (1 - ok / total)).toFixed(2), transform: 'rotate(-90 26 26)', 'stroke-linecap': 'round' }));
    const devs = s.devices;
    const active = devs.filter((d) => d.receive && !d.web).length;
    const t = App.ui.testCountdown;
    const body = [appBar('기기·준비 상태', { back: true })];
    body.push(h('section', { class: 'card ready-sum' }, ringSvg,
      h('div', {}, h('p', { class: 'ready-sum-title', text: '울림 준비 ' + ok + '/' + total }), h('p', { class: 'ready-sum-sub', text: ok === total ? '모든 항목이 정상이에요.' : '문제가 있는 항목을 해결하면 더 확실하게 울려요.' }))));
    body.push(sectionHead('이 기기 · ' + (devs.find((d) => d.current) || {}).model));
    body.push(list(CHECKS.map(([k, label, ic, why]) => {
      const v = r[k];
      return h('div', { class: 'row crow', 'data-stagger': '' },
        status(v, { label: label + ': ' + READY_VAL[v], size: 18 }),
        h('details', { class: 'crow-body' }, h('summary', {}, h('span', { class: 'crow-title', text: label }), h('span', { class: 'crow-val crow-' + v, text: READY_VAL[v] }), h('span', { class: 'crow-why', text: '왜 필요한가요?' })),
          h('p', { class: 'crow-desc', text: why })),
        v !== 'ok' ? h('button', { class: 'btn btn-sm', type: 'button', text: k === 'notif' && v === 'ask' ? '허용' : '해결', 'data-k': 'fix:' + k, onclick: () => Act.fix(k) }) : null);
    })));
    body.push(sectionHead('1분 시험 울림'));
    body.push(h('section', { class: 'card test' },
      h('p', { class: 'test-text', text: '예약에 성공해도 실제로 들리는지는 따로 확인해야 해요. 1분 뒤 이 기기에서 울려요(시안은 5초).' }),
      t != null ? h('p', { class: 'test-count', role: 'status' }, status('sent', { size: 16, label: false }), h('span', { 'data-test-count': '', text: t + '초 후 울림' }))
        : h('button', { class: 'btn btn-primary', type: 'button', 'data-k': 'test', onclick: () => Act.startTest() }, icon('play', 18), '시험 울림 시작'),
      s.lastTest ? h('p', { class: 'test-last' }, resp(s.lastTest.ok ? 'dismiss' : 'none'), '마지막 확인: ' + Store.ago(s.lastTest.at) + ' · ' + (s.lastTest.ok ? '들렸어요' : '안 들렸어요')) : null));
    body.push(sectionHead('알람 받을 기기', { count: active + '/5' }));
    body.push(list(devs.map((d) => {
      if (d.web) {
        return h('div', { class: 'row drow is-web' }, h('span', { class: 'drow-ic' }, devIcon(d)),
          h('span', { class: 'drow-body' }, h('span', { class: 'drow-name', text: d.name + ' · ' + d.model }), h('span', { class: 'drow-meta', text: '웹은 알람 기기가 아니에요 · 조회·관리 전용' })), badge('울리지 않음'));
      }
      const revs = s.alarms.filter(Store.armed).map((a) => Store.devState(a, d.id));
      const st = !d.receive ? 'off' : !s.loggedIn ? 'local' : revs.includes('failed') ? 'failed' : revs.some((x) => x === 'queued' || x === 'saved' || x === 'sent') ? 'sent' : 'applied';
      const maxRev = Math.max(0, ...s.alarms.map((a) => (a.apply[d.id] && a.apply[d.id].st === 'applied' ? a.apply[d.id].rev : 0)));
      return h('div', { class: 'row drow', 'data-stagger': '' }, h('span', { class: 'drow-ic' }, devIcon(d), d.current || d.seen < 5 ? h('span', { class: 'av-live', 'aria-hidden': 'true' }) : null),
        h('span', { class: 'drow-body' }, h('span', { class: 'drow-name' }, d.name + ' · ' + d.model, d.current ? h('span', { class: 'muted', text: ' (이 기기)' }) : null),
          h('span', { class: 'drow-meta' }, status(st, { size: 14, key: 'dev:' + d.id, label: false }), statusLabel(st) + (s.loggedIn && d.receive ? ' · 최근 적용 rev ' + maxRev : '') + ' · ' + (d.current ? '지금 접속' : d.seen + '분 전 접속'))),
        s.loggedIn ? sw(d.receive, '알람 받기: ' + d.name, (v) => Act.toggleReceive(d.id, v), { k: 'recv:' + d.id }) : null);
    })));
    if (s.alarms.some((a) => Store.armed(a) && Store.devState(a, 'd-tab') === 'failed')) {
      body.push(h('div', { class: 'card fail-card' }, status('failed', { size: 18, label: false }),
        h('div', {}, h('p', { class: 'fail-title', text: '거실 태블릿에 ‘스터디 접속’ rev 8 적용 실패' }), h('p', { class: 'fail-sub', text: '그 기기의 정확한 알람 권한이 꺼져 있다고 보고됐어요(UNSUPPORTED). 태블릿에서 권한을 켠 뒤 다시 보내세요.' }),
          h('button', { class: 'btn btn-sm', type: 'button', 'data-k': 'retry', text: '다시 보내기', onclick: () => Act.retry('a-study', 'd-tab') }))));
    }
    body.push(sectionHead('상태 아이콘'));
    body.push(h('div', { class: 'legend' }, ['queued', 'saved', 'sent', 'applied', 'failed', 'off'].map((k) => h('span', { class: 'legend-item' }, status(k, { size: 16, label: false }), statusLabel(k)))));
    body.push(h('p', { class: 'hint', text: '서버 저장(접수) · 전달됨(기기가 받음) · 적용됨(기기 예약 완료)을 구분해요. 적용됨은 울림 성공이 아니에요.' }));
    return body;
  }

  /* ---------- 설정 ---------- */
  function settings() {
    const s = S();
    const body = [appBar('계정·설정', { back: true })];
    body.push(s.loggedIn ? h('section', { class: 'card acct' }, avatar(s.user.initial, 1, { size: 'l' }),
      h('div', {}, h('p', { class: 'acct-name', text: s.user.name }), h('p', { class: 'acct-mail', text: 'Google · ' + s.user.email })))
      : h('section', { class: 'card acct' }, icon('user', 28), h('div', {}, h('p', { class: 'acct-name', text: '로그인하지 않음' }), h('p', { class: 'acct-mail', text: '알람은 이 기기에만 저장돼요' })),
        h('button', { class: 'btn btn-sm', type: 'button', text: '시작 (16+)', 'data-k': 'st-login', onclick: () => Act.startAccount() })));
    body.push(sectionHead('표시'));
    body.push(list([
      h('div', { class: 'row srow' }, h('span', { class: 'srow-title', text: '언어' }), h('span', { class: 'srow-val', text: '한국어' })),
      h('div', { class: 'row srow' }, h('span', { class: 'srow-title', text: '시간 형식' }),
        seg('시간 형식', s.h12 ? '12' : '24', [{ value: '24', label: '24시간' }, { value: '12', label: '12시간' }], (v) => { s.h12 = v === '12'; Store.save(); App.render(); }, { k: 'h12' })),
      h('div', { class: 'row srow' }, h('span', { class: 'srow-title', text: '기본 시간대' }), h('span', { class: 'srow-val', text: '서울 (Asia/Seoul)' })),
      h('div', { class: 'row srow' }, h('span', { class: 'srow-title', text: '지역 형식' }), h('span', { class: 'srow-val', text: '대한민국 · 월요일 시작' }))
    ]));
    if (s.loggedIn) {
      body.push(sectionHead('공개·동의'));
      body.push(list(s.groups.map((g) => h('div', { class: 'row srow' }, groupSquare(g, 's'), h('span', { class: 'srow-body' }, h('span', { class: 'srow-title', text: g.name + ' · 응답 공개' }), h('span', { class: 'srow-sub', text: g.shareResponse ? '켜짐' : '꺼짐 (기본)' })),
        sw(g.shareResponse, g.name + ' 응답 공개', (v) => Act.toggleShare(g, v), { k: 'st-share:' + g.id })))
        .concat(s.alarms.filter((a) => a.kind === 'group').map((a) => h('button', { class: 'row srow', type: 'button', onclick: () => App.go('edit', { id: a.id }) },
          h('span', { class: 'srow-body' }, h('span', { class: 'srow-title', text: a.name + ' · 원격 받기' }), h('span', { class: 'srow-sub', text: '해제 ' + (a.allowRemoteDismiss ? '허용' : '꺼짐') + ' · 스누즈 ' + (a.allowRemoteSnooze ? '허용' : '꺼짐') })), icon('chevR', 16))))));
    }
    body.push(sectionHead('내 데이터'));
    body.push(list([
      h('button', { class: 'row srow', type: 'button', onclick: () => App.toast(s.loggedIn ? '서버·이 기기 데이터를 나눠 보여 줘요 (시연)' : '이 기기의 로컬 데이터만 있어요') }, icon('eye', 18), h('span', { class: 'srow-title', text: '내 데이터 열람' }), icon('chevR', 16)),
      h('button', { class: 'row srow', type: 'button', onclick: () => App.toast('본인 데이터만 JSON으로 준비했어요 (시연 — 파일은 만들지 않음)') }, icon('download', 18), h('span', { class: 'srow-title', text: 'JSON으로 내보내기' }), icon('chevR', 16)),
      h('div', { class: 'row srow' }, icon('info', 18), h('span', { class: 'srow-title', text: '운영자·문의' }), h('span', { class: 'srow-val', text: '출시 전 입력' })),
      s.loggedIn ? h('button', { class: 'row danger-row', type: 'button', onclick: () => App.dialog({ title: '계정을 삭제할까요?', body: '다시 로그인해 본인을 확인한 뒤 서버 데이터를 지워요. 진행 상태는 이 화면에서 확인할 수 있어요. 이 기기의 로컬 알람은 남길지 따로 물어봐요.', actions: [{ label: '취소' }, { label: '재인증 후 삭제', tone: 'danger', run: () => App.toast('재인증 단계로 이동 (시연)') }] }) }, icon('trash', 18), '계정 삭제') : null
    ]));
    if (s.loggedIn) body.push(h('button', { class: 'btn btn-ghost btn-block', type: 'button', 'data-k': 'logout', onclick: () => Act.logout() }, icon('logout', 18), '로그아웃'));
    body.push(h('p', { class: 'foot', text: 'Let’s alarm 시안 · Linear 패턴 편 · v0.1' }));
    return body;
  }

  return { today, edit, ring, together, group, invite, history, devices, settings, groupSquare, toneOf, roleName, respText, emptyArt, mmss, statusLabel };
})();
