/* Android 앱 화면 · 시트 · 울림 화면 렌더러(Apple HIG 패턴 적용).
   page(route) → { title, sub, back, actions, body } / sheet(route, rec) → { title, left, right, body, detents, … } */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, toggle, segmented, checklist, circleBtn, capsule } = LA.dom;
  const st = LA.store;
  const S = () => st.s;
  const A = () => LA.app;
  const U = () => LA.app.ui;
  const act = () => LA.app.act;
  const fmt = d => st.fmtTime(d.getHours(), d.getMinutes());
  const ROLE = { owner: '소유자', admin: '관리자', member: '멤버' };
  const scopeTxt = s => s === 'group' ? '그룹 전체(동의한 멤버)' : s === 'thisDevice' ? '이 기기만' : '내 기기만';

  /* ── 공통 조각 ── */
  function section(title, kids, footer, opts = {}) {
    const id = 'sec-' + Math.random().toString(36).slice(2, 8);
    return h('section.group-sec' + (opts.cls ? '.' + opts.cls : ''), { 'aria-labelledby': title ? id : null },
      title ? (opts.big ? h('div.sec-head', null, h('h2.sec-title', { id }, title), opts.aside || null) : h('h3.group-h', { id }, title)) : null,
      kids,
      footer ? h('p.group-f', null, footer) : null);
  }
  const list = (...rows) => h('div.list', null, rows);
  function row(o) {
    const tag = o.onClick ? 'button.row.row-btn' : 'div.row';
    return h(tag + (o.cls ? '.' + o.cls : ''), { type: o.onClick ? 'button' : null, onclick: o.onClick, 'data-k': o.k, disabled: o.disabled, 'aria-label': o.aria },
      o.icon ? h('span.sq-ic.sm.' + (o.hue || 'hue-tint'), { 'aria-hidden': 'true' }, icon(o.icon, 18)) : null,
      h('span.row-main', null, h('span.row-title', null, o.title), o.sub ? h('span.row-sub', null, o.sub) : null),
      o.value != null ? h('span.row-value', null, o.value) : null,
      o.trailing || null,
      o.chevron ? h('span.row-chev', { 'aria-hidden': 'true' }, icon(o.chevron === true ? 'chevR' : o.chevron, 18)) : null);
  }
  function avatar(name, hue) {
    const hues = ['hue-tint', 'hue-group', 'hue-sun', 'hue-ok'];
    // 한글 음절 코드는 4의 배수로 몰리므로 하위 비트를 버리고 섞는다
    const k = hue || hues[[...name].reduce((s, c) => (s * 31 + (c.charCodeAt(0) >> 2)) >>> 0, 7) % hues.length];
    return h('span.avatar.' + k, { 'aria-hidden': 'true' }, [...name][0] || '?');
  }
  function badge(text, kind) { return h('span.badge.b-' + (kind || 'neutral'), null, text); }
  function explainer(items) {
    return h('div.card.explainer', null, items.map(([ic, t, d]) =>
      h('div.ex-row', null, h('span.ex-ic', { 'aria-hidden': 'true' }, icon(ic, 26)), h('div', null, h('p.ex-title', null, t), h('p.ex-body', null, d)))));
  }
  function hero(ic, title, sub, cls = '') {
    return h('div.hero' + cls, null, h('span.hero-ic', { 'aria-hidden': 'true' }, icon(ic, 34)), h('h3.hero-title', null, title), sub ? h('p.hero-sub', null, sub) : null);
  }
  function timeSpan(hh, mm, cls = '') {
    const tp = st.timeParts(hh, mm);
    return h('span.tm' + cls, null, tp.mer ? h('span.mer', null, tp.mer) : null, h('span.tnum', null, tp.main));
  }
  function openEdit(id) { A().openSheet('edit/' + id); }
  function devicesLabel(a) {
    if (!S().account) return '이 기기';
    const n = S().devices.filter(d => d.type !== 'web' && d.receive).length;
    if (a.kind === 'group' && !a.join) return '참여 안 함';
    return n > 1 ? `이 기기 외 ${n - 1}대` : '이 기기';
  }
  function readinessIssues() {
    const r = S().readiness;
    return ['notif', 'exact', 'fsi', 'battery', 'volume', 'dnd'].filter(k => !r[k]).length;
  }
  function alarmBadges(a) {
    const out = [];
    if (a.snoozedUntil && a.snoozedUntil > Date.now()) out.push(badge('스누즈 중', 'sun'));
    if (a.kind === 'personal' && !a.enabled) out.push(badge('꺼짐'));
    if (a.kind === 'group' && !a.join) out.push(badge('참여 안 함'));
    if (a.sync === 'pending') out.push(badge('동기화 대기', 'warn'));
    if (a.remote === 'unconfirmed') out.push(badge('원격 미확인', 'warn'));
    if (a.zone !== 'Asia/Seoul') out.push(badge('다른 시간대', 'group'));
    return out;
  }

  /* ───────────── 오늘 ───────────── */
  function today() {
    const s = S(), ui = U();
    const actions = [];
    if (s.alarms.length) {
      actions.push(capsule(ui.editMode ? '완료' : '편집', () => { ui.editMode = !ui.editMode; A().refresh(); },
        'glass' + (ui.editMode ? ' strong' : ''), { 'data-k': 'edit-mode', 'aria-pressed': String(ui.editMode) }));
    }
    actions.push(circleBtn('person', '설정 · 기기 준비 상태', () => A().openSheet('settings'), 'glass'));
    const body = [];
    if (!s.account) body.push(localNotice());
    const up = st.upcoming();
    if (up) body.push(nextCard(up));
    s.alarms.filter(a => a.snoozedUntil && a.snoozedUntil > Date.now()).forEach(a => body.push(liveCard(a)));
    if (s.alarms.length) body.push(tiles());
    body.push(alarmSection());
    return { title: '오늘', sub: st.fmtDate(new Date()), actions, body };
  }
  function localNotice() {
    return h('section.card.notice', { 'aria-label': '로그인하지 않음' },
      h('span.sq-ic.hue-tint', { 'aria-hidden': 'true' }, icon('phone', 20)),
      h('div.notice-main', null,
        h('p.notice-title', null, '로그인 없이 이 기기에서만 사용 중'),
        h('p.notice-body', null, '그룹 알람과 다른 기기 동기화는 계정이 필요해요(만 16세 이상).'),
        h('button.link-btn', { type: 'button', onclick: () => act().startAccount(), 'data-k': 'start-acct' }, '계정·그룹으로 시작')));
  }
  function kindChip(a) {
    if (a.kind === 'group') { const g = st.group(a.groupId); return h('span.kind.k-group', null, icon('people', 14), g ? g.name : '그룹'); }
    return h('span.kind.k-personal', null, icon('person', 14), '개인');
  }
  function nextCard(up) {
    const { a, at } = up;
    return h('section.card.next-card', { 'aria-labelledby': 'next-h' },
      h('div.nc-top', null, h('h2.nc-label', { id: 'next-h' }, a.snoozedUntil ? '스누즈 뒤 다시 울림' : '다음 울림'), kindChip(a)),
      h('p.nc-time', null, timeSpan(at.getHours(), at.getMinutes())),
      h('p.nc-when', null, `${st.relDay(at)} · `, h('span', { dataset: { tick: 'until', until: String(at.getTime()) } }, st.until(at))),
      h('dl.nc-meta', null,
        h('div', null, h('dt', null, icon('alarm', 15), '알람'), h('dd', null, a.name || '알람')),
        h('div', null, h('dt', null, icon('phone', 15), a.kind === 'group' ? '참여 기기' : '울릴 기기'), h('dd', null, devicesLabel(a)))),
      h('button.nc-edit.link-btn', { type: 'button', onclick: () => openEdit(a.id), 'data-k': 'nc-edit' }, '편집'));
  }
  function liveCard(a) {
    return h('section.card.live-card', { 'aria-label': `스누즈 중: ${a.name || '알람'}` },
      h('div.lc-row', null,
        h('span.sq-ic.hue-sun', { 'aria-hidden': 'true' }, icon('zzz', 20)),
        h('div.lc-main', null,
          h('p.lc-title', null, `스누즈 중 · ${a.name || '알람'}`),
          h('p.lc-sub', null, `${fmt(new Date(a.snoozedUntil))}에 다시 울려요 · 남은 스누즈 ${3 - a.snoozeUsed}번`)),
        h('span.lc-count.tnum', { dataset: { tick: 'count', until: String(a.snoozedUntil) } }, '')),
      h('div.lc-actions', null,
        capsule('지금 다시 울리기(시연)', () => act().ringNow(a.id), 'fill small', { 'data-k': 'ring-now' }),
        capsule('스누즈 끝내고 해제', () => act().endSnooze(a.id), 'tint small', { 'data-k': 'end-snooze' })));
  }
  function tiles() {
    const n = readinessIssues();
    const tested = S().tested;
    return h('div.tiles', null,
      h('button.tile', { type: 'button', onclick: () => A().openSheet('ready'), 'data-k': 'tile-ready' },
        h('span.tile-head', null, h('span.tile-title', null, '준비 상태'), h('span.tile-chev', { 'aria-hidden': 'true' }, icon('chevR', 14))),
        h('span.tile-big' + (n ? '.warn' : '.ok'), null, n ? `${n}개 확인` : '정상'),
        h('span.tile-sub', null, n ? '울림을 막을 수 있는 설정' : '알림·정확한 알람·배터리')),
      h('button.tile', { type: 'button', onclick: () => act().testRing(), 'data-k': 'tile-test' },
        h('span.tile-head', null, h('span.tile-title', null, '시험 울림'), h('span.tile-chev', { 'aria-hidden': 'true' }, icon('chevR', 14))),
        h('span.tile-big' + (tested ? '.ok' : '.tint'), null, tested ? '들렸음' : '1분 시험'),
        h('span.tile-sub', null, tested ? '최근 확인한 결과' : '실제로 들리는지 확인')));
  }
  function alarmSection() {
    const s = S(), ui = U();
    const f = ui.filter.today;
    const seg = s.alarms.length ? segmented([{ value: 'all', label: '전체' }, { value: 'personal', label: '개인' }, { value: 'group', label: '그룹' }],
      f, v => { ui.filter.today = v; A().refreshSoon(260); }, '알람 종류 필터', 'f-today') : null;
    if (!s.alarms.length) {
      return h('div.empty', null,
        h('span.empty-ic', { 'aria-hidden': 'true' }, icon('alarm', 34)),
        h('h2.empty-title', null, '알람 없음'),
        h('p.empty-body', null, '+ 버튼으로 첫 알람을 만드세요. 로그인 없이 이 기기에서 바로 울려요.'),
        capsule('알람 추가', () => act().newAlarm(), 'tint', { 'data-k': 'empty-add' }));
    }
    const items = s.alarms.filter(a => f === 'all' || a.kind === f).sort((x, y) => (x.hour * 60 + x.min) - (y.hour * 60 + y.min));
    const note = ui.editMode ? h('p.group-f.top', null, '개인 알람은 − 를 눌러 삭제해요. 그룹 알람은 그룹에서 관리해요.') : null;
    return section('알람', [note, items.length ? h('div.list.alarm-list', null, items.map(alarmRow)) : h('p.empty-body.left', null, '이 종류의 알람이 없어요.')],
      '알람은 이 기기에서 울려요. 웹 브라우저는 알람을 울리지 않아요. 행을 왼쪽으로 밀면 빠른 동작이 나와요.', { big: true, aside: seg });
  }
  function alarmRow(a) {
    const ui = U();
    const g = a.kind === 'group' ? st.group(a.groupId) : null;
    const on = st.isActive(a);
    const label = `${a.name || '알람'}, ${st.daysLabel(a.days)}`;
    const badges = alarmBadges(a);
    const aria = `${g ? g.name + ' 그룹, ' : ''}${st.fmtTime(a.hour, a.min)}, ${label}${badges.length ? ', ' + badges.map(b => b.textContent).join(', ') : ''}. 편집`;
    const main = h('button.alarm-main', { type: 'button', onclick: () => openEdit(a.id), 'aria-label': aria, 'data-k': 'row-' + a.id },
      g ? h('span.ar-group', null, icon('people', 13), g.name) : null,
      h('span.ar-time' + (on ? '' : '.off'), null, timeSpan(a.hour, a.min)),
      h('span.ar-label', null, label),
      badges.length ? h('span.badges', null, badges) : null);
    let sw;
    const acts = [];
    if (a.kind === 'personal') {
      acts.push(h('button.sa.sa-danger', { type: 'button', tabindex: '-1', onclick: e => act().removeRow(a.id, e.currentTarget.closest('.swipe')) }, icon('trash', 20), h('span', null, '삭제')));
    } else {
      acts.push(h('button.sa.' + (a.join ? 'sa-neutral' : 'sa-tint'), { type: 'button', tabindex: '-1', onclick: () => act().toggleAlarm(a.id, !a.join) },
        icon(a.join ? 'bellSlash' : 'bell', 20), h('span', null, a.join ? '참여 끄기' : '참여')));
    }
    const lead = ui.editMode
      ? (a.kind === 'personal'
        ? h('button.minus-btn', { type: 'button', 'aria-label': `삭제: ${a.name || '알람'}`, onclick: e => { e.currentTarget.classList.add('turned'); A().openSwipe(e.currentTarget.closest('.swipe')); } }, h('span', null, icon('minus', 16)))
        : h('span.minus-btn.locked', { 'aria-hidden': 'true' }, icon('people', 16)))
      : null;
    if (ui.editMode) sw = h('span.row-chev', { 'aria-hidden': 'true' }, icon('chevR', 18));
    else sw = toggle(on, { label: a.kind === 'group' ? `${a.name} 참여` : `${a.name || '알람'} 켜기`, k: 'sw-' + a.id, onChange: v => act().toggleAlarm(a.id, v) });
    return h('div.swipe' + (ui.editMode ? '.editing' : ''), { dataset: { aw: String(88 * acts.length) } },
      h('div.swipe-actions', null, acts),
      h('div.swipe-content.alarm-row', null, lead, main, sw));
  }

  /* ───────────── 함께 ───────────── */
  function together() {
    const s = S();
    const actions = [circleBtn('person', '설정 · 기기 준비 상태', () => A().openSheet('settings'), 'glass')];
    if (!s.account) {
      return {
        title: '함께', actions, body: [
          h('section.card.empty-card', { 'aria-labelledby': 'tg-empty' },
            h('span.empty-ic.people', { 'aria-hidden': 'true' }, icon('people', 40)),
            h('h2.empty-title', { id: 'tg-empty' }, '함께 일어나기'),
            h('p.empty-body', null, '가족·룸메이트·스터디가 같은 알람에 각자 참여해요. 누가 해제했는지는 공개를 켠 멤버만 보여요.'),
            capsule('계정·그룹으로 시작(16+)', () => act().startAccount(), 'tint', { 'data-k': 'tg-start' }),
            capsule('받은 초대 링크 열기', () => A().openSheet('invite/' + (s.invites[0] ? s.invites[0].id : 'none')), 'fill', { 'data-k': 'tg-invite' })),
          privacyLink()]
      };
    }
    const body = [];
    if (s.invites.length) {
      body.push(section('받은 초대', s.invites.map(inv =>
        h('div.card.invite-card', null,
          h('span.sq-ic.lg.hue-' + inv.hue, { 'aria-hidden': 'true' }, [...inv.group][0]),
          h('div.ic-main', null, h('p.ic-title', null, inv.group), h('p.ic-sub', null, `${inv.inviter}님이 초대 · 멤버 ${inv.members}명 · ${inv.expires}`)),
          capsule('보기', () => A().openSheet('invite/' + inv.id), 'tint small', { 'aria-label': `${inv.group} 초대 미리보기`, 'data-k': 'inv-' + inv.id }))), null, { big: true }));
    }
    body.push(section('내 그룹', [
      s.groups.length ? h('div.list', null, s.groups.map(g => {
        const alarms = s.alarms.filter(a => a.groupId === g.id);
        const joined = alarms.filter(a => a.join);
        const next = joined.map(a => st.nextRing(a)).filter(Boolean).sort((x, y) => x - y)[0];
        return h('button.row.row-btn.group-row', { type: 'button', onclick: () => A().push('group/' + g.id), 'data-k': 'grp-' + g.id },
          h('span.sq-ic.lg.hue-' + g.hue, { 'aria-hidden': 'true' }, [...g.name][0]),
          h('span.row-main', null, h('span.row-title', null, g.name),
            h('span.row-sub', null, next ? `다음 ${st.relDay(next)} ${fmt(next)} · 알람 ${alarms.length}개 중 ${joined.length}개 참여` : `참여 중인 알람 없음 · 알람 ${alarms.length}개`)),
          h('span.row-chev', { 'aria-hidden': 'true' }, icon('chevR', 18)));
      })) : h('p.empty-body.left', null, '아직 그룹이 없어요. 초대를 받거나 새 그룹을 만드세요.'),
      list(h('button.row.row-btn.add-row', {
        type: 'button', 'data-k': 'new-group',
        onclick: () => A().alert({
          title: '새 그룹', message: '그룹 이름을 정하세요. 멤버는 초대 링크로 들어와요.', input: { label: '그룹 이름', placeholder: '예: 우리 스터디' },
          buttons: [{ label: '취소', style: 'cancel' }, { label: '만들기', style: 'default', onClick: v => act().createGroup(v) }]
        })
      }, h('span.add-ic', { 'aria-hidden': 'true' }, icon('plus', 18)), h('span.row-title', null, '새 그룹 만들기')))
    ], null, { big: true }));
    body.push(privacyLink());
    return { title: '함께', actions, body };
  }
  function privacyLink() {
    return h('button.link-btn.center', { type: 'button', onclick: () => A().openSheet('privacy'), 'data-k': 'privacy' }, '그룹에 공유되는 정보 보기…');
  }

  /* ───────────── 그룹 상세 ───────────── */
  function groupDetail(id) {
    const g = st.group(id);
    if (!g) return { title: '그룹', back: '함께', body: [h('p.empty-body', null, '그룹을 찾을 수 없어요.')] };
    const s = S();
    const alarms = s.alarms.filter(a => a.groupId === g.id);
    const admin = g.role === 'owner' || g.role === 'admin';
    const cur = g.current && st.alarmById(g.current.alarmId);
    const hidden = g.members.filter(m => (m.me ? !g.share : !m.share)).length;
    const body = [];
    body.push(section('지금 회차', [
      cur ? h('div.card.cur-card', null,
        h('div.cur-top', null, h('span.cur-time', null, timeSpan(cur.hour, cur.min)),
          h('div.cur-meta', null, h('p.cur-name', null, cur.name), h('p.cur-upd', null, `업데이트 ${g.current.updated}`))),
        h('ul.resp-list', { 'aria-label': '멤버 응답 현황' }, g.members.map(m => respRow(m, g))))
        : h('div.card.cur-empty', null, h('p', null, '진행 중인 회차가 없어요.'), h('p.row-sub', null, '알람이 울리면 응답 공개를 켠 멤버의 해제·스누즈가 여기에 보여요.'))
    ], `응답 공개를 켠 멤버의 해제·스누즈만 보여요(현황 비공개 ${hidden}명). 해제는 기상 증명이 아니고, ‘그룹 명령 적용’은 그 멤버의 응답이 아니에요.`, { big: true }));

    body.push(section('알람', [
      h('div.list', null, alarms.map(a => h('div.row.alarm-mini', null,
        h('button.am-main', { type: 'button', onclick: () => openEdit(a.id), 'aria-label': `${st.fmtTime(a.hour, a.min)} ${a.name}, ${st.daysLabel(a.days)}. 편집`, 'data-k': 'gam-' + a.id },
          h('span.am-time' + (a.join ? '' : '.off'), null, timeSpan(a.hour, a.min)),
          h('span.am-label', null, `${a.name} · ${st.daysLabel(a.days)}`)),
        toggle(a.join, { label: `${a.name} 참여`, k: 'gj-' + a.id, onChange: v => act().toggleAlarm(a.id, v) })))),
      admin ? list(h('button.row.row-btn.add-row', {
        type: 'button', 'data-k': 'g-add',
        onclick: () => { U().drafts['edit/new'] = st.alarm({ id: 'new', kind: 'group', groupId: g.id, name: '', join: false }); A().openSheet('edit/new'); }
      }, h('span.add-ic', { 'aria-hidden': 'true' }, icon('plus', 18)), h('span.row-title', null, '그룹 알람 추가'))) : null
    ], admin ? '일정은 소유자·관리자가 정하고, 참여는 각자 켜요.' : '일정은 소유자·관리자가 정해요. 나는 참여·소리·범위만 바꿀 수 있어요.', { big: true }));

    body.push(section('멤버', [
      h('div.list', null,
        g.members.map(m => h('div.row.member-row', null, avatar(m.name), h('span.row-main', null,
          h('span.row-title', null, m.me ? (m.name === '나' ? '나' : `${m.name}(나)`) : m.name, m.role !== 'member' ? h('span.role', null, ` (${ROLE[m.role]})`) : null)))),
        h('button.row.row-btn.add-row', { type: 'button', onclick: () => A().openSheet('share/' + g.id), 'data-k': 'g-invite' },
          h('span.add-ic', { 'aria-hidden': 'true' }, icon('plus', 18)), h('span.row-title', null, '멤버 초대')))
    ], `멤버 ${g.members.length}명 · 최대 20명`, { big: true }));

    body.push(section('내 설정', [
      list(h('div.row', null,
        h('span.row-main', null, h('span.row-title', { id: 'share-lbl' }, '내 해제·스누즈를 그룹에 공개'), h('span.row-sub', null, g.share ? '켜짐 · 멤버가 내 응답을 볼 수 있어요' : '꺼짐 · 내 기록에만 남아요')),
        toggle(g.share, { label: '내 해제·스누즈를 그룹에 공개', k: 'share-' + g.id, confirmOn: () => A().openSheet('sharecfm/' + g.id), onChange: v => act().setShare(g.id, v) })))
    ], '기본은 꺼짐이에요. 끄면 지난 기록도 그룹에서 숨겨요. 원격 해제·스누즈 허용과는 별개예요.', { big: true }));

    body.push(list(h('button.row.row-btn.danger-row', {
      type: 'button', 'data-k': 'leave',
      onclick: () => g.role === 'owner'
        ? A().alert({ title: '소유권을 먼저 넘겨 주세요', message: '소유자는 다른 멤버의 동의를 받아 소유권을 넘긴 뒤 나갈 수 있어요(시안에서는 생략).', buttons: [{ label: '확인', style: 'cancel' }] })
        : A().alert({
          title: `‘${g.name}’에서 나갈까요?`, message: '이 기기의 그룹 알람 예약을 바로 지워요. 그룹 일정은 다른 멤버에게 그대로 남아요.',
          buttons: [{ label: '취소', style: 'cancel' }, { label: '나가기', style: 'destructive', onClick: () => act().leave(g.id) }]
        })
    }, h('span.row-title', null, '그룹 나가기'))));
    return { title: g.name, sub: `멤버 ${g.members.length}명 · 나는 ${ROLE[g.role]}`, back: '함께', body,
      actions: [circleBtn('personPlus', '멤버 초대', () => A().openSheet('share/' + g.id), 'glass')] };
  }
  function respRow(m, g) {
    const priv = m.me ? !g.share : !m.share;
    let text, ic = null, cls = 'muted';
    if (priv) { text = m.me ? '비공개 · 내 기록에만' : '비공개'; ic = 'lock'; }
    else if (!m.status) { text = '아직 기록 없음'; }
    else {
      const t = m.status;
      if (t.t === 'dismiss') { text = `해제함 · ${t.at}`; ic = 'check'; cls = 'ok'; }
      else if (t.t === 'snooze') { text = `스누즈 ${t.n}회 · ${t.at}`; ic = 'zzz'; cls = 'sun'; }
      else if (t.t === 'applied') { text = `그룹 명령 적용 · ${t.by}님 · ${t.at}`; ic = 'applied'; cls = 'group'; }
      else if (t.t === 'ringing') { text = '울리는 중'; ic = 'bell'; cls = 'tint'; }
    }
    return h('li.resp-row', null, avatar(m.name),
      h('span.resp-name', null, m.me ? (m.name === '나' ? '나' : `${m.name}(나)`) : m.name),
      h('span.resp-status.s-' + cls, null, ic ? icon(ic, 15) : null, h('span', null, text)));
  }

  /* ───────────── 기록 ───────────── */
  const HMETA = {
    dismiss: { ic: 'check', hue: 'hue-ok', title: e => `해제 · ${e.alarm}` },
    snooze: { ic: 'zzz', hue: 'hue-sun', title: e => `스누즈 ${e.n || 1}회 · ${e.alarm}` },
    timeout: { ic: 'alarm', hue: 'hue-gray', title: e => `자동 종료(미응답) · ${e.alarm}` },
    unknown: { ic: 'question', hue: 'hue-gray', title: e => `결과 미확인 · ${e.alarm}` },
    applied: { ic: 'applied', hue: 'hue-group', title: e => `그룹 명령 적용 · ${e.alarm}` },
    test: { ic: 'speaker', hue: 'hue-tint', title: e => e.heard ? '시험 울림 · 들렸음' : '시험 울림 · 안 들림' }
  };
  function hSub(e) {
    switch (e.type) {
      case 'dismiss': return e.source === 'account' ? `다른 기기(${e.device}) · ${scopeTxt(e.scope)}` : (e.all ? '현재 알람 모두 · 이 기기만' : e.fromSnooze ? '스누즈 중 해제 · 내 기기만' : scopeTxt(e.scope) + (e.pending ? ' · 그룹 전달 대기' : ''));
      case 'snooze': return scopeTxt(e.scope);
      case 'timeout': return '10분 동안 응답 없음';
      case 'unknown': return `${e.device || '다른 기기'}의 실행 보고 없음`;
      case 'applied': return `${e.by}님의 그룹 해제가 이 기기에 적용 · 내 응답 아님`;
      case 'test': return '예약 성공이 아니라 직접 들은 결과';
      default: return '';
    }
  }
  function historyPage() {
    const s = S(), ui = U();
    const f = ui.filter.history;
    const filters = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '자동 종료'], ['applied', '그룹 명령'], ['unknown', '미확인'], ['test', '시험']];
    const chips = h('div.chips', { role: 'radiogroup', 'aria-label': '기록 필터' }, filters.map(([v, l]) =>
      h('button.chip', { type: 'button', role: 'radio', 'aria-checked': String(f === v), 'data-k': 'hf-' + v, onclick: () => { ui.filter.history = v; A().refresh(); } }, l)));
    const items = s.history.filter(e => f === 'all' || e.type === f).sort((x, y) => y.ts - x.ts);
    const body = [chips, weekStrip()];
    if (!items.length) {
      body.push(h('div.empty', null, h('span.empty-ic', { 'aria-hidden': 'true' }, icon('history', 34)), h('h2.empty-title', null, '기록 없음'),
        h('p.empty-body', null, '알람이 울리면 해제·스누즈·자동 종료가 날짜별로 여기에 남아요.')));
    } else {
      const byDay = new Map();
      items.forEach(e => { const d = new Date(e.ts); const k = d.toDateString(); if (!byDay.has(k)) byDay.set(k, { d, list: [] }); byDay.get(k).list.push(e); });
      for (const { d, list: L } of byDay.values()) {
        const rel = st.relDay(d);
        body.push(section(rel === '오늘' || rel === '어제' ? `${rel} · ${d.getMonth() + 1}월 ${d.getDate()}일` : rel,
          h('div.list', null, L.map(e => {
            const m = HMETA[e.type] || HMETA.unknown;
            const t = new Date(e.ts);
            return h('div.row.hist-row', null,
              h('span.sq-ic.sm.' + m.hue, { 'aria-hidden': 'true' }, icon(m.ic, 18)),
              h('span.row-main', null, h('span.row-title', null, m.title(e)), h('span.row-sub', null, hSub(e))),
              h('span.hist-side', null, h('span.hist-time.tnum', null, fmt(t)), h('span.src', null, e.source === 'account' ? '계정' : '이 기기')));
          })), null, { big: true, cls: 'hist-sec' }));
      }
    }
    body.push(h('p.group-f.center', null, '해제 기록은 기상 증명이 아니에요. 다른 멤버의 명령이 적용된 기록은 내 응답으로 세지 않아요.'));
    return { title: '기록', actions: [circleBtn('person', '설정 · 기기 준비 상태', () => A().openSheet('settings'), 'glass')], body };
  }
  /** 제안: 최근 7일 요약 띠(피트니스 주간 링 패턴을 응답 개수 점으로 단순화) */
  function weekStrip() {
    const days = [];
    for (let i = 6; i >= 0; i--) { const d = new Date(); d.setHours(0, 0, 0, 0); d.setDate(d.getDate() - i); days.push(d); }
    const counts = days.map(d => S().history.filter(e => { const x = new Date(e.ts); x.setHours(0, 0, 0, 0); return +x === +d && (e.type === 'dismiss' || e.type === 'snooze'); }).length);
    const total = counts.reduce((a, b) => a + b, 0);
    return h('div.week', { role: 'img', 'aria-label': `최근 7일 동안 내 해제·스누즈 ${total}번` },
      days.map((d, i) => h('div.wk-day' + (i === 6 ? '.today' : ''), null,
        h('span.wk-name', null, st.DAY_SHORT[st.dayIdx(d)]),
        h('span.wk-dot' + (counts[i] ? '.has' : ''), null, counts[i] ? String(counts[i]) : ''))));
  }

  /* ───────────── 울림 ───────────── */
  function ring(rec) {
    const a = rec.a, ui = U();
    const g = a.kind === 'group' ? st.group(a.groupId) : null;
    const locked = ui.locked;
    const left = 3 - a.snoozeUsed;
    return h('div.ring-content', null,
      h('div.ring-top', null,
        h('p.ring-kicker', null, icon('alarm', 16), rec.test ? '시험 울림' : '알람'),
        h('h2.ring-title', { id: 'ring-title' }, locked ? '알람' : (a.name || '알람')),
        !locked && g ? h('p.ring-group', null, icon('people', 15), g.name) : null,
        locked ? h('p.ring-lock', null, icon('lock', 14), '잠금을 풀면 세부 정보가 보여요') : null),
      h('p.ring-time', null, timeSpan(a.hour, a.min)),
      h('div.ring-status', { id: 'ring-desc' },
        h('p.ring-auto', { dataset: { tick: 'auto', until: String(rec.started + 600000) } }, '10분 뒤 자동 종료(미응답)'),
        !ui.online ? h('p.ring-warn', null, icon('wifiSlash', 16), h('span', null, '오프라인 — 이 기기는 바로 멈춰요. 그룹 전달은 연결되면 시도해요.')) : null,
        a.remote === 'unconfirmed' && !locked ? h('p.ring-warn', null, icon('warn', 16), h('span', null, '지난 그룹 요청의 결과를 아직 확인하지 못했어요')) : null),
      h('div.ring-actions', null,
        rec.test ? null : h('button.ring-snooze', { type: 'button', disabled: left <= 0, onclick: () => act().snooze(a.snoozeScope), 'data-k': 'r-snooze' },
          h('span.rb-label', null, left > 0 ? `스누즈 ${a.snoozeMin}분` : '스누즈 모두 사용'),
          h('span.rb-scope', null, scopeTxt(a.snoozeScope)),
          h('span.snz-dots', { 'aria-label': `남은 스누즈 ${left}번` }, [0, 1, 2].map(i => h('i' + (i < left ? '.on' : ''), { 'aria-hidden': 'true' })))),
        h('button.ring-dismiss', { type: 'button', onclick: () => act().dismiss(rec.test ? 'self' : a.dismissScope), 'data-k': 'r-dismiss' },
          h('span.rb-label', null, '해제'), h('span.rb-scope', null, rec.test ? '시험 울림 끝내기' : scopeTxt(a.dismissScope))),
        h('div.ring-escapes', null,
          rec.test ? null : h('button.ring-escape', { type: 'button', onclick: () => act().dismiss('thisDevice'), 'data-k': 'r-this' }, '이 기기만 해제'),
          rec.multi ? h('button.ring-escape', { type: 'button', onclick: () => act().dismissAll(), 'data-k': 'r-all' }, '내 현재 알람 모두 해제(이 기기만)') : null)));
  }

  /* ───────────── 시트: 알람 편집 ───────────── */
  function wheel(values, value, onSettle, label, k, readonly, fmtV) {
    const ITEM = 40;
    let cur = Math.max(0, values.indexOf(value));
    const col = h('div.wheel-col', {
      role: 'spinbutton', tabindex: '0', 'aria-label': label, 'aria-valuenow': String(cur), 'aria-valuemin': '0', 'aria-valuemax': String(values.length - 1),
      'aria-valuetext': fmtV(values[cur]), 'aria-readonly': readonly ? 'true' : null, 'data-k': k
    });
    const items = values.map((v, i) => h('div.wheel-item', { 'aria-hidden': 'true', onclick: () => { if (!readonly) col.scrollTo({ top: i * ITEM, behavior: LA.motion.reduced() ? 'auto' : 'smooth' }); } }, fmtV(v)));
    col.append(h('div.wheel-pad'), ...items, h('div.wheel-pad'));
    let t = null, pending = null;
    const paint = () => {
      const c = col.scrollTop / ITEM;
      items.forEach((it, i) => {
        const d = i - c;
        if (Math.abs(d) > 4) { it.style.opacity = '0'; return; }
        it.style.transform = `rotateX(${Math.max(-75, Math.min(75, -d * 19))}deg)`;
        it.style.opacity = String(Math.max(0.12, 1 - Math.abs(d) * 0.26));
        it.classList.toggle('sel', Math.abs(d) < 0.5);
      });
    };
    const settle = () => {
      const i = Math.max(0, Math.min(values.length - 1, Math.round(col.scrollTop / ITEM)));
      if (pending != null && pending !== i) return; // 키보드로 여러 칸 이동 중
      pending = null;
      if (Math.abs(col.scrollTop - i * ITEM) > 1) col.scrollTo({ top: i * ITEM, behavior: 'auto' });
      if (i !== cur) {
        cur = i;
        col.setAttribute('aria-valuenow', String(i));
        col.setAttribute('aria-valuetext', fmtV(values[i]));
        onSettle(values[i]);
      }
    };
    requestAnimationFrame(() => { col.scrollTop = cur * ITEM; paint(); });
    col.addEventListener('scroll', () => { paint(); clearTimeout(t); t = setTimeout(settle, 130); }, { passive: true });
    col.addEventListener('keydown', e => {
      if (readonly) return;
      const map = { ArrowUp: 1, ArrowDown: -1, PageUp: 5, PageDown: -5, Home: -999, End: 999 };
      const d = map[e.key];
      if (!d) return;
      e.preventDefault();
      const i = Math.max(0, Math.min(values.length - 1, (pending != null ? pending : cur) + d));
      pending = i;
      col.setAttribute('aria-valuetext', fmtV(values[i]));
      col.scrollTo({ top: i * ITEM, behavior: LA.motion.reduced() ? 'auto' : 'smooth' });
    });
    return col;
  }
  function pickerCard(d, canSched) {
    const s = S();
    const set = () => A().refresh();
    const cols = [];
    if (s.h12) {
      cols.push(wheel([0, 1], d.hour < 12 ? 0 : 1, v => { d.hour = (d.hour % 12) + (v ? 12 : 0); set(); }, '오전 오후', 'w-mer', !canSched, v => v ? '오후' : '오전'));
      cols.push(wheel([...Array(12)].map((_, i) => i + 1), d.hour % 12 || 12, v => { d.hour = (v % 12) + (d.hour >= 12 ? 12 : 0); set(); }, '시', 'w-h', !canSched, v => String(v)));
    } else {
      cols.push(wheel([...Array(24)].map((_, i) => i), d.hour, v => { d.hour = v; set(); }, '시', 'w-h', !canSched, v => st.pad(v)));
    }
    cols.push(wheel([...Array(60)].map((_, i) => i), d.min, v => { d.min = v; set(); }, '분', 'w-m', !canSched, v => st.pad(v)));
    return h('div.card.picker-card' + (canSched ? '' : '.readonly'), null,
      h('div.wheel' + (s.h12 ? '.three' : ''), { role: 'group', 'aria-label': '울릴 시각' }, cols, h('span.wheel-colon', { 'aria-hidden': 'true' }, ':')),
      canSched ? null : h('p.readonly-note', null, icon('lock', 14), '일정(시각·요일·이름)은 그룹 소유자·관리자가 정해요'));
  }
  function nextPreview(d) {
    const L = st.nextThree(d);
    const active = d.kind === 'personal' ? true : d.join;
    return h('div.card.preview', { 'aria-live': 'polite' },
      h('p.pv-label', null, '다음 울림'),
      L.length ? h('p.pv-main', null, `${st.relDay(L[0])} ${fmt(L[0])}`, h('span.pv-until', null, ` · ${st.until(L[0])}`)) : h('p.pv-main', null, '울림 없음'),
      L.length > 1 ? h('p.pv-more', null, '이후 ' + L.slice(1).map(x => `${st.relDay(x)} ${fmt(x)}`).join(', ')) : null,
      h('p.pv-dev', null, icon('phone', 14), h('span', null, active ? `적용 기기: ${devicesLabel(Object.assign({}, d, { join: true }))}` : '참여를 켜야 이 기기에 예약돼요')));
  }
  function editSheet(route) {
    const d = act().draft(route);
    const isNew = route === 'edit/new';
    const s = S();
    const adminGroups = s.groups.filter(g => g.role === 'owner' || g.role === 'admin');
    const canSched = d.kind === 'personal' || (isNew ? adminGroups.some(g => g.id === d.groupId) : st.canEditSchedule(d));
    const g = d.kind === 'group' ? st.group(d.groupId) : null;
    const set = () => A().refresh();
    const setSoon = () => A().refreshSoon(260);
    const none = [false, false, false, false, false, false, false];
    const same = arr => d.days.every((v, i) => v === arr[i]);
    const zone = st.zoneOf(d.zone);

    const body = [pickerCard(d, canSched), nextPreview(d)];
    body.push(section('반복', h('div.card.days-card', null,
      h('div.days', { role: 'group', 'aria-label': '반복 요일' }, st.DAY_SHORT.map((n, i) =>
        h('button.day', { type: 'button', 'aria-pressed': String(!!d.days[i]), 'aria-label': st.DAY_FULL[i], disabled: !canSched, 'data-k': 'day-' + i, onclick: () => { d.days[i] = !d.days[i]; set(); } },
          h('span', null, n)))),
      h('div.presets', null, [['주중', st.wk], ['주말', st.we], ['매일', st.all], ['한 번', none]].map(([l, arr]) =>
        capsule(l, () => { d.days = arr.slice(); set(); }, 'fill small' + (same(arr) ? ' on' : ''), { 'aria-pressed': String(same(arr)), disabled: !canSched, 'data-k': 'pre-' + l }))))));

    const kindRow = isNew
      ? h('div.row.seg-row', null, h('span.row-title', null, '종류'),
        segmented([{ value: 'personal', label: '개인' }, { value: 'group', label: '그룹' }], d.kind, v => {
          if (v === 'group') {
            if (!s.account) { A().refreshSoon(200); act().startAccount(() => { d.kind = 'group'; d.groupId = (S().groups.find(x => x.role !== 'member') || {}).id || null; A().refresh(); }); return; }
            if (!adminGroups.length) { A().toast('그룹 알람은 내가 소유자·관리자인 그룹에서만 만들 수 있어요', 'info'); A().refreshSoon(200); return; }
            d.kind = 'group'; d.groupId = d.groupId || adminGroups[0].id; d.join = false;
          } else { d.kind = 'personal'; d.groupId = null; }
          setSoon();
        }, '알람 종류', 'kind'))
      : row({ title: '종류', value: d.kind === 'group' ? `그룹 · ${g ? g.name : ''}` : '개인' });
    body.push(section(null, [list(
      h('label.row.field-row', null, h('span.row-title', null, '이름'),
        h('input.field', { type: 'text', value: d.name, placeholder: '알람', maxlength: '40', 'data-k': 'name', readonly: !canSched, oninput: e => { d.name = e.target.value; } })),
      h('button.row.row-btn', {
        type: 'button', disabled: !canSched, 'data-k': 'zone', 'aria-haspopup': 'menu',
        onclick: e => A().menu(e.currentTarget, st.ZONES.map(z => ({ label: `${z.label} (${z.off})`, checked: d.zone === z.id, onClick: () => { d.zone = z.id; set(); } })), '시간대')
      }, h('span.row-main', null, h('span.row-title', null, '시간대')), h('span.row-value', null, `${zone.label} (${zone.off})`), h('span.row-chev', { 'aria-hidden': 'true' }, icon('updown', 16))),
      kindRow,
      d.kind === 'group' && isNew ? h('button.row.row-btn', {
        type: 'button', 'data-k': 'grp-pick', 'aria-haspopup': 'menu',
        onclick: e => A().menu(e.currentTarget, adminGroups.map(x => ({ label: x.name, checked: d.groupId === x.id, onClick: () => { d.groupId = x.id; set(); } })), '그룹')
      }, h('span.row-main', null, h('span.row-title', null, '그룹')), h('span.row-value', null, g ? g.name : '선택'), h('span.row-chev', { 'aria-hidden': 'true' }, icon('updown', 16))) : null)],
    d.kind === 'group' ? '그룹 일정(시각·요일·이름)은 소유자·관리자가 정해요. 참여·소리·스누즈·범위는 각자 정해요.'
      : (d.zone !== 'Asia/Seoul' ? `${zone.label} 시각으로 울려요. 내 시간대(서울)로는 다르게 보일 수 있어요(시안은 단순 계산).` : '개인 알람은 그룹에 보이지 않아요.')));

    if (d.kind === 'group') {
      body.push(section('내 참여', list(h('div.row', null,
        h('span.row-main', null, h('span.row-title', null, '이 알람에 참여'), h('span.row-sub', null, '켜면 내 알람 기기에만 예약돼요')),
        toggle(d.join, { label: '이 알람에 참여', k: 'join', onChange: v => { d.join = v; setSoon(); } }))),
      '그룹에 가입해도 알람마다 직접 켜야 울려요. 기본은 꺼짐이에요.'));
      body.push(section('해제하면', checklist([
        { value: 'self', label: '내 기기만', sub: '기본 · 내 알람 기기에서만 멈춰요' },
        { value: 'group', label: '그룹 전체(동의한 멤버)', sub: d.allowRemoteDismiss ? '원격 해제를 허용한 참여 멤버에게만 전달돼요' : '먼저 아래 ‘원격 해제 받기’를 켜야 고를 수 있어요', disabled: !d.allowRemoteDismiss }
      ], d.dismissScope, v => { d.dismissScope = v; set(); }, '해제 범위', 'ds')));
      body.push(section('스누즈하면', checklist([
        { value: 'self', label: '내 기기만', sub: '기본' },
        { value: 'group', label: '그룹 전체(동의한 멤버)', sub: d.allowRemoteSnooze ? '지금 울리는, 원격 스누즈를 허용한 멤버에게만' : '먼저 아래 ‘원격 스누즈 받기’를 켜야 고를 수 있어요', disabled: !d.allowRemoteSnooze }
      ], d.snoozeScope, v => { d.snoozeScope = v; set(); }, '스누즈 범위', 'ss'),
      '그룹 전체도 전달·즉시 반영을 보장하지 않아요. 해제는 기상 증명이 아니에요. 울림 화면에서는 이 범위를 바꾸지 않아요.'));
      body.push(section('다른 멤버의 요청', list(
        h('div.row', null, h('span.row-main', null, h('span.row-title', null, '원격 해제 받기'), h('span.row-sub', null, '다른 멤버가 내 현재 울림을 멈출 수 있어요')),
          toggle(d.allowRemoteDismiss, { label: '원격 해제 받기', k: 'ard', confirmOn: () => A().openSheet(`consent/dismiss/${route}`), onChange: v => act().setConsent(route, 'dismiss', v) })),
        h('div.row', null, h('span.row-main', null, h('span.row-title', null, '원격 스누즈 받기'), h('span.row-sub', null, '지금 울릴 때만 · 최대 2번')),
          toggle(d.allowRemoteSnooze, { label: '원격 스누즈 받기', k: 'ars', confirmOn: () => A().openSheet(`consent/snooze/${route}`), onChange: v => act().setConsent(route, 'snooze', v) }))),
      '기본은 꺼짐. 바꾸면 저장하지 않아도 바로 적용돼요. 끄면 이 기기에서 즉시 막지만 오프라인인 다른 기기에는 늦게 닿을 수 있어요. 내가 직접 쓸 스누즈 1번은 늘 남겨 둬요.'));
    }

    body.push(section('소리와 스누즈', list(
      h('button.row.row-btn', {
        type: 'button', 'data-k': 'sound', 'aria-haspopup': 'menu',
        onclick: e => A().menu(e.currentTarget, st.SOUNDS.map(x => ({ label: x, checked: d.sound === x, onClick: () => { d.sound = x; set(); } })), '소리')
      }, h('span.row-main', null, h('span.row-title', null, '소리')), h('span.row-value', null, d.sound), h('span.row-chev', { 'aria-hidden': 'true' }, icon('updown', 16))),
      h('div.row', null, h('span.row-main', null, h('span.row-title', null, '진동')), toggle(d.vibrate, { label: '진동', k: 'vib', onChange: v => { d.vibrate = v; } })),
      h('div.row.seg-row', null, h('span.row-title', null, '스누즈 간격'),
        segmented([5, 10, 15].map(v => ({ value: v, label: `${v}분` })), d.snoozeMin, v => { d.snoozeMin = v; setSoon(); }, '스누즈 간격', 'snz'))),
    '회차마다 스누즈는 최대 3번이에요. 소리·진동·간격은 나에게만 적용돼요.'));

    if (!isNew && (d.kind === 'personal' || canSched)) {
      body.push(list(h('button.row.row-btn.danger-row', {
        type: 'button', 'data-k': 'del',
        onclick: () => A().alert({
          title: d.kind === 'group' ? '그룹 알람을 삭제할까요?' : '이 알람을 삭제할까요?',
          message: d.kind === 'group' ? '모든 멤버의 앞으로의 회차가 사라져요. 이미 울리는 알람은 각자 끝내요.' : '이 알람의 예약을 지워요. 지난 기록은 남아요.',
          buttons: [{ label: '취소', style: 'cancel' }, {
            label: '삭제', style: 'destructive', onClick: () => {
              const rec = A().sheets.find(r => r.route === route);
              delete U().drafts[route];
              if (rec) A().closeSheet(rec);
              act().removeRow(d.id);
            }
          }]
        })
      }, h('span.row-title', null, d.kind === 'group' ? '그룹 알람 삭제' : '알람 삭제'))));
    }
    return {
      title: isNew ? '알람 추가' : '알람 편집',
      left: { icon: 'xmark', label: '취소' },
      right: { icon: 'check', label: '저장', onClick: () => act().save(route) },
      body, detents: ['medium', 'large'], initial: 'large',
      confirmDismiss: () => !act().isDirty(route),
      onClose: () => { if (!A().sheets.find(r => r.route === route)) delete U().drafts[route]; }
    };
  }

  /* ───────────── 시트: 동의 · 공개 · 공유 · 정보 ───────────── */
  function consentSheet(kind, editRoute, rec) {
    const isD = kind === 'dismiss';
    rec.ack = !!rec.ack;
    return {
      title: isD ? '원격 해제 받기' : '원격 스누즈 받기',
      detents: ['medium', 'large'], initial: 'large',
      body: [
        hero('shield', isD ? '다른 멤버가 내 알람을 해제해도 될까요?' : '다른 멤버가 내 알람을 미뤄도 될까요?',
          isD ? '이 알람에서 ‘그룹 전체’로 해제한 멤버의 요청을 받아요.' : '이 알람에서 ‘그룹 전체’로 스누즈한 멤버의 요청을 받아요.'),
        explainer([
          ['hand', '효과', isD ? '다른 멤버가 그룹 범위로 해제하면 내 기기의 지금 울림도 멈출 수 있어요.' : '지금 울리는 동안에만, 다른 멤버가 내 알람을 최대 2번 미룰 수 있어요.'],
          ['warn', '늦잠 위험', isD ? '내가 깨지 않았는데 알람이 꺼질 수 있어요. 해제는 기상 증명이 아니에요.' : '반복되면 늦게 일어날 수 있어요. 내가 직접 쓸 스누즈 1번은 늘 남겨 둬요.'],
          ['shield', '언제든 철회', '끄면 이 기기에서 바로 막고, 서버가 받으면 대기 중인 요청도 무효가 돼요. 다시 켜도 지난 요청은 살아나지 않아요.']
        ]),
        h('label.ack-row', null,
          h('input', { type: 'checkbox', checked: rec.ack, 'data-k': 'ack', onchange: e => { rec.ack = e.target.checked; A().refresh(); } }),
          h('span.ack-box', { 'aria-hidden': 'true' }, icon('check', 16)),
          h('span', null, '효과와 늦잠 위험을 이해했어요')),
        h('div.btn-stack', null,
          capsule('허용', () => { act().setConsent(editRoute, kind, true); A().closeSheet(rec); }, 'tint wide', { disabled: !rec.ack, 'data-k': 'allow' }),
          capsule('허용 안 함', () => A().closeSheet(rec), 'plain wide', { 'data-k': 'deny' }))
      ]
    };
  }
  function shareConfirm(gid, rec) {
    const g = st.group(gid);
    return {
      title: '응답 공개', detents: ['medium', 'large'], initial: 'large',
      body: [
        hero('people', `‘${g ? g.name : ''}’에 내 응답을 공개할까요?`, '공개는 그룹마다 따로 정해요. 기본은 꺼짐이에요.'),
        explainer([
          ['check', '보이는 것', '그룹 알람에서 내가 해제·스누즈한 시각과 횟수, 그룹 명령이 내 기기에 적용된 사실'],
          ['eyeSlash', '보이지 않는 것', '수면 상태, 위치, 개인 알람, 기기 정보는 보이지 않아요'],
          ['shield', '끄면', '지난 기록도 그룹 화면에서 숨겨요. 내 기록과 기기 동기화는 그대로예요']
        ]),
        h('div.btn-stack', null,
          capsule('공개하기', () => { act().setShare(gid, true); A().closeSheet(rec); }, 'tint wide', { 'data-k': 'share-yes' }),
          capsule('공개 안 함', () => A().closeSheet(rec), 'plain wide', { 'data-k': 'share-no' }))
      ]
    };
  }
  function shareSheet(gid, rec) {
    const g = st.group(gid);
    return {
      title: '멤버 초대', detents: ['medium', 'large'], initial: 'medium',
      body: [
        h('div.card.link-card', null,
          h('span.sq-ic.lg.hue-tint', { 'aria-hidden': 'true' }, icon('link', 22)),
          h('div.lk-main', null, h('p.lk-title', null, `${g ? g.name : ''} 초대 링크`), h('p.lk-url', null, 'letsalarm.app/i/••••••'), h('p.row-sub', null, '7일 뒤 만료 · 소유자·관리자가 회수할 수 있어요'))),
        list(
          row({ title: '링크 복사', icon: 'copy', k: 'copy', onClick: () => A().toast('초대 링크를 복사했어요(시안 — 실제로 복사하지 않음)', 'copy') }),
          row({ title: '받는 사람이 보게 되는 것', icon: 'info', k: 'preview', chevron: true, onClick: () => A().toast('그룹 이름·초대자·멤버 수·공유 정보 설명만 보여요', 'info') })),
        h('p.group-f', null, '링크를 누르기만 해서는 가입되지 않아요. 미리보기에서 가입을 확인한 뒤 알람을 각자 골라 켜요.'),
        list(h('button.row.row-btn.danger-row', { type: 'button', 'data-k': 'revoke', onclick:() => { A().closeSheet(rec); A().toast('초대 링크를 회수했어요', 'check'); } }, h('span.row-title', null, '링크 회수')))
      ]
    };
  }
  function privacySheet() {
    return {
      title: '공유되는 정보', detents: ['medium', 'large'], initial: 'large',
      body: [
        hero('people', '함께 써도 내가 정한 만큼만', '그룹 기능은 만 16세 이상 계정에서만 쓸 수 있어요.'),
        explainer([
          ['person', '가입하면 보이는 것', '표시 이름과 알람별 참여 여부'],
          ['eyeSlash', '응답 공개(기본 꺼짐)', '켠 그룹에서만 내 해제·스누즈가 보여요. 끄면 지난 기록도 숨겨요'],
          ['hand', '원격 요청(기본 꺼짐)', '알람마다 해제·스누즈를 따로 허용해야 다른 멤버의 요청이 내 기기에 적용돼요'],
          ['lock', '보이지 않는 것', '수면 상태·위치·개인 알람·연락처·생년월일']
        ]),
        h('p.group-f', null, '랭킹이나 미응답 알림은 없어요. 해제는 기상 증명이 아니에요.')
      ]
    };
  }

  /* ───────────── 시트: 초대 → 가입 → 알람 고르기 ───────────── */
  function inviteSheet(id, rec) {
    const s = S();
    const inv = s.invites.find(i => i.id === id);
    if (!inv) return { title: '초대', detents: ['medium'], body: [hero('link', '초대를 열 수 없어요', '만료됐거나 이미 사용한 링크예요.')] };
    if (rec.dname == null) rec.dname = s.account ? s.account.name : '';
    const doJoin = () => { const gid = act().join(inv.id, rec.dname); if (gid) A().sheetGo(rec, 'pick/' + gid); };
    return {
      title: '초대', hideTitle: true, detents: ['large'],
      body: [
        h('div.inv-hero', null,
          h('span.sq-ic.xl.hue-' + inv.hue, { 'aria-hidden': 'true' }, [...inv.group][0]),
          h('h3.hero-title', null, inv.group),
          h('p.hero-sub', null, `${inv.inviter}님이 초대했어요`)),
        h('dl.inv-stats', null,
          h('div', null, h('dt', null, '멤버'), h('dd', null, `${inv.members}명`)),
          h('div', null, h('dt', null, '알람'), h('dd', null, `${inv.alarms.length}개`)),
          h('div', null, h('dt', null, '만료'), h('dd', null, inv.expires.replace(' 만료', '')))),
        explainer([
          ['toggle', '알람은 직접 골라 켜요', '가입해도 모든 알람이 꺼진 채 시작해요. 울리게 할 알람만 켜세요.'],
          ['eyeSlash', '응답 공개는 기본 꺼짐', '내 해제·스누즈는 공개를 켠 뒤에만 멤버에게 보여요.'],
          ['hand', '원격 요청은 허용할 때만', '다른 멤버가 내 알람을 해제·스누즈하려면 알람마다 따로 허용해야 해요.']
        ]),
        section('그룹에 보일 내 이름', list(h('label.row.field-row', null, h('span.row-title', null, '표시 이름'),
          h('input.field', { type: 'text', value: rec.dname, placeholder: '예: 지우', maxlength: '20', 'data-k': 'dname', oninput: e => { rec.dname = e.target.value; } }))),
        '가입 전에 공개 범위: 표시 이름과 참여 여부. 생년월일·연락처는 보이지 않아요.'),
        h('div.btn-stack', null,
          capsule(s.account ? '가입하고 알람 고르기' : '계정으로 가입(16+)', () => { if (!S().account) act().startAccount(doJoin); else doJoin(); }, 'tint wide', { 'data-k': 'join' }),
          capsule('나중에', () => A().closeSheet(rec), 'plain wide', { 'data-k': 'later' }))
      ]
    };
  }
  function pickSheet(gid, rec) {
    const g = st.group(gid);
    const alarms = S().alarms.filter(a => a.groupId === gid);
    return {
      title: '참여할 알람', detents: ['large'], left: null,
      right: { icon: 'check', label: '완료', onClick: () => finish() },
      body: [
        hero('check', `‘${g ? g.name : ''}’에 가입했어요`, '모든 알람이 꺼진 채 시작해요. 울리게 할 알람만 켜세요.', '.ok'),
        h('div.list', null, alarms.map(a => h('div.row.alarm-mini', null,
          h('span.am-main.static', null, h('span.am-time' + (a.join ? '' : '.off'), null, timeSpan(a.hour, a.min)), h('span.am-label', null, `${a.name} · ${st.daysLabel(a.days)}`)),
          toggle(a.join, { label: `${a.name} 참여`, k: 'pk-' + a.id, onChange: v => { a.join = v; st.save(); A().refreshSoon(300); } })))),
        h('p.group-f', null, '응답 공개와 원격 요청 허용은 꺼져 있어요. 그룹 화면과 알람 편집에서 바꿀 수 있어요.'),
        h('div.btn-stack', null, capsule('완료', () => finish(), 'tint wide', { 'data-k': 'pick-done' }))
      ]
    };
    function finish() {
      A().closeSheet(rec);
      const n = alarms.filter(a => a.join).length;
      A().toast(n ? `알람 ${n}개에 참여해요` : '참여한 알람이 없어요 · 나중에 켤 수 있어요', 'check');
      setTimeout(() => { if (U().tab !== 'together') A().tab('together'); A().push('group/' + gid); }, 420);
    }
  }

  /* ───────────── 시트: 로그인 · 이전 · 설정 · 준비 상태 ───────────── */
  function loginSheet(rec) {
    const pick = () => { rec.busy = true; A().refresh(); setTimeout(() => act().loggedIn(rec), 700); };
    return {
      title: '로그인', detents: ['medium', 'large'], initial: 'medium',
      body: [
        hero('person', 'Google 계정으로 계속', '시안: 실제 앱은 Android 계정 선택기(Credential Manager)와 Google 공식 버튼을 써요.'),
        rec.busy ? h('p.busy', { role: 'status' }, h('span.spinner', { 'aria-hidden': 'true' }), '로그인 중…')
          : list(row({ title: '기본 계정', sub: '이메일은 시안에서 표시하지 않아요', icon: 'person', k: 'acct-1', chevron: true, onClick: pick }),
            row({ title: '다른 계정 사용', icon: 'plus', k: 'acct-2', chevron: true, onClick: pick })),
        h('p.group-f', null, '이름·이메일·프로필 사진만 받아요. 생년월일·연령 추정·신분증은 쓰지 않아요.')
      ]
    };
  }
  function migrateSheet(rec) {
    const locals = S().alarms.filter(a => a.kind === 'personal');
    rec.sel = rec.sel || Object.fromEntries(locals.map(a => [a.id, true]));
    const done = () => {
      let moved = 0;
      locals.forEach(a => { if (rec.sel[a.id]) moved++; else a.localOnly = true; });
      st.save();
      A().closeSheet(rec);
      A().toast(`알람 ${moved}개를 계정으로 옮겼어요${locals.length - moved ? ` · ${locals.length - moved}개는 이 기기에만` : ''}`, 'check');
      if (rec.opts.then) setTimeout(rec.opts.then, 380);
    };
    return {
      title: '이 기기 알람 옮기기', detents: ['large'], left: null,
      right: { icon: 'check', label: '옮기기', onClick: done },
      body: [
        hero('phone', '계정으로 옮길 알람을 고르세요', '옮긴 알람은 내 다른 알람 기기에도 동기화돼요. 옮기지 않은 알람은 이 기기에만 남아요.'),
        h('div.list', null, locals.map(a => h('button.row.row-btn.check-row', {
          type: 'button', role: 'checkbox', 'aria-checked': String(!!rec.sel[a.id]), 'data-k': 'mg-' + a.id,
          onclick: () => { rec.sel[a.id] = !rec.sel[a.id]; A().refresh(); }
        }, h('span.check-circle', { 'aria-hidden': 'true' }, rec.sel[a.id] ? icon('check', 16) : null),
        h('span.row-main', null, h('span.row-title', null, `${st.fmtTime(a.hour, a.min)} ${a.name || '알람'}`), h('span.row-sub', null, st.daysLabel(a.days)))))),
        h('div.btn-stack', null, capsule('옮기기', done, 'tint wide', { 'data-k': 'mg-done' }))
      ]
    };
  }
  const READY = [
    ['notif', '알림', 'bell', '울림 화면과 알림을 띄우는 데 필요해요'],
    ['exact', '정확한 알람', 'alarm', '정해진 분에 울리게 해요'],
    ['fsi', '전체 화면 알림', 'phone', '잠금 화면 위에 울림 화면을 띄워요'],
    ['battery', '배터리 최적화 예외', 'battery', '제조사 절전 기능이 알람을 늦추지 않게 해요'],
    ['volume', '알람 음량', 'speaker', '음량이 0이면 소리가 나지 않아요'],
    ['dnd', '방해 금지 예외', 'moon', '방해 금지 중에도 알람이 울리게 해요']
  ];
  function readinessList() {
    const r = S().readiness;
    return h('div.list', null,
      READY.map(([k, t, ic, why]) => h('div.row.ready-row', null,
        h('span.sq-ic.sm.' + (r[k] ? 'hue-ok' : 'hue-warn'), { 'aria-hidden': 'true' }, icon(r[k] ? 'check' : 'warn', 18)),
        h('span.row-main', null, h('span.row-title', null, t), h('span.row-sub', null, why)),
        r[k] ? h('span.row-value.ok', null, '정상')
          : capsule('해결', () => { r[k] = true; st.save(); A().toast(`${t}: 시스템 설정에서 허용했어요(시안)`, 'check'); A().refresh(); }, 'tint small', { 'aria-label': `${t} 해결`, 'data-k': 'fix-' + k }))),
      h('div.row.ready-row', null,
        h('span.sq-ic.sm.hue-tint', { 'aria-hidden': 'true' }, icon('speaker', 18)),
        h('span.row-main', null, h('span.row-title', null, '1분 시험 울림'), h('span.row-sub', null, S().tested ? '마지막 확인: 들렸음' : S().tested === false ? '마지막 확인: 안 들림 — 위 항목을 확인하세요' : '아직 확인하지 않았어요')),
        capsule('시작', () => act().testRing(), 'fill small', { 'aria-label': '1분 시험 울림 시작', 'data-k': 'test-start' })));
  }
  function readySheet(rec) {
    return {
      title: '울림 준비 상태', detents: ['medium', 'large'], initial: 'large',
      body: [
        rec.opts.first ? hero('check', '첫 알람을 저장했어요', '이 기기에서 제대로 울리는지 확인해요.', '.ok') : null,
        readinessList(),
        h('p.group-f', null, '권한을 거부해도 알람은 편집할 수 있어요. 예약이 성공해도 실제로 울린다는 뜻은 아니에요 — 시험 울림으로 직접 확인하세요.')
      ]
    };
  }
  function settingsSheet(rec) {
    const s = S();
    const body = [];
    if (s.account) {
      body.push(h('div.card.acct', null, avatar(s.account.name, 'hue-tint'),
        h('div.acct-main', null, h('p.acct-name', null, s.account.name), h('p.row-sub', null, 'Google 계정 · 만 16세 이상 확인함'))));
    } else {
      body.push(h('div.card.acct', null, h('span.sq-ic.lg.hue-gray', { 'aria-hidden': 'true' }, icon('person', 22)),
        h('div.acct-main', null, h('p.acct-name', null, '로그인하지 않음'), h('p.row-sub', null, '알람은 이 기기에만 저장돼요')),
        capsule('시작', () => act().startAccount(), 'tint small', { 'aria-label': '계정·그룹으로 시작(16+)', 'data-k': 'st-start' })));
    }
    body.push(section('이 기기 울림 준비 상태', readinessList()));
    if (s.account) {
      const alarmDev = s.devices.filter(d => d.type !== 'web');
      body.push(section('알람 받는 기기', h('div.list', null, s.devices.map(d => h('div.row', null,
        h('span.sq-ic.sm.hue-gray', { 'aria-hidden': 'true' }, icon(d.type === 'web' ? 'monitor' : d.type, 18)),
        h('span.row-main', null, h('span.row-title', null, d.name + (d.me ? ' · 이 기기' : '')),
          h('span.row-sub', null, d.type === 'web' ? '알람 기기 아님 · 조회·관리만' : `적용 ${d.rev} · 접속 ${d.seen}`)),
        d.type === 'web' ? null : toggle(d.receive, { label: `${d.name} 알람 받기`, k: 'dev-' + d.id, onChange: v => { d.receive = v; st.save(); A().refreshSoon(); } })))),
      `알람 받는 기기 ${alarmDev.filter(d => d.receive).length}/5대 · 5대를 넘으면 기존 기기를 직접 해제해야 해요.`));
    }
    body.push(section('형식', list(
      h('div.row', null, h('span.row-main', null, h('span.row-title', null, '24시간제')), toggle(!s.h12, { label: '24시간제', k: 'h24', onChange: v => { s.h12 = !v; st.save(); A().refreshSoon(); } })),
      row({ title: '언어', value: '한국어' }),
      row({ title: '지역 형식', value: '대한민국' }),
      row({ title: '기본 시간대', value: '서울 (GMT+9)' })), '언어와 지역 형식·시간대는 따로 정해요. 바꿔도 알람 계획은 바뀌지 않아요.'));
    body.push(section('데이터', list(
      row({ title: '내 데이터 보기·내보내기(JSON)', icon: 'download', k: 'export', chevron: true, onClick: () => A().toast(s.account ? '본인 데이터만 JSON으로 내보내요(시안)' : '로그인 전 기록은 이 기기에서만 열람·삭제해요', 'download') }),
      s.account ? row({ title: '로그아웃', k: 'logout', cls: 'tint-row', onClick: () => act().logout() }) : null,
      s.account ? h('button.row.row-btn.danger-row', {
        type: 'button', 'data-k': 'del-acct',
        onclick: () => A().alert({ title: '계정을 삭제할까요?', message: '다시 로그인해 본인을 확인한 뒤 삭제를 시작해요. 진행 상태는 이 화면과 웹에서 볼 수 있어요.', buttons: [{ label: '취소', style: 'cancel' }, { label: '삭제 시작', style: 'destructive', onClick: () => A().toast('재인증 후 삭제 요청을 접수해요(시안)', 'info') }] })
      }, h('span.row-title', null, '계정 삭제')) : null),
    '운영자·문의 이메일: 출시 전 입력'));
    return { title: '설정', left: null, right: { icon: 'check', label: '완료', onClick: () => A().closeSheet(rec) }, detents: ['medium', 'large'], initial: 'large', body };
  }

  /* ───────────── 라우터 ───────────── */
  function page(route) {
    if (route === 'today') return today();
    if (route === 'together') return together();
    if (route === 'history') return historyPage();
    if (route.startsWith('group/')) return groupDetail(route.slice(6));
    return { title: '없음', body: [] };
  }
  function sheet(route, rec) {
    const [k, a, ...rest] = route.split('/');
    switch (k) {
      case 'edit': return editSheet(route);
      case 'consent': return consentSheet(a, rest.join('/'), rec);
      case 'sharecfm': return shareConfirm(a, rec);
      case 'share': return shareSheet(a, rec);
      case 'privacy': return privacySheet(rec);
      case 'invite': return inviteSheet(a, rec);
      case 'pick': return pickSheet(a, rec);
      case 'login': return loginSheet(rec);
      case 'migrate': return migrateSheet(rec);
      case 'ready': return readySheet(rec);
      case 'settings': return settingsSheet(rec);
      default: return { title: '', body: [] };
    }
  }

  /* ───────────── 뷰어 노트(패턴 근거) ───────────── */
  const MB = id => 'https://mobbin.com/screens/' + id;
  const notes = {
    first: {
      title: '첫 시작 · 로컬 알람', items: [
        '로그인 없이 바로 쓰는 상태를 위쪽 안내 카드로 알림(무연령). 계정은 그룹이 필요할 때만 16+ 확인 → Google.',
        '빈 상태는 Fitness 공유 탭처럼 아이콘 + 한 줄 설명 + 주 버튼 하나.',
        '탭 바 옆 둥근 + 버튼 = Health의 분리된 검색 버튼 위치를 ‘알람 추가’로 사용.'
      ], motion: '경고창(16+ 확인)은 1.14배에서 줄어들며 나타남(스프링 0.32/0.84).',
      links: [['Fitness 공유 빈 상태', MB('58350124-152e-4d0e-9622-1d9ba918289c')], ['Health 요약·탭 바', MB('066a88ad-920c-4456-b25d-8882769ac385')]]
    },
    today: {
      title: '오늘', items: [
        'Large title “오늘” + 날짜 부제 → 스크롤하면 내비게이션 바 가운데 작은 제목으로 바뀜.',
        '다음 울림 카드 = Health 수면 일정 “Next / BEDTIME · WAKE UP” 2열 구조(색 라벨 + 큰 시각).',
        '준비 상태·시험 울림 = Fitness 요약 타일(제목 + 셰브런 원 + 큰 값).',
        'inset grouped 알람 목록, 행 스와이프(개인=삭제, 그룹=참여 끄기), 편집 모드(− 버튼 → 삭제 노출).',
        '배지: 꺼짐/참여 안 함/동기화 대기/원격 미확인/스누즈 중/다른 시간대.'
      ], motion: '제목 축소(스크롤 연동) · 스위치 노브 늘어남+스프링 · 행 스와이프 고무줄 · 탭 렌즈 미끄러짐.',
      links: [['Health 수면 일정 카드', MB('066a88ad-920c-4456-b25d-8882769ac385')], ['Fitness 요약 타일', MB('2745a5a7-c443-46cf-80bb-a3e7b72ff8f7')], ['Fitness 편집 모드', MB('9a5e7104-18ad-48ab-a41f-34a3a292b7a1')], ['Fitness 축소 제목', MB('5b8d5290-6c52-436f-bac3-9d0a531db829')]]
    },
    edit: {
      title: '알람 편집(시트)', items: [
        'Health “Edit Your Schedule” 시트: 왼쪽 ✕(취소)·오른쪽 ✓(저장) 둥근 버튼, 중간·큰 detent.',
        '휠 피커(선택 띠 + 원통 회전) — 키보드 ↑↓·PageUp/Down, 스크린리더 spinbutton.',
        'Health “Days Active” 원형 요일 + 프리셋 알약. 다음 울림 3회 미리보기·적용 기기.',
        '소리·진동·스누즈 간격(5/10/15) = Health “Alarm Options” 묶음.',
        '변경 후 아래로 끌어 닫으면 “변경 사항을 버릴까요?” 경고(iOS 편집 시트 관례).'
      ], motion: '시트 등장 스프링(0.5/0.86) · 뒤 화면 0.93배 축소+둥근 모서리 · 손을 떼면 속도 예측으로 detent 선택.',
      links: [['Health 일정 편집 시트', MB('28866374-9954-47c7-a81f-a74a07628978')], ['Health 휠 피커', MB('57705efc-8494-4d4c-b82a-79d6035674f9')], ['Health 알람 옵션', MB('9e51cb62-dfc6-49ee-8a75-561b37378f8b')]]
    },
    editGroup: {
      title: '알람 편집 · 그룹', items: [
        '멤버는 일정(시각·요일·이름) 읽기 전용, 참여·소리·범위·수신 동의만 변경.',
        '해제/스누즈 범위는 Freeform “Who Can Access” 체크 표시 목록. ‘그룹 전체’는 해당 수신 동의를 켜야 선택 가능.',
        '원격 해제/스누즈 받기는 기본 꺼짐, 켜면 위험 설명 시트(이해 체크 전 ‘허용’ 비활성). 끄면 즉시 철회.'
      ], motion: '시트 위에 시트(동의) — 아래 시트가 0.94배로 물러남.',
      links: [['Freeform 접근 범위 체크 목록', MB('af854530-9421-448f-8111-5643eb7c2e4b')], ['Health 공유 설명 카드', MB('290f7ae3-8d10-4e07-94a5-69ea92384e15')]]
    },
    consent: {
      title: '원격 요청 동의', items: ['Health Sharing의 아이콘·제목·설명 3행 카드로 효과/늦잠 위험/철회를 설명.', '“이해했어요” 체크 전 ‘허용’ 비활성.'],
      links: [['Health 공유 설명', MB('290f7ae3-8d10-4e07-94a5-69ea92384e15')]]
    },
    ring: {
      title: '울림', items: [
        '상단 알약(카메라·알림 위치)에서 전체 화면으로 펼쳐지는 등장 — Apple의 상단 알약 모션을 Android 헤드업 알림 → 전체 화면 전환에 대응.',
        '큰 해제(흰 알약 100px)·스누즈(유리 76px) 분리, 각 버튼 아래 범위, 남은 스누즈 점 3개.',
        '항상 “이 기기만 해제”. 오프라인·원격 미확인 안내, 10분 자동 종료 카운트다운, 잠금 화면은 ‘알람’만.'
      ], motion: '펼침 스프링(0.55/0.74) + 내용 흐림→선명 · 해제/스누즈 시 알약으로 되돌아가 결과 표시(스누즈는 남은 시간 유지).',
      links: [['Health 알람 옵션(스누즈)', MB('9e51cb62-dfc6-49ee-8a75-561b37378f8b')]]
    },
    together: {
      title: '함께 · 그룹 목록', items: [
        '받은 초대 카드 → 내 그룹 inset 목록(Freeform 사이드바처럼 색 둥근 사각 아이콘 + 요약 + 셰브런).',
        '새 그룹 = 입력란 있는 경고창. “그룹에 공유되는 정보 보기…” = Fitness “See how your data is managed…” 링크.',
        '비로그인은 Fitness 공유 빈 상태 카드.'
      ], motion: '그룹 상세로 푸시(임계 감쇠 0.42), 왼쪽 가장자리에서 끌면 손가락을 따라 뒤로.',
      links: [['Freeform 목록', MB('c387049f-6477-4a79-8bfe-b4e57e504eeb')], ['Fitness 공유 시작', MB('30f2d686-47c6-40f4-a2ed-cbaffe6f7948')], ['Health 공유 탭', MB('6b4927d5-0a55-4fba-a648-c37915e7c640')]]
    },
    group: {
      title: '그룹 상세', items: [
        '지금 회차: 공개 멤버의 해제/스누즈/그룹 명령 적용, 비공개 멤버는 ‘비공개’, 미응답은 비난 없이 ‘아직 기록 없음’.',
        '멤버 목록 + “멤버 초대”(Freeform 공유 시트의 “Share With More People”), 파괴적 동작 “그룹 나가기”는 별도 묶음 빨간 글자.',
        '응답 공개 토글(기본 꺼짐) → 켤 때 설명 시트.'
      ], motion: '나가기 확인 경고창(1.14배→1) · 공개 설명 시트(스프링 0.5/0.86).',
      links: [['Freeform 참여자·중단', MB('41d21b7f-6d0b-4a1a-b6b1-9444e1de1bc4')], ['Freeform 제거 확인', MB('425bf13a-f4a3-43a1-a50e-d628eb12ea1d')]]
    },
    invite: {
      title: '초대 미리보기 → 알람 고르기', items: [
        '그룹 아이콘·이름·초대자 + 멤버/알람/만료 3칸, Health Sharing식 약속 3행(직접 켜기/공개 기본 꺼짐/원격은 허용할 때만).',
        '표시 이름 입력 → 가입(비로그인이면 16+ → Google) → 같은 시트 안에서 다음 단계로 푸시 → 모든 알람 꺼진 상태에서 고름.'
      ], motion: '시트 안 푸시 전환(같은 내비게이션 스프링).',
      links: [['Health Sharing 소개', MB('290f7ae3-8d10-4e07-94a5-69ea92384e15')], ['Freeform 공유 옵션', MB('325616d3-4c6b-41f5-bcfa-148fab48c77b')]]
    },
    history: {
      title: '기록', items: [
        'Fitness “Sessions”: large title + 필터 알약 + 날짜 섹션 머리 + 카드 행(아이콘·제목·값·날짜).',
        '해제/스누즈/자동 종료(미응답)/결과 미확인/그룹 명령 적용/시험 울림, 출처(이 기기/계정).',
        '제안: 최근 7일 요약 띠(Fitness 주간 링을 점으로 단순화).'
      ], motion: '필터 칩 선택 전환은 색만(짧은 디졸브).',
      links: [['Fitness 세션 목록', MB('3f697e63-4a88-41b8-afb6-fdb4207ecb1e')], ['Fitness 주간 링', MB('527bed87-fe98-4e4d-b778-b635c9475df5')]]
    },
    settings: {
      title: '설정 · 준비 상태', items: [
        '시트(중간·큰 detent), 계정 카드 → 준비 상태 → 기기(5대 제한, 웹은 알람 기기 아님) → 형식 → 데이터.',
        '문제 항목만 ‘해결’ 버튼, 1분 시험 울림 → “실제로 들렸나요?” 확인으로만 성공 기록.'
      ], motion: '시험 울림 → 울림 펼침 → 해제 → 경고창.',
      links: [['Health 데이터 원본·접근', MB('ba75ff57-2c2d-4179-bc71-b93e901118fe')], ['Health 공유 불가 경고', MB('c3e3417c-4e7c-41d1-a210-9245dea079eb')]]
    },
    web: {
      title: '웹 · 일정', items: ['상단 얇은 반투명 글로벌 바 + 고정 배너 + 사이드바(source list) + inset 표.', '해제·스누즈 버튼 없음. 저장 → Android 적용 대기 → 적용됨.'],
      links: [['Apple 웹 글로벌 내비게이션', MB('713e0860-2b8f-4009-b004-09bd87560962')]]
    }
  };

  LA.screens = { page, sheet, ring, notes };
})(window.LA);
