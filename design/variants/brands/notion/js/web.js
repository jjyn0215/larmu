/* 웹 관리(React 대상, 데스크톱 1280). Notion 웹의 사이드바 + 문서 + 데이터베이스 뷰 + 사이드 피크 + 공유 팝오버.
   웹은 일정·참여·그룹·계정/데이터 관리와 허용된 현황 조회만 — 울림·해제·스누즈 UI는 어디에도 없다(FR-029). */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, pageIcon, tag, sw, avatar, prop, callout, btn, iconBtn, proposal } = LA.dom;
  const S = LA.store;
  const ui = () => LA.ui, act = () => LA.act;
  const W = () => LA.app.web;
  const go = (page, extra) => LA.webNav.go(page, extra);

  function timeTxt(hh, mm) { return h('span.tnum', S.fmtTime(hh, mm)); }
  function belong(a) {
    if (a.kind === 'personal') return tag('개인', 'gray', 'user');
    const g = S.group(a.groupId);
    return tag(g ? g.name : '그룹', g ? g.icon.color : 'sky', 'users');
  }
  function applyTag(a) {
    if (!S.isActive(a)) return tag('예약 없음', 'gray');
    if (a.applied === 'saving') return tag('저장됨 · 적용 대기', 'sand', 'pending');
    if (a.applied === 'pending') return tag('적용 대기 · 0/2', 'sand', 'pending');
    if (a.applied === 'partial') return tag('1/2 기기 적용', 'sand', 'pending');
    return tag(`적용됨 · r${a.rev}`, 'sage', 'check');
  }
  function permTag(a) {
    if (a.kind === 'personal') return tag('내 알람', 'gray', 'user');
    return S.canEditSchedule(a) ? tag('편집 가능', 'sky', 'edit') : tag('보기·참여만', 'gray', 'lock');
  }
  function nextTxt(a) {
    if (!S.isActive(a)) return h('span.muted', '—');
    const n = S.nextRing(a);
    return n ? h('span', `${S.relDay(n)} ${S.fmtTime(n.getHours(), n.getMinutes())}`) : h('span.muted', '—');
  }
  function activeSw(a) {
    const on = S.isActive(a);
    return sw(on, a.kind === 'personal' ? `${a.name} 켜기` : `${a.name}에 내 참여`, v => act().toggleAlarm(a.id, v), { small: true });
  }
  function filtered() {
    const f = W().filter;
    let list = S.s.alarms.slice();
    if (f === 'personal') list = list.filter(a => a.kind === 'personal');
    else if (f !== 'all') list = list.filter(a => a.groupId === f);
    if (W().sort === 'name') list.sort((x, y) => (x.name || '').localeCompare(y.name || '', 'ko'));
    else list.sort((x, y) => (x.hour * 60 + x.min) - (y.hour * 60 + y.min));
    return list;
  }
  function vtabs(label, items, cur, onPick) {
    return h('div', { class: 'vtabs vtabs-web', role: 'radiogroup', 'aria-label': label }, items.map(it => h('button', {
      type: 'button', role: 'radio', class: 'vtab' + (it.id === cur ? ' on' : ''), 'aria-checked': it.id === cur ? 'true' : 'false',
      onclick: () => { if (it.id !== cur) onPick(it.id); }
    }, icon(it.icon), h('span', it.label))));
  }
  function swapView(fn) { LA.motion.viewSwap(() => { fn(); LA.webNav.refresh(); }, () => document.querySelector('.wview')); }

  /* ════════ 셸 ════════ */
  function sidebar() {
    const s = S.s, cur = W().page;
    const item = (id, ic, label, extra) => h('button', {
      type: 'button', class: 'wsi' + (cur === id && (!extra || W().groupId === extra) ? ' on' : ''), 'aria-current': cur === id && (!extra || W().groupId === extra) ? 'page' : null,
      onclick: () => go(id, extra ? { groupId: extra } : null)
    }, typeof ic === 'string' ? icon(ic) : ic, h('span', label));
    return h('aside', { class: 'wside', 'aria-label': '사이드바' },
      h('button', { type: 'button', class: 'ws-switch', 'aria-haspopup': 'menu', onclick: e => wsMenu(e.currentTarget) },
        avatar('나', { size: 's' }), h('span.ws-name', '나의 Let’s alarm'), icon('chevUD')),
      h('nav', { class: 'wsn', 'aria-label': '관리 메뉴' },
        item('schedule', 'alarm', '일정'), item('history', 'history', '기록'), item('devices', 'phone', '기기'), item('account', 'gear', '계정·데이터')),
      h('div.wsn-label', '그룹'),
      h('nav', { class: 'wsn', 'aria-label': '그룹' },
        s.groups.map(g => item('group', pageIcon(g.icon, 's'), g.name, g.id)),
        h('button', { type: 'button', class: 'wsi wsi-add', onclick: () => newGroup() }, icon('plus'), h('span', '새 그룹'))),
      h('div.ws-card', h('div.ws-card-t', icon('phone'), '알람은 Android 앱이 울려요'), h('p', '휴대폰에서 1분 시험 울림으로 실제 소리를 확인하세요. 이 브라우저는 울리지 않아요.')));
  }
  function wsMenu(anchor) {
    ui().menu(anchor, [
      { header: '나 · Google 계정' },
      { label: '계정·데이터', icon: 'gear', onSelect: () => go('account') },
      { label: '앱 화면으로 보기(시안)', icon: 'phone', onSelect: () => LA.app.setMode('app') },
      { divider: true },
      { label: '로그아웃', icon: 'logout', danger: true, onSelect: () => act().logout() }
    ], { label: '계정 메뉴' });
  }
  function newGroup() {
    let name = '';
    ui().dialog(close => {
      const ok = btn('만들기', () => { if (!name.trim()) return; close(); act().createGroup(name.trim(), true); }, 'btn-primary');
      ok.disabled = true;
      return [h('h2.dlg-title', '새 그룹'), h('p.dlg-body', '내가 Owner가 돼요. 멤버는 초대 링크로 들어오고, 알람은 각자 골라 켜요.'),
        h('label.field', h('span.field-l', '그룹 이름'), h('input', { class: 'input', type: 'text', maxlength: '30', placeholder: '예: 아침 운동', oninput: e => { name = e.target.value; ok.disabled = !name.trim(); } })),
        h('div.dlg-actions.row', btn('취소', close, 'btn-secondary'), ok)];
    }, { label: '새 그룹 만들기' });
  }
  function topbar() {
    const p = W().page, g = p === 'group' ? S.group(W().groupId) : null;
    const crumbs = { schedule: '일정', history: '기록', devices: '기기', account: '계정·데이터', group: g ? g.name : '그룹' };
    return h('header.wtop',
      h('nav', { class: 'crumbs', 'aria-label': '위치' }, h('span', '나의 Let’s alarm'), icon('chevR'), g ? pageIcon(g.icon, 's') : null, h('span', { 'aria-current': 'page' }, crumbs[p])),
      h('div.wtop-r',
        h('span.wtop-sync', LA.app.view.offline ? '연결 끊김 · 저장할 수 없어요' : `서버 기준 · ${S.s.lastSync} 동기화`),
        g ? h('button', { type: 'button', class: 'btn btn-text', 'aria-haspopup': 'dialog', onclick: e => sharePopover(e.currentTarget, g) }, icon('share'), h('span', '공유')) : null));
  }
  function banner() {
    return h('div', { class: 'wbanner', role: 'note' }, icon('bellOff'),
      h('span', h('strong', '이 브라우저는 알람을 울리지 않아요.'), ' 해제·스누즈는 Android 앱에서만 할 수 있어요. 웹은 일정·참여·그룹 관리와 현황 조회용이에요.'));
  }
  function docHead(ic, title, desc, cover) {
    return h('header', { class: 'wph' + (cover ? ' has-cover' : '') },
      cover ? h('div', { class: 'cover cover-web', style: { background: `var(--cover-${cover})` }, 'aria-hidden': 'true' }) : null,
      h('div.wph-in', ic ? h('div.wph-icon', pageIcon(ic, cover ? 'xl' : 'l')) : null, h('h1', { class: 'wph-title', tabindex: '-1' }, title), desc ? h('p.wph-desc', desc) : null));
  }

  /* ════════ W1 일정 데이터베이스 ════════ */
  function schedule() {
    const w = W();
    const list = filtered();
    const filterLabel = w.filter === 'all' ? '전체' : w.filter === 'personal' ? '개인' : (S.group(w.filter) || {}).name;
    const tools = h('div.dbbar',
      vtabs('일정 보기', [{ id: 'table', label: '표', icon: 'table' }, { id: 'board', label: '보드', icon: 'board' }, { id: 'calendar', label: '캘린더', icon: 'calendar' }, { id: 'list', label: '목록', icon: 'list' }],
        w.view, id => swapView(() => { w.view = id; })),
      h('div.dbbar-r',
        h('button', { type: 'button', class: 'btn btn-ghost btn-small' + (w.filter !== 'all' ? ' active' : ''), 'aria-haspopup': 'menu', onclick: e => filterMenu(e.currentTarget) }, icon('filter'), h('span', '소속: ' + filterLabel)),
        h('button', { type: 'button', class: 'btn btn-ghost btn-small', 'aria-haspopup': 'menu', onclick: e => sortMenu(e.currentTarget) }, icon('sort'), h('span', w.sort === 'name' ? '이름순' : '시각순')),
        btn('새 일정', () => openPeek('new'), 'btn-primary btn-small', 'plus')));
    let body;
    if (w.view === 'board') body = boardView(list);
    else if (w.view === 'calendar') body = calendarView(list);
    else if (w.view === 'list') body = listView(list);
    else body = tableView(list);
    return h('div.wpage.wpage-db',
      docHead({ glyph: 'alarm', color: 'gray' }, '일정', '다음 울림은 서버가 계산한 값이에요. 각 일정이 Android 기기에 적용됐는지 함께 보여 줘요.'),
      tools, h('div', { class: 'wview', style: { viewTransitionName: 'dbview' } }, body));
  }
  function filterMenu(anchor) {
    const w = W();
    const opts = [['all', '전체'], ['personal', '개인']].concat(S.s.groups.map(g => [g.id, g.name]));
    ui().menu(anchor, [{ header: '소속' }].concat(opts.map(([id, l]) => ({ label: l, checked: w.filter === id, onSelect: () => swapView(() => { w.filter = id; }) }))), { label: '소속 필터' });
  }
  function sortMenu(anchor) {
    const w = W();
    ui().menu(anchor, [{ header: '정렬' }, { label: '시각순', checked: w.sort !== 'name', onSelect: () => swapView(() => { w.sort = 'time'; }) }, { label: '이름순', checked: w.sort === 'name', onSelect: () => swapView(() => { w.sort = 'name'; }) }], { label: '정렬' });
  }
  const COLS = [['type', '이름'], ['alarm', '시각'], ['repeat', '반복'], ['select', '소속'], ['checkbox', '켜기·참여'], ['calendar', '다음 울림'], ['sync', 'Android 적용'], ['key', '권한']];
  function nameCell(a) {
    return h('button', { type: 'button', class: 'cell-name', onclick: () => openPeek(a.id), 'aria-label': `${a.name || '이름 없는 알람'} 열기` },
      pageIcon(a.icon, 's'), h('span.cn-t', a.name || '이름 없는 알람'), h('span.cn-open', icon('peek'), '열기'));
  }
  function tableView(list) {
    if (!list.length) return emptyDb();
    return h('div.tablewrap', h('table', { class: 'dbt' },
      h('thead', h('tr', COLS.map(([ic, l]) => h('th', { scope: 'col' }, h('span.th', icon(ic), l))))),
      h('tbody', list.map(a => h('tr', { class: (W().peek && W().peek.id === a.id ? 'sel ' : '') + (S.isActive(a) ? '' : 'dim'), dataset: { id: a.id } },
        h('td', nameCell(a)), h('td.tnum', S.fmtTime(a.hour, a.min)), h('td', S.daysLabel(a.days)), h('td', belong(a)),
        h('td', activeSw(a)), h('td', nextTxt(a)), h('td', { class: 'td-apply' }, applyTag(a)), h('td', permTag(a)))))),
      h('div.dbfoot', h('button', { type: 'button', class: 'addrow', onclick: () => openPeek('new') }, icon('plus'), h('span', '새 일정')), h('span.muted', `${list.length}개`)));
  }
  function boardView(list) {
    const cols = [{ id: 'personal', title: '개인', color: 'gray', items: list.filter(a => a.kind === 'personal'), can: true }]
      .concat(S.s.groups.map(g => ({ id: g.id, title: g.name, color: g.icon.color, items: list.filter(a => a.groupId === g.id), can: g.role !== 'member' })));
    return h('div.board', cols.map(c => h('section', { class: 'bcol c-' + c.color, 'aria-label': c.title },
      h('div.bcol-h', tag(c.title, c.color), h('span.tgl-count', String(c.items.length))),
      c.items.map(a => h('button', { type: 'button', class: 'bcard' + (S.isActive(a) ? '' : ' dim'), onclick: () => openPeek(a.id) },
        h('span.bcard-t', pageIcon(a.icon, 's'), a.name || '이름 없는 알람'),
        h('span.bcard-time', S.fmtTime(a.hour, a.min)),
        h('span.bcard-d', S.daysLabel(a.days)),
        h('span.bcard-tags', applyTag(a), a.kind === 'group' && !a.join ? tag('참여 안 함', 'gray') : null, a.kind === 'personal' && !a.enabled ? tag('꺼짐', 'gray') : null))),
      c.can ? h('button', { type: 'button', class: 'addrow', onclick: () => openPeek('new', c.id === 'personal' ? null : c.id) }, icon('plus'), h('span', '새 일정')) : h('p.bcol-note', icon('lock'), '일정은 Owner·Admin이 추가해요'))));
  }
  function calendarView(list) {
    const now = new Date();
    const mon = new Date(now); mon.setHours(0, 0, 0, 0); mon.setDate(mon.getDate() - S.dayIdx(now));
    const days = [...Array(7)].map((_, i) => { const d = new Date(mon); d.setDate(mon.getDate() + i); return d; });
    const showOff = W().calOff;
    const items = list.filter(a => showOff || S.isActive(a));
    const end = days[6];
    return h('div.wcal',
      h('div.wcal-h', h('strong', `${mon.getMonth() + 1}월 ${mon.getDate()}일 – ${end.getMonth() + 1}월 ${end.getDate()}일`),
        h('label.chk', h('input', { type: 'checkbox', checked: !!showOff, onchange: e => swapView(() => { W().calOff = e.target.checked; }) }), h('span', '꺼진 일정도 보기'))),
      h('div', { class: 'wcal-grid', role: 'table', 'aria-label': '이번 주 일정' },
        days.map((d, i) => {
          const today = d.toDateString() === now.toDateString();
          const evs = items.filter(a => a.days.some(Boolean) ? a.days[i] : today).sort((x, y) => (x.hour * 60 + x.min) - (y.hour * 60 + y.min));
          return h('div', { class: 'wcal-col' + (today ? ' today' : ''), role: 'cell' },
            h('div.wcal-dh', h('span.wcal-w', S.DAY_SHORT[i]), h('span.wcal-n', String(d.getDate()))),
            evs.map(a => h('button', { type: 'button', class: 'ev c-' + (a.icon.color) + (S.isActive(a) ? '' : ' off'), onclick: () => openPeek(a.id), 'aria-label': `${S.DAY_FULL[i]} ${S.fmtTime(a.hour, a.min)} ${a.name}` },
              h('span.ev-time', S.fmtTime(a.hour, a.min)), h('span.ev-n', a.name || '이름 없는 알람'))));
        })),
      h('p.muted.small', '서울 시간 기준 · 실제 울림은 각 Android 기기가 자기 시간대로 계산해요.'));
  }
  function listView(list) {
    if (!list.length) return emptyDb();
    return h('div.wlist', list.map(a => h('button', { type: 'button', class: 'wli' + (S.isActive(a) ? '' : ' dim'), onclick: () => openPeek(a.id) },
      pageIcon(a.icon, 's'), h('span.wli-n', a.name || '이름 없는 알람'), h('span.wli-sp'),
      h('span.tnum.wli-t', S.fmtTime(a.hour, a.min)), h('span.wli-d', S.daysLabel(a.days)), belong(a), applyTag(a))));
  }
  function emptyDb() {
    return h('div.empty', h('span.empty-ic', icon('alarm')), h('p.empty-t', '일정이 없어요'), h('p.empty-d', '필터를 바꾸거나 새 일정을 만들어요.'), h('div.empty-a', btn('새 일정', () => openPeek('new'), 'btn-link', 'plus')));
  }

  /* ── 사이드 피크(오른쪽 문서 패널) ── */
  function openPeek(id, groupId) {
    const base = id === 'new' ? null : S.alarmById(id);
    const draft = JSON.parse(JSON.stringify(base || S.alarm({ hour: 7, min: 0, name: '', icon: { glyph: 'alarm', color: 'gray' }, kind: groupId ? 'group' : 'personal', groupId: groupId || null, join: false })));
    const wasOpen = !!W().peek;
    W().peek = { id: id === 'new' ? 'new' : id, draft, isNew: id === 'new' };
    LA.webNav.refresh();
    const el = document.querySelector('.peek');
    if (el && !wasOpen) LA.motion.peekIn(el);
    const t = el && el.querySelector('.peek-title');
    if (t) t.focus();
  }
  LA.openPeek = openPeek;
  function closePeek() {
    const el = document.querySelector('.peek');
    const id = W().peek && W().peek.id;
    const done = () => { W().peek = null; LA.webNav.refresh(); const b = document.querySelector(`tr[data-id="${id}"] .cell-name`); (b || document.querySelector('.wph-title')).focus(); };
    if (el) LA.motion.peekOut(el).then(done); else done();
  }
  function peek() {
    const pk = W().peek;
    if (!pk) return null;
    const d = pk.draft;
    const base = pk.isNew ? null : S.alarmById(pk.id);
    if (!pk.isNew && !base) { W().peek = null; return null; }
    const can = pk.isNew || S.canEditSchedule(base);
    const off = LA.app.view.offline;
    const g = d.kind === 'group' ? S.group(d.groupId) : null;
    const re = () => LA.webNav.refresh();
    const timeField = h('div', { class: 'wtime', role: 'group', 'aria-label': '시각' },
      h('input', { class: 'input input-num', type: 'number', min: '0', max: '23', value: S.pad(d.hour), 'aria-label': '시(0–23)', disabled: !can || null, onchange: e => { const v = Math.round(+e.target.value); if (Number.isFinite(v)) { d.hour = ((v % 24) + 24) % 24; re(); } } }),
      h('span', ':'),
      h('input', { class: 'input input-num', type: 'number', min: '0', max: '59', value: S.pad(d.min), 'aria-label': '분', disabled: !can || null, onchange: e => { const v = Math.round(+e.target.value); if (Number.isFinite(v)) { d.min = ((v % 60) + 60) % 60; re(); } } }));
    const days = h('div', { class: 'days days-web', role: 'group', 'aria-label': '반복 요일' }, S.DAY_SHORT.map((l, i) => h('button', {
      type: 'button', class: 'day' + (d.days[i] ? ' on' : ''), 'aria-pressed': d.days[i] ? 'true' : 'false', 'aria-label': S.DAY_FULL[i], disabled: !can || null,
      onclick: () => { d.days[i] = !d.days[i]; re(); }
    }, l)));
    const zoneSel = h('select', { class: 'input', 'aria-label': '시간대', disabled: !can || null, onchange: e => { d.zone = e.target.value; re(); } },
      S.ZONES.map(z => { const o = h('option', { value: z.id }, `${z.label} (${z.off})`); if (z.id === d.zone) o.selected = true; return o; }));
    let kindVal;
    if (pk.isNew) {
      kindVal = h('select', { class: 'input', 'aria-label': '소속', onchange: e => { const v = e.target.value; if (v === 'personal') { d.kind = 'personal'; d.groupId = null; } else { d.kind = 'group'; d.groupId = v; d.join = false; } re(); } },
        [['personal', '개인']].concat(S.s.groups.filter(x => x.role !== 'member').map(x => [x.id, '그룹 · ' + x.name])).map(([v, l]) => { const o = h('option', { value: v }, l); if ((d.kind === 'personal' ? 'personal' : d.groupId) === v) o.selected = true; return o; }));
    } else kindVal = h('span.inline', belong(d), h('span.lock-note', icon('lock'), '바꿀 수 없어요'));
    const next = S.nextThree(d);
    const status = base ? applyTag(base) : tag('새 일정', 'gray');
    status.classList.add('peek-status');
    return h('aside', { class: 'peek', role: 'dialog', 'aria-modal': 'false', 'aria-label': (d.name || '일정') + ' 사이드 피크' },
      h('div.peek-bar', iconBtn('close', '사이드 피크 닫기', closePeek), h('span.peek-crumb', g ? g.name : '개인', ' / ', d.name || '새 일정'), h('span.peek-sp'), status),
      h('div.peek-body',
        h('div.peek-icon', pageIcon(d.icon, 'l')),
        can ? h('input', { class: 'peek-title', type: 'text', value: d.name, placeholder: '제목 없음', 'aria-label': '일정 이름', maxlength: '40', oninput: e => { d.name = e.target.value; } })
          : h('h2', { class: 'peek-title ro', tabindex: '-1' }, d.name),
        !can ? h('div.access-line', avatar('나', { size: 's' }), h('span', '보기·참여만 가능해요 — 일정은 ', h('strong', g.name), '의 Owner·Admin이 바꿔요.')) : null,
        h('div.props.props-web',
          prop('alarm', '시각', timeField),
          h('div.prop.prop-block', h('span.prop-k', icon('repeat'), h('span', '반복')), h('div.prop-v', days)),
          prop('globe', '시간대', zoneSel),
          prop('select', '소속', kindVal),
          base ? prop('checkbox', d.kind === 'personal' ? '켜기' : '내 참여', null, { trailing: activeSw(base), cls: 'prop-sw' }) : null,
          d.kind === 'group' && base ? prop('stop', '해제하면', h('span.inline', S.SCOPE[base.dismissScope], h('span.lock-note', icon('phone'), 'Android 앱에서 바꿔요'))) : null,
          d.kind === 'group' && base ? prop('snooze', '스누즈하면', h('span.inline', S.SCOPE[base.snoozeScope], h('span.lock-note', icon('phone'), 'Android 앱에서 바꿔요'))) : null,
          d.kind === 'group' && base ? prop('shield', '원격 받기', h('span.inline', `해제 ${base.allowRemoteDismiss ? '켜짐' : '꺼짐'} · 스누즈 ${base.allowRemoteSnooze ? '켜짐' : '꺼짐'}`, h('span.lock-note', icon('phone'), '위험 설명 확인은 앱에서'))) : null,
          prop('calendar', '다음 울림(서버)', next.length ? h('span.next3', next.map(n => h('span', `${S.relDay(n)} ${S.fmtTime(n.getHours(), n.getMinutes())}`))) : '울림 없음'),
          base ? prop('sync', 'Android 적용', h('div.devs', S.s.devices.filter(x => x.type !== 'web').map(dv => h('span.dev', icon(dv.type), dv.name, ' ',
            base.applied === 'all' || (base.applied === 'partial' && dv.me) ? tag('r' + base.rev + ' 적용', 'sage', 'check') : tag('대기', 'sand', 'pending'))))) : null),
        can ? h('div.peek-actions',
          btn(pk.isNew ? '만들기' : '저장', () => act().webSave(), 'btn-primary', null, { disabled: off || null }),
          btn('취소', closePeek, 'btn-secondary'),
          base && base.kind === 'personal' ? btn('삭제', () => act().webDelete(base.id), 'btn-danger-text', 'trash') : null,
          off ? h('span.muted.small', '연결되면 저장할 수 있어요') : null) : null,
        base && base.kind === 'group' && g ? h('div', h('h3.h3', '변경 내역'), h('div.cmts', g.log.slice(0, 3).map(LA.logItem))) : null,
        h('p.muted.small.peek-note', icon('bellOff'), '이 화면에는 해제·스누즈 버튼이 없어요. 울림은 Android 기기에서만 다뤄요.')));
  }

  /* ════════ W2 그룹 공유·권한 ════════ */
  function roleMenu(anchor, g, m) {
    ui().menu(anchor, ['owner', 'admin', 'member'].map(r => ({
      label: S.ROLE[r], desc: S.ROLE_DESC[r], checked: m.role === r,
      onSelect: () => {
        if (r === m.role) return;
        if (r === 'owner') {
          ui().dialog(close => [h('h2.dlg-title', `${m.name}님에게 소유권을 넘길까요?`), h('p.dlg-body', `${m.name}님이 수락해야 이전돼요. 이전되면 나는 Admin이 돼요.`),
            h('div.dlg-actions.row', btn('취소', close, 'btn-secondary'), btn('이전 요청 보내기', () => { close(); ui().toast(`${m.name}님에게 이전 요청을 보냈어요`, { icon: 'send' }); }, 'btn-primary'))], { label: '소유권 이전', role: 'alertdialog' });
        } else act().setRole(g.id, m.id, r);
      }
    })).concat([{ divider: true }, { note: '역할은 일정 관리 권한이에요. 원격 해제·스누즈는 멤버가 알람마다 직접 허용해야 해요.' }]), { label: `${m.name} 역할` });
  }
  function sharePopover(anchor, g) {
    ui().menu(anchor, null, {
      label: '공유', wide: true, align: 'right', build: close => [
        h('div.sp-tabs', h('span.sp-tab.on', `멤버 ${g.members.length}명`)),
        h('div.sp-list', g.members.map(m => h('div.sp-row', avatar(m.name), h('span.sp-txt', h('span', m.name, m.me ? h('span.you', ' (나)') : null), h('span.person-d', '응답 ' + (m.share ? '공개' : '비공개'))),
          !m.me && g.role === 'owner' ? h('button', { type: 'button', class: 'btn btn-text btn-small', onclick: e => { close(); roleMenu(document.querySelector(`[data-mid="${m.id}"]`) || anchor, g, m); } }, S.ROLE[m.role], icon('chevD')) : h('span.sp-role', S.ROLE[m.role])))),
        h('div.sp-label', '일반 접근'),
        h('div.sp-row', h('span.pi.pi-m.c-gray', icon(g.link.on ? 'link' : 'lock')), h('span.sp-txt', h('span', g.link.on ? '초대 링크가 있는 사람' : '초대받은 사람만'), h('span.person-d', g.link.on ? `미리보기 후 가입 · ${g.link.expires} 후 만료` : '초대 링크가 꺼져 있어요'))),
        h('div.sp-foot', h('span.muted.small', icon('info'), '링크만으로는 가입되지 않아요'), btn('링크 복사', () => { close(); ui().toast('초대 링크를 복사했어요', { icon: 'link' }); }, 'btn-secondary btn-small', 'link', { disabled: !g.link.on || null }))
      ]
    });
  }
  function group() {
    const g = S.group(W().groupId);
    if (!g) return h('div.wpage', docHead(null, '그룹을 찾을 수 없어요'));
    const me = g.members.find(m => m.me);
    const ga = S.s.alarms.filter(a => a.groupId === g.id);
    const cur = g.current && S.alarmById(g.current.alarmId);
    const canLink = g.role !== 'member';
    const page = h('div.wpage.wpage-doc',
      docHead(g.icon, g.name, null, g.cover),
      h('div.props.props-web.wdoc',
        prop('key', '내 역할', h('span.inline', tag(S.ROLE[g.role], 'gray'), h('span.muted.small', S.ROLE_DESC[g.role]))),
        prop('users', '멤버', `${g.members.length}명 · 20명까지`),
        prop('eye', '내 응답 공개', null, { trailing: sw(me.share, '내 해제·스누즈를 그룹에 공개', v => act().setShare(g.id, v), { small: true }), cls: 'prop-sw' }),
        prop('alarm', '그룹 알람', `${ga.length}개 · 내 참여 ${ga.filter(a => a.join).length}개`),
        prop('calendar', '만든 날', g.created)));

    page.append(h('section.wsec.wdoc',
      h('div.wsec-h', h('h2.h2', '멤버와 권한'), h('button', { type: 'button', class: 'btn btn-secondary btn-small', onclick: e => sharePopover(e.currentTarget, g) }, icon('share'), h('span', '공유'))),
      h('div.tablewrap', h('table.dbt.dbt-people',
        h('thead', h('tr', [['user', '멤버'], ['key', '역할'], ['eye', '응답 공개'], ['checkbox', '참여 알람']].map(([ic, l]) => h('th', { scope: 'col' }, h('span.th', icon(ic), l))))),
        h('tbody', g.members.map(m => h('tr',
          h('td', h('span.inline', avatar(m.name, { size: 's' }), h('span', m.name), m.me ? h('span.you', '(나)') : null)),
          h('td', !m.me && g.role === 'owner'
            ? h('button', { type: 'button', class: 'btn btn-ghost btn-small rolebtn', 'aria-haspopup': 'menu', 'aria-label': `${m.name} 역할: ${S.ROLE[m.role]} — 바꾸기`, dataset: { mid: m.id }, onclick: e => roleMenu(e.currentTarget, g, m) }, h('span', S.ROLE[m.role]), icon('chevD'))
            : h('span', S.ROLE[m.role])),
          h('td', m.me ? sw(m.share, '내 응답 공개', v => act().setShare(g.id, v), { small: true }) : m.share ? tag('공개', 'sage', 'eye') : tag('비공개', 'gray', 'lock')),
          h('td.tnum', `${m.joined != null ? m.joined : 0} / ${ga.length}`)))))),
      callout('shield', [h('strong', '역할은 일정 관리 권한이에요.'), h('span.co-sub', 'Owner·Admin이어도 다른 멤버의 알람을 끌 수 없어요. 원격 해제·스누즈는 각 멤버가 알람마다 직접 허용한 경우에만 적용돼요.')])));

    page.append(h('section.wsec.wdoc',
      h('div.wsec-h', h('h2.h2', '초대 링크')),
      h('div.props.props-web',
        prop('link', '초대 링크', null, { trailing: sw(g.link.on, '초대 링크 켜기', v => act().setLink(g.id, { on: v }), { small: true, disabled: !canLink }), cls: 'prop-sw' }),
        g.link.on ? prop('pending', '만료', h('span.inline', h('select', { class: 'input input-inline', 'aria-label': '링크 만료', disabled: !canLink || null, onchange: e => act().setLink(g.id, { expires: e.target.value }) },
          ['1일', '3일', '7일'].map(x => { const o = h('option', { value: x }, x + ' 후'); if (x === g.link.expires) o.selected = true; return o; })), proposal('기간 선택'))) : null),
      g.link.on ? h('div.linkrow-web', h('div.linkfield', icon('link'), h('span', 'letsalarm.app/i/••••-7KQ2')),
        btn('링크 복사', () => ui().toast('초대 링크를 복사했어요', { icon: 'link' }), 'btn-secondary btn-small', 'link'),
        canLink ? btn('링크 회수', () => { act().setLink(g.id, { on: false }); ui().toast('링크를 회수했어요 · 이미 보낸 링크는 열리지 않아요', { icon: 'lock' }); }, 'btn-danger-text btn-small') : null) : null,
      h('p.muted.small', canLink ? '링크만으로는 가입되지 않아요. 미리보기에서 가입을 확인하고, 알람은 모두 꺼진 채 시작해요.' : '초대 링크는 Owner·Admin이 만들고 회수해요.')));

    if (cur) {
      const hidden = g.members.filter(m => !m.me && !m.share).length;
      page.append(h('section.wsec.wdoc',
        h('div.wsec-h', h('h2.h2', '현재 회차 응답'), h('span.muted.small', `${cur.name} · ${S.fmtTime(cur.hour, cur.min)} · ${g.current.updated} 업데이트 · 조회 전용`)),
        h('div.tablewrap', h('table.dbt.dbt-people',
          h('thead', h('tr', h('th', { scope: 'col' }, h('span.th', icon('user'), '멤버')), h('th', { scope: 'col' }, h('span.th', icon('select'), '상태')))),
          h('tbody', g.members.map(m => h('tr', h('td', h('span.inline', avatar(m.name, { size: 's' }), m.name, m.me ? h('span.you', '(나)') : null)),
            h('td', m.me ? (cur.join ? LA.statusTag(m.status) : tag('참여 안 함', 'gray')) : m.share ? LA.statusTag(m.status) : tag('비공개', 'gray', 'lock'))))))),
        h('p.muted.small', `${hidden ? hidden + '명은 응답을 공개하지 않아 ‘비공개’로 보여요. ' : ''}그룹 명령 적용은 본인의 기상 응답이 아니에요. 해제는 기상 증명이 아니에요.`)));
    }
    page.append(h('section.wsec.wdoc', h('div.wsec-h', h('h2.h2', '변경 내역')), h('div.cmts', g.log.map(LA.logItem))));
    return page;
  }

  /* ════════ W3 기록 ════════ */
  function history() {
    const v = LA.app.webHistView, f = LA.app.histFilter;
    const items = LA.filterHist(f);
    const labels = { all: '전체', dismiss: '해제', snooze: '스누즈', timeout: '미응답·미확인', applied: '그룹 명령', test: '시험' };
    const bar = h('div.dbbar',
      vtabs('기록 보기', [{ id: 'table', label: '표', icon: 'table' }, { id: 'calendar', label: '캘린더', icon: 'calendar' }], v, id => swapView(() => { LA.app.webHistView = id; })),
      h('div.dbbar-r', h('button', { type: 'button', class: 'btn btn-ghost btn-small' + (f !== 'all' ? ' active' : ''), 'aria-haspopup': 'menu',
        onclick: e => ui().menu(e.currentTarget, [{ header: '결과' }].concat(Object.entries(labels).map(([id, l]) => ({ label: l, checked: f === id, onSelect: () => swapView(() => { LA.app.histFilter = id; }) }))), { label: '결과 필터' })
      }, icon('filter'), h('span', '결과: ' + labels[f]))));
    let body;
    if (!items.length) body = h('div.empty', h('span.empty-ic', icon('history')), h('p.empty-t', '기록이 없어요'), h('p.empty-d', '필터를 바꿔 보세요.'));
    else if (v === 'calendar') body = monthView(items);
    else {
      const byDay = new Map();
      for (const e of items) { const d = new Date(e.ts); const k = d.toDateString(); if (!byDay.has(k)) byDay.set(k, { d, list: [] }); byDay.get(k).list.push(e); }
      body = h('div.tablewrap', h('table.dbt',
        h('thead', h('tr', [['alarm', '시각'], ['type', '알람'], ['select', '결과'], ['phone', '출처·범위']].map(([ic, l]) => h('th', { scope: 'col' }, h('span.th', icon(ic), l))))),
        [...byDay.values()].map(({ d, list }) => h('tbody',
          h('tr.grp', h('th', { colspan: '4', scope: 'rowgroup' }, h('span.inline', icon('caret'), `${S.relDay(d)} · ${d.getMonth() + 1}월 ${d.getDate()}일`, h('span.tgl-count', String(list.length))))),
          list.map(e => h('tr', h('td.tnum', S.fmtTs(e.ts)), h('td', h('span.inline', pageIcon({ glyph: e.glyph || 'alarm', color: 'gray' }, 's'), e.alarm)), h('td', LA.histTag(e)), h('td.muted', LA.histSub(e))))))));
    }
    return h('div.wpage.wpage-db',
      docHead({ glyph: 'history', color: 'gray' }, '기록', '이 계정의 해제·스누즈·자동 종료·미확인 기록이에요. 다른 멤버의 기록은 그룹 페이지에서 공개한 것만 보여요.'),
      bar, h('div', { class: 'wview', style: { viewTransitionName: 'dbview' } }, body),
      callout('info', '해제는 기상 증명이 아니에요. ‘그룹 명령 적용’은 다른 멤버의 해제가 내 기기에 적용된 기록이에요.'));
  }
  function monthView(items) {
    const now = new Date(), y = now.getFullYear(), m = now.getMonth();
    const lead = S.dayIdx(new Date(y, m, 1)), days = new Date(y, m + 1, 0).getDate();
    const by = {};
    for (const e of items) { const d = new Date(e.ts); if (d.getMonth() === m) (by[d.getDate()] = by[d.getDate()] || []).push(e); }
    const cells = [];
    for (let i = 0; i < lead; i++) cells.push(h('div.wmc.pad'));
    for (let dd = 1; dd <= days; dd++) {
      const evs = (by[dd] || []).sort((a, b) => a.ts - b.ts);
      cells.push(h('div', { class: 'wmc' + (dd === now.getDate() ? ' today' : '') },
        h('span.wmc-d', String(dd)),
        evs.slice(0, 2).map(e => h('span', { class: 'wmc-ev t-' + (LA.HT[e.type] || LA.HT.unknown)[1] }, h('span.tnum', S.fmtTs(e.ts)), ' ', (LA.HT[e.type] || LA.HT.unknown)[0])),
        evs.length > 2 ? h('span.wmc-more', `+${evs.length - 2}`) : null));
    }
    return h('div.wmonth', h('div.wcal-h', h('strong', `${y}년 ${m + 1}월`)),
      h('div.wmgrid', S.DAY_SHORT.map(d => h('div.wmw', d)), cells));
  }

  /* ════════ 기기 · 계정 ════════ */
  function devices() {
    const s = S.s;
    return h('div.wpage.wpage-doc',
      docHead({ glyph: 'phone', color: 'gray' }, '기기', '알람을 받는 기기와 마지막으로 적용한 일정 버전이에요. 알람 받을 기기는 계정당 5대까지예요.'),
      h('div.wdoc', h('div.tablewrap', h('table.dbt',
        h('thead', h('tr', [['phone', '기기'], ['bell', '알람 받기'], ['hash', '적용 버전'], ['pending', '마지막 접속']].map(([ic, l]) => h('th', { scope: 'col' }, h('span.th', icon(ic), l))))),
        h('tbody', s.devices.map(dv => h('tr',
          h('td', h('span.inline', icon(dv.type === 'web' ? 'monitor' : dv.type), dv.name, dv.me ? tag('이 기기(앱)', 'gray') : null)),
          h('td', dv.type === 'web' ? tag('알람 기기 아님', 'gray', 'bellOff') : sw(dv.receive, `${dv.name} 알람 받기`, v => { dv.receive = v; S.save(); LA.webNav.refresh(); ui().toast(v ? `${dv.name}에 다시 예약해요` : `${dv.name}의 예약을 취소해요(기기가 연결되면 적용)`); }, { small: true })),
          h('td.tnum', dv.type === 'web' ? '—' : 'r' + dv.rev),
          h('td', dv.seen)))))),
      h('p.muted.small', '5대를 넘으면 자동으로 빼지 않아요. 여기서 하나를 끈 뒤 새 기기를 켜요.')));
  }
  function account() {
    const s = S.s;
    return h('div.wpage.wpage-doc',
      docHead({ glyph: 'gear', color: 'gray' }, '계정·데이터', null),
      h('div.wdoc',
        h('div.props.props-web',
          prop('user', '계정', 'Google 계정 · 만 16세 이상 확인'),
          prop('globe', '언어', '한국어'),
          prop('pending', '12시간제', null, { trailing: sw(s.h12, '12시간제로 보기', v => { s.h12 = v; S.save(); LA.app.rerenderAll(); }, { small: true }), cls: 'prop-sw' }),
          prop('globe', '표시 시간대', '서울 (GMT+9) · 서버가 이 형식으로 보내 줘요'),
          prop('calendar', '지역 형식', '대한민국 · 주 시작 월요일')),
        h('h2.h2', '데이터'),
        h('div.props.props-web',
          prop('download', 'JSON 내보내기', '본인 정의·설정·응답만 · 다른 멤버 데이터와 토큰 제외', { onClick: () => ui().toast('내보내기를 준비했어요(시안)', { icon: 'download' }) }),
          prop('trash', '계정 삭제', '재인증 → 삭제 요청 → 진행 상태', { onClick: () => ui().dialog(close => [h('h2.dlg-title', '계정을 삭제할까요?'), h('p.dlg-body', 'Google 재인증 뒤 삭제가 시작되고, 진행 상태를 이 페이지에서 볼 수 있어요.'), h('div.dlg-actions.row', btn('취소', close, 'btn-secondary'), btn('재인증하고 삭제', () => { close(); ui().toast('시안: 재인증 단계로 이동'); }, 'btn-danger'))], { label: '계정 삭제', role: 'alertdialog' }), cls: 'prop-danger' }),
          prop('mail', '운영자·문의', '출시 전 입력'))));
  }

  /* ════════ 로그인 전 ════════ */
  function gate() {
    return h('div.wgate',
      h('div.wgate-box',
        h('div.wgate-ic', icon('shield')),
        h('h1', { class: 'wph-title', tabindex: '-1' }, '웹 관리는 계정이 필요해요'),
        h('p', '만 16세 이상만 계정을 만들 수 있어요. 생년월일이나 신분증은 묻지 않아요.'),
        btn('예, 만 16세 이상이에요 · Google로 계속', () => act().webLogin(), 'btn-primary btn-block', 'google'),
        btn('앱에서 로그인 없이 쓰기', () => LA.app.setMode('app'), 'btn-ghost btn-block'),
        h('p.muted.small', '이 브라우저는 알람을 울리지 않아요.')));
  }

  function render() {
    const s = S.s;
    if (!s.account) return h('div.wapp.wapp-gate', h('div.wmain', banner(), gate()));
    const pages = { schedule, group, history, devices, account };
    const page = (pages[W().page] || schedule)();
    return h('div.wapp',
      sidebar(),
      h('div.wmain', topbar(), banner(), h('div.wbody', h('div', { class: 'wscroll' }, page), peek())));
  }

  LA.web = { render, openPeek, closePeek };
})(window.LA);
