/* 웹 관리(React 이식 대상) — Linear 웹 패턴: 사이드바 + 둥근 본문 패널, 상태별 그룹 목록, 오른쪽 속성 패널,
   커맨드 메뉴(⌘K / Ctrl+K), G 다음 키 이동, J/K 행 이동, 단축키 힌트.
   PRD FR-029: 이 브라우저는 알람을 울리지 않고 해제·스누즈 UI·명령이 없다(커맨드 메뉴에서도 안내만). */
'use strict';

const Web = (() => {
  const { h, icon, status, sw, seg, avatar, chip, badge, kbd } = D;
  const S = () => Store.s;
  const W = () => App.ui.web;
  let rows = [];          // 일정 목록의 표시 순서(키보드 이동용)
  let gPending = 0;

  /* ---------- 공통 ---------- */
  function ibtn(name, label, onclick, o) {
    o = o || {};
    return h('button', { class: 'wib' + (o.class ? ' ' + o.class : ''), type: 'button', 'aria-label': label, title: o.title || label, onclick, 'data-k': o.k || 'wib:' + label, disabled: o.disabled, 'aria-haspopup': o.popup ? 'menu' : null },
      h('span', { class: 'wib-face' }, icon(name, 16)));
  }
  function wbtn(content, onclick, o) {
    o = o || {};
    return h('button', { class: 'wbtn' + (o.tone ? ' wbtn-' + o.tone : ''), type: 'button', onclick, 'data-k': o.k, disabled: o.disabled, 'aria-keyshortcuts': o.keys || null }, h('span', { class: 'wbtn-face' }, content));
  }
  function go(page, extra) {
    const w = W();
    Object.assign(w, { page }, extra || {});
    if (page !== 'alarm') w.edit = null;
    w.cmd = null;
    App.markRoute();
    Motion.transition('tab', () => { App.render(); focusTitle(); });
  }
  function focusTitle() { const t = document.querySelector('.webapp [data-k="wtitle"]'); if (t) t.focus({ preventScroll: true }); }
  function openAlarm(id) { go('alarm', { alarmId: id }); }

  /* ---------- 렌더 ---------- */
  function render(container, changed) {
    const w = W();
    container.replaceChildren(sidebar(), h('section', { class: 'wmain' },
      h('div', { class: 'wbanner', role: 'note' }, icon('bell', 16),
        h('span', {}, h('strong', { text: '이 브라우저는 알람을 울리지 않아요.' }), ' 울림·해제·스누즈는 알람 기기(Android 앱)에서만 할 수 있어요. 여기서는 일정·참여·그룹·기기를 관리하고 현황을 봐요.')),
      h('div', { class: 'wpanel' }, page(w.page))));
    renderOverlays();
    if (changed) Motion.stagger(container.querySelector('.wpanel'));
  }
  function page(p) {
    if (p === 'alarm') return alarmPage();
    if (p === 'group') return groupPage();
    if (p === 'devices') return devicesPage();
    if (p === 'account') return accountPage();
    return schedulesPage();
  }

  function sidebar() {
    const w = W(); const s = S();
    const nav = (key, label, ic, keys, extra) => h('button', { class: 'wnav' + (w.page === key && (!extra || extra.on) ? ' on' : ''), type: 'button', 'data-k': 'wn:' + key + (extra && extra.id ? ':' + extra.id : ''), 'aria-current': w.page === key && (!extra || extra.on) ? 'page' : null,
      onclick: () => go(key, extra && extra.set) }, h('span', { class: 'wnav-face' }, ic, h('span', { class: 'wnav-label', text: label }), keys ? kbd(...keys) : null));
    return h('aside', { class: 'wside', 'aria-label': '웹 관리 내비게이션' },
      h('div', { class: 'wside-top' },
        h('button', { class: 'wacct', type: 'button', 'aria-haspopup': 'menu', 'data-k': 'wacct', onclick: (e) => App.menu(e.currentTarget, [
          { label: '계정·데이터', kbd: ['G', 'A'], run: () => go('account') },
          { label: (App.ui.theme === 'dark' ? '라이트' : '다크') + ' 테마로', run: () => { App.ui.theme = App.ui.theme === 'dark' ? 'light' : 'dark'; App.render(); } },
          { sep: true },
          { label: '로그아웃 (시연)', tone: 'danger', run: () => App.toast('웹 세션만 끝나요 · 알람 기기 예약은 그대로') }
        ], { label: '계정 메뉴' }) }, h('span', { class: 'wacct-face' }, avatar(s.user ? s.user.initial : '?', 1, { size: 's' }), h('span', { class: 'wacct-name', text: s.user ? s.user.name : '로그인 필요' }), icon('chevD', 14))),
        ibtn('command', '커맨드 메뉴 (Ctrl+K)', () => openCmd(), { k: 'wcmd-btn', title: '커맨드 메뉴 ⌘K' })),
      h('button', { class: 'wsearch', type: 'button', 'data-k': 'wsearch', onclick: () => openCmd(), 'aria-keyshortcuts': 'Control+K Meta+K' },
        h('span', { class: 'wsearch-face' }, icon('search', 16), h('span', { text: '검색·명령' }), kbd('⌘', 'K'))),
      h('nav', { class: 'wnavs' },
        nav('schedules', '일정', icon('calendar', 16), ['G', 'S']),
        nav('devices', '기기', icon('phone', 16), ['G', 'D']),
        nav('account', '계정·데이터', icon('user', 16), ['G', 'A'])),
      h('p', { class: 'wside-head', text: '내 그룹' }),
      h('nav', { class: 'wnavs' }, s.groups.map((g, i) => nav('group', g.name, Screens.groupSquare(g, 'xs'), i === 0 ? ['G', 'G'] : null, { id: g.id, on: w.groupId === g.id, set: { groupId: g.id, gTab: 'status' } }))),
      h('div', { class: 'wside-foot' },
        h('button', { class: 'wnav', type: 'button', 'data-k': 'whelp', onclick: () => { W().help = true; renderOverlays(); } }, h('span', { class: 'wnav-face' }, icon('keyboard', 16), h('span', { class: 'wnav-label', text: '단축키' }), kbd('?'))),
        h('p', { class: 'wside-live' }, h('span', { class: 'live-dot', 'aria-hidden': 'true' }), s.online ? '실시간 연결됨 · 서버 계산 표시' : '오프라인 · 표시가 오래됐을 수 있음')));
  }

  function head(crumbs, right, o) {
    return h('header', { class: 'whead' },
      h('div', { class: 'wcrumbs' }, crumbs.map((c, i) => [i ? h('span', { class: 'wcrumb-sep', 'aria-hidden': 'true', text: '›' }) : null,
        c.go ? h('button', { class: 'wcrumb', type: 'button', text: c.label, onclick: c.go }) : h('h1', { class: 'wtitle', tabindex: '-1', 'data-k': 'wtitle', text: c.label })])),
      o && o.tabs ? o.tabs : null,
      h('div', { class: 'whead-right' }, right || []));
  }

  /* ---------- 일정(목록) ---------- */
  function schedulesPage() {
    const w = W(); const s = S();
    const all = s.alarms;
    const filtered = all.filter((a) => w.filter === 'all' || (w.filter === 'personal' ? a.kind === 'personal' : a.kind === 'group'));
    const groups = [];
    if (w.groupBy === 'kind') {
      groups.push({ title: '개인', ic: status('applied', { size: 14, label: false }), items: filtered.filter((a) => a.kind === 'personal') });
      s.groups.forEach((g) => groups.push({ title: g.name, ic: Screens.groupSquare(g, 'xs'), items: filtered.filter((a) => a.groupId === g.id) }));
    } else {
      const order = [['failed', '적용 실패'], ['queued', '저장 대기'], ['saved', '서버 저장'], ['sent', '전달됨 · 적용 중'], ['applied', '적용됨'], ['off', '꺼짐 · 참여 안 함']];
      order.forEach(([k, t]) => groups.push({ title: t, ic: status(k, { size: 14, label: false }), items: filtered.filter((a) => Store.applyState(a) === k) }));
    }
    rows = [];
    const body = [];
    groups.forEach((g) => {
      if (!g.items.length) return;
      const items = g.items.slice().sort((x, y) => (x.hour * 60 + x.minute) - (y.hour * 60 + y.minute));
      body.push(h('div', { class: 'wgroup', role: 'presentation' }, g.ic, h('span', { class: 'wgroup-title', text: g.title }), h('span', { class: 'wgroup-count', text: String(items.length) })));
      items.forEach((a) => { rows.push(a.id); body.push(listRow(a, rows.length - 1)); });
    });
    if (w.sel >= rows.length) w.sel = Math.max(0, rows.length - 1);
    const tabs = seg('일정 보기', w.filter, [{ value: 'all', label: '전체 ' + all.length }, { value: 'personal', label: '개인' }, { value: 'group', label: '그룹' }], (v) => { w.filter = v; w.sel = 0; App.render(); }, { class: 'wtabs', k: 'wf' });
    return [head([{ label: '일정' }], [
      wbtn([icon('sliders', 16), '보기'], (e) => App.menu(e.currentTarget, [
        { label: '묶기', header: true },
        { label: '적용 상태', checked: w.groupBy === 'state', run: () => { w.groupBy = 'state'; App.render(); } },
        { label: '개인 · 그룹별', checked: w.groupBy === 'kind', run: () => { w.groupBy = 'kind'; App.render(); } }
      ], { label: '보기 옵션' }), { k: 'w-display' }),
      wbtn([icon('plus', 16), '새 알람', kbd('C')], () => newAlarm(), { tone: 'primary', k: 'w-new', keys: 'C' })
    ], { tabs }),
    h('div', { class: 'wlist', role: 'list', 'aria-label': '일정 목록' }, body.length ? body : emptyList()),
    h('p', { class: 'wfoot-hint' }, kbd('J'), kbd('K'), ' 이동 · ', kbd('↵'), ' 열기 · ', kbd('P'), ' 참여 전환 · ', kbd('⌘', 'K'), ' 명령 · ', kbd('?'), ' 단축키')];
  }
  function emptyList() {
    return h('div', { class: 'empty' }, Screens.emptyArt('clock'), h('p', { class: 'empty-title', text: '이 보기에 일정이 없어요' }),
      h('p', { class: 'empty-body', text: '새 알람을 만들면 내 알람 기기(Android)에 적용돼요.' }), h('div', { class: 'empty-actions' }, wbtn([icon('plus', 16), '새 알람', kbd('C')], () => newAlarm(), { tone: 'primary' })));
  }
  function devMini(a) {
    const devs = Store.receivers();
    return h('span', { class: 'devmini', role: 'img', 'aria-label': '기기 적용: ' + devs.map((d) => d.name + ' ' + Screens.statusLabel(Store.devState(a, d.id))).join(', ') },
      devs.map((d) => h('span', { class: 'devmini-i' }, icon(d.kind === 'tablet' ? 'tablet' : 'phone', 14), status(Store.devState(a, d.id), { size: 12, label: false, key: 'wm:' + a.id + ':' + d.id }))));
  }
  function listRow(a, i) {
    const w = W();
    const g = a.kind === 'group' ? Store.group(a.groupId) : null;
    const st = Store.applyState(a);
    const o = Store.armed(a) ? Store.nextOcc(a) : null;
    return h('div', { class: 'wrow' + (i === w.sel ? ' sel' : '') + (Store.armed(a) ? '' : ' is-off'), role: 'listitem', 'data-stagger': '' },
      h('button', { class: 'wrow-main', type: 'button', 'data-k': 'wr:' + a.id, 'data-row': String(i), onfocus: () => { if (w.sel !== i) { w.sel = i; markSel(); } }, onclick: () => openAlarm(a.id),
        'aria-label': Store.time(a.hour, a.minute) + ' ' + (a.name || '알람') + ', ' + (g ? '그룹 ' + g.name : '개인') + ', ' + Screens.statusLabel(st) + (o ? ', 다음 울림 ' + Store.when(o) + ' ' + Store.time(o.hour, o.minute) : '') },
        status(st, { size: 16, key: 'wr:' + a.id, label: false }),
        h('span', { class: 'wrow-time mono', text: Store.time(a.hour, a.minute) }),
        h('span', { class: 'wrow-name', text: a.name || '알람' }),
        h('span', { class: 'wrow-chips' },
          chip(Store.days(a.days)),
          g ? chip([Screens.groupSquare(g, 'xs'), g.name], { class: 'chip-group' }) : null,
          a.tz !== 'Asia/Seoul' ? chip([icon('globe', 12), Store.zoneName(a.tz)], { tone: 'cyan' }) : null,
          a.occ.state === 'snoozed' ? badge('스누즈 중', 'amber') : null,
          a.remoteUnconfirmed ? badge('원격 미확인', 'amber') : null),
        h('span', { class: 'wrow-next', text: o ? Store.when(o) + ' ' + Store.time(o.hour, o.minute) : a.kind === 'group' && !a.participating ? '참여 안 함' : '꺼짐' }),
        Store.armed(a) ? devMini(a) : h('span', { class: 'devmini' })),
      a.kind === 'group' ? sw(a.participating, '내 참여: ' + a.name, () => Act.toggleAlarm(a.id), { k: 'wsw:' + a.id }) : h('span', { class: 'wrow-sp', 'aria-hidden': 'true' }));
  }
  function markSel() {
    document.querySelectorAll('.wlist .wrow').forEach((r) => r.classList.toggle('sel', r.querySelector('[data-row]') && +r.querySelector('[data-row]').dataset.row === W().sel));
  }
  function moveSel(d) {
    const w = W(); if (!rows.length) return;
    w.sel = Math.min(rows.length - 1, Math.max(0, w.sel + d));
    markSel();
    const b = document.querySelector('.wlist [data-row="' + w.sel + '"]');
    if (b) { b.focus({ preventScroll: true }); b.scrollIntoView({ block: 'nearest' }); }
  }

  /* ---------- 일정 상세 ---------- */
  function newAlarm() {
    const n = new Date();
    W().edit = Object.assign(Store.alarm({ hour: (n.getHours() + 1) % 24, minute: 0, name: '' }), { isNew: true });
    go('alarm', { alarmId: 'new' });
  }
  function alarmPage() {
    const w = W(); const s = S();
    const isNew = w.alarmId === 'new';
    if (isNew && !w.edit) w.edit = Object.assign(Store.alarm({ hour: 7, minute: 0 }), { isNew: true });
    const a = isNew ? w.edit : Store.alarmById(w.alarmId);
    if (!a) return [head([{ label: '일정', go: () => go('schedules') }, { label: '찾을 수 없음' }]), emptyList()];
    const d = w.edit || a;
    const g = a.kind === 'group' ? Store.group(a.groupId) : null;
    const canEdit = Store.canEditSchedule(a);
    const ids = s.alarms.map((x) => x.id);
    const idx = ids.indexOf(a.id);
    const dirty = !!w.edit && (isNew || ['name', 'hour', 'minute', 'days', 'tz', 'snoozeMin'].some((k) => JSON.stringify(w.edit[k]) !== JSON.stringify(a[k])));
    const set = (k, v) => { if (!w.edit) w.edit = JSON.parse(JSON.stringify(a)); w.edit[k] = v; App.render(); };
    const st = isNew ? 'queued' : Store.applyState(a);
    const right = [];
    if (!isNew && g && ['owner', 'admin'].includes(g.role)) {
      const other = g.members.find((m) => m.role !== 'member' && !m.me);
      if (other) right.push(h('span', { class: 'presence', title: '제안: 같은 일정을 보고 있는 관리자' }, avatar(other.ini, Screens.toneOf(other.id), { size: 's', live: true, label: other.name + ' 관리자가 보는 중' }), h('span', { class: 'presence-t', text: other.name + ' 보는 중' }), badge('제안', 'cyan')));
    }
    if (!isNew) {
      right.push(h('span', { class: 'wpager mono', text: (idx + 1) + ' / ' + ids.length }));
      right.push(ibtn('arrowUp', '이전 일정 (K)', () => openAlarm(ids[(idx - 1 + ids.length) % ids.length]), { k: 'w-prev' }));
      right.push(ibtn('arrowDown', '다음 일정 (J)', () => openAlarm(ids[(idx + 1) % ids.length]), { k: 'w-next' }));
    }
    const main = h('div', { class: 'wdetail-main' },
      h('div', { class: 'wd-title' }, h('span', { class: 'wd-time mono', text: Store.time(d.hour, d.minute) }), h('span', { class: 'wd-name', text: d.name || (isNew ? '새 알람' : '알람') })),
      h('p', { class: 'wd-sub', text: (g ? '그룹 · ' + g.name : '개인') + ' · ' + Store.days(d.days) + ' · ' + Store.zoneName(d.tz) + (isNew ? '' : ' · rev ' + a.rev) }),
      h('section', { class: 'wcard', 'aria-label': '일정' },
        h('h2', { class: 'wcard-title', text: '일정' }),
        canEdit ? h('div', { class: 'wform' },
          field('시각', h('input', { class: 'winput mono', type: 'time', value: Store.pad(d.hour) + ':' + Store.pad(d.minute), 'data-k': 'w-time', onchange: (e) => { const [hh, mm] = e.target.value.split(':').map(Number); if (!isNaN(hh)) { if (!w.edit) w.edit = JSON.parse(JSON.stringify(a)); w.edit.hour = hh; w.edit.minute = mm; App.render(); } } })),
          field('이름', h('input', { class: 'winput', type: 'text', value: d.name, maxlength: 40, placeholder: '알람 이름', 'data-k': 'w-name', onchange: (e) => set('name', e.target.value) })),
          field('반복', h('div', { class: 'wdays', role: 'group', 'aria-label': '반복 요일' }, [0, 1, 2, 3, 4, 5, 6].map((i) => h('button', { type: 'button', class: 'wday' + (d.days.includes(i) ? ' on' : ''), 'aria-pressed': d.days.includes(i) ? 'true' : 'false', 'aria-label': Store.DOW_FULL[i], 'data-k': 'wday:' + i,
            onclick: () => set('days', d.days.includes(i) ? d.days.filter((x) => x !== i) : d.days.concat(i).sort()) }, Store.DOW[i])))),
          field('시간대', h('select', { class: 'winput', 'data-k': 'w-tz', onchange: (e) => set('tz', e.target.value) }, Store.ZONES.map(([v, l]) => h('option', { value: v, selected: v === d.tz || null, text: l + ' (' + v + ')' })))),
          field('스누즈 간격', h('select', { class: 'winput', 'data-k': 'w-snz', onchange: (e) => set('snoozeMin', +e.target.value) }, [5, 10, 15].map((v) => h('option', { value: v, selected: v === d.snoozeMin || null, text: v + '분' })))))
          : h('p', { class: 'wnote' }, icon('lock', 14), '그룹 일정은 ' + (g ? g.name : '') + '의 소유자·관리자만 바꿀 수 있어요. 내 참여만 바꿀 수 있어요.'),
        dirty ? h('div', { class: 'wsave' }, h('span', { class: 'wsave-t', text: isNew ? '저장하면 내 알람 기기에 적용돼요' : '저장하면 rev ' + (a.rev + 1) + '로 내 기기에 전달돼요' + (g ? ' (참여한 멤버 기기에도)' : '') }),
          wbtn(['취소', kbd('Esc')], () => { w.edit = null; if (isNew) go('schedules'); else App.render(); }, { k: 'w-cancel' }),
          wbtn(['저장', kbd('⌘', '↵')], () => save(), { tone: 'primary', k: 'w-save', keys: 'Control+Enter' })) : null),
      h('section', { class: 'wcard', 'aria-label': '다음 울림' },
        h('h2', { class: 'wcard-title' }, '다음 울림 ', h('span', { class: 'muted', text: '(서버 계산 · 웹은 계산하지 않음)' })),
        h('ul', { class: 'wocc' }, Store.nextOccs(d, 3).map((o) => { const c = Store.inMyZone(d, o); return h('li', {}, icon('clock', 14), h('span', { class: 'mono', text: Store.when(o) + ' ' + Store.time(o.hour, o.minute) }), c ? h('span', { class: 'muted', text: '서울 ' + Store.time(c.hour, c.minute) }) : h('span', { class: 'muted', text: Store.left(o.minutes) })); }))),
      isNew ? null : h('section', { class: 'wcard', 'aria-label': '기기 적용' },
        h('h2', { class: 'wcard-title', text: '기기 적용' }),
        h('div', { class: 'wtable', role: 'table', 'aria-label': '기기별 적용 상태' },
          h('div', { class: 'wtr wth', role: 'row' }, ['기기', '상태', 'revision', '접속'].map((t) => h('span', { role: 'columnheader', text: t }))),
          Store.receivers().map((dv) => { const x = a.apply[dv.id]; const ds = Store.devState(a, dv.id); return h('div', { class: 'wtr', role: 'row' },
            h('span', { role: 'cell', class: 'wtd-dev' }, icon(dv.kind === 'tablet' ? 'tablet' : 'phone', 16), dv.name + ' · ' + dv.model),
            h('span', { role: 'cell', class: 'wtd-st' }, status(ds, { size: 14, key: 'wd:' + a.id + ':' + dv.id, label: false }), Screens.statusLabel(ds), ds === 'failed' ? wbtn('다시 보내기', () => Act.retry(a.id, dv.id), { k: 'w-retry' }) : null),
            h('span', { role: 'cell', class: 'mono', text: x ? 'rev ' + x.rev : '—' }),
            h('span', { role: 'cell', text: dv.current ? '지금' : dv.seen + '분 전' })); })),
        h('p', { class: 'wnote' }, icon('info', 14), '서버 저장(접수) · 전달됨(기기가 받음) · 적용됨(기기 예약 완료)을 구분해요. 적용됨은 울림 성공이 아니에요.')),
      isNew ? null : h('section', { class: 'wcard', 'aria-label': '활동' },
        h('h2', { class: 'wcard-title', text: '활동' }),
        h('ol', { class: 'timeline' }, activity(a).map((t) => h('li', { class: 'tl' }, h('span', { class: 'tl-dot' }, t.st ? status(t.st, { size: 14, label: false }) : null),
          h('span', { class: 'tl-body' }, h('span', { class: 'tl-text', text: t.text }), h('span', { class: 'tl-at', text: t.at })))))));
    const prop = (k, v) => h('div', { class: 'wprop' }, h('span', { class: 'wprop-k', text: k }), h('span', { class: 'wprop-v' }, v));
    const aside = h('aside', { class: 'wprops', 'aria-label': '속성' },
      h('div', { class: 'wprops-card' },
        h('h2', { class: 'wprops-title', text: '속성' }),
        prop('적용 상태', [status(st, { size: 14, label: false }), isNew ? '저장 전' : Screens.statusLabel(st)]),
        prop('종류', g ? [Screens.groupSquare(g, 'xs'), g.name] : [icon('user', 14), '개인']),
        prop('반복', Store.days(d.days)),
        prop('시간대', Store.zoneName(d.tz)),
        prop('스누즈', d.snoozeMin + '분 · 회차당 3번'),
        a.kind === 'group' && !isNew ? prop('내 참여', sw(a.participating, '내 참여', () => Act.toggleAlarm(a.id), { k: 'w-part' })) : null),
      a.kind === 'group' && !isNew ? h('div', { class: 'wprops-card' },
        h('h2', { class: 'wprops-title', text: '내 범위·수신 동의' }),
        prop('해제하면', a.dismissScope === 'group' ? '그룹 전체 (동의한 멤버)' : '내 기기만'),
        prop('스누즈하면', a.snoozeScope === 'group' ? '그룹 전체 (동의한 멤버)' : '내 기기만'),
        prop('원격 해제 받기', a.allowRemoteDismiss ? '허용' : '꺼짐'),
        prop('원격 스누즈 받기', a.allowRemoteSnooze ? '허용' : '꺼짐'),
        h('p', { class: 'wnote' }, icon('phone', 14), '범위·수신 동의는 늦잠 위험 설명을 확인해야 해서 Android 앱에서만 바꿔요.')) : null);
    return [head([{ label: '일정', go: () => go('schedules') }, { label: isNew ? '새 알람' : Store.time(a.hour, a.minute) + ' ' + (a.name || '알람') }], right),
      h('div', { class: 'wdetail' }, main, aside)];
  }
  function field(label, control) { return h('label', { class: 'wfield' }, h('span', { class: 'wfield-k', text: label }), control); }
  function activity(a) {
    const live = (W().activity[a.id] || []).map((x) => ({ text: x.text, st: x.st, at: Store.ago(x.at) }));
    const c = Store.applyCount(a);
    return live.concat([
      { st: Store.applyState(a), text: 'rev ' + a.rev + ' · 기기 ' + c.done + '/' + c.total + '대 ' + Screens.statusLabel(Store.applyState(a)), at: '현재' },
      { text: a.kind === 'group' ? '그룹 일정 rev ' + a.rev + ' 배포' : '내 알람으로 만듦', at: '5일 전' }
    ]);
  }
  function save() {
    const w = W(); const s = S();
    const d = w.edit; if (!d) return;
    if (d.isNew) {
      const a = Store.alarm(Object.assign({}, d)); delete a.isNew; a.rev = 0; a.apply = {};
      s.alarms.push(a); w.edit = null; w.alarmId = a.id;
      Act.propagate(a); Store.save(); App.markRoute(); App.render();
      App.toast('만들었어요 · 내 알람 기기에 적용 중', { icon: 'sent' });
      return;
    }
    const a = Store.alarmById(w.alarmId);
    ['name', 'hour', 'minute', 'days', 'tz', 'snoozeMin'].forEach((k) => { a[k] = d[k]; });
    w.edit = null;
    if (Store.armed(a)) Act.propagate(a); else a.rev++;
    Store.save(); App.render();
    App.toast('저장됨 · rev ' + a.rev + (s.online ? ' 전달 중' : ' 연결되면 전달'), { icon: s.online ? 'saved' : 'queued' });
  }

  /* ---------- 그룹 ---------- */
  function groupPage() {
    const w = W(); const s = S();
    const g = Store.group(w.groupId) || s.groups[0];
    if (!g) return [head([{ label: '그룹' }]), h('div', { class: 'empty' }, Screens.emptyArt('group'), h('p', { class: 'empty-title', text: '아직 그룹이 없어요' }), h('p', { class: 'empty-body', text: '그룹은 Android 앱 또는 초대 링크로 시작해요.' }))];
    w.groupId = g.id;
    const occ = s.groupOcc[g.id];
    const tabs = seg('그룹 보기', w.gTab, [{ value: 'status', label: '현황' }, { value: 'members', label: '멤버 ' + g.members.length }, { value: 'alarms', label: '알람' }], (v) => { w.gTab = v; App.render(); }, { class: 'wtabs', k: 'wgt' });
    const right = [wbtn([icon('link', 16), '초대 링크'], () => { w.modal = 'invite'; renderOverlays(); }, { k: 'w-invite' })];
    let body;
    if (w.gTab === 'members') {
      body = h('div', { class: 'wtable', role: 'table', 'aria-label': '멤버' },
        h('div', { class: 'wtr wth wtr-4', role: 'row' }, ['이름', '역할', '응답 공개', ''].map((t) => h('span', { role: 'columnheader', text: t }))),
        g.members.map((m) => h('div', { class: 'wtr wtr-4', role: 'row' },
          h('span', { role: 'cell', class: 'wtd-dev' }, avatar(m.ini, Screens.toneOf(m.id), { size: 's' }), m.name + (m.me ? ' (나)' : '')),
          h('span', { role: 'cell' }, badge(Screens.roleName(m.role), m.role === 'member' ? 'mute' : 'accent')),
          h('span', { role: 'cell' }, m.me ? sw(g.shareResponse, '내 응답 공개', (v) => Act.toggleShare(g, v), { k: 'w-share' }) : h('span', { class: 'muted', text: m.share ? '공개' : '비공개' })),
          h('span', { role: 'cell' }))));
    } else if (w.gTab === 'alarms') {
      const list = s.alarms.filter((a) => a.groupId === g.id);
      rows = list.map((a) => a.id);
      body = h('div', { class: 'wlist', role: 'list' }, list.map((a, i) => listRow(a, i)));
    } else {
      const a = occ ? Store.alarmById(occ.alarmId) : null;
      body = occ ? h('section', { class: 'wcard' },
        h('h2', { class: 'wcard-title' }, '지금 회차 · ', h('span', { class: 'mono', text: a ? Store.time(a.hour, a.minute) : '' }), ' ' + (a ? a.name : ''),
          h('span', { class: 'live-mini' }, h('span', { class: 'live-dot', 'aria-hidden': 'true' }), h('span', { 'data-ago': String(occ.updated), text: Store.ago(occ.updated) + ' 업데이트' }))),
        h('div', { class: 'wtable', role: 'table', 'aria-label': '현재 회차 응답' },
          h('div', { class: 'wtr wth wtr-3', role: 'row' }, ['멤버', '응답', '시각'].map((t) => h('span', { role: 'columnheader', text: t }))),
          g.members.map((m) => {
            const r = m.me ? (occ.responses.me || { kind: 'none' }) : m.share ? (occ.responses[m.id] || { kind: 'none' }) : null;
            const hidden = !m.me && !m.share;
            return h('div', { class: 'wtr wtr-3', role: 'row' },
              h('span', { role: 'cell', class: 'wtd-dev' }, avatar(m.ini, Screens.toneOf(m.id), { size: 's' }), m.name + (m.me ? ' (나)' : '')),
              h('span', { role: 'cell', class: 'wtd-st' }, D.resp(hidden ? 'private' : r.kind), hidden ? '비공개' : Screens.respText(r) + (m.me && !g.shareResponse ? ' · 그룹에는 비공개' : '')),
              h('span', { role: 'cell', class: 'mono', text: hidden ? '' : (r.at || '') }));
          })),
        h('p', { class: 'wnote' }, icon('info', 14), '조회 전용이에요. 웹에서는 해제·스누즈를 보낼 수 없어요. 해제는 기상 증명이 아니고, ‘그룹 명령 적용’은 그 사람의 응답이 아니에요.'))
        : h('div', { class: 'empty' }, Screens.emptyArt('tray'), h('p', { class: 'empty-title', text: '지금 진행 중인 회차가 없어요' }));
    }
    return [head([{ label: g.name }], right, { tabs }), h('div', { class: 'wpad' }, body)];
  }

  /* ---------- 기기 ---------- */
  function devicesPage() {
    const s = S();
    const active = s.devices.filter((d) => d.receive && !d.web).length;
    return [head([{ label: '기기' }], [h('span', { class: 'wcount', text: '알람 받을 기기 ' + active + '/5' })]),
      h('div', { class: 'wpad' },
        h('div', { class: 'wtable', role: 'table', 'aria-label': '내 기기' },
          h('div', { class: 'wtr wth wtr-5', role: 'row' }, ['기기', '알람 받기', '적용 상태', '최근 적용', '접속'].map((t) => h('span', { role: 'columnheader', text: t }))),
          s.devices.map((d) => {
            if (d.web) return h('div', { class: 'wtr wtr-5 is-web', role: 'row' }, h('span', { role: 'cell', class: 'wtd-dev' }, icon('globe', 16), d.name + ' · ' + d.model), h('span', { role: 'cell' }, badge('알람 기기 아님')), h('span', { role: 'cell', class: 'muted', text: '조회·관리 전용' }), h('span', { role: 'cell', text: '—' }), h('span', { role: 'cell', text: '지금' }));
            const sts = s.alarms.filter(Store.armed).map((a) => Store.devState(a, d.id));
            const st = !d.receive ? 'off' : sts.includes('failed') ? 'failed' : sts.some((x) => ['queued', 'saved', 'sent'].includes(x)) ? 'sent' : 'applied';
            const rev = Math.max(0, ...s.alarms.map((a) => (a.apply[d.id] && a.apply[d.id].st === 'applied' ? a.apply[d.id].rev : 0)));
            return h('div', { class: 'wtr wtr-5', role: 'row' },
              h('span', { role: 'cell', class: 'wtd-dev' }, icon(d.kind === 'tablet' ? 'tablet' : 'phone', 16), d.name + ' · ' + d.model),
              h('span', { role: 'cell' }, sw(d.receive, '알람 받기: ' + d.name, (v) => Act.toggleReceive(d.id, v), { k: 'wrecv:' + d.id })),
              h('span', { role: 'cell', class: 'wtd-st' }, status(st, { size: 14, key: 'wdev:' + d.id, label: false }), Screens.statusLabel(st)),
              h('span', { role: 'cell', class: 'mono', text: 'rev ' + rev }),
              h('span', { role: 'cell', class: 'wtd-st' }, h('span', { class: 'live-dot' + (d.current || d.seen < 5 ? '' : ' is-idle'), 'aria-hidden': 'true' }), d.current ? '지금' : d.seen + '분 전'));
          })),
        h('p', { class: 'wnote' }, icon('info', 14), '알람 받을 기기는 계정당 5대까지예요. 새 기기는 그 기기에서 ‘알람 받을 기기’를 확인해야 켜져요. 웹 브라우저는 알람 기기가 아니에요.'))];
  }

  /* ---------- 계정·데이터 ---------- */
  function accountPage() {
    const s = S();
    const row = (k, v, act) => h('div', { class: 'wsrow' }, h('span', { class: 'wsrow-k', text: k }), h('span', { class: 'wsrow-v' }, v), act || null);
    return [head([{ label: '계정·데이터' }]),
      h('div', { class: 'wpad wsettings' },
        h('section', { class: 'wcard' }, h('h2', { class: 'wcard-title', text: '계정' }),
          row('Google 계정', s.user ? s.user.email : '로그인 안 함'),
          row('언어 · 형식', '한국어 · ' + (s.h12 ? '12시간' : '24시간') + ' · 서울'),
          row('단일 키 단축키', 'J·K·C·P·G·? — 끄면 ⌘K/Ctrl+K와 Esc만 동작', sw(W().singleKeys !== false, '단일 키 단축키', (v) => { W().singleKeys = v; App.render(); }, { k: 'w-single' })),
          row('응답 공개', s.groups.map((g) => g.name + ' ' + (g.shareResponse ? '켜짐' : '꺼짐')).join(' · ') || '그룹 없음')),
        h('section', { class: 'wcard' }, h('h2', { class: 'wcard-title', text: '내 데이터' }),
          row('열람', '서버에 있는 내 정의·설정·응답', wbtn('열기', () => App.toast('서버 데이터를 보여 줘요 (시연)'))),
          row('JSON 내보내기', '본인 데이터만 · 다른 멤버 데이터·토큰 제외', wbtn([icon('download', 16), '내보내기'], () => App.toast('내보내기를 준비했어요 (시연 — 파일은 만들지 않음)'))),
          row('운영자·문의', '출시 전 입력'),
          row('계정 삭제', '재인증 후 진행 상태를 추적해요', wbtn('삭제…', () => App.dialog({ title: '계정을 삭제할까요?', body: 'Google로 다시 로그인해 본인을 확인한 뒤 서버 데이터를 지워요. 알람 기기의 계정 예약도 지워져요.', actions: [{ label: '취소' }, { label: '재인증 후 삭제', tone: 'danger', run: () => App.toast('재인증 단계로 이동 (시연)') }] }), { tone: 'danger' }))))];
  }

  /* ---------- 오버레이: 커맨드 메뉴·단축키·초대 ---------- */
  const BLOCK = /해제|스누즈|울림|울리|dismiss|snooze|ring/i;
  function commands() {
    const s = S(); const w = W();
    const list = [];
    const add = (group, label, run, o) => list.push(Object.assign({ group, label, run }, o || {}));
    add('이동', '일정', () => go('schedules'), { kbd: ['G', 'S'], ic: 'calendar', kw: 'schedule alarms 목록' });
    add('이동', '기기', () => go('devices'), { kbd: ['G', 'D'], ic: 'phone', kw: 'device 디바이스 휴대폰' });
    add('이동', '계정·데이터', () => go('account'), { kbd: ['G', 'A'], ic: 'user', kw: 'account 설정 데이터 내보내기 삭제' });
    s.groups.forEach((g, i) => add('이동', '그룹 · ' + g.name, () => go('group', { groupId: g.id, gTab: 'status' }), { kbd: i === 0 ? ['G', 'G'] : null, gsq: g, kw: 'group 현황 멤버' }));
    s.alarms.slice().sort((x, y) => (x.hour * 60 + x.minute) - (y.hour * 60 + y.minute)).forEach((a) => add('일정', Store.time(a.hour, a.minute) + ' ' + (a.name || '알람'), () => openAlarm(a.id), { st: Store.applyState(a), sub: Store.days(a.days) + (a.kind === 'group' ? ' · ' + (Store.group(a.groupId) || {}).name : ' · 개인'), kw: 'alarm 알람' }));
    add('동작', '새 알람 만들기', () => newAlarm(), { kbd: ['C'], ic: 'plus', kw: 'new create 추가' });
    const selId = w.page === 'alarm' ? w.alarmId : rows[w.sel];
    const sel = selId ? Store.alarmById(selId) : null;
    if (sel && sel.kind === 'group') add('동작', (sel.participating ? '참여 끄기 · ' : '참여 켜기 · ') + sel.name, () => Act.toggleAlarm(sel.id), { kbd: ['P'], ic: 'users', kw: 'participate 참여' });
    if (w.page === 'group') add('동작', '초대 링크 만들기', () => { w.modal = 'invite'; renderOverlays(); }, { ic: 'link', kw: 'invite 초대' });
    add('동작', (App.ui.theme === 'dark' ? '라이트' : '다크') + ' 테마로 바꾸기', () => { App.ui.theme = App.ui.theme === 'dark' ? 'light' : 'dark'; App.render(); }, { ic: App.ui.theme === 'dark' ? 'sun' : 'moon', kw: 'theme dark light 테마' });
    add('동작', '단축키 보기', () => { w.help = true; renderOverlays(); }, { kbd: ['?'], ic: 'keyboard', kw: 'help shortcut 도움말' });
    return list;
  }
  function filtered(q) {
    const t = q.trim().toLowerCase().split(/\s+/).filter(Boolean);
    return commands().filter((c) => t.every((x) => (c.label + ' ' + (c.kw || '') + ' ' + (c.sub || '')).toLowerCase().includes(x)));
  }
  function openCmd(q) {
    const w = W();
    if (App.ui.view !== 'web') { App.ui.view = 'web'; App.render(); }
    w.cmd = { q: q || '', idx: 0, opener: document.activeElement };
    w.help = false; w.modal = null;
    App.closeMenu();
    renderOverlays(true);
  }
  function closeCmd() {
    const w = W(); const c = w.cmd; if (!c) return;
    w.cmd = null;
    const wrap = document.querySelector('.cmd-wrap');
    if (wrap) Motion.cmdOut(wrap.querySelector('.cmd'), wrap.querySelector('.cmd-scrim')).then(() => wrap.remove());
    if (c.opener && c.opener.isConnected) c.opener.focus({ preventScroll: true });
    App.render();
  }
  function renderOverlays(animateCmd) {
    const L = App.els().wlayer;
    const w = W();
    const want = w.help ? 'help' : w.modal === 'invite' ? 'invite' : null;
    L.querySelectorAll('.wmodal-wrap').forEach((x) => { if (x.dataset.m !== want) x.remove(); });
    const haveModal = want && L.querySelector('.wmodal-wrap[data-m="' + want + '"]');
    let cmdWrap = L.querySelector('.cmd-wrap');
    if (w.cmd && !cmdWrap) {
      const input = h('input', { class: 'cmd-input', type: 'text', role: 'combobox', 'aria-expanded': 'true', 'aria-controls': 'cmd-list', 'aria-autocomplete': 'list', 'aria-label': '명령 또는 일정 검색', placeholder: '명령이나 일정을 입력…', value: w.cmd.q, 'data-k': 'cmd-input', autocomplete: 'off', spellcheck: 'false',
        oninput: (e) => { w.cmd.q = e.target.value; w.cmd.idx = 0; renderCmdList(); },
        onkeydown: cmdKey });
      const panel = h('div', { class: 'cmd', role: 'dialog', 'aria-modal': 'true', 'aria-label': '커맨드 메뉴' },
        h('div', { class: 'cmd-top' }, h('span', { class: 'cmd-ctx', text: ctxLabel() }), kbd('esc')),
        h('div', { class: 'cmd-field' }, icon('search', 18), input),
        h('div', { class: 'cmd-list', id: 'cmd-list', role: 'listbox', 'aria-label': '결과' }),
        h('div', { class: 'cmd-foot' }, kbd('↑'), kbd('↓'), ' 이동 · ', kbd('↵'), ' 실행 · ', kbd('esc'), ' 닫기', h('span', { class: 'cmd-foot-r', text: '웹은 관리 전용 — 해제·스누즈 없음' })));
      cmdWrap = h('div', { class: 'cmd-wrap' }, h('div', { class: 'cmd-scrim', onclick: () => closeCmd() }), panel);
      L.appendChild(cmdWrap);
      renderCmdList();
      input.focus();
      input.setSelectionRange(input.value.length, input.value.length);
      if (animateCmd) Motion.cmdIn(panel, cmdWrap.firstChild);
    } else if (!w.cmd && cmdWrap) cmdWrap.remove();
    if (w.help && !haveModal) L.appendChild(modal('help', '단축키', () => { w.help = false; renderOverlays(); }, h('dl', { class: 'keys' },
      [['⌘K / Ctrl+K', '커맨드 메뉴'], ['G → S', '일정'], ['G → G', '첫 그룹'], ['G → D', '기기'], ['G → A', '계정·데이터'], ['J / K', '다음 · 이전 행 / 일정'], ['↵', '열기'], ['P', '선택한 그룹 알람 참여 전환'], ['C', '새 알람'], ['⌘↵', '편집 저장'], ['Esc', '닫기 · 편집 취소 · 목록으로'], ['?', '이 도움말']]
        .map(([k, v]) => h('div', { class: 'keys-row' }, h('dt', {}, k.split(' ').map((x) => (/^[→/]$/.test(x) ? h('span', { class: 'muted', text: ' ' + x + ' ' }) : h('kbd', { class: 'kbd', text: x })))), h('dd', { text: v })))),
    h('p', { class: 'wnote' }, icon('info', 14), '해제·스누즈 단축키는 없어요. 이 브라우저는 알람 기기가 아니에요. 한 글자 단축키는 계정·데이터에서 끌 수 있어요.')));
    if (w.modal === 'invite' && !haveModal) {
      const g = Store.group(w.groupId);
      L.appendChild(modal('invite', (g ? g.name : '') + ' 초대 링크', () => { w.modal = null; renderOverlays(); },
        h('div', { class: 'linkbox' }, icon('link', 16), h('span', { class: 'mono', text: 'letsalarm.app/j/••••••' }), wbtn([icon('copy', 16), '복사'], () => App.toast('링크를 복사했어요 (시연)'), { k: 'w-copy' })),
        h('label', { class: 'wfield' }, h('span', { class: 'wfield-k', text: '만료' }), h('select', { class: 'winput' }, h('option', { text: '7일' }), h('option', { text: '1일' }), h('option', { text: '30일' }))),
        h('ul', { class: 'risk' },
          h('li', {}, D.resp('private'), h('span', { text: '링크만으로는 가입되지 않아요. 받은 사람이 미리보기를 보고 직접 가입해요(16+ · Google).' })),
          h('li', {}, D.resp('dismiss'), h('span', { text: '가입해도 알람은 모두 꺼진 상태로 시작하고, 응답은 기본 비공개예요.' }))),
        h('div', { class: 'wmodal-actions' }, wbtn('링크 회수', () => { w.modal = null; renderOverlays(); App.toast('링크를 회수했어요'); }, { tone: 'danger' }), wbtn('완료', () => { w.modal = null; renderOverlays(); }, { tone: 'primary', k: 'w-inv-done' }))));
    }
  }
  function ctxLabel() {
    const w = W();
    if (w.page === 'alarm' && w.alarmId && w.alarmId !== 'new') { const a = Store.alarmById(w.alarmId); return a ? '일정 · ' + Store.time(a.hour, a.minute) + ' ' + a.name : '일정'; }
    return { schedules: '일정', group: '그룹', devices: '기기', account: '계정·데이터' }[w.page] || 'Let’s alarm';
  }
  function modal(key, title, onClose, ...content) {
    const opener = document.activeElement;
    const box = h('div', { class: 'wmodal', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'wm-title' },
      h('div', { class: 'wmodal-head' }, h('h2', { id: 'wm-title', class: 'wmodal-title', text: title }), ibtn('x', '닫기', () => { onClose(); if (opener && opener.isConnected) opener.focus(); }, { k: 'wm-x' })),
      content);
    const wrap = h('div', { class: 'wmodal-wrap', 'data-m': key }, h('div', { class: 'cmd-scrim', onclick: () => { onClose(); } }), box);
    requestAnimationFrame(() => { Motion.dialogIn(box, wrap.firstChild); const f = box.querySelector('[data-k="w-copy"], [data-k="wm-x"]'); if (f) f.focus(); });
    return wrap;
  }
  function renderCmdList() {
    const w = W(); const box = document.getElementById('cmd-list'); if (!box || !w.cmd) return;
    const items = filtered(w.cmd.q);
    w.cmd.items = items;
    if (w.cmd.idx >= items.length) w.cmd.idx = Math.max(0, items.length - 1);
    const nodes = [];
    if (BLOCK.test(w.cmd.q)) {
      nodes.push(h('div', { class: 'cmd-block', role: 'note' }, icon('bell', 16), h('span', {}, h('strong', { text: '해제·스누즈는 알람 기기에서만 할 수 있어요.' }), ' 이 브라우저는 알람을 울리지 않고, 웹에서 울림 명령을 보내지 않아요.')));
    }
    let lastGroup = null;
    items.forEach((c, i) => {
      if (c.group !== lastGroup) { nodes.push(h('div', { class: 'cmd-group', role: 'presentation', text: c.group })); lastGroup = c.group; }
      nodes.push(h('div', { class: 'cmd-item' + (i === w.cmd.idx ? ' on' : ''), role: 'option', id: 'cmd-opt-' + i, 'aria-selected': i === w.cmd.idx ? 'true' : 'false',
        onmousemove: () => { if (w.cmd.idx !== i) { w.cmd.idx = i; markCmd(); } }, onclick: () => runCmd(i) },
        h('span', { class: 'cmd-ic' }, c.st ? status(c.st, { size: 16, label: false }) : c.gsq ? Screens.groupSquare(c.gsq, 'xs') : icon(c.ic || 'chevR', 16)),
        h('span', { class: 'cmd-label', text: c.label }), c.sub ? h('span', { class: 'cmd-sub', text: c.sub }) : null,
        c.kbd ? kbd(...c.kbd) : null));
    });
    if (!items.length && !BLOCK.test(w.cmd.q)) nodes.push(h('p', { class: 'cmd-empty', text: '‘' + w.cmd.q + '’에 맞는 명령이 없어요' }));
    box.replaceChildren(...nodes);
    markCmd();
  }
  function markCmd() {
    const w = W(); if (!w.cmd) return;
    const input = document.querySelector('.cmd-input');
    document.querySelectorAll('.cmd-item').forEach((el) => { const on = el.id === 'cmd-opt-' + w.cmd.idx; el.classList.toggle('on', on); el.setAttribute('aria-selected', on ? 'true' : 'false'); if (on) el.scrollIntoView({ block: 'nearest' }); });
    if (input) { if (w.cmd.items && w.cmd.items.length) input.setAttribute('aria-activedescendant', 'cmd-opt-' + w.cmd.idx); else input.removeAttribute('aria-activedescendant'); }
  }
  function cmdKey(e) {
    const w = W(); const c = w.cmd; if (!c) return;
    const n = (c.items || []).length;
    if (e.key === 'ArrowDown' || (e.ctrlKey && e.key === 'n')) { e.preventDefault(); if (n) { c.idx = (c.idx + 1) % n; markCmd(); } }
    else if (e.key === 'ArrowUp' || (e.ctrlKey && e.key === 'p')) { e.preventDefault(); if (n) { c.idx = (c.idx - 1 + n) % n; markCmd(); } }
    else if (e.key === 'Enter') { e.preventDefault(); if (n) runCmd(c.idx); }
    else if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); if (c.q) { c.q = ''; e.target.value = ''; c.idx = 0; renderCmdList(); } else closeCmd(); }
  }
  function runCmd(i) {
    const w = W(); const c = w.cmd && w.cmd.items[i]; if (!c) return;
    const wrap = document.querySelector('.cmd-wrap');
    w.cmd = null;
    if (wrap) Motion.cmdOut(wrap.querySelector('.cmd'), wrap.querySelector('.cmd-scrim')).then(() => wrap.remove());
    c.run();
    setTimeout(() => { if (!W().cmd && !W().help && !W().modal && !App.ui.dialog && !App.ui.sheet && (document.activeElement === document.body || !document.activeElement)) focusTitle(); }, 30);
  }

  /* ---------- 키보드 ---------- */
  function typing(t) { return t && (t.tagName === 'INPUT' || t.tagName === 'SELECT' || t.tagName === 'TEXTAREA' || t.isContentEditable); }
  function onKey(e) {
    const w = W();
    const k = e.key;
    if ((e.metaKey || e.ctrlKey) && k.toLowerCase() === 'k') { e.preventDefault(); if (w.cmd) closeCmd(); else openCmd(); return; }
    if (w.cmd) return; // 입력창이 처리
    if (w.help || w.modal) { if (k === 'Escape') { e.preventDefault(); w.help = false; w.modal = null; renderOverlays(); focusTitle(); } return; }
    if (App.ui.menu || App.ui.dialog || App.ui.sheet) return;
    if ((e.metaKey || e.ctrlKey) && k === 'Enter' && w.edit) { e.preventDefault(); save(); return; }
    if (w.singleKeys === false && k !== 'Escape' && k !== 'Enter') return; // WCAG 2.1.4: 단일 키 단축키 끄기
    if (typing(e.target)) {
      if (k === 'Escape' && w.edit) { e.preventDefault(); const isNew = w.edit.isNew; w.edit = null; if (isNew) go('schedules'); else { App.render(); } }
      return;
    }
    if (e.metaKey || e.ctrlKey || e.altKey) return;
    if (gPending && Date.now() - gPending < 1200) {
      gPending = 0;
      const map = { s: () => go('schedules'), d: () => go('devices'), a: () => go('account'), g: () => { const g = S().groups[0]; if (g) go('group', { groupId: g.id, gTab: 'status' }); } };
      if (map[k.toLowerCase()]) { e.preventDefault(); map[k.toLowerCase()](); }
      return;
    }
    const radio = e.target && e.target.getAttribute && e.target.getAttribute('role') === 'radio';
    switch (k) {
      case 'g': case 'G': gPending = Date.now(); e.preventDefault(); return;
      case '?': e.preventDefault(); w.help = true; renderOverlays(); return;
      case 'c': case 'C': e.preventDefault(); newAlarm(); return;
      case 'Escape': if (w.page === 'alarm') { e.preventDefault(); go('schedules'); } return;
      default: break;
    }
    if (w.page === 'schedules' || (w.page === 'group' && w.gTab === 'alarms')) {
      if (k === 'j' || k === 'J' || (k === 'ArrowDown' && !radio)) { e.preventDefault(); moveSel(1); }
      else if (k === 'k' || k === 'K' || (k === 'ArrowUp' && !radio)) { e.preventDefault(); moveSel(-1); }
      else if (k === 'Enter' && !(e.target && e.target.closest && e.target.closest('button'))) { e.preventDefault(); if (rows[w.sel]) openAlarm(rows[w.sel]); }
      else if (k === 'p' || k === 'P') { const a = Store.alarmById(rows[w.sel]); if (a && a.kind === 'group') { e.preventDefault(); Act.toggleAlarm(a.id); } }
    } else if (w.page === 'alarm' && w.alarmId !== 'new') {
      const ids = S().alarms.map((x) => x.id); const i = ids.indexOf(w.alarmId);
      if (k === 'j' || k === 'J') { e.preventDefault(); openAlarm(ids[(i + 1) % ids.length]); }
      else if (k === 'k' || k === 'K') { e.preventDefault(); openAlarm(ids[(i - 1 + ids.length) % ids.length]); }
      else if (k === 'p' || k === 'P') { const a = Store.alarmById(w.alarmId); if (a && a.kind === 'group') { e.preventDefault(); Act.toggleAlarm(a.id); } }
    }
  }

  return { render, go, openCmd, closeCmd, onKey };
})();
