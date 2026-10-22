/* 앱 화면 렌더러. 각 함수는 .page 요소를 돌려준다. 상태 변경은 ctx.act / ctx.* 로만 한다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, toggle, checkMark, pill, chip, mark, resultMark } = LA;
  const st = LA.store, M = LA.motion;
  const S = () => st.s;

  /* ───────── 공통 조각 ───────── */
  function page(kind, ...kids) { return h('section.page.' + kind, null, kids); }
  function appbar(ctx, o = {}) {
    return h('header.appbar', null,
      o.back === false ? null : h('button.icon-btn.press', { type: 'button', 'aria-label': '뒤로', onclick: o.onBack || (() => ctx.back()), 'data-fk': 'back' }, icon('back')),
      o.title ? h('div.appbar-title', { 'aria-hidden': o.titleHidden ? 'true' : null }, o.title) : null,
      h('div.spacer'),
      o.right || null);
  }
  function tabbar(ctx, cur) {
    const tabs = [['today', '오늘', 'sun'], ['together', '함께', 'people'], ['history', '기록', 'receipt']];
    return h('nav.tabbar', { 'aria-label': '탭' }, tabs.map(([k, label, ic]) =>
      h('button.press', { type: 'button', 'aria-current': cur === k ? 'page' : null, onclick: () => ctx.tab(k), 'data-fk': 'tab-' + k }, icon(ic, 24), label)));
  }
  function band() { return h('div.band', { 'aria-hidden': 'true' }); }
  function sectionH(title, meta, level = 'h2') { return h('div.section-h', null, h(level, null, title), meta || null); }
  function notice(text, o = {}) { return h('div.notice' + (o.tone ? '.' + o.tone : ''), { role: o.role || null }, icon(o.icon || 'info', 18), h('div', null, text)); }
  function badge(text, tone) { return h('span.badge' + (tone ? '.' + tone : ''), null, text); }
  function propose() { return h('span.badge.propose', { title: 'PRD에 없는 기능 — 제안' }, '제안'); }
  function avatar(name, color, o = {}) { return h('span.avatar' + (o.lg ? '.lg' : '') + (o.me ? '.me' : ''), { style: { '--av': color || '#5B7A6C' }, 'aria-hidden': 'true' }, name.slice(0, 1)); }
  function ctaBar(...kids) { return h('div.cta-bar', null, kids); }
  function cta(label, onclick, o = {}) {
    return h('button.cta.press' + (o.tone ? '.' + o.tone : '') + (o.attached ? '.attached' : ''), { type: 'button', onclick, disabled: o.disabled, 'data-fk': o.fk || 'cta' }, label);
  }
  function textBtn(label, onclick, fk) { return h('button.cta-text.press', { type: 'button', onclick, 'data-fk': fk || 'cta2' }, label); }
  function question(text, o = {}) {
    // 한 화면 한 질문 — 큰 굵은 문장(화면 h1). em 조각은 [text,true] 배열로 강조.
    const parts = Array.isArray(text) ? text.map(p => Array.isArray(p) ? h('span.em', null, p[0]) : p) : [text];
    return h('h1.question', { tabindex: '-1', id: o.id || null }, parts);
  }
  function detailRow(label, value, onclick, o = {}) {
    const val = h('span.val' + (o.accent ? '.accent' : ''), null, value);
    const kids = [h('div.row-main', null, h('span.row-title', { style: { fontWeight: 500, color: 'var(--ink-2)' } }, label), o.sub ? h('span.row-sub', null, o.sub) : null),
      h('div.row-end', null, val, onclick ? icon('chev', 18) : null)];
    return onclick ? h('button.row.press', { type: 'button', onclick, disabled: o.disabled, 'data-fk': o.fk }, kids) : h('div.row', null, kids);
  }
  function switchRow(label, sub, on, onChange, o = {}) {
    const id = 'sw-' + (o.fk || Math.random().toString(36).slice(2));
    return h('div.row', null,
      h('div.row-main', null, h('span.row-title', { id }, label), sub ? h('span.row-sub', null, sub) : null),
      toggle(on, { label, onChange, fk: o.fk, disabled: o.disabled }));
  }
  function alarmBadges(a) {
    const out = [];
    const s = S();
    if (a.kind === 'group') { const g = st.group(a.groupId); out.push(badge(g ? g.name : '그룹', 'tint')); }
    if (a.kind === 'personal' && !a.enabled) out.push(badge('꺼짐'));
    if (a.kind === 'group' && !a.joined) out.push(badge('참여 안 함'));
    if (a.snoozedUntil && a.snoozedUntil > Date.now()) out.push(badge('스누즈 중', 'warn'));
    if (a.sync === 'pending' || (!s.online && a.dirty)) out.push(badge('동기화 대기', 'warn'));
    if (a.remoteUnverified) out.push(badge('원격 미확인', 'warn'));
    return out;
  }
  function liveRoll(ctx, key, fn, o = {}) {
    // 1초마다 다시 계산되는 숫자 롤링(남은 시간·자동 종료 카운트다운)
    const el = h('span', { 'data-live': key });
    const render = () => el.replaceChildren(M.roll(fn(), key, o));
    render();
    ctx.live(el, render);
    return el;
  }

  /* ───────── 오늘 ───────── */
  function today(entry, ctx) {
    const s = S();
    const up = st.upcoming();
    const next = up[0];
    const issues = readinessIssues();
    const body = [];

    if (!s.online) body.push(notice('오프라인이에요. 알람은 이 기기에서 그대로 울려요. 바꾼 내용은 연결되면 보내요.', { icon: 'wifiOff', tone: 'warn' }));

    if (s.signedIn && s.invites.length) {
      const inv = s.invites[0];
      body.push(h('button.card.promo.press', { type: 'button', onclick: () => ctx.go('invite', { id: inv.id }), style: { width: 'calc(100% - 24px)', border: 0, textAlign: 'left' }, 'data-fk': 'promo' },
        avatar(inv.groupName, inv.av, { lg: true }),
        h('div.row-main', null, h('span.row-sub', null, inv.inviter + '님이 초대했어요 ', propose()), h('span.row-title', null, '‘' + inv.groupName + '’ 함께 일어나기')),
        icon('chev', 18)));
    }

    // 다음 알람 카드
    if (next) {
      const a = next.a;
      const snoozed = a.snoozedUntil && a.snoozedUntil > Date.now();
      const nd = new Date(next.t);
      body.push(h('div.card.card-pad.next-card', null,
        h('div.label-row', null, h('h2.label', { style: { margin: 0 } }, snoozed ? '다시 울릴 알람' : '다음 알람'),
          a.kind === 'group' ? badge('그룹', 'tint') : badge('개인')),
        h('div.next-time', null,
          h('div.big', null, M.roll(st.timeLabel(nd.getHours(), nd.getMinutes()), 'next-time', { label: st.spoken(nd.getHours(), nd.getMinutes()) })),
          pill('편집', () => ctx.go('alarm', { id: a.id }), { aria: (a.name || '알람') + ' 편집', fk: 'next-edit' })),
        h('p.next-sub', { style: { margin: '4px 0 0' } },
          liveRoll(ctx, 'next-remain', () => st.remain(st.nextRing(a) || next.t)),
          ' · ' + st.whenLabel(next.t) + ' · ' + st.daysLabel(a.days) + (a.name ? ' · ' + a.name : '')),
        h('div.next-dev', null,
          badge(a.kind === 'group' ? '이 기기에서 울려요 · 참여 중' : '이 기기에서 울려요'),
          snoozed ? badge('스누즈 ' + (3 - a.snoozeUsed) + '번 남음', 'warn') : null),
        snoozed ? h('div', { style: { marginTop: '12px' } }, h('button.cta.gray.press', { type: 'button', onclick: () => ctx.act.startRing(a.id), 'data-fk': 'ring-now', style: { minHeight: '48px', fontSize: '15px' } }, '지금 다시 울리기(시연)')) : null));
    } else {
      body.push(h('div.card.empty-card', null,
        h('div.ill', { 'aria-hidden': 'true' }, icon('alarm', 32)),
        h('h2', { style: { margin: '0 0 6px', fontSize: '18px' } }, s.alarms.length ? '켜진 알람이 없어요' : '아직 알람이 없어요'),
        h('p', null, '로그인하지 않아도 이 기기에서 바로 쓸 수 있어요.'),
        cta('첫 알람 만들기', () => ctx.go('newAlarm'), { fk: 'empty-new' })));
    }

    // 준비 상태 카드(신용점수 카드 패턴)
    body.push(h('div.card', null,
      h('button.row.press', { type: 'button', onclick: () => ctx.go('ready'), 'data-fk': 'ready-row' },
        h('span.row-ic' + (issues.length ? '.warn' : '.tint'), null, icon(issues.length ? 'shieldWarn' : 'shield', 22)),
        h('div.row-main', null, h('span.row-title', null, '울림 준비 상태'), h('span.row-sub', null, issues.length ? issues[0] + (issues.length > 1 ? ' 외 ' + (issues.length - 1) + '개' : '') : '모두 준비됐어요')),
        h('div.row-end', null, h('span.val', null, issues.length ? issues.length + '개 확인' : '확인하기'), icon('chev', 18))),
      h('div.card-split', null,
        h('button.press', { type: 'button', onclick: () => ctx.act.testRing(), 'data-fk': 'split-test' }, '1분 시험 울림'),
        h('button.press', { type: 'button', onclick: () => ctx.go('ready'), 'data-fk': 'split-perm' }, '권한 확인'),
        h('button.press', { type: 'button', onclick: () => ctx.go('ready', { focus: 'devices' }), 'data-fk': 'split-dev' }, '기기 관리'))));

    // 알람 목록
    const list = [...s.alarms].sort((x, y) => (x.h * 60 + x.m) - (y.h * 60 + y.m));
    body.push(h('div.card', null,
      h('div.card-head', null, h('h2', null, '내 알람', h('span.count', null, String(list.length)))),
      h('ul.list', { style: { listStyle: 'none', margin: 0, padding: 0 } }, list.map(a => h('li', null, alarmRow(a, ctx)))),
      h('button.row.row-add.press', { type: 'button', onclick: () => ctx.go('newAlarm'), 'data-fk': 'add' },
        h('span.row-ic', null, icon('plus', 22)), h('span.row-title', null, '알람 추가하기'))));

    if (!s.signedIn) {
      body.push(h('p.footnote', null, '로그인 없이 쓰는 알람은 이 기기에만 저장돼요. 그룹은 ‘함께’ 탭에서 시작할 수 있어요.'));
    }

    return page('tab.has-tabbar',
      h('header.appbar', null,
        h('div.wordmark', null, mark(), h('span', null, 'let’s alarm')),
        h('div.spacer'),
        h('button.icon-btn.press', { type: 'button', 'aria-label': '울림 준비 상태' + (issues.length ? ', 확인할 항목 ' + issues.length + '개' : ''), onclick: () => ctx.go('ready'), 'data-fk': 'top-ready' },
          icon(issues.length ? 'shieldWarn' : 'shield', 24)),
        h('button.icon-btn.press', { type: 'button', 'aria-label': '설정·계정', onclick: () => ctx.go('settings'), 'data-fk': 'top-settings' }, icon('user', 24))),
      h('h1.sr-only', { tabindex: '-1' }, '오늘'),
      h('div.page-scroll', null, body),
      tabbar(ctx, 'today'));
  }

  function alarmRow(a, ctx) {
    const on = st.isActive(a);
    const label = a.kind === 'group' ? (a.name || '그룹 알람') + ' 내 참여' : (a.name || '알람') + ' 켜기';
    return h('div.row' + (on ? '' : '.off'), { style: { padding: '4px 12px 4px 0' } },
      h('button.row.press', { type: 'button', onclick: () => ctx.go('alarm', { id: a.id }), 'data-fk': 'al-' + a.id, style: { flex: 1, minWidth: 0, paddingRight: '4px' },
        'aria-label': st.spoken(a.h, a.m) + ', ' + st.daysLabel(a.days) + (a.name ? ', ' + a.name : '') + ', 자세히' },
        h('div.row-main', null,
          h('span.row-time', null, st.timeLabel(a.h, a.m)),
          h('span.row-sub', null, st.daysLabel(a.days) + (a.name ? ' · ' + a.name : '')),
          h('div.badges', null, alarmBadges(a)))),
      toggle(on, { label, fk: 'sw-' + a.id, onChange: next => { ctx.act.toggleAlarm(a.id, next); } }));
  }

  function readinessIssues() {
    const p = S().perms, out = [];
    if (!p.exact) out.push('정확한 알람 권한이 꺼져 있어요');
    if (!p.notif) out.push('알림이 꺼져 있어요');
    if (!p.fullScreen) out.push('전체 화면 알림이 꺼져 있어요');
    if (!p.volume) out.push('알람 음량이 0이에요');
    if (!p.battery) out.push('배터리 최적화 확인이 필요해요');
    return out;
  }

  /* ───────── 새 알람(한 화면 한 질문) ───────── */
  function newDraft() {
    return { h: 7, m: 0, days: [1, 2, 3, 4, 5], kind: 'personal', groupId: null, dismissScope: 'self', snoozeScope: 'self',
      allowRemoteDismiss: false, allowRemoteSnooze: false, name: '', sound: '새벽 종소리', vibrate: true, snoozeMin: 5 };
  }
  function newAlarm(entry, ctx) {
    if (!entry.draft) {
      entry.draft = newDraft(); entry.step = 'time'; entry.tf = tfInit(7, 0);
      if (entry.groupId) { entry.draft.kind = 'group'; entry.draft.groupId = entry.groupId; }
    }
    const d = entry.draft;
    const steps = d.kind === 'group' ? ['time', 'days', 'who', 'dismiss', 'snooze'] : ['time', 'days', 'who'];
    const idx = steps.indexOf(entry.step);
    const goStep = (k, back) => ctx.step(() => { entry.step = k; }, back);
    const backFn = () => idx > 0 ? goStep(steps[idx - 1], true) : ctx.back();
    const nextFn = () => idx < steps.length - 1 ? goStep(steps[idx + 1]) : ctx.sheet('confirmAlarm', { entry });
    const answered = [];
    if (idx > 0) answered.push(badge(st.timeLabel(d.h, d.m)));
    if (idx > 1) answered.push(badge(st.daysLabel(d.days)));
    if (idx > 2) answered.push(badge(d.kind === 'group' ? st.group(d.groupId).name : '나 혼자'));
    if (idx > 3) answered.push(badge('해제 · ' + st.SCOPE[d.dismissScope]));

    let content;
    if (entry.step === 'time') {
      content = timeStep(entry, ctx, { q: '몇 시에 깨워드릴까요?', ctaLabel: '다음', onDone: (hh, mm) => { d.h = hh; d.m = mm; nextFn(); } });
    } else if (entry.step === 'days') {
      content = [h('div.step-body', null,
        h('div.answered', null, answered), question('어떤 요일에 울릴까요?'),
        daysPicker(d.days, days => { d.days = days; ctx.refresh(); }),
        h('p.helper', { 'aria-live': 'polite' }, d.days.length ? st.daysLabel(d.days) + '마다 울려요' : '한 번만 울리고 꺼져요')),
      ctaBar(cta('다음', nextFn))];
    } else if (entry.step === 'who') {
      const s = S();
      const opts = [h('button.opt.press', { type: 'button', role: 'radio', 'aria-checked': String(d.kind === 'personal'), onclick: () => { d.kind = 'personal'; d.groupId = null; ctx.refresh(); }, 'data-fk': 'who-me' },
        h('span.row-ic.tint', null, icon('user', 22)),
        h('div.row-main', null, h('span.row-title', null, '나 혼자'), h('span.row-sub', null, '개인 알람 · 내 기기에서만 울리고 그룹에 보이지 않아요')), checkMark())];
      if (s.signedIn) {
        s.groups.forEach(g => {
          const can = g.role === 'owner' || g.role === 'admin';
          opts.push(h('button.opt.press', { type: 'button', role: 'radio', 'aria-checked': String(d.kind === 'group' && d.groupId === g.id), disabled: !can,
            onclick: () => { d.kind = 'group'; d.groupId = g.id; ctx.refresh(); }, 'data-fk': 'who-' + g.id },
            avatar(g.name, g.av),
            h('div.row-main', null, h('span.row-title', null, g.name), h('span.row-sub', null, can ? '그룹 알람 · 멤버 ' + g.members.length + '명이 각자 참여를 골라요' : '관리자만 그룹 알람을 만들 수 있어요')), checkMark()));
        });
      } else {
        opts.push(h('button.opt.press', { type: 'button', onclick: () => ctx.go('login', { then: 'back' }), 'data-fk': 'who-login' },
          h('span.row-ic', null, icon('people', 22)),
          h('div.row-main', null, h('span.row-title', null, '그룹과 함께'), h('span.row-sub', null, '만 16세 이상 확인과 Google 로그인이 필요해요')), icon('chev', 18)));
      }
      content = [h('div.step-body', null,
        h('div.answered', null, answered), question('누구와 함께 일어날까요?'),
        h('div.opts', { role: 'radiogroup', 'aria-label': '알람 종류' }, opts),
        d.kind === 'group' ? notice('그룹 알람의 시간·요일은 그룹이 관리해요. 참여·소리·스누즈·해제 범위는 멤버마다 따로 정해요. 그룹 멤버도 처음엔 모두 참여 꺼짐이에요.', { tone: 'tint' }) : null),
      ctaBar(cta('다음', nextFn))];
    } else {
      const kind = entry.step; // dismiss | snooze
      const cur = kind === 'dismiss' ? d.dismissScope : d.snoozeScope;
      const pick = scope => {
        if (scope === 'group' && !(kind === 'dismiss' ? d.allowRemoteDismiss : d.allowRemoteSnooze)) { ctx.sheet('consent', { draft: d, kind, thenScope: true }); return; }
        if (kind === 'dismiss') d.dismissScope = scope; else d.snoozeScope = scope;
        ctx.refresh();
      };
      content = [h('div.step-body', null,
        h('div.answered', null, answered),
        question(kind === 'dismiss' ? ['내가 해제하면\n', ['누구 알람까지'], ' 끌까요?'] : ['내가 스누즈하면\n', ['누구에게'], ' 보낼까요?']),
        h('div.opts', { role: 'radiogroup', 'aria-label': kind === 'dismiss' ? '해제 범위' : '스누즈 범위' },
          scopeOpt('self', cur, '내 기기만', kind === 'dismiss' ? '내 폰·태블릿에서만 꺼져요 · 기본' : '내 기기에서만 다시 울려요 · 기본', () => pick('self')),
          scopeOpt('group', cur, '그룹 전체(동의한 멤버)', kind === 'dismiss' ? '원격 해제를 허용한 참여 멤버의 알람도 꺼져요' : '지금 울리고 있고 원격 스누즈를 허용한 멤버에게만 가요', () => pick('group'))),
        notice(kind === 'dismiss'
          ? '해제는 기상 증명이 아니에요. 누군가 껐다고 그 사람이 일어났다는 뜻은 아니에요.'
          : '다른 멤버에게는 최대 2번까지만 가요. 각자 직접 쓰는 스누즈 1번은 항상 남겨 둬요.', { tone: kind === 'dismiss' ? 'warn' : null })),
      ctaBar(cta('다음', nextFn))];
    }

    return page('detail', appbar(ctx, { onBack: backFn, title: '새 알람', titleHidden: true,
      right: h('span.label', { style: { paddingRight: '16px' } }, (idx + 1) + ' / ' + steps.length) }), content);
  }
  function scopeOpt(val, cur, title, sub, onclick) {
    return h('button.opt.press', { type: 'button', role: 'radio', 'aria-checked': String(cur === val), onclick, 'data-fk': 'scope-' + val },
      h('span.row-ic' + (val === 'group' ? '.tint' : ''), null, icon(val === 'group' ? 'people' : 'phone', 22)),
      h('div.row-main', null, h('span.row-title', null, title), h('span.row-sub', null, sub)), checkMark());
  }

  function daysPicker(days, onChange) {
    const set = new Set(days);
    const wrap = h('div', null,
      h('div.days', { role: 'group', 'aria-label': '반복 요일' }, st.DAY_ORDER.map(d =>
        h('button.day.press', { type: 'button', 'aria-pressed': String(set.has(d)), 'aria-label': st.WD_FULL[d], 'data-fk': 'day-' + d,
          onclick: () => { set.has(d) ? set.delete(d) : set.add(d); onChange([...set].sort()); } }, st.WD[d]))),
      h('div.chips.presets', null, [['매일', [0, 1, 2, 3, 4, 5, 6]], ['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['한 번만', []]].map(([l, v]) =>
        chip(l, () => onChange(v), { attrs: { 'aria-pressed': String(days.slice().sort().join() === v.join()), 'data-fk': 'preset-' + l } }))));
    return wrap;
  }

  /* 시각 입력: 큰 숫자 + 자체 키패드 + 키패드에 붙은 CTA(금액 입력 패턴) */
  function tfInit(hh, mm) { return { field: 'h', hb: st.pad(hh), mb: st.pad(mm), fresh: true, err: '' }; }
  function tfValue(tf) {
    const hh = tf.hb === '' ? NaN : +tf.hb, mm = tf.mb === '' ? 0 : +tf.mb;
    if (isNaN(hh)) return { ok: false, err: '시를 입력해 주세요' };
    if (hh > 23) return { ok: false, err: '0시부터 23시 사이로 입력해 주세요' };
    if (mm > 59) return { ok: false, err: '0분부터 59분 사이로 입력해 주세요' };
    return { ok: true, h: hh, m: mm };
  }
  function tfPress(tf, key) {
    tf.err = '';
    const f = tf.field, buf = f === 'h' ? 'hb' : 'mb';
    if (key === 'del') {
      if (tf.fresh || tf[buf] === '') { if (f === 'm') { tf.field = 'h'; tf.fresh = false; tf.hb = tf.hb.slice(0, -1); } else tf.hb = ''; }
      else tf[buf] = tf[buf].slice(0, -1);
      tf.fresh = false;
      return;
    }
    if (key === '00') { tf[buf] = '00'; tf.fresh = false; if (f === 'h') { tf.field = 'm'; tf.fresh = true; } return; }
    const d = +key;
    let cur = tf.fresh ? '' : tf[buf];
    tf.fresh = false;
    if (cur.length >= 2) cur = '';
    const limit = f === 'h' ? 2 : 5;
    if (cur === '' && d > limit) { tf[buf] = '0' + d; if (f === 'h') { tf.field = 'm'; tf.fresh = true; } return; }
    cur += String(d);
    tf[buf] = cur;
    if (cur.length === 2 && f === 'h') { tf.field = 'm'; tf.fresh = true; }
  }
  function timeStep(entry, ctx, o) {
    const tf = entry.tf;
    const v = tfValue(tf);
    const press = key => { tfPress(tf, key); ctx.refresh(); };
    const done = () => {
      const val = tfValue(tf);
      if (!val.ok) { tf.err = val.err; ctx.refresh(); const te = document.querySelector('.page:last-child .time-entry'); if (te) te.classList.add('shake'); return; }
      o.onDone(val.h, val.m);
    };
    const field = (f, buf, label) => h('button.tfield' + (tf[buf] === '' ? '.empty' : ''), {
      type: 'button', 'aria-pressed': String(tf.field === f), 'aria-label': label + ' 입력, 현재 ' + (tf[buf] || '비어 있음'), 'data-fk': 'tf-' + f,
      onclick: () => { tf.field = f; tf.fresh = true; ctx.refresh(); } },
      tf[buf] === '' ? '--' : M.roll(tf[buf].padStart(2, '0'), 'tf-' + f + entry.key));
    let helper;
    if (tf.err) helper = h('p.helper.error', { role: 'alert' }, tf.err);
    else if (v.ok) {
      const t = st.nextRing({ h: v.h, m: v.m, days: [], snoozedUntil: null });
      helper = h('p.helper', { 'aria-live': 'polite' }, st.spoken(v.h, v.m) + ' · 지금부터 ' + st.remain(t));
    } else helper = h('p.helper.error', null, v.err);
    const keys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '00', '0', 'del'];
    return [
      h('div.step-body', { onkeydown: e => {
        if (/^\d$/.test(e.key)) { e.preventDefault(); press(e.key); }
        else if (e.key === 'Backspace') { e.preventDefault(); press('del'); }
        else if (e.key === 'Enter' && e.target.closest('.tfield')) { e.preventDefault(); done(); }
      } },
        o.answered ? h('div.answered', null, o.answered) : null,
        question(o.q),
        h('div.time-entry', { role: 'group', 'aria-label': '시각' }, field('h', 'hb', '시'), h('span.tsep', { 'aria-hidden': 'true' }, ':'), field('m', 'mb', '분')),
        helper,
        h('div.chips', { style: { margin: '14px 20px 0' } },
          h('span.label', { style: { alignSelf: 'center', marginRight: '4px' } }, '최근'), propose(),
          ['06:30', '07:00', '07:30'].map(t => chip(t, () => { const [a, b] = t.split(':'); tf.hb = a; tf.mb = b; tf.field = 'm'; tf.fresh = true; tf.err = ''; ctx.refresh(); }, { attrs: { 'data-fk': 'q-' + t, 'aria-label': '최근 시각 ' + t } }))),
        h('div.keypad-wrap', null,
          cta(o.ctaLabel, done, { attached: true, disabled: !v.ok, fk: 'tf-done' }),
          h('div.keypad', { role: 'group', 'aria-label': '숫자 키패드' }, keys.map(k =>
            h('button.press', { type: 'button', onclick: () => press(k), 'data-fk': 'k-' + k, 'aria-label': k === 'del' ? '지우기' : k === '00' ? '영영' : k },
              k === 'del' ? icon('del', 26) : k)))))
    ];
  }

  /* 기존 알람 시각 바꾸기 */
  function timeEdit(entry, ctx) {
    const a = st.alarm(entry.id);
    if (!entry.tf) entry.tf = tfInit(a.h, a.m);
    return page('detail', appbar(ctx, {}), timeStep(entry, ctx, {
      q: (a.name ? '‘' + a.name + '’을\n' : '') + '몇 시로 바꿀까요?', ctaLabel: '바꾸기',
      onDone: (hh, mm) => ctx.act.updateAlarm(a.id, { h: hh, m: mm }, st.spoken(hh, mm) + '으로 바꿨어요', true)
    }));
  }

  /* ───────── 알람 상세(편집) — 상세 내역 패턴 ───────── */
  function alarm(entry, ctx) {
    const a = st.alarm(entry.id);
    if (!a) return page('detail', appbar(ctx, {}), question('알람을 찾을 수 없어요'));
    const g = a.kind === 'group' ? st.group(a.groupId) : null;
    const canDef = !g || g.role === 'owner' || g.role === 'admin';
    const t = st.nextRing(a);
    const kids = [];
    kids.push(h('div.detail-head', null,
      h('div.kicker', null, g ? avatar(g.name, g.av) : h('span.row-ic.tint', null, icon('user', 20)), g ? '그룹 알람 · ' + g.name : '개인 알람'),
      h('h1', { style: { display: 'flex', alignItems: 'center', gap: '8px' }, tabindex: '-1' },
        canDef
          ? h('button.press', { type: 'button', onclick: () => ctx.go('timeEdit', { id: a.id }), 'data-fk': 'edit-time', 'aria-label': st.spoken(a.h, a.m) + ', 시각 바꾸기',
              style: { border: 0, background: 'none', padding: 0, minHeight: '48px', display: 'inline-flex', alignItems: 'center', gap: '8px', fontSize: '40px', fontWeight: 700, letterSpacing: '-0.03em', fontVariantNumeric: 'tabular-nums' } },
              M.roll(st.timeLabel(a.h, a.m), 'detail-time-' + a.id), h('span', { style: { color: 'var(--ink-3)' } }, icon('edit', 22)))
          : h('span', { style: { fontSize: '40px' } }, st.timeLabel(a.h, a.m))),
      h('p', null, st.isActive(a) && t ? '다음 울림 · ' + st.whenLabel(t) + ' ' + st.spoken(new Date(t).getHours(), new Date(t).getMinutes()) + ' (' + st.remain(t) + ')' : (a.kind === 'group' ? '참여하지 않아 울리지 않아요' : '꺼져 있어 울리지 않아요')),
      h('div.badges', null, alarmBadges(a))));

    if (a.kind === 'personal') kids.push(switchRow('알람 켜기', null, a.enabled, next => { ctx.act.toggleAlarm(a.id, next); }, { fk: 'd-enabled' }));
    else kids.push(switchRow('내 참여', a.joined ? '이 기기에서 울려요' : '참여하면 이 기기에서 울려요 · 기본 꺼짐', a.joined, next => { ctx.act.toggleAlarm(a.id, next); }, { fk: 'd-joined' }));

    kids.push(detailRow('반복', st.daysLabel(a.days), canDef ? () => ctx.sheet('days', { id: a.id }) : null, { fk: 'd-days', sub: canDef ? null : '관리자만 바꿀 수 있어요' }));
    kids.push(detailRow('이름', a.name || '이름을 붙여 보세요', canDef ? () => ctx.sheet('name', { id: a.id }) : null, { accent: !a.name, fk: 'd-name' }));
    kids.push(band());
    kids.push(sectionH('내 울림 설정', h('span.meta', null, g ? '나에게만 적용돼요' : '')));
    kids.push(detailRow('소리', a.sound, () => ctx.sheet('choice', { title: '어떤 소리로 깨울까요?', value: a.sound, options: ['새벽 종소리', '새소리', '경쾌한 벨', '잔잔한 파도'].map(v => ({ value: v, label: v })), onPick: v => ctx.act.updateAlarm(a.id, { sound: v }, '소리를 바꿨어요') }), { fk: 'd-sound' }));
    kids.push(switchRow('진동', null, a.vibrate, next => { ctx.act.updateAlarm(a.id, { vibrate: next }, next ? '진동을 켰어요' : '진동을 껐어요', false, true); }, { fk: 'd-vib' }));
    kids.push(detailRow('스누즈 간격', a.snoozeMin + '분 · 회차마다 최대 3번', () => ctx.sheet('choice', { title: '스누즈하면\n몇 분 뒤에 다시 울릴까요?', value: a.snoozeMin,
      options: [5, 10, 15].map(v => ({ value: v, label: v + '분', sub: v === 5 ? '기본' : null })), onPick: v => ctx.act.updateAlarm(a.id, { snoozeMin: v }, '스누즈 간격을 ' + v + '분으로 바꿨어요') }), { fk: 'd-snz' }));

    if (g) {
      kids.push(band());
      kids.push(sectionH('행동 범위와 동의'));
      kids.push(detailRow('내가 해제하면', st.SCOPE[a.dismissScope], () => ctx.sheet('scope', { id: a.id, kind: 'dismiss' }), { fk: 'd-dscope', accent: a.dismissScope === 'group' }));
      kids.push(detailRow('내가 스누즈하면', st.SCOPE[a.snoozeScope], () => ctx.sheet('scope', { id: a.id, kind: 'snooze' }), { fk: 'd-sscope', accent: a.snoozeScope === 'group' }));
      kids.push(switchRow('다른 멤버가 내 알람 해제', '허용하면 늦잠 위험이 있어요 · 기본 꺼짐', a.allowRemoteDismiss, next => {
        if (next) { ctx.sheet('consent', { id: a.id, kind: 'dismiss' }); return false; }
        ctx.act.revoke(a.id, 'dismiss');
      }, { fk: 'd-rd' }));
      kids.push(switchRow('다른 멤버가 내 알람 스누즈', '지금 울릴 때만 · 최대 2번 · 기본 꺼짐', a.allowRemoteSnooze, next => {
        if (next) { ctx.sheet('consent', { id: a.id, kind: 'snooze' }); return false; }
        ctx.act.revoke(a.id, 'snooze');
      }, { fk: 'd-rs' }));
      kids.push(h('p.footnote', null, '동의는 나만 바꿀 수 있고, 끄면 이 기기에서 바로 막아요. 오프라인인 다른 내 기기에는 철회가 늦게 닿을 수 있어요. ', h('strong', null, '해제는 기상 증명이 아니에요.')));
      kids.push(band());
      kids.push(sectionH('적용 상태'));
      kids.push(h('div.row', null, h('span.row-ic', null, icon('phone', 20)), h('div.row-main', null, h('span.row-title', null, '이 기기 · Galaxy S24'),
        h('span.row-sub', null, a.sync === 'pending' ? '바꾼 내용을 보내는 중이에요' : 'r' + (a.rev || 1) + ' 적용됨 · 방금')), h('div.row-end', null, a.sync === 'pending' ? badge('동기화 대기', 'warn') : badge('적용됨', 'tint'))));
    }
    if (canDef) {
      kids.push(band());
      kids.push(h('button.row.press', { type: 'button', onclick: () => ctx.sheet('confirm', { title: (a.name ? '‘' + a.name + '’ ' : '') + '알람을\n삭제할까요?', sub: g ? '그룹 멤버 모두의 알람에서 앞으로의 회차가 없어져요. 이미 울리고 있는 알람은 각자 끌 때까지 울려요.' : '앞으로 울리지 않아요. 기록은 남아요.', cta: '삭제하기', danger: true, onOk: () => ctx.act.deleteAlarm(a.id) }), 'data-fk': 'd-del' },
        h('span.row-title', { style: { color: 'var(--danger)' } }, '알람 삭제하기')));
    }
    kids.push(h('div', { style: { height: '24px' } }));
    return page('detail', appbar(ctx, { title: a.name || '알람' }), h('div.page-scroll', null, kids));
  }

  /* ───────── 울림 화면(전체 화면) ───────── */
  function ring(r, ctx) {
    const s = S();
    const a = r.test ? null : st.alarm(r.id);
    const g = a && a.kind === 'group' ? st.group(a.groupId) : null;
    // 시연이므로 실제 시계 대신 예정 시각(스누즈 뒤면 다시 울릴 시각)을 크게 보여 준다
    const now = new Date(a ? (a.snoozeUsed && a.snoozedUntil ? a.snoozedUntil : new Date().setHours(a.h, a.m, 0, 0)) : r.start);
    const used = a ? a.snoozeUsed : 0;
    const left = 3 - used;
    const lock = s.lock;
    const dScope = a ? (a.kind === 'group' ? a.dismissScope : 'self') : 'self';
    const sScope = a ? (a.kind === 'group' ? a.snoozeScope : 'self') : 'self';
    const info = [];
    if (!r.test) {
      info.push(h('div.row', null, icon('off', 18), '해제하면', h('strong', null, st.SCOPE[dScope])));
      info.push(h('div.row', null, icon('zzz', 18), '스누즈하면', h('strong', null, st.SCOPE[sScope])));
      info.push(h('div.row', null, icon('alarm', 18), '남은 스누즈',
        h('strong', null, left + '번', h('span.dots', { 'aria-hidden': 'true' }, [0, 1, 2].map(i => h('i' + (i < used ? '.used' : '')))))));
    }
    info.push(h('div.row', null, icon('refresh', 18), '자동으로 꺼지기까지',
      h('strong', null, liveRoll(ctx, 'ring-left', () => st.mmss(r.start + 10 * st.MIN - Date.now()), { label: '10분 뒤 자동 종료' }))));
    const notes = [];
    if (!s.online) notes.push('오프라인이에요. 이 기기에서는 바로 꺼지고, 그룹 전달은 연결되면 보내요. 결과는 확인되지 않을 수 있어요.');
    if (a && sScope === 'group') notes.push('그룹 스누즈는 지금 울리고 있는 동의 멤버에게만, 최대 2번까지 가요.');
    if (lock) notes.push('잠금 화면에서는 알람 이름을 숨겨요.');
    const title = r.test ? '시험 울림이에요' : '일어날 시간이에요';
    const el = h('div.ring', { role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-q', 'aria-describedby': 'ring-name' },
      h('div.ring-top', null,
        h('span.ring-kicker', null, icon(r.test ? 'speaker' : g ? 'people' : 'bell', 16), r.test ? '시험 울림' : lock ? '알람' : g ? '그룹 알람 · ' + g.name : '개인 알람'),
        h('div.ring-time', null, st.timeLabel(now.getHours(), now.getMinutes())),
        h('h1.ring-q', { id: 'ring-q', tabindex: '-1' }, title),
        h('div.ring-name', { id: 'ring-name' }, r.test ? '소리와 진동이 잘 나는지 확인해 보세요' : lock ? '알람' : (a.name || '알람') + ' · ' + st.daysLabel(a.days))),
      h('div.ring-info', null, info),
      notes.map(n => h('p.ring-note', null, n)),
      h('div.ring-actions', null,
        h('button.cta.dismiss.press', { type: 'button', onclick: () => ctx.act.dismiss('setting'), 'data-fk': 'r-dismiss' }, '해제하기'),
        h('p.scope', null, r.test ? '시험 기록만 남아요' : dScope === 'group' ? '동의한 멤버의 알람도 꺼져요' : '내 기기에서만 꺼져요'),
        !r.test ? h('button.cta.snooze.press', { type: 'button', onclick: () => ctx.act.snooze(), disabled: left <= 0, 'data-fk': 'r-snooze' }, left > 0 ? a.snoozeMin + '분 뒤 다시 울리기' : '스누즈를 다 썼어요') : null,
        !r.test ? h('p.scope', null, left > 0 ? (sScope === 'group' ? '지금 울리는 동의 멤버에게도 보내요' : '내 기기에서만 다시 울려요') : '이번 회차 스누즈 3번을 모두 썼어요') : null,
        !r.test ? h('button.cta-text.press', { type: 'button', onclick: () => ctx.act.dismiss('device'), 'data-fk': 'r-device' }, '이 기기만 해제') : null));
    return el;
  }

  /* ───────── 결과 화면 ───────── */
  function result(entry, ctx) {
    const lines = [];
    let markKind = 'ok', title, sub, extra = null, chips = null, foot = null;
    let main = cta('확인', () => ctx.root(entry.tab || 'today'), { fk: 'res-ok' });
    let second = null;
    const a = entry.id ? st.alarm(entry.id) : null;
    if (entry.kind === 'created') {
      const t = a && st.nextRing(a);
      title = [st.daysLabel(a.days) + ' ', h('span.em', null, st.timeLabel(a.h, a.m)), ' 알람을\n예약했어요'];
      sub = (t ? '다음 울림 ' + st.whenLabel(t) + ' ' + st.spoken(new Date(t).getHours(), new Date(t).getMinutes()) + '\n' : '') + (a.kind === 'group' ? (a.sync === 'pending' ? '연결되면 그룹에 저장해요 · 아직 공유 전이에요' : '멤버는 각자 참여를 골라요 · 내 참여 꺼짐') : '이 기기에서 울려요');
      chips = h('div.chips', null, chip(a.name ? '이름 · ' + a.name : '이름 붙이기', () => ctx.sheet('name', { id: a.id }), { icon: 'edit', attrs: { 'data-fk': 'res-name' } }));
      foot = h('p.result-foot', null, '예약됐다고 꼭 울리는 건 아니에요.', h('br'), h('button', { type: 'button', onclick: () => ctx.act.testRing(), 'data-fk': 'res-test' }, '1분 시험 울림 해보기'));
      if (entry.firstSave) {
        main = cta('준비 상태 확인하기', () => { ctx.root('today'); ctx.go('ready'); }, { fk: 'res-ready' });
        second = textBtn('나중에 할게요', () => ctx.root('today'));
      }
    } else if (entry.kind === 'dismiss') {
      title = [h('span.em', null, entry.time), ' 알람을\n껐어요'];
      sub = entry.scope === 'group' ? (S().online ? '동의한 멤버에게도 해제를 보냈어요\n적용 결과는 그룹에서 확인할 수 있어요' : '이 기기에서는 껐어요\n그룹 전달은 연결되면 보내요') : entry.scope === 'device' ? '이 기기에서만 껐어요' : '내 기기에서만 껐어요';
      foot = h('p.result-foot', null, '해제는 기상 증명이 아니에요. 기록에 남겼어요.');
    } else if (entry.kind === 'snooze') {
      title = [h('span.em', null, entry.min + '분 뒤'), '에\n다시 깨울게요'];
      extra = liveRoll(ctx, 'snooze-left', () => st.mmss(a && a.snoozedUntil ? a.snoozedUntil - Date.now() : 0), { label: '다시 울리기까지' });
      sub = '스누즈 ' + (a ? 3 - a.snoozeUsed : 0) + '번 남았어요' + (entry.scope === 'group' ? '\n지금 울리는 동의 멤버에게도 보냈어요' : '');
    } else if (entry.kind === 'test') {
      title = entry.heard ? '소리가 잘 들렸어요' : '소리가 안 들렸군요';
      markKind = entry.heard ? 'ok' : 'info';
      sub = entry.heard ? '시험 결과를 기록에 남겼어요' : '음량·방해 금지·배터리 설정을 확인해 볼게요';
      if (!entry.heard) main = cta('준비 상태 확인하기', () => { ctx.root('today'); ctx.go('ready'); }, { fk: 'res-ready' });
    } else if (entry.kind === 'joined') {
      title = [h('span.em', null, '‘' + entry.group + '’'), '에\n들어왔어요'];
      sub = entry.count ? '참여한 알람 ' + entry.count + '개는 이 기기에서 울려요' : '모든 알람이 꺼진 상태예요\n원하는 알람만 골라 참여하세요';
      main = cta('그룹 보기', () => { ctx.root('together'); ctx.go('group', { id: entry.groupId }); }, { fk: 'res-group' });
    } else if (entry.kind === 'login') {
      title = '로그인했어요';
      sub = entry.moved ? '알람 ' + entry.moved + '개를 계정으로 옮겼어요' : '이 기기 알람은 그대로 이 기기에만 있어요';
      main = cta('계속하기', () => ctx.act.afterLogin(entry.then), { fk: 'res-cont' });
    } else if (entry.kind === 'under16') {
      markKind = 'info';
      title = '괜찮아요\n알람은 그대로 쓸 수 있어요';
      sub = '계정과 그룹은 만 16세부터 쓸 수 있어요\n이 기기 알람은 로그인 없이 계속 울려요';
    }
    const mk = resultMark(markKind);
    const t = h('h1.result-title', { tabindex: '-1' }, title);
    const sb = sub ? h('p.result-sub', null, sub) : null;
    lines.push(t);
    if (extra) lines.push(extra);
    if (sb) lines.push(sb);
    if (chips) lines.push(chips);
    const el = page('detail',
      h('div', { style: { height: '56px' } }),
      h('div.result', { role: 'status' }, mk, lines),
      ctaBar(main, second, foot));
    if (!entry.shown) { entry.shown = true; requestAnimationFrame(() => M.check(mk, lines)); }
    return el;
  }

  /* ───────── 함께 ───────── */
  function together(entry, ctx) {
    const s = S();
    const body = [];
    if (!s.signedIn) {
      body.push(h('div.card.empty-card', null,
        h('div.ill', { 'aria-hidden': 'true' }, icon('people', 32)),
        h('h2', { style: { margin: '0 0 6px', fontSize: '18px' } }, '같은 시각에 함께 일어나요'),
        h('p', null, '그룹 알람은 만 16세 이상 확인 후\nGoogle 계정으로 시작해요.'),
        cta('그룹 시작하기', () => ctx.go('login', { then: 'together' }), { fk: 'tg-login' }),
        h('p.cta-sub', null, '로그인하지 않아도 내 알람은 계속 쓸 수 있어요')));
      if (s.invites.length) body.push(notice('받은 초대가 있어요. 로그인하면 확인할 수 있어요.', { icon: 'link' }));
    } else {
      s.invites.forEach(inv => body.push(h('div.card', null,
        h('div.card-head', null, h('h2', null, '받은 초대')),
        h('button.row.press', { type: 'button', onclick: () => ctx.go('invite', { id: inv.id }), 'data-fk': 'inv-' + inv.id },
          avatar(inv.groupName, inv.av),
          h('div.row-main', null, h('span.row-title', null, inv.groupName), h('span.row-sub', null, inv.inviter + '님이 초대했어요 · 멤버 ' + inv.members + '명')),
          h('div.row-end', null, h('span.val.accent', null, '보기'), icon('chev', 18))))));
      body.push(h('div.card', null,
        h('div.card-head', null, h('h2', null, '내 그룹', h('span.count', null, String(s.groups.length)))),
        s.groups.length ? null : h('p.footnote', { style: { paddingTop: '8px' } }, '아직 그룹이 없어요. 초대를 받거나 새로 만들어 보세요.'),
        s.groups.map(g => {
          const ga = s.alarms.filter(a => a.groupId === g.id);
          const joined = ga.filter(a => a.joined);
          const nx = joined.map(a => st.nextRing(a)).filter(Boolean).sort()[0];
          return h('button.row.press', { type: 'button', onclick: () => ctx.go('group', { id: g.id }), 'data-fk': 'g-' + g.id },
            avatar(g.name, g.av),
            h('div.row-main', null, h('span.row-title', null, g.name),
              h('span.row-sub', null, (nx ? '다음 ' + st.whenLabel(nx) + ' ' + st.timeLabel(new Date(nx).getHours(), new Date(nx).getMinutes()) : '참여한 알람 없음') + ' · 내 참여 ' + joined.length + '/' + ga.length)),
            h('div.row-end', null, h('span.val', null, '멤버 ' + g.members.length), icon('chev', 18)));
        }),
        h('button.row.row-add.press', { type: 'button', onclick: () => ctx.toast('새 그룹 만들기는 이 시안 범위 밖이에요'), 'data-fk': 'g-new' },
          h('span.row-ic', null, icon('plus', 22)), h('span.row-title', null, '새 그룹 만들기'))));
      body.push(h('div.card', null,
        h('button.row.press', { type: 'button', onclick: () => ctx.sheet('shareInfo'), 'data-fk': 'tg-info' },
          h('span.row-ic', null, icon('eyeOff', 20)),
          h('div.row-main', null, h('span.row-title', null, '그룹에 보이는 정보'), h('span.row-sub', null, '내 응답은 직접 공개해야 보여요 · 기본 비공개')), icon('chev', 18))));
    }
    return page('tab.has-tabbar',
      h('div', { style: { height: '20px' } }),
      h('h1.tab-title', { tabindex: '-1' }, '함께'),
      h('div.page-scroll', null, body),
      tabbar(ctx, 'together'));
  }

  /* ───────── 그룹 상세 — 통장 상세 패턴 ───────── */
  function groupDetail(entry, ctx) {
    const s = S();
    const g = st.group(entry.id);
    if (!g) return page('detail', appbar(ctx, {}), question('그룹을 찾을 수 없어요'));
    const admin = g.role === 'owner' || g.role === 'admin';
    const owner = g.members.find(m => m.role === 'owner');
    const ga = s.alarms.filter(a => a.groupId === g.id);
    const occA = g.occ && st.alarm(g.occ.alarmId);
    const roleName = r => r === 'owner' ? '소유자' : r === 'admin' ? '관리자' : '멤버';
    const kids = [];
    kids.push(h('div.detail-head', null,
      h('div.kicker', null, avatar(g.name, g.av), '그룹 · 멤버 ' + g.members.length + '명'),
      h('h1', { tabindex: '-1' }, g.name),
      h('p', null, '나는 ' + roleName(g.role) + (owner && !owner.me ? ' · 소유자 ' + owner.name : '')),
      h('div.cta-pair', null,
        h('button.cta.tonal.press', { type: 'button', onclick: () => ctx.sheet('inviteSend', { id: g.id }), 'data-fk': 'g-invite' }, '초대하기'),
        admin ? h('button.cta.press', { type: 'button', onclick: () => ctx.go('newAlarm', { groupId: g.id }), 'data-fk': 'g-add' }, '알람 추가')
          : h('button.cta.gray.press', { type: 'button', onclick: () => ctx.sheet('shareInfo'), 'data-fk': 'g-info' }, '공유 정보'))));
    kids.push(band());

    // 현재 회차 응답
    const resp = g.responses || {};
    kids.push(sectionH((g.occ ? g.occ.label : '오늘') + ' 회차', h('span.meta', null, '업데이트 ' + g.updated, icon('refresh', 14))));
    if (occA) kids.push(h('p.footnote', { style: { paddingBottom: '6px' } }, (occA.name || '그룹 알람') + ' · 공개한 멤버의 응답만 보여요'));
    kids.push(h('ul', { style: { listStyle: 'none', margin: 0, padding: 0 } }, g.members.map(m => {
      const shared = m.me ? g.shareMine : m.share;
      const r = resp[m.me ? 'me' : m.id];
      let status;
      if (!shared) status = h('span.status-txt.muted', null, icon('lock', 14), '비공개');
      else if (!r) status = h('span.status-txt.muted', null, '기록 없음');
      else if (r.type === 'dismiss') status = h('span.status-txt.done', null, '해제 ' + r.at);
      else if (r.type === 'snooze') status = h('span.status-txt.warn', null, '스누즈 ' + r.count + '번 · ' + r.at);
      else if (r.type === 'applied') status = h('span.status-txt', null, r.by + '님 명령 적용 · ' + r.at);
      return h('li.row', null, avatar(m.name, m.me ? '#0B7D57' : st.AV[(m.name.charCodeAt(0) + 3) % st.AV.length], { me: m.me }),
        h('div.row-main', null, h('span.row-title', null, m.name + (m.me ? ' (나)' : '')), h('span.row-sub', null, roleName(m.role))),
        status);
    })));
    kids.push(h('p.footnote', null, h('strong', null, '해제는 기상 증명이 아니에요. '), '‘명령 적용’은 다른 멤버가 보낸 해제·스누즈가 그 기기에 적용됐다는 뜻이에요. 비공개 멤버의 응답과 적용 결과는 보이지 않아요.'));
    kids.push(band());

    // 그룹 알람
    kids.push(sectionH('그룹 알람', h('span.meta', null, '참여는 각자 골라요')));
    ga.forEach(a => kids.push(alarmRow(a, ctx)));
    kids.push(band());

    // 내 설정
    kids.push(sectionH('이 그룹에서 내 설정'));
    kids.push(switchRow('내 해제·스누즈를 그룹에 공개', g.shareMine ? '공개 중 · 끄면 지난 기록도 그룹에서 숨겨요' : '기본 꺼짐 · 켜기 전까지 ‘비공개’로 보여요', g.shareMine, next => {
      if (next) { ctx.sheet('share', { id: g.id }); return false; }
      ctx.act.setShare(g.id, false);
    }, { fk: 'g-share' }));
    kids.push(detailRow('그룹에 보이는 정보', '', () => ctx.sheet('shareInfo'), { fk: 'g-shareinfo' }));
    kids.push(band());
    kids.push(h('button.row.press', { type: 'button', 'data-fk': 'g-leave', onclick: () => ctx.sheet('confirm', { title: '‘' + g.name + '’에서\n나갈까요?', sub: '이 그룹 알람은 이 기기에서 바로 취소돼요. 그룹 일정은 남은 멤버에게 그대로 있어요.', cta: '나가기', danger: true, onOk: () => ctx.act.leaveGroup(g.id) }) },
      h('span.row-title', { style: { color: 'var(--danger)' } }, '그룹 나가기')));
    kids.push(h('div', { style: { height: '24px' } }));
    return page('detail', appbar(ctx, { title: g.name, titleHidden: true, right: h('button.text-btn.press', { type: 'button', onclick: () => ctx.sheet('inviteSend', { id: g.id }), 'data-fk': 'g-top-invite' }, '초대') }),
      h('div.page-scroll', null, kids));
  }

  /* ───────── 초대 미리보기 → 참여 고르기 ───────── */
  function invite(entry, ctx) {
    const s = S();
    const inv = s.invites.find(i => i.id === entry.id);
    if (!inv) return page('detail', appbar(ctx, {}), question('이미 처리한 초대예요'), ctaBar(cta('확인', () => ctx.back())));
    if (!entry.step) { entry.step = 'preview'; entry.pick = new Set(); entry.display = s.displayName || ''; }
    if (entry.step === 'preview') {
      return page('detail', appbar(ctx, {}),
        h('div.step-body', { style: { overflowY: 'auto' } },
          question(['‘', [inv.groupName], '’에\n들어갈까요?']),
          h('p.question-sub', null, inv.inviter + '님이 초대했어요 · 멤버 ' + inv.members + '명'),
          h('dl.sum-rows', { style: { padding: '0 20px', marginTop: '24px' } },
            h('div.sum-row', null, h('dt', null, '멤버에게 보이는 것'), h('dd', null, '표시 이름 · 참여한 알람')),
            h('div.sum-row', null, h('dt', null, '보이지 않는 것'), h('dd', null, '해제·스누즈 기록(직접 공개 전)')),
            h('div.sum-row', null, h('dt', null, '들어가면'), h('dd', null, '모든 알람이 꺼진 채 시작해요')),
            h('div.sum-row', null, h('dt', null, '그룹 알람'), h('dd', null, inv.alarms.length + '개'))),
          h('div.text-field', null,
            h('label.field-label', { for: 'inv-name' }, '그룹에서 쓸 표시 이름'),
            h('input', { id: 'inv-name', type: 'text', maxlength: '20', value: entry.display, placeholder: '예: 하늘', autocomplete: 'off', 'data-fk': 'inv-name',
              oninput: e => { entry.display = e.target.value; } })),
          h('div', { style: { height: '16px' } }),
          notice('링크를 눌렀다고 바로 들어가지 않아요. 확인을 눌러야 들어가요.', { icon: 'link' })),
        ctaBar(
          s.signedIn
            ? cta('들어가기', () => { if (!entry.display.trim()) { ctx.toast('표시 이름을 입력해 주세요'); return; } ctx.step(() => { entry.step = 'pick'; }); }, { fk: 'inv-join' })
            : cta('16세 이상 확인하고 들어가기', () => ctx.go('login', { then: 'invite:' + inv.id }), { fk: 'inv-login' }),
          textBtn('다음에 할게요', () => ctx.back())));
    }
    // 참여할 알람 고르기(친구 선택 패턴 · 체크 원)
    const n = entry.pick.size;
    return page('detail', appbar(ctx, { onBack: () => ctx.step(() => { entry.step = 'preview'; }, true) }),
      h('div.step-body', null,
        h('div.answered', null, badge(inv.groupName, 'tint'), badge(entry.display || '이름 없음')),
        question('어떤 알람에\n참여할까요?'),
        h('p.question-sub', null, '고른 알람만 이 기기에서 울려요. 나중에 언제든 바꿀 수 있어요.'),
        h('div', { role: 'group', 'aria-label': '참여할 알람', style: { marginTop: '18px' } }, inv.alarms.map(a =>
          h('button.row.press', { type: 'button', role: 'checkbox', 'aria-checked': String(entry.pick.has(a.id)), 'data-fk': 'pick-' + a.id,
            onclick: () => { entry.pick.has(a.id) ? entry.pick.delete(a.id) : entry.pick.add(a.id); ctx.refresh(); } },
            h('div.row-main', null, h('span.row-time', null, st.timeLabel(a.h, a.m)), h('span.row-sub', null, st.daysLabel(a.days) + ' · ' + a.name)),
            h('div.row-end', null, checkMark()))))),
      ctaBar(cta(n ? n + '개 참여하고 들어가기' : '참여 없이 들어가기', () => ctx.act.acceptInvite(inv.id, entry.display.trim(), [...entry.pick]), { fk: 'inv-done' })));
  }

  /* ───────── 로그인(16+ → Google → 이전) ───────── */
  function login(entry, ctx) {
    const s = S();
    if (!entry.step) { entry.step = 'age'; entry.move = new Set(); }
    const locals = s.alarms.filter(a => a.kind === 'personal');
    if (entry.step === 'age') {
      return page('detail', appbar(ctx, {}),
        h('div.step-body', null,
          question(['만 ', ['16세 이상'], '인가요?']),
          h('p.question-sub', null, '계정과 그룹은 만 16세부터 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.'),
          h('div', { style: { height: '12px' } }),
          notice('아니어도 괜찮아요. 이 기기 알람은 로그인 없이 계속 쓸 수 있어요.')),
        ctaBar(h('div.cta-pair', null,
          cta('아니요', () => ctx.replace('result', { kind: 'under16', tab: entry.then === 'together' ? 'together' : 'today' }), { tone: 'gray', fk: 'age-no' }),
          cta('네, 16세 이상이에요', () => ctx.step(() => { entry.step = 'google'; }), { fk: 'age-yes' }))));
    }
    if (entry.step === 'google') {
      return page('detail', appbar(ctx, { onBack: () => ctx.step(() => { entry.step = 'age'; }, true) }),
        h('div.step-body', null,
          question('Google 계정으로\n계속할게요'),
          h('p.question-sub', null, '시안에서는 계정 선택 화면을 흉내만 내요. 실제 앱은 Android 계정 선택기를 써요.'),
          h('div.card', { style: { margin: '24px 20px 0', background: 'var(--bg)' } },
            h('button.row.press', { type: 'button', 'data-fk': 'g-acct', onclick: () => { if (locals.length) ctx.step(() => { entry.step = 'migrate'; }); else ctx.act.signIn([], entry.then); } },
              h('span.avatar', { style: { '--av': '#4F5FB0' }, 'aria-hidden': 'true' }, 'G'),
              h('div.row-main', null, h('span.row-title', null, '하늘'), h('span.row-sub', null, '예시 계정 · 실제 정보 아님')), icon('chev', 18)))));
    }
    if (entry.step === 'migrate') {
      const n = entry.move.size;
      return page('detail', appbar(ctx, { back: false }),
        h('div.step-body', null,
          question('이 기기 알람을\n계정으로 옮길까요?'),
          h('p.question-sub', null, '옮긴 알람은 내 다른 기기에도 울릴 수 있어요. 고르지 않은 알람은 이 기기에만 남아요.'),
          h('div', { role: 'group', 'aria-label': '옮길 알람', style: { marginTop: '18px' } }, locals.map(a =>
            h('button.row.press', { type: 'button', role: 'checkbox', 'aria-checked': String(entry.move.has(a.id)), 'data-fk': 'mv-' + a.id,
              onclick: () => { entry.move.has(a.id) ? entry.move.delete(a.id) : entry.move.add(a.id); ctx.refresh(); } },
              h('div.row-main', null, h('span.row-time', null, st.timeLabel(a.h, a.m)), h('span.row-sub', null, st.daysLabel(a.days) + (a.name ? ' · ' + a.name : ''))),
              h('div.row-end', null, checkMark()))))),
        ctaBar(cta(n ? n + '개 옮기기' : '옮기지 않을래요', () => ctx.act.signIn([...entry.move], entry.then), { tone: n ? null : 'gray', fk: 'mv-done' })));
    }
    return page('detail', appbar(ctx, {}), question('로그인 중이에요'));
  }

  /* ───────── 기록 ───────── */
  const HT = {
    dismiss: { ic: 'off', tone: 'tint', label: '해제' },
    snooze: { ic: 'zzz', tone: 'warn', label: '스누즈' },
    timeout: { ic: 'alarm', tone: '', label: '자동 종료 · 응답 없음' },
    unknown: { ic: 'question', tone: '', label: '결과 미확인' },
    applied: { ic: 'applied', tone: '', label: '그룹 명령 적용' },
    test: { ic: 'speaker', tone: 'tint', label: '시험 울림' }
  };
  function history(entry, ctx) {
    const s = S();
    if (!entry.filter) entry.filter = 'all';
    if (entry.day == null) entry.day = null;
    const day0 = new Date(); day0.setHours(0, 0, 0, 0);
    const days = [];
    for (let i = 6; i >= 0; i--) days.push(new Date(day0.getTime() - i * 86400000));
    const inDay = (ts, d) => ts >= d.getTime() && ts < d.getTime() + 86400000;
    const F = { all: () => true, dismiss: x => x.type === 'dismiss', snooze: x => x.type === 'snooze', none: x => x.type === 'timeout' || x.type === 'unknown', group: x => x.type === 'applied' };
    let items = s.history.filter(F[entry.filter]).sort((a, b) => b.ts - a.ts);
    if (entry.day != null) items = items.filter(x => inDay(x.ts, new Date(entry.day)));
    const groups = [];
    items.forEach(x => { const k = st.dateHead(x.ts); let g = groups.find(y => y.k === k); if (!g) groups.push(g = { k, list: [] }); g.list.push(x); });
    const body = [
      h('div.week', { role: 'group', 'aria-label': '최근 7일' }, days.map(d => {
        const cnt = s.history.filter(x => inDay(x.ts, d)).length;
        const sel = entry.day === d.getTime();
        return h('button.press', { type: 'button', 'aria-pressed': String(sel), 'data-fk': 'wk-' + d.getDate(), 'aria-label': (d.getMonth() + 1) + '월 ' + d.getDate() + '일 ' + st.WD_FULL[d.getDay()] + ', 기록 ' + cnt + '개',
          onclick: () => { entry.day = sel ? null : d.getTime(); ctx.refresh(); } },
          h('span.wd', null, st.WD[d.getDay()]), h('span.dn', null, String(d.getDate())), h('span.cnt', null, cnt ? cnt + '건' : ''));
      })),
      h('div.seg', { role: 'radiogroup', 'aria-label': '기록 종류', style: { marginTop: '4px' } }, [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['none', '응답 없음']].map(([k, l]) =>
        h('button.press', { type: 'button', role: 'radio', 'aria-checked': String(entry.filter === k), 'data-fk': 'hf-' + k, onclick: () => { entry.filter = k; ctx.refresh(); } }, l))),
      h('div.card', { style: { marginTop: '14px' } },
        groups.length ? groups.map(g => [h('h2.date-h', { style: { margin: 0 } }, g.k), h('ul', { style: { listStyle: 'none', margin: 0, padding: '0 0 8px' } }, g.list.map(x => histRow(x)))])
          : h('div.empty-card', null, h('div.ill', { 'aria-hidden': 'true' }, icon('receipt', 30)), h('h3', null, '기록이 없어요'), h('p', { style: { margin: 0 } }, '알람을 끄거나 미루면 여기에 남아요.'))),
      h('p.footnote', null, '다른 멤버의 명령으로 꺼진 알람은 내 응답으로 세지 않아요. ‘결과 미확인’은 기기가 실행 결과를 보내지 않은 경우예요.')
    ];
    return page('tab.has-tabbar',
      h('div', { style: { height: '20px' } }),
      h('div', { style: { display: 'flex', alignItems: 'center', justifyContent: 'space-between' } }, h('h1.tab-title', { tabindex: '-1' }, '기록'), h('span', { style: { marginRight: '20px' } }, propose())),
      h('div.page-scroll', null, body),
      tabbar(ctx, 'history'));
  }
  function histRow(x) {
    const t = HT[x.type] || HT.unknown;
    const d = new Date(x.ts);
    let title = st.timeLabel(d.getHours(), d.getMinutes()) + ' ' + t.label + (x.type === 'snooze' && x.n ? ' ' + x.n + '번째' : '');
    let sub = x.name;
    if (x.type === 'dismiss') sub += ' · ' + (x.scope === 'group' ? '그룹 전체(동의한 멤버)' : x.scope === 'device' ? '이 기기만' : '내 기기만');
    if (x.type === 'snooze' && x.scope === 'group') sub += ' · 그룹 전체(동의한 멤버)';
    if (x.type === 'applied') sub += ' · ' + x.by + '님이 보낸 해제';
    if (x.type === 'test') sub = x.heard ? '들렸어요' : '안 들렸어요';
    if (x.type === 'timeout') sub += ' · 10분 동안 울리고 꺼졌어요';
    return h('li.row', null,
      h('span.row-ic' + (t.tone ? '.' + t.tone : ''), null, icon(t.ic, 20)),
      h('div.row-main', null, h('span.hist-amt', null, title), h('span.row-sub', null, sub)),
      h('div.row-end', null, h('span.badge', null, x.source === '이 기기' ? '이 기기' : '계정 · ' + x.source)));
  }

  /* ───────── 설정 ───────── */
  function settings(entry, ctx) {
    const s = S();
    const remote = s.alarms.filter(a => a.kind === 'group' && (a.allowRemoteDismiss || a.allowRemoteSnooze));
    const kids = [
      s.signedIn
        ? h('div.row', null, h('span.avatar', { style: { '--av': '#0B7D57' }, 'aria-hidden': 'true' }, (s.displayName || '나').slice(0, 1)),
            h('div.row-main', null, h('span.row-title', null, s.displayName || '나'), h('span.row-sub', null, 'Google 계정 · 만 16세 이상 확인함')))
        : h('button.row.press', { type: 'button', onclick: () => ctx.go('login', { then: 'settings' }), 'data-fk': 'set-login' },
            h('span.row-ic', null, icon('user', 22)), h('div.row-main', null, h('span.row-title', null, '로그인하지 않았어요'), h('span.row-sub', null, '그룹을 쓰려면 16세 이상 확인 후 로그인')), icon('chev', 18)),
      band(),
      detailRow('기기·준비 상태', readinessIssues().length ? readinessIssues().length + '개 확인' : '준비됨', () => ctx.go('ready'), { fk: 'set-ready', accent: !!readinessIssues().length }),
      detailRow('원격 허용한 알람', remote.length + '개', () => ctx.sheet('remoteList'), { fk: 'set-remote', sub: '다른 멤버가 내 알람을 해제·스누즈할 수 있는 알람' }),
      band(),
      detailRow('화면 테마', document.documentElement.dataset.theme === 'dark' ? '어두운 모드' : '밝은 모드', () => ctx.sheet('choice', { title: '화면 테마', value: document.documentElement.dataset.theme,
        options: [{ value: 'light', label: '밝은 모드' }, { value: 'dark', label: '어두운 모드' }], onPick: v => ctx.act.setTheme(v) }), { fk: 'set-theme' }),
      detailRow('시간 형식', s.h12 ? '12시간' : '24시간', () => ctx.sheet('choice', { title: '시간 형식', value: s.h12 ? '12' : '24',
        options: [{ value: '24', label: '24시간', sub: '07:00' }, { value: '12', label: '12시간', sub: '오전 7:00' }], onPick: v => { s.h12 = v === '12'; st.save(); ctx.refresh(); } }), { fk: 'set-h12' }),
      detailRow('언어', '한국어', () => ctx.toast('영어는 기존 시안(design/index.html)에서 확인할 수 있어요'), { accent: true, fk: 'set-lang' }),
      detailRow('기본 시간대', 'Asia/Seoul', null),
      band(),
      detailRow('내 정보 보기·내보내기', 'JSON', () => ctx.toast('내 데이터만 JSON으로 내보내요(시안에서는 생략)'), { fk: 'set-export' }),
      detailRow('운영자·문의', '출시 전 입력', null),
      band(),
      s.signedIn ? h('button.row.press', { type: 'button', 'data-fk': 'set-logout', onclick: () => ctx.sheet('confirm', { title: '로그아웃할까요?', sub: '이 기기에서 계정 알람 예약과 그룹 알람이 바로 취소돼요. 이 기기 전용 알람은 남아요.', cta: '로그아웃', onOk: () => ctx.act.signOut() }) },
        h('span.row-title', null, '로그아웃')) : null,
      h('button.row.press', { type: 'button', 'data-fk': 'set-delete', onclick: () => ctx.toast('탈퇴는 재인증 후 진행해요(시안에서는 생략)') }, h('span.row-title', { style: { color: 'var(--danger)' } }, '탈퇴하기')),
      h('div', { style: { height: '24px' } })
    ];
    return page('detail', appbar(ctx, { title: '설정' }), h('h1.sr-only', { tabindex: '-1' }, '설정'), h('div.page-scroll', null, kids));
  }

  /* ───────── 기기·준비 상태 ───────── */
  function ready(entry, ctx) {
    const s = S(), p = s.perms;
    const issues = readinessIssues();
    const item = (k, ic, title, why, okText, fixText) => h('div.row', null,
      h('span.row-ic' + (p[k] ? '.tint' : '.warn'), null, icon(ic, 20)),
      h('div.row-main', null, h('span.row-title', null, title), h('span.row-sub', null, p[k] ? okText : why)),
      p[k] ? h('span.status-txt.done', null, '켜짐') : pill(fixText, () => ctx.act.fixPerm(k), { tint: true, fk: 'fix-' + k, aria: title + ' ' + fixText }));
    const kids = [
      question(issues.length ? ['알람이 잘 울리도록\n', [issues.length + '개'], '만 확인해 주세요'] : '알람이 울릴 준비가\n모두 됐어요'),
      h('p.question-sub', null, '권한을 허용하지 않아도 알람은 만들 수 있어요. 다만 늦게 울리거나 소리가 작을 수 있어요.'),
      h('div', { style: { height: '12px' } }),
      item('exact', 'alarm', '정확한 시각에 울리기', '꺼져 있으면 몇 분 늦게 울릴 수 있어요', '정시에 울려요', '허용하기'),
      item('notif', 'bell', '알림', '꺼져 있으면 울림 화면을 띄우지 못할 수 있어요', '울림 알림을 보여요', '허용하기'),
      item('fullScreen', 'full', '잠금 화면 위 전체 화면', '꺼져 있으면 알림으로만 울려요', '잠금 화면 위로 떠요', '허용하기'),
      item('volume', 'speaker', '알람 음량', '음량이 0이면 진동만 울려요', '알람 음량 70%', '높이기'),
      item('battery', 'battery', '배터리 최적화 예외', '제조사 절전 때문에 늦을 수 있어요', '예외로 설정했어요', '확인하기'),
      h('div', { style: { padding: '12px 20px 4px' } }, cta('1분 시험 울림 해보기', () => ctx.act.testRing(), { tone: 'tonal', fk: 'rd-test' })),
      h('p.footnote', null, '시안에서는 5초 뒤 울려요. 들렸는지 직접 확인해야 성공으로 기록해요 — 예약이 됐다고 울린 것은 아니에요.'),
      band(),
      h('div', { id: 'devices' }, sectionH('알람 받을 기기', h('span.meta', null, s.devices.filter(d => d.kind !== 'web' && d.receive).length + ' / 5대'))),
      s.devices.map(d => h('div.row', null,
        h('span.row-ic', null, icon(d.kind === 'web' ? 'monitor' : 'phone', 20)),
        h('div.row-main', null, h('span.row-title', null, d.name),
          h('span.row-sub', null, d.kind === 'web' ? '웹은 알람 기기가 아니에요 · 관리만 해요' : (d.rev ? 'r' + d.rev + ' 적용 · ' : '') + '접속 ' + d.last)),
        d.kind === 'web' ? h('span.status-txt.muted', null, '울리지 않음') : toggle(d.receive, { label: d.name + ' 알람 받기', fk: 'dev-' + d.id, onChange: next => { d.receive = next; st.save(); ctx.toast(next ? d.name + '에서 알람을 받아요' : d.name + '에서 알람을 받지 않아요'); ctx.refreshSoon(); } }))),
      h('div', { style: { height: '24px' } })
    ];
    const el = page('detail', appbar(ctx, { title: '준비 상태', titleHidden: true }), h('div.page-scroll', null, kids));
    if (entry.focus === 'devices') requestAnimationFrame(() => { const t = el.querySelector('#devices'); if (t) t.scrollIntoView({ block: 'start' }); entry.focus = null; });
    return el;
  }

  LA.screens = { today, newAlarm, timeEdit, alarm, ring, result, together, group: groupDetail, invite, login, history, settings, ready,
    _: { page, appbar, band, sectionH, notice, badge, cta, textBtn, question, detailRow, switchRow, avatar, ctaBar, daysPicker, scopeOpt, readinessIssues, newDraft, tfInit } };
})(window.LA);
