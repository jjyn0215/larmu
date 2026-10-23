/* 알람 앱 최종 시안 — 하단 시트(M3, 끌기 손잡이)와 대화상자(위험한 확인·시스템 권한 모사).
   원격 수신 동의는 Toss식 2단계(위험 확인 → 최종 확인)를 시안 A의 유리 시트로 다시 그렸다(시트 → 시트는 같은 판이 높이만 바뀜). */
(function () {
  'use strict';
  const { h, icon, t, fmt, ui: UI } = LA;
  const M = LA.mobile;
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();
  const SH = LA.SHEETS, DL = LA.DIALOGS;
  const btn = (cls, k, label, onclick, extra) => h('button', Object.assign({ class: 'btn ' + cls, 'data-k': k, onclick }, extra || {}), label);

  /* ---------- 16+ → Google → 로컬 알람 이전 ---------- */
  SH.age = function (args) {
    return UI.sheetWrap(t('age.title'), [h('p', null, t('age.body')), h('ul', { class: 'rules' }, h('li', null, t('age.b1')), h('li', null, t('age.b2')), h('li', null, t('age.b3')))],
      [btn('btn-primary btn-lg', 'age-yes', t('age.yes'), () => M.sheet('google', args)), btn('btn-glass btn-lg', 'age-no', t('age.no'), () => M.sheet('under16'))], { name: 'age' });
  };
  SH.under16 = function () {
    return UI.sheetWrap(t('u16.title'), [h('p', null, t('u16.body'))],
      [btn('btn-primary btn-lg', 'u16-ok', t('u16.ok'), () => { M.closeSheet(); if (U().route.name === 'welcome') M.go('edit', {}); })]);
  };
  SH.google = function (args) {
    return UI.sheetWrap(t('google.title'), [
      h('p', null, t('google.body')),
      h('button', { class: 'acct', 'data-k': 'g-acct', onclick: () => { if (M.requireOnline('offline.login')) afterGoogle(args); } }, h('span', { class: 'avatar', 'aria-hidden': 'true' }, LA.loc({ ko: '지', en: 'J' })),
        h('span', null, h('span', { class: 'acct-n' }, LA.loc(LA.ME)), h('span', { class: 't2' }, 'ji•••@gmail.com'))),
      h('p', { class: 'small muted' }, t('google.note'))],
    [btn('btn-text', 'g-cancel', t('common.cancel'), () => M.closeSheet())]);
  };
  function afterGoogle(args) {
    const st = S();
    const locals = st.alarms.filter((a) => a.owner === 'local');
    if (locals.length) { M.sheet('migrate', Object.assign({}, args, { pick: locals.map((a) => a.id) })); return; }
    finishLogin(args, []);
  }
  function finishLogin(args, moveIds) {
    const st = S(), ui = U();
    st.loggedIn = true; st.onboarded = true;
    st.user = { id: 'demo-account', name: LA.ME, email: 'ji•••@gmail.com', initial: { ko: '지', en: 'J' } };
    LA.model.flushRevokes(); // 기기 등록·알람 이전보다 먼저
    if (!st.devices.some((d) => d.current)) st.devices.push(Object.assign({}, st.installation, { rev: null, seenMin: 0 }));
    if (!st.devices.some((d) => d.web)) st.devices.push({ id: 'd-web', kind: 'web', name: 'Chrome · Windows', os: '', receive: false, rev: null, web: true, seenMin: 1500 });
    st.alarms.forEach((a) => { if (moveIds.indexOf(a.id) >= 0) { a.owner = 'account'; M.markSync(a); } });
    save();
    ui.sheet = null;
    const then = args && args.then;
    if (then === 'join') { const inv = st.invites.find((x) => x.id === args.inviteId) || JSON.parse(JSON.stringify(LA.CAMP_INVITE)); M.joinInvite(inv); M.toast(t('login.joined')); return; }
    if (then === 'together') { ui.route = { name: 'together' }; ui.stack = []; }
    else if (then === 'today') { ui.route = { name: 'today' }; ui.stack = []; }
    M.toast(moveIds.length ? t('login.moved', { n: moveIds.length }) : t('login.done'));
  }
  SH.migrate = function (args) {
    const st = S();
    const locals = st.alarms.filter((a) => a.owner === 'local');
    const body = [h('p', null, t('mig.body', { n: locals.length })), h('p', { class: 'small' }, t('mig.note'))];
    const list = h('div', { class: 'list glass' });
    locals.forEach((a) => {
      const on = args.pick.indexOf(a.id) >= 0;
      list.append(h('label', { class: 'row checkrow' }, h('input', { type: 'checkbox', checked: on, 'data-k': 'mg-' + a.id,
        onchange: () => { args.pick = on ? args.pick.filter((x) => x !== a.id) : args.pick.concat(a.id); rerender(); } }),
      h('span', { class: 'grow' }, h('span', { class: 't1' }, UI.bigTime(a.hour, a.minute, { class: 'tm thin tm-row' }), M.alarmName(a)), h('span', { class: 't2' }, fmt.days(a.days)))));
    });
    body.push(list);
    return UI.sheetWrap(t('mig.title'), body,
      [btn('btn-primary btn-lg', 'mg-ok', args.pick.length ? t('mig.do', { n: args.pick.length }) : t('mig.none'), () => finishLogin(args, args.pick)),
        btn('btn-text', 'mg-skip', t('mig.skip'), () => finishLogin(args, []))], { name: 'migrate' });
  };

  /* ---------- 원격 수신 동의 2단계 ---------- */
  const RISK = { dismiss: ['1', '2', '3'], snooze: ['1', '2', '3'] };
  SH.consent = function (args) {
    const d = U().draft;
    const type = args.type, what = t('act.' + type);
    const nm = d ? M.alarmName(d) : '';
    if (args.step === 'final') {
      const rows = [[t('cs.f.alarm'), d ? fmt.days(d.days) + ' ' + fmt.time(d.hour, d.minute) : ''], [t('cs.f.allow'), t('cs.f.allowV.' + type)],
        [t('cs.f.off'), t('cs.f.offV')], [t('cs.f.when'), t('cs.f.whenV')]];
      return UI.sheetWrap(t('cs.finalTitle', { name: nm, what }), [
        h('dl', { class: 'sum' }, rows.map(([k, v]) => [h('dt', null, k), h('dd', null, v)])),
        h('p', { class: 'small' }, t('cs.finalNote')), h('p', { class: 'small' }, t('privacy.smallGroup'))],
      [btn('btn-primary btn-lg', 'cs-allow', t('cs.allow'), () => {
        const dd = U().draft; if (!dd) return;
        if (type === 'dismiss') dd.allowRemoteDismiss = true; else dd.allowRemoteSnooze = true;
        M.closeSheet(); M.toast(t('cs.allowed', { what }));
      }), btn('btn-text', 'cs-prev', t('cs.prev'), () => M.sheet('consent', Object.assign({}, args, { step: 'risk' })))], { name: 'consent', step: t('cs.step2') });
    }
    const checked = args.checked || [];
    const all = checked.length === RISK[type].length;
    const items = h('div', { class: 'risk-list', role: 'group', 'aria-label': t('cs.riskGroup') });
    RISK[type].forEach((k) => {
      const on = checked.indexOf(k) >= 0;
      items.append(h('button', { class: 'risk-row', role: 'checkbox', 'aria-checked': on ? 'true' : 'false', 'data-k': 'cs-r' + k,
        onclick: () => { args.checked = on ? checked.filter((x) => x !== k) : checked.concat(k); rerender(); } },
      h('span', { class: 'rk-box', 'aria-hidden': 'true' }, on ? icon('check', 18) : null),
      h('span', { class: 'grow' }, h('span', { class: 'req' }, t('cs.req')), t('cs.risk.' + type + '.' + k))));
    });
    return UI.sheetWrap(t('cs.riskTitle', { what }), [
      h('p', null, t('cs.only', { name: nm })),
      h('div', { class: 'note glass' }, icon('alert', 20), h('span', null, h('b', null, t('cs.warnB')), t('cs.warn.' + type))),
      items,
      h('p', { class: 'small muted' }, t('cs.mineOnly'))],
    [btn('btn-primary btn-lg', 'cs-next', all ? t('cs.next') : t('cs.checkAll'), () => {
      if (!all) { args.checked = RISK[type].slice(); rerender(); return; }
      M.sheet('consent', Object.assign({}, args, { step: 'final' }));
    }), btn('btn-text', 'cs-no', t('cs.no'), () => M.closeSheet())], { name: 'consent', step: t('cs.step1') });
  };

  SH.share = function (args) {
    const g = LA.group(args.id);
    return UI.sheetWrap(t('share.title', { name: LA.loc(g.name) }), [h('p', null, t('share.body1')), h('p', null, t('share.body2')), h('p', { class: 'small' }, t('privacy.smallGroup'))],
      [btn('btn-primary btn-lg', 'sh-yes', t('share.yes'), () => { if (!M.requireOnline()) return; g.shareResponse = true; const me = g.members.find((m) => m.id === 'me'); if (me) me.share = true; save(); M.closeSheet(); M.toast(t('share.onToast')); }),
        btn('btn-glass btn-lg', 'sh-no', t('share.no'), () => M.closeSheet())]);
  };

  /* ---------- 준비 상태(권한 6항목 + 기기별 적용 상태) ---------- */
  SH.readiness = function (args) {
    const st = S();
    const IC = { exact: 'clock', notif: 'bell', fullscreen: 'full', volume: 'volume', battery: 'battery', dnd: 'moon' };
    const list = h('div', null);
    M.READY_KEYS.forEach((k) => {
      const v = st.readiness[k];
      list.append(h('div', { class: 'ready-item' }, h('span', { class: v === 'ok' ? 'ok' : 'bad', 'aria-hidden': 'true' }, icon(IC[k], 22)),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, t('ready.' + k) + ' · ' + t('rstate.' + v)), h('div', { class: 't2' }, t('ready.why.' + k))),
        v === 'ok' ? h('span', { class: 'ok', role: 'img', 'aria-label': t('rstate.ok') }, icon('check', 22)) :
          h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'fix-' + k, 'aria-label': t('ready.fixA11y', { name: t('ready.' + k) }), onclick: () => {
            if (k === 'notif') { M.dialog('notif'); return; }
            st.readiness[k] = 'ok'; save(); M.toast(t('ready.fixed', { name: t('ready.' + k) }));
          } }, t('ready.fix'))));
    });
    const body = [h('p', null, t('ready.body')), list];
    if (st.loggedIn) {
      const dl = h('div', { class: 'list glass ready-devs' });
      st.devices.filter((d) => !d.web).forEach((d) => {
        const w = M.deviceWorst(d);
        dl.append(UI.listRow(d.kind === 'tablet' ? 'tablet' : 'phone', d.name + (d.current ? ' · ' + t('dev.this') : ''), null,
          UI.statusLine(w.state, w.failed ? t('dev.failedN', { n: w.failed }) : null, 'rd-' + d.id)));
      });
      body.push(h('div', { class: 'section-h sheet-sub' }, h('h3', null, t('ready.devTitle')), h('button', { class: 'btn btn-text btn-inline', 'data-k': 'rd-devices', onclick: () => M.go('devices') }, t('ready.devAll'))), dl);
    }
    body.push(h('p', { class: 'small', style: { 'margin-top': '12px' } }, t('ready.testNote')));
    return UI.sheetWrap(args.first ? t('ready.firstTitle') : t('ready.title'), body,
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'rd-test', onclick: () => M.ring(null, { test: true }) }, icon('bell', 20), t('ready.test')),
        btn('btn-text', 'rd-close', t('common.close'), () => M.closeSheet())], { name: 'readiness' });
  };
  SH.heard = function () {
    const done = (ok) => { M.addHist({ alarmId: null, name: { ko: '1분 시험 울림', en: '1-minute test' }, kind: 'test', ok }); save(); M.closeSheet(); M.toast(ok ? t('heard.okToast') : t('heard.noToast')); };
    return UI.sheetWrap(t('heard.title'), [h('p', null, t('heard.body'))],
      [btn('btn-primary btn-lg', 'hd-yes', t('heard.yes'), () => done(true)), btn('btn-glass btn-lg', 'hd-no', t('heard.no'), () => done(false))]);
  };

  /* ---------- 시간대·언어·이름 ---------- */
  const ZONES = ['Asia/Seoul', 'America/Los_Angeles', 'Europe/London', 'Asia/Kolkata', 'Australia/Adelaide'];
  SH.tz = function (args) {
    const st = S();
    const cur = args.target === 'draft' && U().draft ? U().draft.tz : st.settings.tz;
    const g = h('div', { class: 'list glass', role: 'radiogroup', 'aria-label': t('edit.tz') });
    ZONES.forEach((z) => {
      const on = z === cur;
      const dst = LA.dstChange(z, 200);
      g.append(h('button', { class: 'row row-btn radio-row', role: 'radio', 'aria-checked': on ? 'true' : 'false', 'data-k': 'tz-' + z, tabindex: on ? '0' : '-1',
        onclick: () => {
          if (args.target === 'draft' && U().draft) U().draft.tz = z; else { st.settings.tz = z; save(); }
          M.closeSheet();
        }, onkeydown: (e) => UI.radioKeys(e, g) },
      h('span', { class: 'radio-dot', 'aria-hidden': 'true' }),
      h('span', { class: 'grow' }, h('span', { class: 't1' }, fmt.zone(z)), h('span', { class: 't2' }, z + ' · ' + fmt.utcOffset(z) + (dst ? ' · ' + t('tz.hasDst') : '')))));
    });
    return UI.sheetWrap(t('tz.title'), [h('p', null, t(args.target === 'draft' ? 'tz.alarmHelp' : 'tz.defaultHelp')), g, h('p', { class: 'small' }, t('tz.rule'))], null, { name: 'tz' });
  };
  SH.lang = function () {
    const st = S();
    const g = h('div', { class: 'list glass', role: 'radiogroup', 'aria-label': t('set.lang') });
    ['ko', 'en'].forEach((l) => {
      const on = st.settings.lang === l;
      g.append(h('button', { class: 'row row-btn radio-row', role: 'radio', 'aria-checked': on ? 'true' : 'false', 'data-k': 'lang-' + l, tabindex: on ? '0' : '-1', lang: l,
        onclick: () => { LA.setLang(l); M.closeSheet(); }, onkeydown: (e) => UI.radioKeys(e, g) },
      h('span', { class: 'radio-dot', 'aria-hidden': 'true' }), h('span', { class: 'grow' }, h('span', { class: 't1' }, t('lang.native.' + l)))));
    });
    return UI.sheetWrap(t('set.lang'), [g, h('p', { class: 'small' }, t('lang.note'))], null, { name: 'lang' });
  };
  /* 지역 형식: 언어와 따로(날짜 순서·구분자·지역 기본 주 시작). 언어를 바꾸지 않는다 */
  const REGIONS = ['auto', 'ko-KR', 'en-US', 'en-GB', 'de-DE'];
  SH.region = function () {
    const st = S();
    const g = h('div', { class: 'list glass', role: 'radiogroup', 'aria-label': t('set.region') });
    REGIONS.forEach((r) => {
      const on = st.settings.region === r;
      const ex = fmt.sampleFor(r);
      g.append(h('button', { class: 'row row-btn radio-row', role: 'radio', 'aria-checked': on ? 'true' : 'false', 'data-k': 'rg-' + r, tabindex: on ? '0' : '-1',
        onclick: () => { st.settings.region = r; save(); M.closeSheet(); }, onkeydown: (e) => UI.radioKeys(e, g) },
      h('span', { class: 'radio-dot', 'aria-hidden': 'true' }), h('span', { class: 'grow' }, h('span', { class: 't1' }, t('region.' + r)), h('span', { class: 't2' }, ex))));
    });
    return UI.sheetWrap(t('set.region'), [h('p', null, t('region.help')), g], null, { name: 'region' });
  };
  SH.week = function () {
    const st = S();
    const g = h('div', { class: 'list glass', role: 'radiogroup', 'aria-label': t('set.week') });
    [['auto', t('week.auto', { day: fmt.dowFull(fmt.regionFirstDay()) })], [0, fmt.dowFull(0)], [1, fmt.dowFull(1)], [6, fmt.dowFull(6)]].forEach(([v, lbl]) => {
      const on = String(st.settings.weekStart) === String(v);
      g.append(h('button', { class: 'row row-btn radio-row', role: 'radio', 'aria-checked': on ? 'true' : 'false', 'data-k': 'wk-' + v, tabindex: on ? '0' : '-1',
        onclick: () => { st.settings.weekStart = v; save(); M.closeSheet(); }, onkeydown: (e) => UI.radioKeys(e, g) },
      h('span', { class: 'radio-dot', 'aria-hidden': 'true' }), h('span', { class: 'grow' }, h('span', { class: 't1' }, lbl))));
    });
    return UI.sheetWrap(t('set.week'), [g, h('p', { class: 'small' }, t('week.help'))], null, { name: 'week' });
  };
  SH.name = function (args) {
    const a = LA.alarm(args.id);
    let v = LA.loc(a.name);
    return UI.sheetWrap(t('name.title'), [h('label', { class: 'lbl', for: 'nm-in' }, t('edit.name')),
      h('input', { class: 'field', id: 'nm-in', 'data-k': 'nm-in', maxlength: '40', value: v, placeholder: t('edit.namePh'), autocomplete: 'off', oninput: (e) => { v = e.target.value; } }),
      h('p', { class: 'small', style: { 'margin-top': '10px' } }, t('name.note'))],
    [btn('btn-primary btn-lg', 'nm-save', t('common.save'), () => { if (LA.loc(a.name) !== v) { a.name = v; if (LA.canEditDef(a)) a.revision += 1; M.markSync(a); } save(); M.closeSheet(); })]);
  };

  /* ---------- 역할·소유권·나가기·초대 링크 ---------- */
  /* 소유권(2026-10-22 결정 D1): 넘기기는 고른 멤버에게 즉시(요청·수락·대기 없음), 나가면 자동 승계, 받은 사람도 바로 다시 넘길 수 있다 */
  SH.role = function (args) {
    const g = LA.group(args.gid), m = g && g.members.find((x) => x.id === args.mid);
    if (!m) return null;
    const pick = args.pick || m.role;
    const giving = pick === 'owner' && m.role !== 'owner';
    const list = h('div', { class: 'list glass', role: 'radiogroup', 'aria-label': t('role.title', { name: LA.loc(m.name) }) });
    ['owner', 'admin', 'member'].forEach((r) => {
      const on = pick === r;
      list.append(h('button', { class: 'row row-btn radio-row', role: 'radio', 'aria-checked': on ? 'true' : 'false', 'data-k': 'rl-' + r, tabindex: on ? '0' : '-1',
        onclick: () => { args.pick = r; rerender(); }, onkeydown: (e) => UI.radioKeys(e, list) },
      h('span', { class: 'radio-dot', 'aria-hidden': 'true' }), h('span', { class: 'grow' }, h('span', { class: 't1' }, t('role.' + r)), h('span', { class: 't2' }, t('role.desc.' + r)))));
    });
    return UI.sheetWrap(t('role.title', { name: LA.loc(m.name) }), [list,
      giving ? h('div', { class: 'note glass', style: { 'margin-top': '12px' } }, icon('crown', 20), h('span', null, h('b', null, t('own.giveNowB')), t('own.giveNow', { name: LA.loc(m.name) }))) : null,
      h('p', { class: 'small', style: { 'margin-top': '12px' } }, t('mem.calloutShort'))],
    [btn('btn-primary btn-lg', 'rl-apply', giving ? t('own.give') : t('common.apply'), () => {
      if (pick === m.role) { M.closeSheet(); return; }
      if (!M.requireOnline()) return; // 시트와 고른 역할은 그대로 둔다
      if (pick === 'owner') { M.transferOwnership(g.id, m.id); return; }
      m.role = pick; save(); M.closeSheet(); M.toast(t('role.changed', { name: LA.loc(m.name), role: t('role.' + pick) }));
    }), btn('btn-text', 'rl-cancel', t('common.cancel'), () => M.closeSheet())], { name: 'role' });
  };
  /* 소유자 나가기: 자동 승계 대상에게 넘기고 나가기(기본) · 다른 멤버에게 넘기고 나가기 · 보관하고 나가기 */
  SH.leaveOwner = function (args) {
    const g = LA.group(args.id);
    if (!g) return null;
    const auto = LA.autoSuccessor(g);
    const cands = LA.ownerCandidates(g);
    const body = auto ? t('own.leaveAuto', { name: LA.loc(auto.name) }) : cands.length ? t('own.leaveNoAuto') : t('own.leaveNone');
    return UI.sheetWrap(t('own.leaveTitle'), [h('p', null, body),
      h('div', { class: 'list glass' },
        auto ? UI.rowBtn('logout', t('own.leaveAutoRow', { name: LA.loc(auto.name) }), t('own.leaveAutoSub', { name: LA.loc(auto.name) }), () => M.dialog('leave', { id: g.id, to: auto.id }), 'lo-auto') : null,
        cands.length ? UI.rowBtn('crown', t('own.transferLeave'), t('own.transferLeaveSub'), () => M.sheet('transfer', { id: g.id, purpose: 'leave' }), 'lo-transfer') : null,
        UI.rowBtn('archive', t('own.archiveLeave'), t('own.archiveLeaveSub'), () => M.dialog('archive', { id: g.id }), 'lo-archive')),
      h('p', { class: 'small', style: { 'margin-top': '12px' } }, t('own.autoRule'))],
    [btn('btn-text', 'lo-cancel', t('common.cancel'), () => M.closeSheet())], { name: 'leaveOwner' });
  };
  /* 새 소유자 고르기. purpose: give(바로 넘기기) · leave(넘기고 나가기 → 확인 대화상자) · delete(계정 삭제 때 넘길 사람, 고르지 않으면 자동) */
  SH.transfer = function (args) {
    const g = LA.group(args.id);
    if (!g) return null;
    const purpose = args.purpose || 'give';
    const cands = LA.ownerCandidates(g);
    const showAuto = purpose !== 'give'; // 승계 미리보기(서버 succession-preview, Owner·시간당 20회)는 나가기·삭제 흐름에서만 부른다
    const auto = showAuto ? LA.autoSuccessor(g) : null;
    const chosen = purpose === 'delete' && U().delSucc ? U().delSucc[g.id] : null;
    const pick = args.pick || (cands.some((m) => m.id === chosen) ? chosen : null) || (auto && auto.id) || (cands[0] && cands[0].id);
    const list = h('div', { class: 'list glass', role: 'radiogroup', 'aria-label': t('own.pickLabel') });
    cands.forEach((m) => {
      const on = pick === m.id;
      list.append(h('button', { class: 'row row-btn radio-row', role: 'radio', 'aria-checked': on ? 'true' : 'false', 'data-k': 'tr-' + m.id, tabindex: on ? '0' : '-1',
        onclick: () => { args.pick = m.id; rerender(); }, onkeydown: (e) => UI.radioKeys(e, list) },
      h('span', { class: 'radio-dot', 'aria-hidden': 'true' }), UI.orb(g.orb, 32, LA.loc(m.ini)),
      h('span', { class: 'grow' }, h('span', { class: 't1' }, LA.loc(m.name)), h('span', { class: 't2' }, t('role.' + m.role) + (showAuto && auto && auto.id === m.id ? ' · ' + t('own.autoTag') : '')))));
    });
    if (!cands.length) list.append(UI.listRow('info', t('own.noOne'), t('own.noOneSub')));
    const body = { give: 'own.transferBody', leave: 'own.transferBodyLeave', delete: 'own.transferBodyDelete' }[purpose];
    const go = () => {
      if (!pick) return;
      if (purpose === 'leave') { M.dialog('leave', { id: g.id, to: pick }); return; }
      if (purpose === 'delete') {
        U().delSucc = Object.assign({}, U().delSucc, { [g.id]: pick }); U().sheet = null; rerender();
        const m = g.members.find((x) => x.id === pick);
        M.toast(t('del.picked', { group: LA.loc(g.name), name: LA.loc(m.name) })); return;
      }
      M.transferOwnership(g.id, pick);
    };
    const acts = [btn('btn-primary btn-lg', 'tr-send', t(purpose === 'leave' ? 'own.next' : purpose === 'delete' ? 'own.pickThis' : 'own.give'), go, { disabled: !cands.length })];
    if (purpose === 'delete' && chosen) acts.push(btn('btn-glass btn-lg', 'tr-auto', t('own.keepAuto'), () => { const d = Object.assign({}, U().delSucc); delete d[g.id]; U().delSucc = d; M.closeSheet(); }));
    acts.push(btn('btn-text', 'tr-cancel', t('common.cancel'), () => M.closeSheet()));
    return UI.sheetWrap(t('own.transferTitle'), [h('p', null, t(body)), list, h('p', { class: 'small', style: { 'margin-top': '12px' } }, t('own.autoRule'))], acts, { name: 'transfer' });
  };
  SH.inviteLink = function (args) {
    const g = LA.group(args.id);
    if (!g) return null;
    const code = (g.id.replace(/[^a-z0-9]/gi, '').slice(-6) || 'abc123').toLowerCase();
    return UI.sheetWrap(args.fresh ? t('il.freshTitle', { name: LA.loc(g.name) }) : t('il.title'), [
      h('p', null, t('il.body')),
      h('div', { class: 'link-box glass' }, icon('link', 20), h('span', { class: 'num' }, 'larmu.app/invite#' + code + '…')),
      h('ul', { class: 'rules' }, h('li', null, t('il.r1')), h('li', null, t('il.r2')), h('li', null, t('il.r3')))],
    [btn('btn-primary btn-lg', 'il-share', t('il.share'), () => M.toast(t('il.shareToast'))),
      btn('btn-glass btn-lg', 'il-copy', t('il.copy'), () => M.toast(t('il.copied'))),
      btn('btn-text', 'il-revoke', t('il.revoke'), () => { if (!M.requireOnline()) return; M.closeSheet(); M.toast(t('il.revoked')); })], { name: 'inviteLink' });
  };
  /* 재인증(PRD 7.2: 내보내기·계정 삭제는 최근 재인증 필요) */
  SH.reauth = function (args) {
    const exp = args && args.purpose === 'export';
    return UI.sheetWrap(t('reauth.title'), [h('p', null, t(exp ? 'reauth.bodyExport' : 'reauth.body')),
      h('button', { class: 'acct', 'data-k': 'ra-acct', onclick: () => { U().sheet = null; if (exp) { M.runExport('app'); return; } M.requestDeletion('app'); } }, h('span', { class: 'avatar', 'aria-hidden': 'true' }, LA.loc({ ko: '지', en: 'J' })),
        h('span', null, h('span', { class: 'acct-n' }, LA.loc(LA.ME)), h('span', { class: 't2' }, 'ji•••@gmail.com')))],
    [btn('btn-text', 'ra-cancel', t('common.cancel'), () => M.closeSheet())], { name: 'reauth' });
  };

  /* ---------- 대화상자 ---------- */
  DL.logoutPending = function (args) {
    // 있는 것만 말한다: 초안이 없으면 ‘초안 버리기’ 버튼·문구를 쓰지 않는다
    const body = args.revokes && args.drafts ? 'logout.pendingBody' : args.revokes ? 'logout.pendingRevokes' : 'logout.pendingDrafts';
    return UI.dialogWrap(t('logout.pendingTitle'), h('p', null, t(body, args)),
      [btn('btn-text', 'logout-cancel', t('common.cancel'), () => M.closeDialog()),
        btn('btn-text danger-ink', 'logout-confirm', t(args.drafts ? 'logout.confirm' : 'set.logout'), () => M.finishLogout())]);
  };
  DL.deleteAlarm = function (args) {
    const a = LA.alarm(args.id);
    return UI.dialogWrap(t('da.title', { name: M.alarmName(a) }), h('p', null, t(a.kind === 'group' ? 'da.bodyGroup' : 'da.body')),
      [btn('btn-text', 'del-no', t('common.cancel'), () => M.closeDialog()),
        btn('btn-text danger-ink', 'del-yes', t('da.confirm'), () => { if (M.needsOnlineDelete(a) && !M.requireOnline('offline.groupDelete')) return; S().alarms = S().alarms.filter((x) => x.id !== a.id); save(); U().draft = null; U().route = { name: 'today' }; U().stack = []; U().dialog = null; M.toast(t('da.toast')); })], { icon: 'trash' });
  };
  DL.discard = function () {
    return UI.dialogWrap(t('dc.title'), h('p', null, t('dc.body')),
      [btn('btn-text', 'dc-keep', t('dc.keep'), () => M.closeDialog()),
        btn('btn-text danger-ink', 'dc-discard', t('dc.discard'), () => { U().dialog = null; U().draft = null; M.back(); })]);
  };
  DL.leave = function (args) {
    const g = LA.group(args.id);
    if (!g) return null;
    // to = 확인 화면에 보인 사람. 자동 대상도 지정으로 보낸다(서버 미리보기는 24시간 유지라 실시간 규칙과 다를 수 있음) — 무효면 422 → 다시 고르기
    const to = args.to ? g.members.find((m) => m.id === args.to) : null;
    return UI.dialogWrap(t('lg.title', { name: LA.loc(g.name) }), [h('p', null, t('lg.body')), to ? h('p', { 'data-k': 'lg-to' }, t('lg.toOwner', { name: LA.loc(to.name) })) : null],
      [btn('btn-text', 'lg-no', t('common.cancel'), () => M.closeDialog()), btn('btn-text danger-ink', 'lg-yes', t('lg.confirm'), () => M.leaveGroup(g.id, false, args.to || null))], { icon: 'logout' });
  };
  DL.archive = function (args) {
    const g = LA.group(args.id);
    if (!g) return null;
    return UI.dialogWrap(t('ar.title', { name: LA.loc(g.name) }), h('p', null, t('ar.body')),
      [btn('btn-text', 'ar-no', t('common.cancel'), () => M.closeDialog()), btn('btn-text danger-ink', 'ar-yes', t('ar.confirm'), () => M.leaveGroup(g.id, true))], { icon: 'archive' });
  };
  DL.deleteLocal = function () {
    return UI.dialogWrap(t('dl.title'), h('p', null, t('dl.body')),
      [btn('btn-text', 'dl-no', t('common.cancel'), () => M.closeDialog()), btn('btn-text danger-ink', 'dl-yes', t('dl.confirm'), () => {
        const st = S(); st.alarms = st.alarms.filter((a) => a.owner !== 'local'); st.history = st.history.filter((e) => e.store !== 'local'); save(); M.closeDialog(); M.toast(t('dl.toast'));
      })], { icon: 'trash' });
  };
  DL.limit = function (args) {
    const dev = args.kind === 'devices';
    return UI.dialogWrap(dev ? t('lim.devTitle', { n: LA.plan().alarmDevices }) : t('lim.grpTitle'), [h('p', null, t(dev ? 'lim.devBody' : 'lim.grpBody')), h('p', { class: 'code-chip' }, '422 ' + (dev ? 'DEVICE_LIMIT_EXCEEDED' : 'GROUP_LIMIT_EXCEEDED'))],
      [btn('btn-text', 'lim-ok', t('common.ok'), () => M.closeDialog())], { icon: 'alert' });
  };
  /* Android 13+ 알림 권한 시스템 대화상자 모사(시스템 UI라 유리 대신 단색) */
  DL.notif = function () {
    const done = (ok) => { S().readiness.notif = ok ? 'ok' : 'off'; save(); M.closeDialog(); M.toast(ok ? t('notif.okToast') : t('notif.noToast')); };
    return UI.dialogWrap(t('notif.title'), h('p', null, t('notif.body')),
      [h('button', { class: 'sys-btn', 'data-k': 'np-yes', onclick: () => done(true) }, t('notif.allow')), h('button', { class: 'sys-btn', 'data-k': 'np-no', onclick: () => done(false) }, t('notif.deny'))], { system: true, icon: 'bell' });
  };
})();
