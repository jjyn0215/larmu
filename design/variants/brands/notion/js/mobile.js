/* Android 앱 화면(412dp). 모든 화면을 ‘문서’로 그린다: 페이지 아이콘 + 제목 + 속성 행 + 블록.
   LA.nav(이동) · LA.ui(시트·대화상자·토스트) · LA.act(동작)은 app.js에 있다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, pageIcon, tag, sw, avatar, prop, callout, btn, iconBtn, proposal } = LA.dom;
  const S = LA.store;
  const nav = () => LA.nav, ui = () => LA.ui, act = () => LA.act;

  /* ── 공통 조각 ── */
  function timeEl(hh, mm, size) {
    const p = S.timeParts(hh, mm);
    return h('span', { class: 't t-' + (size || 'm') }, p.mer ? h('span.t-mer', p.mer) : null, h('span.t-main', p.main));
  }
  function pageHead(ic, title, sub, opts = {}) {
    return h('header', { class: 'ph' + (opts.cover ? ' ph-has-cover' : '') },
      opts.cover ? h('div', { class: 'cover', style: { background: `var(--cover-${opts.cover})` }, 'aria-hidden': 'true' }) : null,
      ic ? h('div.ph-icon', pageIcon(ic, 'l')) : null,
      h('h1', { class: 'ph-title', tabindex: '-1' }, title),
      sub ? h('p.ph-sub', sub) : null);
  }
  function navBar(title, right, backLabel) {
    return h('div.navbar',
      h('button', { type: 'button', class: 'ibtn nb-back', 'aria-label': backLabel || '뒤로', onclick: () => nav().back() }, icon('chevL')),
      h('div.nb-title', title),
      h('div.nb-right', right || []));
  }
  function kindTag(a) {
    if (a.kind === 'personal') return tag('개인', 'gray', 'user');
    const g = S.group(a.groupId);
    return tag(g ? g.name : '그룹', g ? g.icon.color : 'sky', 'users');
  }
  function badges(a) {
    const out = [];
    if (a.kind === 'personal' && !a.enabled) out.push(tag('꺼짐', 'gray', 'bellOff'));
    if (a.kind === 'group' && !a.join) out.push(tag('참여 안 함', 'gray'));
    if (a.sync === 'pending' || LA.app.view.offline && a.kind === 'personal' && a.sync === 'local') out.push(tag('동기화 대기', 'sand', 'sync'));
    if (a.snoozedUntil && a.snoozedUntil > Date.now()) { const d = new Date(a.snoozedUntil); out.push(tag('스누즈 중 · ' + S.fmtTime(d.getHours(), d.getMinutes()), 'sky', 'snooze')); }
    if (a.remotePending) out.push(tag('원격 미확인', 'rose', 'question'));
    if (a.zone !== 'Asia/Seoul') out.push(tag(S.zoneOf(a.zone).label + ' 시간', 'lilac', 'globe'));
    return out;
  }
  function deviceNames() {
    const ds = S.s.devices.filter(d => d.type !== 'web' && d.receive);
    return ds.map(d => d.name + (d.me ? '(이 기기)' : '')).join(', ') || '수신 기기 없음';
  }
  function offlineLine() {
    return LA.app.view.offline ? h('div', { class: 'offline-line', role: 'status' }, icon('wifiOff'),
      h('span', '오프라인 · 마지막 동기화 ' + S.s.lastSync), h('span.ol-sub', '알람은 이 기기에서 그대로 울려요')) : null;
  }
  function emptyState(glyph, title, desc, actions) {
    return h('div.empty', h('span.empty-ic', icon(glyph)), h('p.empty-t', title), desc ? h('p.empty-d', desc) : null, actions ? h('div.empty-a', actions) : null);
  }
  /** 토글 블록(▸ 제목) */
  function toggleBlock(key, title, count, body) {
    const open = !LA.app.collapsed[key];
    const content = h('div', { class: 'tgl-body', id: 'tgl-' + key, hidden: !open }, body);
    const b = h('button', {
      type: 'button', class: 'tgl-btn', 'aria-expanded': open ? 'true' : 'false', 'aria-controls': 'tgl-' + key,
      onclick: () => {
        const now = b.getAttribute('aria-expanded') !== 'true';
        b.setAttribute('aria-expanded', now ? 'true' : 'false');
        LA.app.collapsed[key] = !now;
        LA.motion.toggle(content, now);
      }
    }, h('span.caret', icon('caret')), h('span.tgl-title', title), count != null ? h('span.tgl-count', String(count)) : null);
    return h('div.tgl', b, content);
  }
  /** 보기 탭(Notion 뷰 탭) — 라디오 그룹 */
  function viewTabs(label, items, cur, onPick) {
    return h('div', { class: 'vtabs', role: 'radiogroup', 'aria-label': label },
      items.map(it => h('button', {
        type: 'button', role: 'radio', class: 'vtab' + (it.id === cur ? ' on' : ''), 'aria-checked': it.id === cur ? 'true' : 'false',
        onclick: () => { if (it.id !== cur) onPick(it.id); }
      }, it.icon ? icon(it.icon) : null, h('span', it.label), it.count != null ? h('span.vtab-n', String(it.count)) : null)));
  }

  /* ── 알람 행(목록 보기) ── */
  function alarmRow(a, opts = {}) {
    const on = S.isActive(a);
    const name = a.name || '이름 없는 알람';
    const label = a.kind === 'personal' ? `${name} 켜기` : `${name}에 내 참여`;
    return h('div', { class: 'arow' + (on ? '' : ' off'), dataset: { id: a.id } },
      h('button', { type: 'button', class: 'arow-main', onclick: () => nav().go('edit', { id: a.id }), 'aria-label': `${S.fmtTime(a.hour, a.min)} ${name}, ${S.daysLabel(a.days)} — 열기` },
        pageIcon(a.icon, 'm'),
        h('span.arow-txt',
          h('span.arow-l1', timeEl(a.hour, a.min, 'm'), h('span.arow-name', name)),
          h('span.arow-l2', h('span.arow-days', S.daysLabel(a.days)), opts.noKind ? null : kindTag(a), badges(a)))),
      sw(on, label, v => act().toggleAlarm(a.id, v)));
  }

  /* ════════ 첫 시작 ════════ */
  function first() {
    const step = (done, title, desc, action) => h('div', { class: 'todo' + (done ? ' done' : '') },
      h('span', { class: 'todo-box', 'aria-hidden': 'true' }, done ? icon('check') : null),
      h('div.todo-txt', h('span.todo-t', title), desc ? h('span.todo-d', desc) : null), action || null);
    return h('div.page.page-first',
      pageHead({ glyph: 'sunrise', color: 'sand' }, 'Let’s alarm에 오신 걸 환영해요', null, { cover: 'dawn' }),
      h('p.lead', '로그인 없이 바로 알람을 만들 수 있어요. 함께 일어나는 그룹은 원할 때 계정으로 시작해요.'),
      h('h2.h2', '몇 단계면 돼요'),
      step(false, '첫 알람 만들기', '이 기기에만 저장돼요. 나이도 계정도 묻지 않아요.'),
      step(false, '1분 시험 울림', '소리가 실제로 들리는지 내 귀로 확인해요.'),
      step(false, '(선택) 계정·그룹으로 시작', '만 16세 이상 · Google 계정'),
      h('div.stack',
        btn('바로 알람 만들기', () => nav().go('edit', { isNew: true }), 'btn-primary btn-block', 'plus'),
        btn('계정·그룹으로 시작(16+)', () => act().startLogin(), 'btn-secondary btn-block', 'users'),
        btn('초대 링크가 있어요', () => nav().go('invite', { id: (S.s.invites[0] || {}).id }), 'btn-ghost btn-block', 'link')),
      callout('info', '알람은 네트워크 없이도 이 기기에서 울려요. 계정은 그룹과 여러 기기 동기화에만 필요해요.'));
  }

  /* ════════ 오늘 ════════ */
  function today() {
    const s = S.s;
    const up = S.upcoming();
    const page = h('div.page');
    page.append(...[offlineLine(), pageHead({ glyph: 'sunrise', color: 'sand' }, '오늘', S.fmtDate(new Date()))].filter(Boolean));

    if (up) {
      const a = up.a;
      const snoozed = a.snoozedUntil && a.snoozedUntil > Date.now();
      page.append(h('section', { class: 'next', 'aria-labelledby': 'next-k' },
        h('div', { class: 'next-k', id: 'next-k' }, icon('alarm'), h('span', snoozed ? '스누즈 후 다시 울림' : '다음 울림'), h('span.dot', '·'), h('span', S.until(up.at))),
        h('div.next-time', timeEl(up.at.getHours(), up.at.getMinutes(), 'l'), h('span.next-day', S.relDay(up.at))),
        h('div.next-props',
          prop('type', '알람', h('span.inline', pageIcon(a.icon, 's'), a.name || '이름 없는 알람')),
          prop('select', '종류', kindTag(a)),
          prop('phone', '울릴 기기', deviceNames())),
        snoozed ? btn('지금 다시 울리기(시연)', () => act().startRing(a.id), 'btn-secondary', 'bell') : null));
    } else {
      page.append(h('section.next.next-empty', emptyState('alarm', s.alarms.length ? '켜진 알람이 없어요' : '아직 알람이 없어요',
        s.alarms.length ? '아래에서 켜거나 새로 만들어요.' : '첫 알람을 만들면 다음 울림이 여기에 보여요.',
        btn('새 알람', () => nav().go('edit', { isNew: true }), 'btn-link', 'plus'))));
    }

    const bad = Object.entries(s.readiness).filter(([, v]) => !v).map(([k]) => k);
    if (bad.length) {
      const msg = { battery: '배터리 최적화가 켜져 있어요', notif: '알림이 꺼져 있어요', exact: '정확한 알람 권한이 없어요', fsi: '전체 화면 알림이 꺼져 있어요', volume: '알람 음량이 0이에요', dnd: '방해 금지 예외가 아니에요' }[bad[0]];
      page.append(callout('alert', [h('strong', msg), h('span.co-sub', bad.length > 1 ? `외 ${bad.length - 1}개 · 알람이 늦거나 조용할 수 있어요` : '알람이 늦게 울릴 수 있어요')], 'warn',
        btn('확인', () => nav().go('settings'), 'btn-small')));
    }
    page.append(callout('bell', [h('strong', '1분 시험 울림'), h('span.co-sub', '예약 성공과 실제 울림은 달라요. 직접 들어 보고 기록해요.')], null,
      btn('시작', () => act().testRing(), 'btn-small')));

    /* 알람 데이터베이스(목록 보기) */
    const v = LA.app.todayView;
    const list = s.alarms.slice().sort((x, y) => (x.hour * 60 + x.min) - (y.hour * 60 + y.min));
    const personal = list.filter(a => a.kind === 'personal');
    const grouped = list.filter(a => a.kind === 'group');
    const db = h('section', { class: 'db', 'aria-labelledby': 'db-alarms' },
      h('div.db-head', h('h2', { class: 'h2', id: 'db-alarms' }, '알람'),
        iconBtn('plus', '새 알람', () => nav().go('edit', { isNew: true }), 'ibtn-s')),
      viewTabs('알람 보기', [
        { id: 'all', label: '전체', icon: 'list', count: list.length },
        { id: 'personal', label: '개인', icon: 'user', count: personal.length },
        { id: 'group', label: '그룹', icon: 'users', count: grouped.length }
      ], v, id => LA.motion.viewSwap(() => { LA.app.todayView = id; nav().refresh(); }, () => document.querySelector('.db-body'))));
    const body = h('div', { class: 'db-body', style: { viewTransitionName: 'dbview' } });
    if (!list.length) {
      body.append(emptyState('alarm', '아직 알람이 없어요', '새 알람을 만들면 이 목록에 문서처럼 쌓여요.', btn('첫 알람 만들기', () => nav().go('edit', { isNew: true }), 'btn-link', 'plus')));
    } else {
      if (v !== 'group') body.append(toggleBlock('personal', '개인', personal.length, personal.length ? personal.map(a => alarmRow(a, { noKind: true })) : h('p.muted.pad', '개인 알람이 없어요.')));
      if (v !== 'personal') {
        for (const g of s.groups) {
          const ga = grouped.filter(a => a.groupId === g.id);
          if (!ga.length) continue;
          body.append(toggleBlock('g-' + g.id, g.name, ga.length, ga.map(a => alarmRow(a, { noKind: true }))));
        }
        if (!grouped.length && v === 'group') body.append(h('p.muted.pad', '참여 중인 그룹 알람이 없어요. 함께 탭에서 그룹을 열어 고를 수 있어요.'));
      }
    }
    db.append(body);
    page.append(db);
    return page;
  }

  /* ════════ 알람 편집(문서) ════════ */
  function edit(p) {
    const s = S.s;
    const base = p.isNew ? null : S.alarmById(p.id);
    if (!p.isNew && !base) return h('div.page', navBar('알람'), emptyState('alarm', '알람을 찾을 수 없어요', null));
    if (!LA.app.draft || LA.app.draft._for !== (p.id || 'new')) {
      LA.app.draft = Object.assign(JSON.parse(JSON.stringify(base || S.alarm({ hour: 7, min: 0, icon: { glyph: 'alarm', color: 'gray' }, sync: s.account ? 'synced' : 'local' }))), { _for: p.id || 'new' });
      if (p.isNew && p.groupId) Object.assign(LA.app.draft, { kind: 'group', groupId: p.groupId });
    }
    const d = LA.app.draft;
    const g = d.kind === 'group' ? S.group(d.groupId) : null;
    const canSched = p.isNew || S.canEditSchedule(base);
    const rerender = () => nav().refresh();
    const set = patch => { Object.assign(d, patch); rerender(); };

    const page = h('div.page.page-doc');
    page.append(navBar(p.isNew ? '새 알람' : '알람', [
      !p.isNew ? iconBtn('more', '알람 동작', () => alarmActions(base)) : null,
      canSched ? h('button', { type: 'button', class: 'btn btn-text', onclick: () => act().saveAlarm(d, !!p.isNew) }, p.isNew ? '저장' : '완료')
        : h('button', { type: 'button', class: 'btn btn-text', onclick: () => nav().back() }, '닫기')
    ], '뒤로(저장 안 함)'));
    { const ol = offlineLine(); if (ol) page.append(ol); }

    if (!canSched) {
      page.append(h('div', { class: 'access-line', role: 'note' }, avatar('나', { size: 's' }),
        h('span', '보기·참여만 가능해요 — 시간·요일·이름은 ', h('strong', g ? g.name : '그룹'), '의 Owner·Admin이 바꿔요.')));
    }

    /* 아이콘 + 제목 */
    page.append(h('div.doc-head',
      h('button', { type: 'button', class: 'pi-btn', 'aria-label': '아이콘 바꾸기', disabled: !canSched || null, onclick: () => iconPicker(d, rerender) }, pageIcon(d.icon, 'l')),
      canSched
        ? h('input', { class: 'doc-title', type: 'text', value: d.name, placeholder: '제목 없음', 'aria-label': '알람 이름', maxlength: '40', oninput: e => { d.name = e.target.value; } })
        : h('h1', { class: 'doc-title ro', tabindex: '-1' }, d.name || '이름 없는 알람')));

    /* 시각 */
    page.append(timeInput(d, canSched, rerender));

    /* 속성 */
    const dayChips = h('div', { class: 'days', role: 'group', 'aria-label': '반복 요일' },
      S.DAY_SHORT.map((lbl, i) => h('button', {
        type: 'button', class: 'day' + (d.days[i] ? ' on' : ''), 'aria-pressed': d.days[i] ? 'true' : 'false', 'aria-label': S.DAY_FULL[i], disabled: !canSched || null,
        onclick: () => { d.days[i] = !d.days[i]; rerender(); }
      }, lbl)));
    const presets = canSched ? h('div.presets', [['주중', S.wk], ['주말', S.we], ['매일', S.all], ['한 번', [0, 0, 0, 0, 0, 0, 0].map(Boolean)]].map(([l, arr]) =>
      h('button', { type: 'button', class: 'chip' + (d.days.every((v, i) => v === arr[i]) ? ' on' : ''), 'aria-pressed': d.days.every((v, i) => v === arr[i]) ? 'true' : 'false', onclick: () => set({ days: arr.slice() }) }, l))) : null;
    const z = S.zoneOf(d.zone);
    const next = S.nextThree(d);
    const props = h('div.props',
      h('div.prop.prop-block', h('span.prop-k', icon('repeat'), h('span', '반복')), h('div.prop-v', dayChips, presets)),
      prop('globe', '시간대', `${z.label} (${z.off})`, canSched ? { onClick: () => pickSheet('시간대', S.ZONES.map(o => ({ id: o.id, label: o.label, desc: o.off + (o.id === 'Asia/Seoul' ? ' · 이 기기' : '') })), d.zone, v => set({ zone: v })) } : {}),
      kindProp(d, p.isNew, set),
      prop('volume', '소리', d.sound, { onClick: () => pickSheet('소리', S.SOUNDS.map(x => ({ id: x, label: x })), d.sound, v => set({ sound: v })) }),
      prop('vibrate', '진동', null, { trailing: sw(d.vibrate, '진동', v => set({ vibrate: v }), { small: true }), cls: 'prop-sw' }),
      prop('snooze', '스누즈 간격', `${d.snoozeMin}분 · 회차당 최대 3회`, { onClick: () => pickSheet('스누즈 간격', [5, 10, 15].map(n => ({ id: n, label: n + '분', desc: n === 5 ? '기본' : null })), d.snoozeMin, v => set({ snoozeMin: v })) }),
      prop('calendar', '다음 울림', next.length ? h('span.next3', next.map(n => h('span', `${S.relDay(n)} ${S.fmtTime(n.getHours(), n.getMinutes())}`))) : '울림 없음'),
      d.zone !== 'Asia/Seoul' && next[0] ? prop('info', '내 시간대로', `서울 기준 ${convertNote(d, next[0])}`) : null,
      prop('phone', '적용 기기', deviceNames()));
    page.append(props);

    /* 그룹: 나에게만 적용(바로 적용) */
    if (d.kind === 'group') {
      const real = base || d;
      page.append(h('h2.h2', '나에게만 적용'),
        h('p.muted', p.isNew ? '저장한 뒤 그룹에서 각자 켜요. 작성자도 참여는 기본 꺼짐이에요.' : '이 설정은 나만 바꿀 수 있고 바로 적용돼요. 다른 멤버 설정과 분리돼 있어요.'));
      if (!p.isNew) {
        page.append(h('div.props',
          prop('checkbox', '내 참여', null, { trailing: sw(real.join, '내 참여', v => act().toggleAlarm(real.id, v), { small: true }), cls: 'prop-sw' }),
          prop('stop', '해제하면', S.SCOPE[real.dismissScope], { onClick: () => scopeSheet(real, 'dismiss') }),
          prop('snooze', '스누즈하면', S.SCOPE[real.snoozeScope], { onClick: () => scopeSheet(real, 'snooze') }),
          prop('shield', '다른 멤버의 해제 받기', null, { trailing: sw(real.allowRemoteDismiss, '다른 멤버가 내 알람을 해제하도록 허용', v => act().setConsent(real.id, 'dismiss', v), { small: true }), cls: 'prop-sw' }),
          prop('shield', '다른 멤버의 스누즈 받기', null, { trailing: sw(real.allowRemoteSnooze, '다른 멤버가 내 알람을 스누즈하도록 허용', v => act().setConsent(real.id, 'snooze', v), { small: true }), cls: 'prop-sw' })),
          callout('info', [h('span', '‘그룹 전체’는 그 행동을 받기로 한 멤버에게만 전달돼요. 전달·즉시 반영은 보장되지 않아요.'),
            h('span.co-sub', '다른 멤버의 스누즈는 현재 울리는 중일 때만, 최대 2회 적용돼요. 내가 직접 쓸 1회는 남겨 둬요.')]));
      }
    }
    if (!p.isNew && base.kind === 'personal') {
      page.append(h('div.danger-zone', btn('알람 삭제', () => confirmDelete(base), 'btn-danger-text', 'trash')));
    }
    return page;
  }
  function convertNote(d, at) {
    const diff = S.zoneOf(d.zone).diff;
    const t = new Date(at.getTime() - diff * 3600000);
    return `${S.relDay(t)} ${S.fmtTime(t.getHours(), t.getMinutes())}`;
  }
  function kindProp(d, isNew, set) {
    const g = d.kind === 'group' ? S.group(d.groupId) : null;
    if (!isNew) return prop('select', '종류', h('span.inline', g ? tag(g.name, g.icon.color, 'users') : tag('개인', 'gray', 'user'), h('span.lock-note', icon('lock'), '저장 후 바꿀 수 없어요')));
    const opts = [{ id: 'personal', label: '개인', desc: '내 기기에만. 그룹에 보이지 않아요' }].concat(
      S.s.groups.map(gr => ({ id: gr.id, label: '그룹 · ' + gr.name, desc: gr.role === 'member' ? 'Member는 그룹 알람을 만들 수 없어요' : '멤버마다 참여·범위를 따로 정해요', disabled: gr.role === 'member' || !S.s.account })));
    return prop('select', '종류', g ? tag(g.name, g.icon.color, 'users') : tag('개인', 'gray', 'user'), {
      onClick: () => pickSheet('종류', opts, d.kind === 'group' ? d.groupId : 'personal', v => set(v === 'personal' ? { kind: 'personal', groupId: null } : { kind: 'group', groupId: v, join: false }),
        S.s.account ? '그룹 알람은 그룹 소유예요. 일정은 Owner·Admin이 관리하고, 참여는 멤버가 각자 켜요.' : '그룹 알람은 계정이 있어야 만들 수 있어요.')
    });
  }

  function timeInput(d, can, rerender) {
    const h12 = S.s.h12;
    const disp = h12 ? (d.hour % 12 === 0 ? 12 : d.hour % 12) : d.hour;
    const pm = d.hour >= 12;
    const setH = v => {
      v = Math.round(Number(v));
      if (!Number.isFinite(v)) return;
      if (h12) { v = ((v - 1 + 12) % 12) + 1; d.hour = (v % 12) + (pm ? 12 : 0); }
      else d.hour = ((v % 24) + 24) % 24;
      rerender();
    };
    const setM = v => { v = Math.round(Number(v)); if (!Number.isFinite(v)) return; d.min = ((v % 60) + 60) % 60; rerender(); };
    const field = (val, label, onSet, step, min, max) => h('div.tf',
      h('button', { type: 'button', class: 'ibtn tf-step', 'aria-label': label + ' 올리기', disabled: !can || null, onclick: () => onSet(val + step) }, icon('chevD', 'flip')),
      h('input', {
        class: 'tf-in', type: 'number', inputmode: 'numeric', min, max, value: S.pad(val), 'aria-label': label, disabled: !can || null,
        onchange: e => onSet(e.target.value),
        onkeydown: e => { if (e.key === 'ArrowUp') { e.preventDefault(); onSet(val + step); } if (e.key === 'ArrowDown') { e.preventDefault(); onSet(val - step); } }
      }),
      h('button', { type: 'button', class: 'ibtn tf-step', 'aria-label': label + ' 내리기', disabled: !can || null, onclick: () => onSet(val - step) }, icon('chevD')));
    return h('div', { class: 'timein', role: 'group', 'aria-label': '울릴 시각' },
      h12 ? h('div', { class: 'seg seg-v', role: 'radiogroup', 'aria-label': '오전/오후' },
        ['오전', '오후'].map((l, i) => h('button', { type: 'button', role: 'radio', class: 'seg-b' + ((i === 1) === pm ? ' on' : ''), 'aria-checked': (i === 1) === pm ? 'true' : 'false', disabled: !can || null,
          onclick: () => { if ((i === 1) !== pm) { d.hour = (d.hour + 12) % 24; rerender(); } } }, l))) : null,
      field(disp, '시', setH, 1, h12 ? 1 : 0, h12 ? 12 : 23),
      h('span.tf-colon', ':'),
      field(d.min, '분', setM, 1, 0, 59));
  }

  function iconPicker(d, rerender) {
    ui().sheet(close => [
      h('div.sheet-h', h('h2.sheet-title', '아이콘 ', proposal()), iconBtn('close', '닫기', close)),
      h('p.muted.pad-x', '이모지 대신 직접 그린 글리프 — 기기마다 모양이 달라지지 않아요.'),
      h('div', { class: 'glyphs', role: 'radiogroup', 'aria-label': '모양' }, LA.dom.GLYPHS.map(gl => h('button', {
        type: 'button', role: 'radio', class: 'glyph' + (d.icon.glyph === gl ? ' on' : ''), 'aria-checked': d.icon.glyph === gl ? 'true' : 'false', 'aria-label': gl,
        onclick: () => { d.icon = { glyph: gl, color: d.icon.color }; close(); rerender(); }
      }, pageIcon({ glyph: gl, color: d.icon.color }, 'm')))),
      h('div', { class: 'swatches', role: 'radiogroup', 'aria-label': '색' }, LA.dom.COLORS.map(c => h('button', {
        type: 'button', role: 'radio', class: 'swatch c-' + c + (d.icon.color === c ? ' on' : ''), 'aria-checked': d.icon.color === c ? 'true' : 'false',
        'aria-label': { gray: '회색', sand: '모래', rose: '장미', sage: '세이지', sky: '하늘', lilac: '라일락' }[c],
        onclick: () => { d.icon = { glyph: d.icon.glyph, color: c }; close(); rerender(); }
      })))
    ], { label: '아이콘 고르기' });
  }

  /** 선택 시트(Notion ‘Change access’) — 제목+설명, 체크, 비활성 이유 */
  function pickSheet(title, options, cur, onPick, foot) {
    ui().sheet(close => [
      h('div.sheet-h', h('h2.sheet-title', title), iconBtn('close', '닫기', close)),
      h('div', { class: 'opts', role: 'radiogroup', 'aria-label': title }, options.map(o => h('button', {
        type: 'button', role: 'radio', class: 'opt' + (o.id === cur ? ' on' : ''), 'aria-checked': o.id === cur ? 'true' : 'false', disabled: o.disabled || null, autofocus: o.id === cur || null,
        onclick: () => { close(); if (o.id !== cur) onPick(o.id); }
      }, h('span.opt-txt', h('span.opt-t', o.label), o.desc ? h('span.opt-d', o.desc) : null), h('span.opt-chk', o.id === cur ? icon('check') : null)))),
      foot ? h('p.sheet-foot', foot) : null
    ], { label: title });
  }
  LA.pickSheet = pickSheet;

  function scopeSheet(a, kind) {
    const allowed = kind === 'dismiss' ? a.allowRemoteDismiss : a.allowRemoteSnooze;
    const verb = kind === 'dismiss' ? '해제' : '스누즈';
    pickSheet(verb + '하면', [
      { id: 'self', label: '내 기기만', desc: `기본값. 이 계정의 내 기기들에서만 ${verb}돼요.` },
      { id: 'group', label: '그룹 전체(동의한 멤버)', desc: allowed ? `‘${verb} 받기’를 켠 멤버에게만 전달돼요. 전달·즉시 반영은 보장되지 않아요.` : `먼저 ‘다른 멤버의 ${verb} 받기’를 켜야 고를 수 있어요.`, disabled: !allowed }
    ], kind === 'dismiss' ? a.dismissScope : a.snoozeScope, v => act().setScope(a.id, kind, v),
    '울림 화면에서는 범위가 몰래 바뀌지 않아요. 여기서 정한 범위가 버튼 아래에 그대로 표시돼요.');
  }

  function alarmActions(a) {
    const items = [
      { label: '1분 뒤 울려 보기(시연)', icon: 'bell', onSelect: () => act().startRing(a.id) },
      a.kind === 'group' ? { label: '그룹 열기', icon: 'users', onSelect: () => nav().go('group', { id: a.groupId }) } : null,
      a.kind === 'personal' ? { label: '알람 삭제', icon: 'trash', danger: true, onSelect: () => confirmDelete(a) } : null
    ].filter(Boolean);
    ui().actionSheet('알람 동작', items);
  }
  function confirmDelete(a) {
    ui().dialog(close => [
      h('h2.dlg-title', '이 알람을 삭제할까요?'),
      h('p.dlg-body', `‘${a.name || '이름 없는 알람'}’의 앞으로의 울림이 모두 취소돼요. 기록은 남아요.`),
      h('div.dlg-actions', btn('삭제', () => { close(); act().deleteAlarm(a.id); }, 'btn-danger btn-block'), btn('취소', close, 'btn-secondary btn-block'))
    ], { label: '알람 삭제 확인', role: 'alertdialog' });
  }

  /* ════════ 함께 ════════ */
  function together() {
    const s = S.s;
    const page = h('div.page', offlineLine() || [], pageHead({ glyph: 'users', color: 'sky' }, '함께', s.account ? `그룹 ${s.groups.length}개` : null));
    for (const inv of s.invites) {
      page.append(h('button', { type: 'button', class: 'invite-card', onclick: () => nav().go('invite', { id: inv.id }) },
        pageIcon(inv.icon, 'm'),
        h('span.ic-txt', h('span.ic-t', `${inv.inviter}님이 ‘${inv.group}’에 초대했어요`), h('span.ic-d', `멤버 ${inv.members}명 · ${inv.expires} · 미리보기 후 가입`)),
        h('span.prop-chev', icon('chevR'))));
    }
    if (!s.account) {
      page.append(emptyState('users', '그룹은 계정이 있어야 써요', '알람은 로그인 없이 계속 쓸 수 있어요. 그룹은 만 16세 이상 Google 계정으로 시작해요.',
        [btn('계정으로 시작(16+)', () => act().startLogin(), 'btn-link')]));
      return page;
    }
    page.append(h('h2.h2', '내 그룹'));
    if (!s.groups.length) page.append(emptyState('users', '아직 그룹이 없어요', '초대 링크로 들어가거나 새 그룹을 만들어요.', null));
    const list = h('div.plist');
    for (const g of s.groups) {
      const ga = s.alarms.filter(a => a.groupId === g.id);
      const joined = ga.filter(a => a.join);
      const nx = joined.map(a => S.nextRing(a)).filter(Boolean).sort((x, y) => x - y)[0];
      list.append(h('button', { type: 'button', class: 'prow', onclick: () => nav().go('group', { id: g.id }) },
        pageIcon(g.icon, 'm'),
        h('span.prow-txt', h('span.prow-t', g.name),
          h('span.prow-d', [nx ? `다음 ${S.fmtTime(nx.getHours(), nx.getMinutes())}` : '참여 중인 알람 없음', `참여 ${joined.length}/${ga.length}`, `멤버 ${g.members.length}`].join(' · '))),
        tag(S.ROLE[g.role], 'gray'),
        h('span.prop-chev', icon('chevR'))));
    }
    list.append(h('button', { type: 'button', class: 'prow prow-add', onclick: () => newGroupDialog() }, h('span.pi.pi-m.c-gray', icon('plus')), h('span.prow-txt', h('span.prow-t', '새 그룹'))));
    page.append(list);
    page.append(h('button', { type: 'button', class: 'linkrow', onclick: () => sharedInfoSheet() }, icon('info'), h('span', '그룹에 공유되는 정보 보기'), icon('chevR')));
    return page;
  }
  function newGroupDialog() {
    let name = '';
    ui().dialog(close => {
      const ok = btn('만들기', () => { if (!name.trim()) return; close(); act().createGroup(name.trim()); }, 'btn-primary btn-block');
      ok.disabled = true;
      return [
        h('h2.dlg-title', '새 그룹'),
        h('p.dlg-body', '내가 Owner가 돼요. 멤버는 초대 링크로 들어오고, 알람은 각자 골라 켜요.'),
        h('label.field', h('span.field-l', '그룹 이름'), h('input', { class: 'input', type: 'text', maxlength: '30', placeholder: '예: 아침 운동', oninput: e => { name = e.target.value; ok.disabled = !name.trim(); } })),
        h('div.dlg-actions', ok, btn('취소', close, 'btn-secondary btn-block'))
      ];
    }, { label: '새 그룹 만들기' });
  }
  function sharedInfoSheet() {
    ui().sheet(close => [
      h('div.sheet-h', h('h2.sheet-title', '그룹에 공유되는 정보'), iconBtn('close', '닫기', close)),
      h('ul.bul',
        h('li', h('strong', '항상: '), '표시 이름, 역할, 알람별 참여 여부'),
        h('li', h('strong', '내가 켤 때만: '), '해제·스누즈 응답(‘응답 공개’, 기본 꺼짐)'),
        h('li', h('strong', '보이지 않음: '), '개인 알람, 기기 정보, 원격 허용 여부, 수면 상태')),
      callout('info', '‘그룹 명령 적용’은 다른 멤버의 해제가 내 기기에 적용됐다는 뜻이지, 내가 일어났다는 뜻이 아니에요. 해제는 기상 증명이 아니에요.'),
      h('div.pad', btn('확인', close, 'btn-secondary btn-block'))
    ], { label: '그룹에 공유되는 정보' });
  }

  /* ════════ 그룹 상세(커버가 있는 문서) ════════ */
  function statusTag(st) {
    if (!st) return tag('기록 없음', 'gray');
    if (st.t === 'dismiss') return tag('해제 · ' + st.at, 'sage', 'check');
    if (st.t === 'snooze') return tag(`스누즈 ${st.n}회 · ${st.at}`, 'sky', 'snooze');
    if (st.t === 'applied') return tag(`그룹 명령 적용 · ${st.by}`, 'lilac', 'users');
    if (st.t === 'pending') return tag('전달 중', 'sand', 'pending');
    return tag('결과 미확인', 'gray', 'question');
  }
  LA.statusTag = statusTag;
  function logItem(l) {
    return h('div.cmt', avatar(l.who),
      h('div.cmt-body',
        h('div.cmt-h', h('span.cmt-who', l.who), h('span.cmt-when', l.when)),
        h('p.cmt-text', l.text.map(t => typeof t === 'string' ? t : t.m ? h('span.mention', '@' + t.m) : h('strong', t.b))),
        l.rev ? h('div.cmt-tags', tag('r' + l.rev, 'gray', 'hash'), l.applied ? tag('내 기기 적용됨', 'sage', 'check') : tag('적용 대기', 'sand', 'pending')) : null));
  }
  LA.logItem = logItem;

  function groupPage(p) {
    const s = S.s;
    const g = S.group(p.id);
    if (!g) return h('div.page', navBar('그룹'), emptyState('users', '그룹을 찾을 수 없어요', null));
    const me = g.members.find(m => m.me);
    const ga = s.alarms.filter(a => a.groupId === g.id);
    const cur = g.current && S.alarmById(g.current.alarmId);
    const page = h('div.page.page-doc',
      navBar(g.name, [
        h('button', { type: 'button', class: 'btn btn-text', onclick: () => shareSheet(g) }, '공유'),
        iconBtn('more', '그룹 동작', () => ui().actionSheet(g.name, [
          { label: '멤버와 권한', icon: 'users', onSelect: () => shareSheet(g) },
          { label: '초대 링크', icon: 'link', onSelect: () => shareSheet(g, 'link') },
          { label: '그룹에 공유되는 정보', icon: 'info', onSelect: () => sharedInfoSheet() },
          { label: '그룹 나가기', icon: 'logout', danger: true, onSelect: () => confirmLeave(g) }
        ]))
      ], '함께로 돌아가기'),
      offlineLine() || [],
      pageHead(g.icon, g.name, null, { cover: g.cover }),
      h('div.props',
        prop('key', '내 역할', tag(S.ROLE[g.role], 'gray')),
        prop('users', '멤버', h('span.inline', h('span.avs', g.members.slice(0, 4).map(m => avatar(m.name, { size: 's' }))), `${g.members.length}명`), { onClick: () => shareSheet(g) }),
        prop('eye', '내 응답 공개', null, { trailing: sw(me.share, '내 해제·스누즈를 그룹에 공개', v => act().setShare(g.id, v), { small: true }), cls: 'prop-sw' }),
        prop('pending', '업데이트', g.current ? g.current.updated : '—')));

    page.append(h('h2.h2', '일정'), h('p.muted', g.role === 'member' ? '일정은 Owner·Admin이 바꿔요. 참여는 알람마다 내가 정해요(기본 꺼짐).' : '내가 일정을 바꿀 수 있어요. 참여는 멤버가 각자 정해요.'));
    page.append(h('div.db-body', ga.length ? ga.map(a => alarmRow(a, { noKind: true })) : h('p.muted.pad', '아직 알람이 없어요.')));
    if (g.role !== 'member') page.append(h('button', { type: 'button', class: 'addrow', onclick: () => nav().go('edit', { isNew: true, groupId: g.id }) }, icon('plus'), h('span', '새 그룹 알람')));

    if (cur) {
      const hidden = g.members.filter(m => !m.me && !m.share).length;
      page.append(h('h2.h2', '현재 회차'),
        h('p.muted', `${cur.name} · ${S.fmtTime(cur.hour, cur.min)} · ${g.current.updated} 업데이트`),
        LA.app.view.offline ? callout('wifiOff', '오프라인이에요. 현황은 연결되면 갱신돼요.', 'warn') : null,
        h('div', { class: 'people', role: 'list' }, g.members.map(m => h('div', { class: 'person', role: 'listitem' },
          avatar(m.name), h('span.person-n', m.name, m.me ? h('span.you', ' (나)') : null),
          m.me ? (cur.join ? h('span.inline', statusTag(m.status), !m.share ? h('span.only-me', '나만 보임') : null) : tag('참여 안 함', 'gray'))
            : m.share ? statusTag(m.status) : tag('비공개', 'gray', 'lock')))),
        h('p.muted.small', hidden ? `${hidden}명은 응답을 공개하지 않아 ‘비공개’로 보여요.` : '모든 멤버가 응답을 공개했어요.'),
        callout('info', '그룹 명령 적용은 그 멤버가 직접 응답한 기록이 아니에요. 해제는 기상 증명이 아니에요.'));
    }
    page.append(h('h2.h2', '변경 내역'), h('div.cmts', g.log.map(logItem)));
    page.append(h('div.danger-zone', btn('그룹 나가기', () => confirmLeave(g), 'btn-danger-text', 'logout')));
    return page;
  }
  function confirmLeave(g) {
    ui().dialog(close => [
      h('h2.dlg-title', `‘${g.name}’에서 나갈까요?`),
      h('p.dlg-body', '이 기기에서 그룹 알람 예약이 바로 취소돼요. 그룹 일정은 남은 멤버에게 그대로 있어요.'),
      g.role === 'owner' ? callout('alert', 'Owner는 먼저 다른 멤버에게 소유권을 넘겨야 해요(상대 동의 필요).', 'warn') : null,
      h('div.dlg-actions', btn('나가기', () => { close(); act().leaveGroup(g.id); }, 'btn-danger btn-block', null, { disabled: g.role === 'owner' || null }), btn('취소', close, 'btn-secondary btn-block'))
    ], { label: '그룹 나가기 확인', role: 'alertdialog' });
  }

  /* ── 공유 시트(Notion Share settings) ── */
  function shareSheet(g, startTab) {
    let tab = startTab || 'members';
    const me = g.members.find(m => m.me);
    ui().sheet((close, rebuild) => {
      const seg = h('div', { class: 'seg', role: 'tablist', 'aria-label': '공유 보기' },
        [['members', '멤버'], ['link', '초대 링크']].map(([id, l]) => h('button', {
          type: 'button', role: 'tab', class: 'seg-b' + (tab === id ? ' on' : ''), 'aria-selected': tab === id ? 'true' : 'false',
          onclick: () => { tab = id; rebuild(); }
        }, l)));
      const out = [h('div.sheet-h', iconBtn('question', '공유 도움말', () => sharedInfoSheet()), h('h2.sheet-title', '멤버와 권한'), h('button', { type: 'button', class: 'btn btn-text', onclick: close }, '완료')), h('div.pad-x', seg)];
      if (tab === 'members') {
        out.push(h('div.access-line', avatar('나', { size: 's' }), h('span', '나는 이 그룹의 ', h('strong', S.ROLE[g.role]), '예요 · ', S.ROLE_DESC[g.role])));
        out.push(h('div.people.people-share', g.members.map(m => {
          const sub = `${S.ROLE[m.role]} · 응답 ${m.share ? '공개' : '비공개'}`;
          let trail = null;
          if (m.me) trail = h('button', { type: 'button', class: 'btn btn-text btn-small', onclick: () => myAccessSheet(g, rebuild) }, '내 공개', icon('chevD'));
          else if (g.role === 'owner') trail = h('button', { type: 'button', class: 'btn btn-text btn-small', 'aria-label': `${m.name} 역할: ${S.ROLE[m.role]}`, onclick: () => roleSheet(g, m, rebuild) }, S.ROLE[m.role], icon('chevD'));
          return h('div.person', avatar(m.name), h('span.person-txt', h('span.person-n', m.name, m.me ? h('span.you', ' (나)') : null), h('span.person-d', sub)), trail);
        })));
        out.push(h('p.sheet-foot', '역할은 일정 관리 권한이에요. 다른 멤버의 알람을 끄는 권한이 아니에요 — 원격 해제·스누즈는 각자 알람마다 직접 허용해요.'));
      } else {
        const can = g.role !== 'member';
        out.push(h('div.props.pad-x',
          prop('link', '초대 링크', null, { trailing: sw(g.link.on, '초대 링크 켜기', v => { act().setLink(g.id, { on: v }); rebuild(); }, { small: true, disabled: !can }), cls: 'prop-sw' }),
          prop('pending', '링크 만료', h('span.inline', g.link.expires + ' 후', proposal('기간 선택')), can && g.link.on ? { onClick: () => pickSheet('링크 만료', ['1일', '3일', '7일'].map(x => ({ id: x, label: x + ' 후' })), g.link.expires, v => { act().setLink(g.id, { expires: v }); rebuild(); }) } : {})));
        if (!can) out.push(h('p.sheet-foot', '초대 링크는 Owner·Admin이 만들고 회수해요.'));
        if (g.link.on) {
          out.push(h('div.pad-x', h('div.linkfield', icon('link'), h('span', 'letsalarm.app/i/••••-7KQ2'))));
          out.push(h('div.pad-x', callout('info', '링크만으로는 가입되지 않아요. 미리보기에서 가입을 확인하고, 알람은 모두 꺼진 채 시작해요.')));
          out.push(h('div.stack.pad-x', btn('링크 복사', () => ui().toast('초대 링크를 복사했어요', { icon: 'link' }), 'btn-primary btn-block', 'link'),
            can ? btn('링크 회수', () => { act().setLink(g.id, { on: false }); ui().toast('링크를 회수했어요 · 이미 보낸 링크는 열리지 않아요', { icon: 'lock' }); rebuild(); }, 'btn-danger-text btn-block') : null));
        } else out.push(h('div.pad-x', emptyState('link', '초대 링크가 꺼져 있어요', can ? '켜면 새 링크가 만들어져요.' : null, null)));
      }
      return out;
    }, { label: '멤버와 권한', tall: true });
  }
  function myAccessSheet(g, rebuildParent) {
    const me = g.members.find(m => m.me);
    pickSheet('내 응답 공개', [
      { id: false, label: '비공개', desc: '기본값. 그룹에는 ‘비공개’로만 보여요. 내 기록과 기기 동기화는 그대로예요.' },
      { id: true, label: '공개', desc: '내 해제·스누즈와 그룹 명령 적용이 이 그룹 멤버에게 보여요.' }
    ], !!me.share, v => { act().setShare(g.id, v, true); rebuildParent && rebuildParent(); }, '끄면 과거 응답도 그룹 화면에서 숨겨요. 원격 해제·스누즈 허용과는 별개예요.');
  }
  function roleSheet(g, m, rebuildParent) {
    pickSheet(`${m.name}의 역할`, ['owner', 'admin', 'member'].map(r => ({ id: r, label: S.ROLE[r], desc: S.ROLE_DESC[r] })), m.role, v => {
      if (v === 'owner') {
        ui().dialog(close => [
          h('h2.dlg-title', `${m.name}님에게 소유권을 넘길까요?`),
          h('p.dlg-body', `${m.name}님이 수락해야 이전돼요. 이전되면 나는 Admin이 돼요.`),
          h('div.dlg-actions', btn('이전 요청 보내기', () => { close(); ui().toast(`${m.name}님에게 이전 요청을 보냈어요`, { icon: 'send' }); }, 'btn-primary btn-block'), btn('취소', close, 'btn-secondary btn-block'))
        ], { label: '소유권 이전', role: 'alertdialog' });
      } else { act().setRole(g.id, m.id, v); rebuildParent && rebuildParent(); }
    }, '관리자 역할이 다른 멤버의 원격 제어 동의를 대신하지 않아요.');
  }
  LA.shareSheetMobile = shareSheet;

  /* ════════ 초대 미리보기 → 알람 고르기 ════════ */
  function invite(p) {
    const s = S.s;
    const inv = s.invites.find(i => i.id === p.id) || s.invites[0];
    if (!inv) return h('div.page', navBar('초대'), emptyState('mail', '열 수 있는 초대가 없어요', '만료됐거나 회수된 링크예요.', null));
    let display = s.account ? '나' : '';
    const name = h('input', { class: 'input input-inline', type: 'text', value: display, placeholder: '그룹에서 보일 이름', 'aria-label': '표시 이름', maxlength: '20', oninput: e => { display = e.target.value; } });
    return h('div.page.page-doc',
      navBar('초대 미리보기', null),
      pageHead(inv.icon, inv.group, null, { cover: inv.cover }),
      h('div.props',
        prop('user', '초대한 사람', h('span.mention', '@' + inv.inviter)),
        prop('users', '멤버', inv.members + '명'),
        prop('pending', '만료', inv.expires),
        prop('alarm', '그룹 알람', inv.alarms.length + '개 · 가입 후 골라 켜요'),
        h('label.prop', h('span.prop-k', icon('type'), h('span', '표시 이름')), h('span.prop-v', name))),
      h('h2.h2', '가입하면 그룹에 보이는 것'),
      h('ul.bul', h('li', '표시 이름과 역할(Member)'), h('li', '알람별 참여 여부'), h('li', '해제·스누즈 응답은 내가 ‘응답 공개’를 켤 때만 — 기본 꺼짐')),
      callout('bell', [h('strong', '가입해도 알람은 모두 꺼진 채 시작해요.'), h('span.co-sub', '다음 단계에서 원하는 알람만 골라 켜요. 링크를 연 것만으로는 가입되지 않아요.')]),
      h('div.stack',
        btn('가입하기', () => act().acceptInvite(inv.id, display), 'btn-primary btn-block'),
        btn('나중에', () => nav().back(), 'btn-ghost btn-block')));
  }
  function join(p) {
    const g = S.group(p.groupId);
    if (!g) return h('div.page', navBar('알람 고르기'), emptyState('users', '그룹을 찾을 수 없어요', null));
    const ga = S.s.alarms.filter(a => a.groupId === g.id);
    const picked = LA.app.joinPick || (LA.app.joinPick = {});
    const n = ga.filter(a => picked[a.id]).length;
    return h('div.page.page-doc',
      navBar('알람 고르기', null),
      pageHead(g.icon, '참여할 알람을 고르세요', `${g.name}에 가입했어요. 고른 알람만 이 기기에 예약돼요.`),
      h('div', { class: 'todos', role: 'group', 'aria-label': '참여할 알람' }, ga.map(a => h('button', {
        type: 'button', role: 'checkbox', class: 'todo todo-btn' + (picked[a.id] ? ' done' : ''), 'aria-checked': picked[a.id] ? 'true' : 'false',
        onclick: () => { picked[a.id] = !picked[a.id]; nav().refresh(); }
      }, h('span', { class: 'todo-box', 'aria-hidden': 'true' }, picked[a.id] ? icon('check') : null),
        h('span.todo-txt', h('span.todo-t', timeEl(a.hour, a.min, 's'), ' ', a.name), h('span.todo-d', S.daysLabel(a.days) + ' · 해제·스누즈는 기본 ‘내 기기만’'))))),
      h('p.muted', '원격 해제·스누즈 받기는 알람마다 꺼져 있어요. 필요하면 알람을 열어 위험 설명을 읽고 켜요.'),
      h('div.stack', btn(n ? `${n}개 참여하고 시작` : '아무것도 켜지 않고 시작', () => act().finishJoin(g.id), 'btn-primary btn-block')));
  }

  /* ════════ 기록 ════════ */
  const HT = {
    dismiss: ['해제', 'sage', 'check'], snooze: ['스누즈', 'sky', 'snooze'], timeout: ['자동 종료(미응답)', 'sand', 'pending'],
    unknown: ['결과 미확인', 'gray', 'question'], applied: ['그룹 명령 적용', 'lilac', 'users'], test: ['시험 울림', 'gray', 'bell']
  };
  LA.HT = HT;
  function histTag(e) {
    const [l, c, i] = HT[e.type] || HT.unknown;
    if (e.type === 'snooze') return tag(`${l} ${e.n || 1}회`, c, i);
    if (e.type === 'test') return tag(e.heard === false ? '시험 · 안 들림' : e.heard ? '시험 · 들림' : l, e.heard === false ? 'rose' : c, i);
    return tag(l, c, i);
  }
  LA.histTag = histTag;
  function histSub(e) {
    const src = e.source === 'this' ? '이 기기' : `계정 · ${e.device || '다른 기기'}`;
    if (e.type === 'applied') return `${e.by}님의 그룹 해제가 적용됨 · ${src}`;
    if (e.scope === 'group') return `${src} · 그룹 전체(동의한 멤버)`;
    if (e.scope === 'device') return `${src} · 이 기기만`;
    if (e.scope === 'self') return `${src} · 내 기기만`;
    return src;
  }
  LA.histSub = histSub;
  function filterHist(f) {
    const map = { all: null, dismiss: ['dismiss'], snooze: ['snooze'], timeout: ['timeout', 'unknown'], applied: ['applied'], test: ['test'] };
    const allow = map[f];
    return S.s.history.filter(e => !allow || allow.includes(e.type)).sort((a, b) => b.ts - a.ts);
  }
  LA.filterHist = filterHist;
  function history() {
    const v = LA.app.histView, f = LA.app.histFilter;
    const items = filterHist(f);
    const page = h('div.page', offlineLine() || [], pageHead({ glyph: 'history', color: 'gray' }, '기록', '이 기기와 내 계정의 응답'));
    page.append(viewTabs('기록 보기', [{ id: 'list', label: '목록', icon: 'list' }, { id: 'cal', label: '캘린더', icon: 'calendar' }], v,
      id => LA.motion.viewSwap(() => { LA.app.histView = id; nav().refresh(); }, () => document.querySelector('.hist-body'))));
    page.append(h('div', { class: 'chips', role: 'radiogroup', 'aria-label': '결과 필터' },
      [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '미응답·미확인'], ['applied', '그룹 명령'], ['test', '시험']].map(([id, l]) =>
        h('button', { type: 'button', role: 'radio', class: 'chip' + (f === id ? ' on' : ''), 'aria-checked': f === id ? 'true' : 'false', onclick: () => { LA.app.histFilter = id; nav().refresh(); } }, l))));
    const body = h('div', { class: 'hist-body', style: { viewTransitionName: 'dbview' } });
    if (!items.length) body.append(emptyState('history', '아직 기록이 없어요', '알람을 해제하거나 스누즈하면 날짜별로 쌓여요.', null));
    else if (v === 'list') {
      const byDay = new Map();
      for (const e of items) { const d = new Date(e.ts); const k = d.toDateString(); if (!byDay.has(k)) byDay.set(k, { d, list: [] }); byDay.get(k).list.push(e); }
      for (const { d, list } of byDay.values()) {
        body.append(h('div.hday', h('h3.hday-t', `${S.relDay(d)} · ${d.getMonth() + 1}월 ${d.getDate()}일`, h('span.tgl-count', String(list.length))),
          list.map(e => h('div.hrow', h('span.hrow-time', S.fmtTs(e.ts)), pageIcon({ glyph: e.glyph || 'alarm', color: 'gray' }, 's'),
            h('span.hrow-txt', h('span.hrow-n', e.alarm), h('span.hrow-d', histSub(e))), histTag(e)))));
      }
    } else body.append(monthGrid(items));
    page.append(body);
    page.append(callout('info', '해제는 기상 증명이 아니에요. ‘그룹 명령 적용’은 내가 직접 응답한 기록이 아니에요.'));
    return page;
  }
  function monthGrid(items) {
    const now = new Date();
    const y = now.getFullYear(), m = now.getMonth();
    const first = new Date(y, m, 1);
    const lead = S.dayIdx(first);
    const days = new Date(y, m + 1, 0).getDate();
    const sel = LA.app.histDay || now.getDate();
    const byDate = {};
    for (const e of items) { const d = new Date(e.ts); if (d.getMonth() === m && d.getFullYear() === y) (byDate[d.getDate()] = byDate[d.getDate()] || []).push(e); }
    const cells = [];
    for (let i = 0; i < lead; i++) cells.push(h('span.mc.mc-pad', { 'aria-hidden': 'true' }));
    for (let dd = 1; dd <= days; dd++) {
      const evs = byDate[dd] || [];
      cells.push(h('button', {
        type: 'button', class: 'mc' + (dd === now.getDate() ? ' today' : '') + (dd === sel ? ' sel' : ''), 'aria-pressed': dd === sel ? 'true' : 'false',
        'aria-label': `${m + 1}월 ${dd}일, 기록 ${evs.length}개`, onclick: () => { LA.app.histDay = dd; nav().refresh(); }
      }, h('span.mc-d', String(dd)), h('span.mc-dots', evs.slice(0, 3).map(e => h('span', { class: 'dotc t-' + (HT[e.type] || HT.unknown)[1] })))));
    }
    const dayList = (byDate[sel] || []).sort((a, b) => a.ts - b.ts);
    return h('div.mcal',
      h('div.mcal-h', h('strong', `${y}년 ${m + 1}월`)),
      h('div', { class: 'mgrid', role: 'group', 'aria-label': `${m + 1}월 달력` }, S.DAY_SHORT.map(d => h('span.mw', { 'aria-hidden': 'true' }, d)), cells),
      h('h3.hday-t', `${m + 1}월 ${sel}일`),
      dayList.length ? dayList.map(e => h('div.hrow', h('span.hrow-time', S.fmtTs(e.ts)), h('span.hrow-txt', h('span.hrow-n', e.alarm), h('span.hrow-d', histSub(e))), histTag(e)))
        : h('p.muted.pad', '이 날은 기록이 없어요.'));
  }

  /* ════════ 설정 · 준비 상태 ════════ */
  const READY = [
    ['exact', 'alarm', '정확한 알람', '정해진 분에 울리려면 필요해요'],
    ['notif', 'bell', '알림', '울림 화면과 상태 알림을 띄워요'],
    ['fsi', 'fullscreen', '전체 화면 알림', '잠금 화면 위에 울림 화면을 띄워요'],
    ['volume', 'volume', '알람 음량', '0이면 진동만 울려요'],
    ['battery', 'battery', '배터리 최적화 예외', '제조사 절전이 알람을 늦출 수 있어요'],
    ['dnd', 'moon', '방해 금지 예외', '방해 금지 중에도 알람은 울리게 해요']
  ];
  LA.READY = READY;
  function settings() {
    const s = S.s;
    const page = h('div.page.page-doc', navBar('설정', null), pageHead({ glyph: 'gear', color: 'gray' }, '설정'));
    page.append(h('h2.h2', '계정'), h('div.props',
      prop('user', '계정', s.account ? 'Google 계정 · 만 16세 이상 확인' : '로그인 안 함 · 알람은 이 기기에만'),
      s.account ? prop('logout', '로그아웃', '이 기기의 계정 예약을 지워요', { onClick: () => act().logout() }) : prop('users', '계정으로 시작', '만 16세 이상', { onClick: () => act().startLogin() })));
    page.append(h('h2.h2', '형식'), h('div.props',
      prop('globe', '언어', '한국어', { onClick: () => pickSheet('언어', [{ id: 'ko', label: '한국어' }, { id: 'en', label: 'English', desc: '시안은 한국어만 그렸어요', disabled: true }], 'ko', () => {}) }),
      prop('pending', '12시간제', null, { trailing: sw(s.h12, '12시간제로 보기', v => { s.h12 = v; S.save(); LA.app.rerenderAll(); }, { small: true }), cls: 'prop-sw' }),
      prop('globe', '기본 시간대', '서울 (GMT+9)'),
      prop('calendar', '지역 형식', '대한민국 · 주 시작 월요일')));
    page.append(h('h2.h2', '울림 준비 상태'), h('div.props', READY.map(([k, ic, l, why]) => {
      const ok = s.readiness[k];
      return h('div.prop.prop-ready', h('span.prop-k', icon(ic), h('span', l)),
        h('span.prop-v', ok ? tag('정상', 'sage', 'check') : tag('확인 필요', 'sand', 'alert'), h('span.prop-why', why)),
        ok ? null : btn('해결', () => act().fixReady(k), 'btn-small'));
    })), h('div.stack', btn('1분 시험 울림', () => act().testRing(), 'btn-secondary btn-block', 'bell')));
    page.append(h('h2.h2', '기기'), h('div.props', s.devices.map(dv => dv.type === 'web'
      ? prop('monitor', dv.name, h('span.inline', tag('알람 기기 아님', 'gray'), h('span.prop-why', '웹은 관리·조회만')))
      : h('div.prop.prop-sw', h('span.prop-k', icon(dv.type), h('span', dv.name + (dv.me ? ' · 이 기기' : ''))),
        h('span.prop-v', h('span.prop-why', `r${dv.rev} 적용 · ${dv.seen}`)),
        sw(dv.receive, dv.name + ' 알람 받기', v => { dv.receive = v; S.save(); nav().refresh(); ui().toast(v ? `${dv.name}에서 알람을 받아요` : `${dv.name}의 예약을 취소했어요`); }, { small: true })))),
    h('p.muted.small', '알람 받을 기기는 계정당 5대까지예요. 넘으면 자동으로 빼지 않고 여기서 고르게 해요.'));
    page.append(h('h2.h2', '데이터'), h('div.props',
      prop('download', 'JSON으로 내보내기', '본인 데이터만', { onClick: () => ui().toast('내보내기 파일을 만들었어요(시안) · 다른 멤버 데이터·토큰 제외', { icon: 'download' }) }),
      s.account ? prop('trash', '계정 삭제', '재인증 후 단계별 진행', { onClick: () => confirmAccountDelete(), cls: 'prop-danger' }) : null,
      prop('mail', '운영자·문의', '출시 전 입력')));
    return page;
  }
  function confirmAccountDelete() {
    ui().dialog(close => [
      h('h2.dlg-title', '계정을 삭제할까요?'),
      h('p.dlg-body', 'Google 재인증 뒤 서버 데이터 삭제가 시작돼요. 진행 상태는 이 화면과 웹에서 볼 수 있어요. 이 기기의 로컬 알람은 남겨 둘 수 있어요.'),
      h('div.dlg-actions', btn('재인증하고 삭제', () => { close(); ui().toast('시안: 재인증 → 삭제 요청 접수 단계', { icon: 'shield' }); }, 'btn-danger btn-block'), btn('취소', close, 'btn-secondary btn-block'))
    ], { label: '계정 삭제 확인', role: 'alertdialog' });
  }

  /* ── 계정 시트(아바타) — Notion ‘Accounts’ ── */
  function accountSheet() {
    const s = S.s;
    ui().sheet(close => [
      h('div.sheet-h', h('span'), h('h2.sheet-title', '계정'), iconBtn('close', '닫기', close)),
      h('div.acct', avatar('나', { size: 'l' }), h('div', h('div.acct-n', s.account ? '나' : '로그인 안 함'), h('div.acct-d', s.account ? 'Google 계정 · 만 16세 이상 확인' : '알람은 이 기기에만 저장돼요'))),
      h('div.menu-list',
        h('button', { type: 'button', class: 'mi', onclick: () => { close(); nav().go('settings'); } }, icon('gear'), h('span', '설정 · 준비 상태 · 기기')),
        s.account
          ? h('button', { type: 'button', class: 'mi mi-danger', onclick: () => { close(); act().logout(); } }, icon('logout'), h('span', '로그아웃'))
          : h('button', { type: 'button', class: 'mi', onclick: () => { close(); act().startLogin(); } }, icon('users'), h('span', '계정·그룹으로 시작(16+)')))
    ], { label: '계정' });
  }

  /* ── 빠른 동작(슬래시 메뉴) — 제안 ── */
  function commandSheet() {
    const items = [
      { k: '새 알람', d: '시각·반복·이름', ic: 'plus', fn: () => nav().go('edit', { isNew: true }) },
      { k: '1분 시험 울림', d: '실제로 들리는지 확인', ic: 'bell', fn: () => act().testRing() },
      { k: '울림 준비 상태', d: '권한·배터리·음량', ic: 'shield', fn: () => nav().go('settings') },
      { k: '초대 열기', d: '받은 초대 미리보기', ic: 'mail', fn: () => S.s.invites[0] ? nav().go('invite', { id: S.s.invites[0].id }) : ui().toast('받은 초대가 없어요') },
      { k: '기록', d: '날짜별 해제·스누즈', ic: 'history', fn: () => nav().tab('history') }
    ];
    ui().sheet(close => {
      const listEl = h('div.menu-list');
      const draw = q => {
        LA.dom.clear(listEl);
        const f = items.filter(i => !q || (i.k + i.d).includes(q));
        if (!f.length) listEl.append(h('p.muted.pad', '맞는 동작이 없어요'));
        f.forEach(i => listEl.append(h('button', { type: 'button', class: 'mi mi-2', onclick: () => { close(); i.fn(); } }, h('span.mi-ic', icon(i.ic)), h('span.mi-txt', h('span', i.k), h('span.mi-d', i.d)))));
      };
      draw('');
      return [
        h('div.sheet-h', h('span'), h('h2.sheet-title', '빠른 동작 ', proposal()), iconBtn('close', '닫기', close)),
        h('div.pad-x', h('label.search', icon('slash'), h('input', { class: 'search-in', type: 'search', placeholder: '동작 이름 입력…', 'aria-label': '동작 찾기', oninput: e => draw(e.target.value.trim()) }))),
        listEl
      ];
    }, { label: '빠른 동작' });
  }

  /* ════════ 셸 조각: 위 알약 탭 + 아래 바 ════════ */
  function topNav(cur) {
    const tabs = [['today', '오늘', 'sunrise'], ['together', '함께', 'users'], ['history', '기록', 'history']];
    return h('nav', { class: 'tnav', 'aria-label': '주 탭' },
      h('button', { type: 'button', class: 'tnav-av', 'aria-label': '계정·설정', onclick: accountSheet }, avatar(S.s.account ? '나' : '?', { size: 's' })),
      h('div.tnav-tabs', tabs.map(([id, l, ic]) => h('button', {
        type: 'button', class: 'tnav-tab' + (cur === id ? ' on' : ''), 'aria-current': cur === id ? 'page' : null, onclick: () => nav().tab(id)
      }, icon(ic), h('span', l)))));
  }
  function bottomBar() {
    return h('div.bbar',
      h('button', { type: 'button', class: 'bbar-cmd', onclick: commandSheet, 'aria-label': '빠른 동작(제안)' }, icon('slash'), h('span', '빠른 동작'), proposal()),
      h('button', { type: 'button', class: 'bbar-new', 'aria-label': '새 알람', onclick: () => nav().go('edit', { isNew: true }) }, icon('compose')));
  }

  LA.mobile = { first, today, edit, together, group: groupPage, invite, join, history, settings, topNav, bottomBar, timeEl, pageHead, pickSheet, statusTag, accountSheet };
})(window.LA);
