/* 알람 앱 최종 시안 — 함께: 그룹 목록·그룹 상세(공개 멤버만, 업데이트 시각도 공개 멤버 변화만)·멤버와 역할·그룹 만들기·초대.
   소유권(2026-10-22 결정 D1): 소유자가 나가면 자동 승계(LA.autoSuccessor), 직접 넘기기는 즉시, 넘겨받은 사람에게 배너 + 다시 넘기기.
   나가기·넘기기·보관 시트/대화상자는 js/sheets.js. 표시 이름은 계정 하나(D3) — 그룹 만들기·초대 수락 칸은 계정 표시 이름을 고친다. */
(function () {
  'use strict';
  const { h, icon, t, fmt, ui: UI } = LA;
  const M = LA.mobile;
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();

  const ROLE_ORDER = { owner: 0, admin: 1, member: 2 };
  function nextOfGroup(g) {
    let best = null;
    S().alarms.filter((a) => a.groupId === g.id && a.enabled).forEach((a) => { const o = LA.nextOcc(a); if (o && (!best || o.ms < best.o.ms)) best = { a, o }; });
    return best;
  }

  LA.SCREENS.together = function () {
    const st = S();
    const root = h('div', { class: 'scr tabbed' });
    root.append(UI.appHead(st.loggedIn ? t('tg.kicker', { n: st.groups.length }) : t('tg.kickerOut'), t('tg.title'), M.headActs()));
    if (!st.loggedIn) {
      root.append(h('section', { class: 'empty' },
        h('div', { class: 'orb-pair' }, UI.orb(['#FFE3CF', '#F09A8C', '#5A3F8C'], 72), UI.orb(['#E2E8FF', '#8FA2F5', '#3A2F86'], 72)),
        h('h2', null, t('tg.outTitle')),
        h('p', null, t('tg.outBody')),
        h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'tg-login', onclick: () => M.sheet('age', { then: 'together' }) }, t('common.startAccount')),
        h('button', { class: 'btn btn-text', style: { 'margin-top': '8px' }, 'data-k': 'tg-link', onclick: () => M.go('invite', { id: 'inv-camp' }) }, icon('link', 20), t('tg.openLink'))));
      return root;
    }
    st.invites.forEach((inv) => root.append(h('section', { class: 'section sm' },
      h('div', { class: 'invite-card glass' }, UI.orb(inv.group.orb, 52, '', inv.group.id),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, t('tg.inviteFrom', { name: LA.loc(inv.inviter), group: LA.loc(inv.group.name) })),
          h('div', { class: 't2' }, t('tg.inviteMeta', { n: inv.group.memberCount, d: inv.expiresDays }))),
        h('button', { class: 'btn btn-primary btn-sm', 'data-k': 'inv-' + inv.id, onclick: () => M.go('invite', { id: inv.id }) }, t('common.view'))))));
    const sec = h('section', { class: 'section', 'aria-label': t('tg.myGroups') });
    st.groups.forEach((g) => {
      const nx = nextOfGroup(g);
      const mine = st.alarms.filter((a) => a.groupId === g.id);
      const on = mine.filter((a) => a.participating).length;
      const card = h('button', { class: 'gcard glass', 'data-k': 'grp-' + g.id, onclick: () => M.go('group', { id: g.id }),
        'aria-label': t('tg.cardA11y', { name: LA.loc(g.name), n: g.members.length, on, all: mine.length }) + (nx ? ', ' + t('tg.cardNext', { day: fmt.date(nx.o.ms), time: fmt.msTime(nx.o.ms) }) : '') },
      h('span', { class: 'top' }, UI.orb(g.orb, 56, '', g.id),
        h('span', { class: 'gtxt' }, h('span', { class: 'nm' }, LA.loc(g.name)), h('span', { class: 'sub' }, t('tg.membersRole', { n: g.members.length, role: t('role.' + g.role) }))),
        nx ? h('span', { class: 'nx' }, UI.bigTime(...hmOf(nx.o.ms)), h('span', { class: 'd' }, fmt.shortDate(nx.o.ms) + ' · ' + M.alarmName(nx.a))) : null),
      h('span', { class: 'bot' }, UI.badge(t('tg.joinN', { on, all: mine.length }), on ? 'ok' : 'off'), UI.badge(t(g.shareResponse ? 'tg.sharing' : 'tg.notSharing'), g.shareResponse ? 'group' : 'off'),
        g.archived ? UI.badge(t('grp.archived'), 'warn') : null));
      sec.append(card);
    });
    if (!st.groups.length) sec.append(h('p', { class: 'muted center' }, t('tg.none')));
    root.append(sec);
    root.append(h('div', { class: 'section two-btn' },
      h('button', { class: 'btn btn-glass', 'data-k': 'tg-new', onclick: () => M.go('group-new') }, icon('plus', 20), t('tg.newGroup')),
      h('button', { class: 'btn btn-glass', 'data-k': 'tg-link2', onclick: () => M.go('invite', { id: 'inv-camp' }) }, icon('link', 20), t('tg.inviteLink'))));
    return root;
  };
  function hmOf(ms) { const z = LA.zoned(LA.TZ, ms); return [z.h, z.mi]; }

  /* 응답 한 줄. 그룹 명령을 보낸 사람은 그 사람이 응답을 공개했을 때만 이름을 보인다(비공개면 ‘다른 멤버’) */
  function respLabel(g, r) {
    if (!r || r.kind === 'none') return [t('resp.none'), ''];
    if (r.kind === 'dismiss') return [t('resp.dismiss'), fmt.msTime(r.at) + ' · ' + t('resp.self')];
    if (r.kind === 'snooze') return [t('resp.snooze', { n: r.n }), fmt.msTime(r.at) + ' · ' + t('resp.self')];
    if (r.kind === 'ringing') return [t('resp.ringing'), t('resp.since', { time: fmt.msTime(r.at) })];
    if (r.kind === 'applied') {
      const by = r.by === 'me' ? null : g.members.find((m) => m.id === r.by);
      const who = r.by === 'me' ? t('resp.byMe') : by && by.share ? t('resp.byName', { name: LA.loc(by.name) }) : t('resp.byHidden');
      return [t('resp.applied'), who + ' · ' + fmt.msTime(r.at)];
    }
    return ['', ''];
  }
  M.respLabel = respLabel;

  LA.SCREENS.group = function () {
    const st = S(), g = LA.group(U().route.id);
    if (!g) return LA.SCREENS.together();
    const admin = g.role === 'owner' || g.role === 'admin';
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(LA.loc(g.name), UI.backBtn('gd-back'), admin ? UI.iconBtn('link', t('grp.inviteLink'), () => { if (M.requireOnline()) M.sheet('inviteLink', { id: g.id }); }, 'gd-link') : null));
    root.append(h('section', { class: 'ghero' }, UI.orb(g.orb, 92, '', g.id), h('h2', null, LA.loc(g.name)), h('p', null, t('tg.membersRole', { n: g.members.length, role: t('role.' + g.role) }))));
    if (g.ownerNotice && g.role === 'owner') { // 자동 승계로 넘겨받음: 알림 + 바로 다른 멤버에게 넘기기
      const n = g.ownerNotice;
      root.append(h('section', { class: 'card glass data-card owner-card section sm', role: 'status', 'data-k': 'gd-owner-new' },
        h('div', { class: 'dc-h' }, icon('crown', 22), h('h3', null, t('own.newB'))),
        h('p', { class: 'desc' }, n.from ? t('own.newBody', { name: LA.loc(n.from) }) : t('own.newBodyAnon')),
        h('div', { class: 'stack-acts', style: { 'margin-top': '12px' } },
          h('button', { class: 'btn btn-glass', 'data-k': 'gd-owner-give', onclick: () => M.sheet('transfer', { id: g.id }) }, t('own.handOn')),
          h('button', { class: 'btn btn-text', 'data-k': 'gd-owner-ok', onclick: () => { g.ownerNotice = null; save(); rerender(); } }, t('common.ok')))));
    }
    const occ = st.groupOcc[g.id];
    if (occ) {
      const a = LA.alarm(occ.alarmId);
      const upd = LA.publicUpdated(g, occ);
      const card = h('div', { class: 'card glass' });
      card.append(h('div', { class: 'occ-h' }, h('h3', null, (a ? M.alarmName(a) : t('alarm.default')) + ' · ' + t('grp.occOf', { day: fmt.date(occ.occMs), time: fmt.msTime(occ.occMs) })),
        h('span', { class: 'muted small', 'data-k': 'gd-updated' }, upd ? t('grp.updated', { time: fmt.msTime(upd) }) : t('grp.noPublic'))));
      const others = g.members.filter((m) => m.id !== 'me');
      const shown = others.filter((m) => m.share);
      const me = g.members.find((m) => m.id === 'me');
      const rows = (g.shareResponse && me ? [me] : []).concat(shown);
      rows.forEach((m) => {
        const [t1, t2] = respLabel(g, occ.responses[m.id]);
        card.append(h('div', { class: 'resp' }, UI.orb(g.orb, 36, LA.loc(m.ini)), h('div', { class: 'grow' }, h('div', { class: 't1' }, LA.loc(m.name) + (m.id === 'me' ? ' ' + t('common.meTag') : '')), h('div', { class: 't2' }, t('role.' + m.role))),
          h('div', { class: 'st' }, t1, t2 ? h('small', null, t2) : null)));
      });
      if (!g.shareResponse && me) { // 내 응답은 나에게만 보인다(그룹에는 비공개)
        const [t1, t2] = respLabel(g, occ.responses.me);
        card.append(h('div', { class: 'resp mine-private' }, UI.orb(g.orb, 36, LA.loc(me.ini)), h('div', { class: 'grow' }, h('div', { class: 't1' }, LA.loc(me.name) + ' ' + t('common.meTag')), h('div', { class: 't2' }, h('span', { class: 'inline-ic' }, icon('lock', 14)), t('grp.onlyMe'))),
          h('div', { class: 'st' }, t1, t2 ? h('small', null, t2) : null)));
      }
      const hidden = others.length - shown.length;
      if (hidden > 0) card.append(h('div', { class: 'resp private' }, h('span', { class: 'lockcircle', 'aria-hidden': 'true' }, icon('lock', 18)),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, t('grp.hidden', { n: hidden })), h('div', { class: 't2' }, t('grp.hiddenSub')))));
      card.append(h('p', { class: 'muted small occ-foot' }, t('grp.notProof')));
      root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('grp.now')), h('span', { class: 'muted' }, t('grp.publicOnly'))), card));
    }
    const al = st.alarms.filter((a) => a.groupId === g.id);
    const list = h('div', { class: 'list glass' });
    al.forEach((a) => list.append(h('div', { class: 'row' },
      h('button', { class: 'row-btn grow', 'data-k': 'ga-' + a.id, onclick: () => M.go('edit', { id: a.id }), 'aria-label': t('grp.alarmA11y', { time: fmt.spoken(a.hour, a.minute), name: M.alarmName(a) }) },
        h('span', { class: 't1' }, UI.bigTime(a.hour, a.minute, { class: 'tm thin tm-row', 'data-vt-time': a.id }), M.alarmName(a)),
        h('span', { class: 't2' }, fmt.days(a.days) + ' · ' + t('grp.scopes', { d: M.scopeLabel(a.dismissScope), s: M.scopeLabel(a.snoozeScope) }))),
      UI.sw(a.participating, M.alarmName(a) + ' ' + t('sw.join'), (v) => M.toggleAlarm(a.id, v), { k: 'gsw-' + a.id, disabled: g.archived }))));
    if (!al.length) list.append(h('div', { class: 'row' }, h('div', { class: 'grow t2' }, t('grp.noAlarms'))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('grp.alarms')), h('span', { class: 'muted' }, t('grp.joinDefault'))), list));
    const counts = { owner: 0, admin: 0, member: 0 };
    g.members.forEach((m) => { counts[m.role]++; });
    root.append(h('section', { class: 'section' }, h('div', { class: 'list glass' },
      UI.rowBtn('users', t('mem.title'), t('mem.counts', { o: counts.owner, a: counts.admin, m: counts.member }), () => M.go('members', { id: g.id }), 'gd-members'))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('div', { class: 'opt' },
      h('div', { class: 'grow' }, h('div', { class: 't1' }, t('share.toggle')), h('div', { class: 't2' }, t('share.toggleSub'))),
      UI.sw(g.shareResponse, t('share.toggle'), (v) => M.setShare(g, v), { k: 'gd-share' })))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('h3', null, t('rules.title')),
      h('ul', { class: 'rules' }, ['1', '2', '3', '4'].map((k) => h('li', null, t('rules.' + k)))))));
    root.append(h('div', { class: 'section center' }, h('button', { class: 'btn btn-danger', 'data-k': 'gd-leave', onclick: () => (g.role === 'owner' ? M.sheet('leaveOwner', { id: g.id }) : M.dialog('leave', { id: g.id })) }, icon('logout', 20), t('grp.leave'))));
    return root;
  };

  /* 멤버와 역할(Notion 공유 UI 차용 → 유리 목록). 역할 = 일정 관리 권한, 원격 제어 동의와 별개 */
  LA.SCREENS.members = function () {
    const g = LA.group(U().route.id);
    if (!g) return LA.SCREENS.together();
    const owner = g.role === 'owner';
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(t('mem.title'), UI.backBtn('mem-back'), (g.role !== 'member') ? UI.iconBtn('link', t('grp.inviteLink'), () => { if (M.requireOnline()) M.sheet('inviteLink', { id: g.id }); }, 'mem-link') : null));
    root.append(h('div', { class: 'note glass' }, icon('shield', 20), h('span', null, h('b', null, t('mem.calloutB')), t('mem.callout'))));
    const list = h('div', { class: 'list glass section' });
    g.members.slice().sort((x, y) => (x.id === 'me' ? -1 : y.id === 'me' ? 1 : ROLE_ORDER[x.role] - ROLE_ORDER[y.role])).forEach((m) => {
      const end = owner && m.id !== 'me'
        ? h('button', { class: 'btn btn-glass btn-sm role-btn', 'data-k': 'role-' + m.id, 'aria-haspopup': 'dialog', 'aria-label': t('mem.changeRole', { name: LA.loc(m.name), role: t('role.' + m.role) }), onclick: () => M.sheet('role', { gid: g.id, mid: m.id }) },
          t('role.' + m.role), icon('chevDown', 18))
        : h('span', { class: 'role-tag' }, t('role.' + m.role));
      list.append(h('div', { class: 'row' }, UI.orb(g.orb, 40, LA.loc(m.ini)),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, LA.loc(m.name) + (m.id === 'me' ? ' ' + t('common.meTag') : '')), h('div', { class: 't2' }, t('role.desc.' + m.role)),
          null),
        end));
    });
    root.append(list);
    root.append(h('p', { class: 'muted small foot-note' }, owner ? t('mem.ownerNote') : t('mem.memberNote')));
    return root;
  };

  /* 그룹 만들기: 이름·구슬 색(서버에 0~5 저장, D2)·내 표시 이름(계정 하나, D3). 만든 사람은 Owner, 응답 공개·참여·원격 동의는 모두 꺼진 채 시작 */
  const ORBS = [['#FFE3CF', '#F09A8C', '#5A3F8C'], ['#E2E8FF', '#8FA2F5', '#3A2F86'], ['#DDF7EA', '#7CC9B0', '#2C5C7A'], ['#FFF0C4', '#F2A65A', '#7A3E58'], ['#FBE0F0', '#D98BC0', '#4D2E6B'], ['#E6F1FF', '#7FB0E8', '#24456E']];
  LA.SCREENS['group-new'] = function () {
    const ui = U(), st = S();
    const f = ui.newGroup || (ui.newGroup = { name: '', orb: 0, display: LA.loc(st.user && st.user.name) });
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(t('gn.title'), UI.iconBtn('close', t('a11y.close'), () => { ui.newGroup = null; M.back(); }, 'gn-close')));
    root.append(h('section', { class: 'ghero' }, UI.orb(ORBS[f.orb], 92, '', 'new-group'), h('h2', { class: 'gn-preview' }, f.name.trim() || t('gn.title'))));
    root.append(h('section', { class: 'section' }, h('label', { class: 'lbl', for: 'gn-name' }, t('gn.name')),
      h('input', { class: 'field', id: 'gn-name', 'data-k': 'gn-name', maxlength: '30', value: f.name, placeholder: t('gn.namePh'), autocomplete: 'off',
        oninput: (e) => { f.name = e.target.value; const p = document.querySelector('.gn-preview'); if (p) p.textContent = f.name.trim() || t('gn.title'); const b = document.querySelector('[data-k="gn-create"]'); if (b) b.disabled = !f.name.trim(); } })));
    const pick = h('div', { class: 'orb-pick', role: 'radiogroup', 'aria-label': t('gn.color') });
    ORBS.forEach((o, i) => pick.append(h('button', { class: 'orb-opt', role: 'radio', 'aria-checked': f.orb === i ? 'true' : 'false', 'aria-label': t('gn.colorN', { n: i + 1 }), tabindex: f.orb === i ? '0' : '-1', 'data-k': 'gn-orb-' + i,
      onclick: () => { f.orb = i; rerender(); }, onkeydown: (e) => UI.radioKeys(e, pick) }, UI.orb(o, 40))));
    root.append(h('section', { class: 'section' }, h('span', { class: 'lbl' }, t('gn.color')), pick));
    root.append(h('section', { class: 'section' }, h('label', { class: 'lbl', for: 'gn-disp' }, t('gn.display')),
      h('input', { class: 'field', id: 'gn-disp', 'data-k': 'gn-disp', maxlength: '20', value: f.display, autocomplete: 'off', 'aria-describedby': 'gn-disp-hint', oninput: (e) => { f.display = e.target.value; } }),
      h('p', { class: 'muted small hint', id: 'gn-disp-hint' }, t('gn.displayHint'))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('h3', null, t('gn.startsWith')),
      h('ul', { class: 'rules' }, ['1', '2', '3', '4'].map((k) => h('li', null, t('gn.rule' + k)))))));
    root.append(h('div', { class: 'section' }, h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'gn-create', disabled: !f.name.trim(), onclick: () => {
      if (!f.name.trim()) return;
      if (!M.requireOnline()) return; // 이름·색·표시 이름은 그대로 남는다
      if (st.groups.length >= 10) { M.dialog('limit', { kind: 'groups' }); return; }
      const id = LA.uid('g');
      const disp = (f.display || '').trim() || LA.loc(st.user.name);
      M.setAccountName(disp); // 그룹별 이름이 아니라 계정 표시 이름(모든 그룹에 반영)
      st.groups.push({ id, name: f.name.trim(), orb: ORBS[f.orb], role: 'owner', shareResponse: false,
        members: [{ id: 'me', name: st.user.name, ini: st.user.initial, role: 'owner', share: false, joinedAt: LA.nowMs() }] });
      save();
      ui.newGroup = null;
      ui.stack = [{ name: 'together' }];
      ui.route = { name: 'group', id };
      ui.sheet = { name: 'inviteLink', args: { id, fresh: true }, key: 'inviteLink:' + Date.now() };
      rerender();
    } }, t('gn.create'))));
    return root;
  };

  /* ---------- 초대 ---------- */
  LA.SCREENS.invite = function () {
    const st = S(), ui = U();
    const inv = st.invites.find((x) => x.id === ui.route.id) || JSON.parse(JSON.stringify(LA.CAMP_INVITE));
    const root = h('div', { class: 'scr' });
    if (ui.inviteStep === 'choose') {
      const g = LA.group(inv.group.id);
      root.append(UI.subbar(t('inv.chooseTitle'), null));
      root.append(h('section', { class: 'ghero' }, UI.orb(inv.group.orb, 72, '', inv.group.id), h('h2', null, t('inv.joined', { name: LA.loc(inv.group.name) })), h('p', null, t('inv.joinedSub'))));
      const list = h('div', { class: 'list glass section' });
      st.alarms.filter((a) => a.groupId === inv.group.id).forEach((a) => list.append(h('div', { class: 'row' },
        h('div', { class: 'grow' }, h('div', { class: 't1' }, UI.bigTime(a.hour, a.minute, { class: 'tm thin tm-row' }), M.alarmName(a)),
          h('div', { class: 't2' }, fmt.days(a.days) + ' · ' + t(a.participating ? 'inv.willRing' : 'inv.wontRing'))),
        UI.sw(a.participating, M.alarmName(a) + ' ' + t('sw.join'), (v) => { a.participating = v; M.markSync(a); save(); rerender(); }, { k: 'jc-' + a.id }))));
      root.append(list, h('div', { class: 'section' }, h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'jc-done', onclick: () => { ui.stack = [{ name: 'together' }]; ui.route = { name: 'group', id: g ? g.id : inv.group.id }; rerender(); } }, t('common.done'))));
      return root;
    }
    root.append(UI.subbar(t('inv.title'), UI.iconBtn('close', t('a11y.close'), () => M.back(), 'iv-close')));
    root.append(h('section', { class: 'ghero' }, UI.orb(inv.group.orb, 104, '', inv.group.id), h('h2', null, LA.loc(inv.group.name)),
      h('p', null, t('inv.meta', { name: LA.loc(inv.inviter), n: inv.group.memberCount, d: inv.expiresDays }))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('h3', null, t('inv.shared')),
      h('ul', { class: 'rules' }, ['1', '2', '3', '4'].map((k) => h('li', null, t('inv.shared' + k)))))));
    root.append(h('section', { class: 'section' }, h('label', { class: 'lbl', for: 'iv-name' }, t('inv.display')),
      h('input', { class: 'field', id: 'iv-name', 'data-k': 'iv-name', maxlength: '20', value: ui.inviteName != null ? ui.inviteName : (st.user ? LA.loc(st.user.name) : ''), placeholder: t('inv.displayPh'), autocomplete: 'off', 'aria-describedby': 'iv-name-hint', oninput: (e) => { ui.inviteName = e.target.value; } }),
      h('p', { class: 'muted small hint', id: 'iv-name-hint' }, t('gn.displayHint'))));
    const list = h('div', { class: 'list glass' });
    inv.alarms.forEach((a) => list.append(h('div', { class: 'row' }, h('div', { class: 'grow' },
      h('div', { class: 't1' }, UI.bigTime(a.hour, a.minute, { class: 'tm thin tm-row' }), LA.loc(a.name)),
      h('div', { class: 't2' }, fmt.days(a.days))), UI.badge(t('inv.startsOff'), 'off'))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('inv.alarmsN', { n: inv.alarms.length })), h('span', { class: 'muted' }, t('inv.noRingYet'))), list));
    root.append(h('div', { class: 'section stack-acts' },
      h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'iv-join', onclick: () => M.joinInvite(inv) }, st.loggedIn ? t('inv.join') : t('inv.loginJoin')),
      h('button', { class: 'btn btn-text', 'data-k': 'iv-decline', onclick: () => { if (!M.requireOnline()) return; st.invites = st.invites.filter((x) => x.id !== inv.id); save(); M.back(); M.toast(t('inv.declined')); } }, t('inv.decline'))));
    return root;
  };
  M.joinInvite = function (inv) {
    const st = S(), ui = U();
    if (!st.loggedIn) { M.sheet('age', { then: 'join', inviteId: inv.id }); return; }
    if (!M.requireOnline()) return;
    const name = (ui.inviteName != null ? ui.inviteName : LA.loc(st.user.name)).trim();
    if (!name) { M.toast(t('inv.needName')); const f = document.getElementById('iv-name'); if (f) f.focus(); return; }
    if (!LA.group(inv.group.id)) {
      if (st.groups.length >= 10) { M.dialog('limit', { kind: 'groups' }); return; }
      M.setAccountName(name); // 계정 표시 이름(모든 그룹 공통, D3)
      const ago = (d) => LA.nowMs() - d * 86400000;
      st.groups.push({ id: inv.group.id, name: inv.group.name, orb: inv.group.orb, role: 'member', shareResponse: false,
        members: [{ id: 'me', name: st.user.name, ini: st.user.initial, role: 'member', share: false, joinedAt: LA.nowMs() }, { id: 'c-1', name: inv.inviter, ini: { ko: '서', en: 'S' }, role: 'owner', share: true, joinedAt: ago(40) },
          { id: 'c-2', name: { ko: '유나', en: 'Yuna' }, ini: { ko: '유', en: 'Y' }, role: 'member', share: false, joinedAt: ago(30) }, { id: 'c-3', name: { ko: '현우', en: 'Hyunwoo' }, ini: { ko: '현', en: 'H' }, role: 'member', share: true, joinedAt: ago(20) },
          { id: 'c-4', name: 'Mina', ini: 'M', role: 'member', share: false, joinedAt: ago(10) }] });
      inv.alarms.forEach((x) => st.alarms.push(LA.newAlarm({ id: 'a-' + inv.group.id + '-' + x.id, name: x.name, hour: x.hour, minute: x.minute, days: x.days.slice(), kind: 'group', groupId: inv.group.id,
        participating: false, owner: 'group', revision: 1 })));
    }
    st.invites = st.invites.filter((x) => x.id !== inv.id);
    save();
    ui.inviteStep = 'choose';
    ui.route = { name: 'invite', id: inv.id };
    rerender();
  };
  /* 나가기. 소유자가 보관 없이 나가면 to(고른 사람) 또는 자동 승계 대상에게 넘어가고, 대상이 없으면 보관된다(서버가 같은 규칙으로 확정) */
  M.leaveGroup = function (gid, archive, toId) {
    const st = S(), ui = U();
    const g = LA.group(gid);
    if (!g || !M.requireOnline()) return;
    const owner = g.role === 'owner';
    const chosen = owner && toId ? g.members.find((m) => m.id === toId && m.id !== 'me' && !m.deleting) : null;
    if (owner && toId && !chosen) { // 고른 사람이 그사이 나갔거나 삭제 중: 서버 422 SUCCESSOR_NOT_AVAILABLE → 바로 다시 고르기
      ui.dialog = null; M.sheet('transfer', { id: gid, purpose: 'leave' }); M.toast(t('own.notAvailable')); return;
    }
    const to = owner && !archive ? chosen || LA.autoSuccessor(g) : null;
    st.alarms = st.alarms.filter((a) => a.groupId !== gid);
    st.groups = st.groups.filter((x) => x.id !== gid);
    delete st.groupOcc[gid];
    save();
    ui.sheet = null; ui.dialog = null; ui.stack = []; ui.route = { name: 'together' };
    rerender();
    const key = archive || (owner && !to) ? 'leave.archivedToast' : to ? 'leave.toastHanded' : 'leave.toast';
    M.toast(t(key, { name: LA.loc(g.name), to: to ? LA.loc(to.name) : '' }));
  };
  /* 표시 이름은 계정에 하나(그룹별 이름 없음, D3). 바꾸면 내가 속한 모든 그룹의 내 행에 반영(PATCH /account/profile) */
  M.setAccountName = function (name) {
    const st = S();
    const v = String(name || '').trim();
    if (!st.user || !v || v === LA.loc(st.user.name)) return false;
    st.user.name = v; st.user.initial = Array.from(v)[0];
    st.groups.forEach((g) => g.members.forEach((m) => { if (m.id === 'me') { m.name = v; m.ini = st.user.initial; } }));
    return true;
  };
  /* 응답 공개: 켜기는 설명 시트를 거치고 온라인 전용. 끄기는 철회처럼 이 기기에 바로 반영하고, 오프라인이면 철회 outbox로 연결 후 먼저 보낸다 */
  M.setShare = function (g, on) {
    if (on) { if (M.requireOnline()) M.sheet('share', { id: g.id }); return; }
    g.shareResponse = false; const me = g.members.find((m) => m.id === 'me'); if (me) me.share = false;
    if (!S().online) LA.model.queueShareOff(g);
    save(); M.toast(t(S().online ? 'share.offToast' : 'share.offQueued'));
  };
  /* 소유권 직접 넘기기: 고른 멤버에게 즉시(요청·수락·대기 없음). 나는 관리자, 받은 사람은 바로 다시 넘길 수 있다. guard = 온라인 가드(앱/웹 문구) */
  M.transferOwnership = function (gid, mid, guard) {
    const g = LA.group(gid);
    const to = g && g.members.find((x) => x.id === mid && x.id !== 'me' && !x.deleting);
    if (!g || g.role !== 'owner' || !to || !(guard || M.requireOnline)()) return false;
    const me = g.members.find((x) => x.id === 'me');
    g.members.forEach((x) => { if (x.role === 'owner') x.role = 'admin'; });
    to.role = 'owner'; if (me) me.role = 'admin'; g.role = 'admin'; g.ownerNotice = null;
    save();
    U().sheet = null; U().dialog = null; U().webDialog = null;
    rerender();
    M.toast(t('own.transferred', { name: LA.loc(to.name) }));
    return true;
  };
  /* 시연: 다른 소유자가 그룹을 나감 → 서버가 자동 승계를 확정(여기서는 같은 규칙). 내가 받으면 알림 + 그룹 배너 */
  M.simOwnerLeft = function (gid) {
    const g = LA.group(gid);
    const prev = g && g.members.find((x) => x.role === 'owner' && x.id !== 'me');
    if (!prev) return null;
    const to = LA.autoSuccessor(g, prev.id);
    g.members = g.members.filter((x) => x.id !== prev.id);
    if (!to) { g.archived = true; save(); return null; }
    to.role = 'owner';
    if (to.id === 'me') {
      g.role = 'owner';
      g.ownerNotice = { from: prev.name, reason: 'left', at: LA.nowMs() };
      save();
      M.toast(t('own.newToast', { group: LA.loc(g.name) }), { label: t('common.view'), fn: () => M.go('group', { id: gid }) });
    } else save();
    return to;
  };
})();
