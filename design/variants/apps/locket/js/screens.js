/* screens.js — 앱 화면 1: 오늘 · 알람 편집 · 울림 · 해제 후 순간 · 기록 */
'use strict';
(function () {
  const { h, icon, avatar } = LA;
  const C = LA.c, U = LA.ui;
  const SC = (LA.screens = {});
  const store = () => LA.store;
  const st = () => LA.store.state;

  /* 상단 바: 왼쪽 원(나) · 가운데 알약 · 오른쪽 원 */
  function topBar(center, right, opt = {}) {
    const me = store().me();
    const left = opt.left || (st().signedIn
      ? h('button', { type: 'button', class: 'cbtn cbtn--av', 'aria-label': '나 · 설정', onclick: () => LA.app.go('settings') }, avatar(me, { size: 40, decorative: true }))
      : C.circle('user', '나 · 설정', () => LA.app.go('settings')));
    return h('header', { class: 'topbar' }, left, h('div', { class: 'topbar-center' }, center), right || h('span', { class: 'topbar-spacer' }));
  }
  SC.topBar = topBar;
  function readinessBtn() {
    const r = st().ready;
    const issues = Object.values(r).filter((v) => !v).length;
    return C.circle(issues ? 'shield' : 'shieldOk', issues ? '울림 준비 상태 · 확인 필요 ' + issues + '개' : '울림 준비 상태 · 모두 정상', () => LA.app.go('settings', { anchor: 'ready' }), { dot: issues > 0 });
  }
  const FILTERS = () => {
    const out = [{ id: null, label: '모든 알람', kind: 'all' }, { id: 'personal', label: '내 알람', kind: 'me' }];
    st().groups.forEach((g) => out.push({ id: g.id, label: g.name, kind: 'group', g }));
    return out;
  };

  /* ── 오늘 ── */
  SC.today = function today() {
    const list = store().ordered(U.filter);
    if (U.todayIndex == null || U.todayIndex >= list.length) U.todayIndex = 0;
    if (U.focusAlarm) { const i = list.findIndex((a) => a.id === U.focusAlarm); if (i >= 0) U.todayIndex = i; U.focusAlarm = null; }
    const cur = list[U.todayIndex];
    const flabel = (FILTERS().find((f) => f.id === (U.filter || null)) || FILTERS()[0]).label;
    const filterBtn = h('button', { type: 'button', class: 'pill pill--top', 'aria-haspopup': 'menu', 'aria-expanded': 'false', 'aria-label': '보기: ' + flabel },
      icon(U.filter && U.filter.startsWith('g-') ? 'users' : (U.filter === 'personal' ? 'user' : 'cards'), 18), h('span', null, flabel), icon('down', 16, 'pill-chev'));
    filterBtn.addEventListener('click', () => LA.app.menu(filterBtn, FILTERS().map((f) => ({
      label: f.label, checked: (U.filter || null) === f.id,
      lead: f.kind === 'group' ? LA.cluster(store().members(f.g), { size: 26, max: 3, label: f.label }) : (f.kind === 'me' ? avatar(store().me(), { size: 26, decorative: true }) : h('span', { class: 'menu-ic' }, icon('cards', 18))),
      onclick: () => { U.filter = f.id; U.todayIndex = 0; LA.app.render('fade'); }
    }))));

    const root = h('div', { class: 'scr scr-today' + (U.grid ? ' is-grid' : '') },
      topBar(filterBtn, readinessBtn()),
      h('h1', { class: 'sr-only', tabindex: '-1', 'data-focus': '' }, '오늘'),
      statusPills());

    if (!list.length) {
      root.append(h('div', { class: 'empty' },
        h('div', { class: 'empty-art', 'aria-hidden': 'true' }, C.art()),
        h('p', { class: 'empty-title' }, U.filter ? '이 보기에는 알람이 없어요' : '첫 알람을 만들어 볼까요?'),
        h('p', { class: 'empty-sub' }, '로그인 없이 이 기기에서 바로 울려요')));
    } else if (U.grid) {
      root.append(h('ul', { class: 'agrid', role: 'list', 'aria-label': '모든 알람' }, list.map((a) => tile(a))));
    } else {
      root.append(pager(list), dots(list));
    }
    root.append(h('div', { class: 'shutter-row' + (U.grid ? ' is-sticky' : '') },
      C.capBtn(C.circle(U.grid ? 'cards' : 'grid', U.grid ? '카드로 보기' : '모아 보기', () => { U.grid = !U.grid; LA.app.render('fade'); }), U.grid ? '카드' : '모아 보기'),
      C.capBtn(C.shutter({ label: '새 알람 만들기', icon: 'plus', onclick: (e) => { LA.motion.release(e.currentTarget); LA.app.go('edit', { id: null }, { kind: 'up' }); } }), '새 알람'),
      C.capBtn(C.circle('edit', cur ? '이 알람 편집: ' + cur.name : '편집', () => cur && LA.app.go('edit', { id: cur.id }, { kind: 'up', share: shareCard(cur) }), { disabled: !cur }), '편집')));
    if (!U.grid && list.length) root.append(h('div', { class: 'friends-slot' }, C.friendRow(cur)));
    return { node: root, tab: 'today' };
  };
  function shareCard(a) {
    const el = document.querySelector('.device [data-vt="vf-' + a.id + '"]');
    return el ? [{ from: el, name: 'vf-hero', to: '.device [data-vt="vf-' + a.id + '"]' }] : null;
  }
  SC.shareCard = shareCard;
  function statusPills() {
    const wrap = h('div', { class: 'status-pills', 'aria-live': 'polite' });
    const r = st().ring;
    if (r && r.phase === 'snoozed') {
      const a = store().alarm(r.alarmId);
      wrap.append(h('button', { type: 'button', class: 'spill spill--snooze', onclick: () => LA.app.snoozeSheet() },
        h('span', { class: 'spill-dot', 'aria-hidden': 'true' }), icon('zz', 16),
        h('span', null, '스누즈 중 · '), h('span', { class: 'spill-time', 'data-snooze-left': '' }, LA.mmss(((r.snoozeUntil - Date.now()) * LA.DEMO.SPEED))),
        h('span', { class: 'spill-sub' }, ' · ' + a.name)));
    }
    Object.entries(st().occ).forEach(([aid, o]) => {
      if (o.deliver === 'pending' || o.deliver === 'waiting') {
        wrap.append(h('span', { class: 'spill spill--deliver' }, h('span', { class: 'spinner', 'aria-hidden': 'true' }),
          o.deliver === 'waiting' ? '연결되면 그룹에 해제를 전달해요' : '그룹에 해제 전달 중…'));
      }
    });
    if (U.offline) wrap.append(h('span', { class: 'spill spill--off' }, icon('offline', 16), '오프라인 · 이 기기 알람은 그대로 울려요'));
    return wrap;
  }

  function pager(list) {
    const track = h('div', { class: 'pager', tabindex: '0', role: 'region', 'aria-roledescription': '카드 넘기기', 'aria-label': '알람 카드 ' + list.length + '개 · 좌우로 넘기기' },
      list.map((a, i) => h('div', { class: 'pg-item', 'data-sky': a.sky, 'data-i': i, 'aria-hidden': i === U.todayIndex ? null : 'true', inert: i === U.todayIndex ? null : '' },
        C.vf(a, { toggle: (v) => toggleFrom(a, v) }))));
    requestAnimationFrame(() => {
      const it = track.children[U.todayIndex];
      if (it) track.scrollLeft = it.offsetLeft - (track.clientWidth - it.clientWidth) / 2;
      LA.app.pagerFx(track);
    });
    let t = null;
    track.addEventListener('scroll', () => {
      LA.app.pagerFx(track);
      clearTimeout(t);
      t = setTimeout(() => settle(track, list), 90);
    }, { passive: true });
    track.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') { e.preventDefault(); goCard(U.todayIndex + (e.key === 'ArrowRight' ? 1 : -1), list); }
    });
    return track;
  }
  function settle(track, list) {
    const mid = track.scrollLeft + track.clientWidth / 2;
    let best = 0, bd = Infinity;
    Array.from(track.children).forEach((c, i) => { const d = Math.abs(c.offsetLeft + c.clientWidth / 2 - mid); if (d < bd) { bd = d; best = i; } });
    if (best !== U.todayIndex) { U.todayIndex = best; refreshCurrent(list); }
  }
  function goCard(i, list) {
    if (i < 0 || i >= list.length) return;
    U.todayIndex = i;
    const track = document.querySelector('.device .pager');
    const it = track && track.children[i];
    if (it) track.scrollTo({ left: it.offsetLeft - (track.clientWidth - it.clientWidth) / 2, behavior: LA.motion.reduced() ? 'auto' : 'smooth' });
    refreshCurrent(list);
  }
  /* 현재 카드가 바뀌면 점·친구 줄·편집 버튼만 갈아 끼운다(전체 다시 그리기 없음) */
  function refreshCurrent(list) {
    const dev = document.querySelector('.device');
    const cur = list[U.todayIndex];
    LA.$$('.pg-item', dev).forEach((it, i) => { const on = i === U.todayIndex; it.toggleAttribute('inert', !on); if (on) it.removeAttribute('aria-hidden'); else it.setAttribute('aria-hidden', 'true'); });
    LA.$$('.dots [role=tab]', dev).forEach((d, i) => { d.setAttribute('aria-selected', i === U.todayIndex ? 'true' : 'false'); d.tabIndex = i === U.todayIndex ? 0 : -1; });
    const slot = dev.querySelector('.friends-slot');
    if (slot) { slot.replaceChildren(C.friendRow(cur)); if (!LA.motion.reduced()) LA.motion.anim(slot, [{ opacity: 0.2, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 240, easing: 'cubic-bezier(.2,.8,.2,1)' }); }
    const eb = dev.querySelectorAll('.shutter-row .cbtn')[1];
    if (eb && cur) { eb.setAttribute('aria-label', '이 알람 편집: ' + cur.name); eb.onclick = () => LA.app.go('edit', { id: cur.id }, { kind: 'up', share: shareCard(cur) }); }
  }
  function dots(list) {
    return h('div', { class: 'dots', role: 'tablist', 'aria-label': '알람 카드 위치' }, list.map((a, i) =>
      h('button', { type: 'button', role: 'tab', class: 'dot', 'aria-selected': i === U.todayIndex ? 'true' : 'false', tabindex: i === U.todayIndex ? '0' : '-1', 'aria-label': (i + 1) + '번째 · ' + LA.fmt(a.h, a.m) + ' ' + a.name, onclick: () => goCard(i, list) },
        h('span', { class: 'dot-mark', 'aria-hidden': 'true' }))));
  }
  function toggleFrom(a, v) {
    if (a.kind === 'group' && !st().signedIn) return false;
    const on = store().toggleActive(a.id);
    LA.app.toast(a.kind === 'group' ? (on ? '참여했어요 · 내 기기에만 예약돼요' : '참여를 껐어요 · 이 기기 예약 취소') : (on ? '켰어요 · ' + LA.fmt(a.h, a.m) : '껐어요'));
    LA.app.render('none');
    return true;
  }
  function tile(a) {
    const on = store().active(a);
    const g = a.groupId ? store().group(a.groupId) : null;
    return h('li', { class: 'tile' + (on ? '' : ' is-off'), 'data-sky': a.sky },
      C.art(),
      h('button', { type: 'button', class: 'tile-main', 'data-vt': 'vf-' + a.id, 'aria-label': LA.fmt(a.h, a.m) + ' ' + a.name + ' · ' + LA.daysText(a.days) + (g ? ' · ' + g.name : ' · 개인') + ' — 편집', onclick: (e) => LA.app.go('edit', { id: a.id }, { kind: 'up', share: [{ from: e.currentTarget, name: 'vf-hero', to: '.device [data-vt="vf-' + a.id + '"]' }] }) },
        h('span', { class: 'tile-kind' }, icon(a.kind === 'group' ? 'users' : 'user', 14), g ? g.name : '개인'),
        h('span', { class: 'tile-time' }, LA.fmt(a.h, a.m)),
        h('span', { class: 'tile-name' }, a.name),
        h('span', { class: 'tile-days' }, LA.daysText(a.days))),
      h('div', { class: 'tile-sw' }, C.switch(on, (v) => toggleFrom(a, v), { cls: 'sw--glass', label: (a.kind === 'group' ? '내 참여: ' : '켜기: ') + a.name })));
  }

  /* ── 알람 편집(“보낼 대상 고르기” 화면 응용) ── */
  SC.edit = function edit(params) {
    const ex = params.id ? store().alarm(params.id) : null;
    if (!U.draft || U.draft._for !== (params.id || 'new')) {
      U.draft = ex ? JSON.parse(JSON.stringify(ex)) : { kind: 'personal', h: 7, m: 0, days: [1, 2, 3, 4, 5], name: '', sky: 'dawn', enabled: true, snoozeMin: 5, sound: true, vibrate: true };
      if (!ex && params.groupId) Object.assign(U.draft, { kind: 'group', groupId: params.groupId, joined: false, allowDismiss: false, allowSnooze: false, dismissScope: 'self', snoozeScope: 'self', sky: (store().group(params.groupId) || {}).sky || 'dawn' });
      U.draft._for = params.id || 'new';
    }
    const d = U.draft;
    const g = d.groupId ? store().group(d.groupId) : null;
    const locked = !!(ex && d.kind === 'group' && g && g.role === 'member'); // Member는 그룹 일정 잠금
    const root = h('div', { class: 'scr scr-edit' });
    root.append(h('header', { class: 'topbar' },
      C.circle('close', '닫기', () => { U.draft = null; LA.app.back(); }),
      h('h1', { class: 'topbar-title', tabindex: '-1', 'data-focus': '' }, ex ? '알람 편집' : '새 알람'),
      ex ? C.circle('trash', '알람 삭제', () => LA.sheets.confirmDelete(ex), { disabled: locked }) : h('span', { class: 'topbar-spacer' })));

    /* 카드: 큰 시각 입력 + 이름 캡션 */
    const time = h('div', { class: 'tedit', role: 'group', 'aria-label': '시각' }, spin('h', d, locked), h('span', { class: 'tedit-colon', 'aria-hidden': 'true' }, ':'), spin('m', d, locked));
    const nameIn = h('input', { class: 'vf-cap vf-cap--input', type: 'text', maxlength: '24', placeholder: '알람 이름 추가', 'aria-label': '알람 이름', value: d.name || '', disabled: locked, autocomplete: 'off' });
    nameIn.addEventListener('input', () => { d.name = nameIn.value; });
    const card = h('article', { class: 'vf vf--edit', 'data-sky': d.sky, 'data-vt': 'vf-' + (ex ? ex.id : 'new') },
      C.art(),
      h('div', { class: 'vf-top' }, h('span', { class: 'chip-glass' }, icon(d.kind === 'group' ? 'users' : 'user', 16), h('span', null, g ? g.name : '개인 알람')),
        locked ? h('span', { class: 'chip-glass' }, icon('lock', 14), '관리자만 일정 변경') : null),
      time,
      h('div', { class: 'vf-bottom' }, nameIn));
    root.append(card);

    /* 하늘 색(장식) */
    const skies = [['dawn', '새벽'], ['ember', '노을'], ['mist', '안개'], ['meadow', '들판'], ['sea', '바다']];
    root.append(h('div', { class: 'swatches', role: 'radiogroup', 'aria-label': '카드 하늘 색' }, skies.map(([k, n]) => {
      const b = h('button', { type: 'button', role: 'radio', class: 'swatch', 'data-sky': k, 'aria-checked': d.sky === k ? 'true' : 'false', tabindex: d.sky === k ? '0' : '-1', 'aria-label': n },
        h('span', { class: 'swatch-dot', 'aria-hidden': 'true' }));
      b.addEventListener('click', () => {
        d.sky = k; card.dataset.sky = k;
        LA.$$('.swatch', root).forEach((x) => { x.setAttribute('aria-checked', x === b ? 'true' : 'false'); x.tabIndex = x === b ? 0 : -1; });
      });
      return b;
    })));

    root.append(h('div', { class: 'shutter-row' },
      C.capBtn(C.circle('close', '취소', () => { U.draft = null; LA.app.back(); }), '취소'),
      C.capBtn(C.shutter({ label: '저장', icon: 'check', cls: 'shutter--accent', onclick: (e) => { LA.motion.release(e.currentTarget); saveDraft(ex); } }), '저장'),
      C.capBtn(C.circle('down', '세부 설정으로', () => { const el = root.querySelector('#edit-more'); if (el) el.scrollIntoView({ behavior: LA.motion.reduced() ? 'auto' : 'smooth', block: 'start' }); }), '세부')));

    /* 누구와? — 하단 친구 줄(개인 / 그룹) */
    const who = h('div', { class: 'who', role: 'radiogroup', 'aria-label': '누구와 울릴까요' });
    const opts = [{ id: null, label: '나만', sub: '개인', node: avatar(store().me(), { size: 60, decorative: true }) }];
    st().groups.forEach((gg) => opts.push({ id: gg.id, label: gg.name, sub: gg.role === 'member' ? '관리자만 추가' : '그룹', node: LA.cluster(store().members(gg), { size: 28, max: 3, label: gg.name }), g: gg }));
    opts.forEach((o) => {
      const sel = (d.groupId || null) === o.id;
      const lockReason = ex ? (sel ? null : '저장된 알람은 종류를 바꿀 수 없어요') : (o.g && o.g.role === 'member' ? '이 그룹은 관리자만 알람을 추가해요' : null);
      const b = h('button', { type: 'button', role: 'radio', class: 'who-opt', 'aria-checked': sel ? 'true' : 'false', tabindex: sel ? '0' : '-1', 'aria-disabled': lockReason ? 'true' : null, 'aria-label': o.label + (lockReason ? ' · ' + lockReason : '') },
        h('span', { class: 'who-face' }, o.node, lockReason ? h('span', { class: 'who-lock', 'aria-hidden': 'true' }, icon('lock', 12)) : null),
        h('span', { class: 'who-name' }, o.label));
      b.addEventListener('click', () => {
        if (lockReason) { LA.app.toast(lockReason); return; }
        if (o.id) Object.assign(d, { kind: 'group', groupId: o.id, joined: d.joined || false, allowDismiss: !!d.allowDismiss, allowSnooze: !!d.allowSnooze, dismissScope: d.dismissScope || 'self', snoozeScope: d.snoozeScope || 'self' });
        else { d.kind = 'personal'; delete d.groupId; if (d.enabled == null) d.enabled = true; }
        LA.app.render('none');
      });
      who.append(b);
    });
    if (!st().signedIn && !ex) {
      who.append(h('button', { type: 'button', class: 'who-opt', 'aria-label': '그룹 알람은 계정이 필요해요 · 만 16세 이상 확인 후 Google 로그인', onclick: () => LA.app.startAccount() },
        h('span', { class: 'who-face who-face--add' }, icon('users', 24), h('span', { class: 'who-lock', 'aria-hidden': 'true' }, icon('lock', 12))),
        h('span', { class: 'who-name' }, '그룹(16+)')));
    }
    root.append(h('section', { class: 'who-wrap', 'aria-labelledby': 'who-t' }, h('h2', { class: 'who-title', id: 'who-t' }, '누구와 울릴까요?'), who));

    /* 세부 설정 */
    const more = h('div', { class: 'more', id: 'edit-more' });
    more.append(C.section('반복', [
      h('div', { class: 'daychips', role: 'group', 'aria-label': '반복 요일' }, [1, 2, 3, 4, 5, 6, 0].map((dd) => {
        const b = h('button', { type: 'button', class: 'daychip', 'aria-pressed': d.days.includes(dd) ? 'true' : 'false', 'aria-label': LA.DAYS_FULL[dd], disabled: locked }, LA.DAYS[dd]);
        b.addEventListener('click', () => { d.days = d.days.includes(dd) ? d.days.filter((x) => x !== dd) : d.days.concat(dd); b.setAttribute('aria-pressed', d.days.includes(dd) ? 'true' : 'false'); updPreview(); });
        return b;
      })),
      h('div', { class: 'presets' }, [['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['매일', [0, 1, 2, 3, 4, 5, 6]]].map(([n, v]) =>
        h('button', { type: 'button', class: 'pill pill--soft', disabled: locked, onclick: () => { d.days = v.slice(); LA.app.render('none'); } }, n)))
    ]));
    const preview = h('ol', { class: 'nextlist', 'aria-label': '다음 울림 3회' });
    function updPreview() {
      preview.replaceChildren();
      let from = new Date();
      for (let i = 0; i < 3; i++) {
        const n = LA.nextOcc(d, from); if (!n) break;
        preview.append(h('li', null, h('span', { class: 'nl-day' }, LA.dayLabel(n)), h('span', { class: 'nl-time' }, LA.fmtDate(n))));
        if (!d.days.length) break;
        from = new Date(n.getTime() + 60000);
      }
    }
    U.updPreview = updPreview;
    updPreview();
    more.append(C.section('다음 울림', [preview, h('p', { class: 'sec-foot' }, icon('phone', 14), C.devicesText(Object.assign({}, d, { joined: true, enabled: true })))]));
    more.append(C.section('소리와 스누즈', [
      C.rowSwitch('소리', '기기별 설정 · 이 기기', d.sound, (v) => { d.sound = v; }, { icon: 'sound' }),
      C.rowSwitch('진동', null, d.vibrate, (v) => { d.vibrate = v; }, { icon: 'vibrate' }),
      h('div', { class: 'row row--stack' }, h('span', { class: 'row-title', id: 'snz-t' }, '스누즈 간격 · 회차당 3회'),
        C.seg('스누즈 간격', [{ value: 5, label: '5분' }, { value: 10, label: '10분' }, { value: 15, label: '15분' }], d.snoozeMin, (v) => { d.snoozeMin = v; })),
      C.rowLink('시간대', '서울 (UTC+9) · 기기 시간대', () => LA.app.toast('시간대 선택은 기존 시안과 같아요(이 시안에서는 고정)'), { icon: 'globe' })
    ]));
    if (d.kind === 'group') more.append(groupMine(d, ex));
    if (ex) more.append(h('div', { class: 'more-foot' }, C.btn('알람 삭제', () => LA.sheets.confirmDelete(ex), { kind: 'danger', icon: 'trash', disabled: locked })));
    root.append(more);
    return { node: root, tab: null };
  };
  function spin(part, d, locked) {
    const max = part === 'h' ? 24 : 60;
    const val = h('span', { class: 'tedit-val', role: 'spinbutton', tabindex: locked ? '-1' : '0', 'aria-label': part === 'h' ? '시' : '분', 'aria-valuemin': '0', 'aria-valuemax': String(max - 1), 'aria-valuenow': String(d[part]), 'aria-readonly': locked ? 'true' : null }, LA.pad(d[part]));
    const set = (n) => {
      d[part] = (n + max) % max;
      val.textContent = LA.pad(d[part]);
      val.setAttribute('aria-valuenow', String(d[part]));
      if (!LA.motion.reduced()) LA.motion.anim(val, [{ transform: 'translateY(' + (n > d[part] ? 8 : -8) + 'px)', opacity: 0.4 }, { transform: 'none', opacity: 1 }], { spring: 'dot' });
      if (U.updPreview) U.updPreview();
    };
    const step = part === 'h' ? 1 : 5;
    val.addEventListener('keydown', (e) => {
      if (locked) return;
      if (e.key === 'ArrowUp') { e.preventDefault(); set(d[part] + 1); }
      else if (e.key === 'ArrowDown') { e.preventDefault(); set(d[part] - 1); }
      else if (e.key === 'PageUp') { e.preventDefault(); set(d[part] + step * 2); }
      else if (e.key === 'PageDown') { e.preventDefault(); set(d[part] - step * 2); }
    });
    return h('div', { class: 'tedit-col' },
      h('button', { type: 'button', class: 'tedit-step', 'aria-label': (part === 'h' ? '시 ' : '분 ') + '+' + step, disabled: locked, onclick: () => set(d[part] + step) }, icon('up', 22)),
      val,
      h('button', { type: 'button', class: 'tedit-step', 'aria-label': (part === 'h' ? '시 ' : '분 ') + '−' + step, disabled: locked, onclick: () => set(d[part] - step) }, icon('down', 22)));
  }
  /* 그룹 알람의 ‘나의 설정’: 참여 · 범위 2종 · 수신 허용 2종(모두 기본 꺼짐/내 기기만) */
  function groupMine(d, ex) {
    const consentRow = (type) => C.rowSwitch(
      type === 'dismiss' ? '다른 멤버가 내 알람을 해제' : '다른 멤버가 내 알람을 스누즈',
      type === 'dismiss' ? '허용한 멤버끼리만 · 늦잠 위험이 있어요' : '울리는 중일 때만 · 최대 2회 · 내 직접 1회는 남겨요',
      type === 'dismiss' ? d.allowDismiss : d.allowSnooze,
      (v) => {
        const key = type === 'dismiss' ? 'allowDismiss' : 'allowSnooze';
        const scopeKey = type === 'dismiss' ? 'dismissScope' : 'snoozeScope';
        if (v) { LA.sheets.consent(type, () => { d[key] = true; if (ex) { ex[key] = true; LA.store.patch(() => {}, 'consent'); } LA.app.render('none'); LA.app.toast('허용했어요 · 바로 적용돼요'); }); return false; }
        d[key] = false; d[scopeKey] = 'self';
        if (ex) { ex[key] = false; ex[scopeKey] = 'self'; LA.store.patch(() => {}, 'consent'); }
        LA.app.toast('허용을 껐어요 · 이 기기에서 바로 막아요');
        LA.app.render('none');
        return true;
      }, { icon: type === 'dismiss' ? 'check' : 'zz' });
    const scopeSeg = (type) => {
      const allowed = type === 'dismiss' ? d.allowDismiss : d.allowSnooze;
      const key = type === 'dismiss' ? 'dismissScope' : 'snoozeScope';
      return h('div', { class: 'row row--stack' },
        h('span', { class: 'row-title' }, type === 'dismiss' ? '내가 해제하면' : '내가 스누즈하면'),
        C.seg(type === 'dismiss' ? '해제 범위' : '스누즈 범위', [{ value: 'self', label: '내 기기만', icon: 'phone' }, { value: 'group', label: '그룹 전체', icon: 'users', lock: !allowed }], d[key], (v) => {
          if (v === 'group' && !allowed) { LA.app.toast('그룹 전체는 같은 행동을 먼저 허용해야 골라져요'); return false; }
          d[key] = v; return true;
        }),
        h('span', { class: 'row-sub' }, '그룹 전체 = 같은 행동을 허용한 참여 멤버에게만 · 즉시 반영은 보장되지 않아요'));
    };
    return C.section('나의 그룹 설정', [
      h('p', { class: 'sec-lead' }, '참여·범위·허용은 나에게만 적용돼요. 그룹에 가입해도 알람은 직접 켜야 울려요.'),
      C.rowSwitch('이 알람에 참여', d.joined ? '내 기기에 예약돼요' : '꺼져 있어요(기본)', !!d.joined, (v) => { d.joined = v; }, { icon: 'bell' }),
      scopeSeg('dismiss'), scopeSeg('snooze'),
      h('div', { class: 'subhead' }, '다른 멤버의 행동 받기'),
      consentRow('dismiss'), consentRow('snooze')
    ], { cls: 'sec--group', icon: 'users' });
  }
  function saveDraft(ex) {
    const d = U.draft;
    const out = JSON.parse(JSON.stringify(d)); delete out._for;
    if (!out.name) out.name = d.kind === 'group' ? '그룹 알람' : '알람';
    const saved = store().saveAlarm(out);
    U.draft = null;
    const n = LA.nextOcc(saved, new Date());
    const on = store().active(saved);
    LA.app.toast(on && n ? '저장했어요 · ' + LA.dayLabel(n) + ' ' + LA.fmtDate(n) + ' · ' + C.devicesText(saved) : (saved.kind === 'group' ? '저장했어요 · 참여를 켜야 내 기기에서 울려요' : '저장했어요 · 꺼져 있어요'));
    U.filter = null; U.grid = false; U.focusAlarm = saved.id;
    LA.app.back({ kind: 'down', share: [{ from: document.querySelector('.device .vf--edit'), name: 'vf-hero', to: '.device .pager [data-vt="vf-' + saved.id + '"]' }] });
  }

  /* ── 울림(앱 전용 전체 화면) ── */
  SC.ring = function ring() {
    const r = st().ring; if (!r) return null;
    const a = store().alarm(r.alarmId); if (!a) return null;
    const g = a.groupId ? store().group(a.groupId) : null;
    const lock = !!U.lock;
    const left = Math.max(0, r.endsAt - Date.now());
    const scopeTxt = (s) => (s === 'group' ? '그룹 전체 · 허용한 멤버' : '내 기기만');
    const dScope = a.kind === 'group' ? a.dismissScope : 'self';
    const sScope = a.kind === 'group' ? a.snoozeScope : 'self';
    const snLeft = 3 - r.snoozes;
    const layer = h('div', { class: 'ring', 'data-sky': a.sky, 'data-theme': 'dark', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-time', 'aria-describedby': 'ring-name' },
      h('div', { class: 'ring-bg', 'aria-hidden': 'true' }, h('span', { class: 'ring-glow' }), h('span', { class: 'ring-glow ring-glow--2' })),
      h('div', { class: 'statusbar statusbar--ring', 'aria-hidden': 'true' }, h('span', { 'data-clock': '' }, LA.fmtDate(new Date())), h('span', { class: 'sb-icons' }, icon('bell', 14))),
      h('div', { class: 'ring-top', 'data-rise': '' },
        h('span', { class: 'chip-glass' }, icon(lock ? 'bell' : (a.kind === 'group' ? 'users' : 'user'), 16), lock ? '알람' : (g ? '그룹 알람 · ' + g.name : '개인 알람')),
        U.offline ? h('span', { class: 'chip-glass chip-glass--warn' }, icon('offline', 14), '오프라인') : null),
      h('div', { class: 'vf vf--ring', 'data-sky': a.sky, 'data-vt': 'vf-ring', 'data-rise': '' },
        C.art(),
        h('div', { class: 'vf-mid' },
          h('div', { class: 'vf-time', id: 'ring-time' }, LA.fmt(a.h, a.m)),
          h('div', { class: 'vf-when', 'aria-live': 'off' }, h('span', { 'data-auto-left': '' }, LA.mmss(left * LA.DEMO.SPEED)), ' 뒤 자동 종료(미응답)')),
        h('div', { class: 'vf-bottom' }, h('span', { class: 'vf-cap', id: 'ring-name' }, lock ? '알람' : a.name))),
      h('div', { class: 'ring-dismiss-wrap', 'data-rise': '' },
        h('button', { type: 'button', class: 'ring-dismiss', 'aria-label': '해제 · ' + scopeTxt(dScope), onclick: (e) => LA.app.doDismiss(dScope, e.currentTarget) },
          ringMeter(r),
          h('span', { class: 'ring-dismiss-core', 'aria-hidden': 'true' }, '해제')),
        h('span', { class: 'ring-scope', 'aria-hidden': 'true' }, icon(dScope === 'group' ? 'users' : 'phone', 14), scopeTxt(dScope))),
      h('button', { type: 'button', class: 'ring-snooze', 'data-rise': '', disabled: snLeft <= 0, 'aria-label': snLeft > 0 ? '스누즈 ' + a.snoozeMin + '분 · ' + scopeTxt(sScope) + ' · 남은 스누즈 ' + snLeft + '회' : '스누즈를 모두 썼어요', onclick: () => LA.app.doSnooze(sScope) },
        icon('zz', 22),
        h('span', { class: 'ring-snooze-main' }, snLeft > 0 ? '스누즈 ' + a.snoozeMin + '분' : '스누즈 모두 사용'),
        h('span', { class: 'ring-snooze-sub' }, scopeTxt(sScope)),
        h('span', { class: 'snz-dots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('span', { class: 'snz-dot' + (i < snLeft ? ' is-on' : '') })))),
      h('div', { class: 'ring-links', 'data-rise': '' },
        h('button', { type: 'button', class: 'linkbtn linkbtn--ring', onclick: (e) => LA.app.doDismiss('self', e.currentTarget) }, icon('phone', 16), '이 기기만 해제'),
        U.multi ? h('button', { type: 'button', class: 'linkbtn linkbtn--ring', onclick: (e) => LA.app.doDismiss('self', e.currentTarget, true) }, '내 현재 알람 모두 해제(이 기기만)') : null),
      h('p', { class: 'ring-note', 'data-rise': '' },
        lock ? '잠금을 풀면 알람 이름과 범위 설명이 보여요.' : U.offline ? '오프라인이에요. 이 기기 해제는 바로 되고, 그룹 전달은 연결되면 시도해요.'
          : (dScope === 'group' ? '그룹 전체 해제는 허용한 멤버에게만 전달되고, 바로 멈춘다는 보장은 없어요.' : (a.kind === 'group' ? '내 해제는 그룹 공개를 켰을 때만 다른 멤버에게 보여요.' : '이 알람은 나만 봐요.'))));
    return layer;
  };
  function ringMeter(r) {
    const total = LA.DEMO.AUTO_END_MS;
    const left = Math.max(0, r.endsAt - Date.now());
    const s = LA.svgEl('svg', { class: 'ring-meter', viewBox: '0 0 120 120', 'aria-hidden': 'true' });
    s.append(LA.svgEl('circle', { class: 'rm-track', cx: '60', cy: '60', r: '56' }));
    const arc = LA.svgEl('circle', { class: 'rm-arc', cx: '60', cy: '60', r: '56', pathLength: '100' });
    arc.style.setProperty('--from', String(100 * (1 - left / total)));
    arc.style.setProperty('--left', left + 'ms');
    s.append(arc);
    return s;
  }

  /* ── 해제 후 ‘함께’ 순간 ── */
  SC.moment = function moment(params) {
    const a = store().alarm(params.id);
    if (!a) return SC.today();
    const g = a.groupId ? store().group(a.groupId) : null;
    const o = st().occ[a.id];
    const scope = (o && o.mine && o.mine.scope) || params.scope || 'self';
    const next = LA.nextOcc(a, new Date());
    const root = h('div', { class: 'scr scr-moment', 'data-sky': a.sky },
      h('div', { class: 'moment-bg', 'aria-hidden': 'true' }),
      h('header', { class: 'topbar' }, C.circle('close', '닫기', () => LA.app.tab('today')), h('span', { class: 'topbar-spacer' }), h('span', { class: 'topbar-spacer' })),
      h('div', { class: 'moment-head' },
        h('span', { class: 'moment-medal', 'aria-hidden': 'true' }, icon('check', 40)),
        h('h1', { class: 'moment-title', tabindex: '-1', 'data-focus': '' }, '해제했어요'),
        h('p', { class: 'moment-sub' }, LA.fmt(a.h, a.m) + ' ' + a.name + ' · ' + (scope === 'group' ? '그룹 전체로' : '이 기기만'))));
    if (g) {
      const sum = store().summary(a);
      const rs = store().responses(a);
      const deliver = o && o.deliver;
      root.append(h('article', { class: 'moment-card', 'data-vt': 'vf-ring', 'data-sky': a.sky },
        C.art(),
        h('div', { class: 'mc-head' }, h('span', { class: 'chip-glass' }, icon('users', 16), g.name + ' · 이번 회차')),
        h('ul', { class: 'mc-faces', role: 'list' }, rs.map((r) => {
          const key = a.id + ':' + r.p.id + ':' + r.st + ':' + (o ? o.at : 0);
          const fresh = r.st !== 'private' && r.st !== 'none' && LA.motion.isNew(key);
          return h('li', { class: 'mc-face' + (r.me ? ' is-me' : '') },
            avatar(r.p, { size: 60, state: r.st, cls: fresh ? 'is-new' : '' }),
            h('span', { class: 'mc-name' }, r.me ? '나' : r.p.name),
            h('span', { class: 'mc-cap', 'data-st': r.st, 'aria-hidden': 'true' }, r.me && !g.share ? '나만 봐요' : LA.STATE_TEXT[r.st]));
        })),
        h('p', { class: 'mc-sum', 'aria-live': 'polite' },
          h('strong', null, '공개 멤버 ' + sum.pubResponded + '명 응답'),
          sum.privateCount ? h('span', { class: 'sum-lock' }, icon('lock', 13), '비공개 ' + sum.privateCount + '명') : null),
        deliver ? h('p', { class: 'mc-deliver' + (deliver === 'done' ? ' is-done' : '') },
          deliver === 'done' ? icon('check', 16) : h('span', { class: 'spinner', 'aria-hidden': 'true' }),
          deliver === 'done' ? '그룹에 전달했어요 · 결과는 공개 멤버만 보여요' : (deliver === 'waiting' ? '연결되면 그룹에 전달해요' : '그룹에 해제 전달 중…')) : null));
      root.append(h('p', { class: 'moment-note' }, '해제는 기상 증명이 아니에요. 공개를 켠 멤버의 응답만 보여요.'));
    } else {
      root.append(h('article', { class: 'moment-card moment-card--solo', 'data-vt': 'vf-ring', 'data-sky': a.sky }, C.art(),
        h('div', { class: 'mc-solo' }, avatar(store().me(), { size: 72, state: 'dismiss', cls: 'is-new' }), h('strong', null, '개인 알람 · 나만 봐요'))));
    }
    root.append(h('p', { class: 'moment-done' }, icon('sun', 18), next ? '이 알람은 끝났어요 · 다음 ' + LA.dayLabel(next) + ' ' + LA.fmtDate(next) : '이 알람은 끝났어요'),
      h('button', { type: 'button', class: 'moment-widget', 'aria-label': '홈 위젯에서 보기 · 제안', onclick: () => LA.app.go('widgets') },
        h('span', { class: 'mw-prev', 'aria-hidden': 'true', inert: '' }, LA.widgets.small()),
        h('span', { class: 'mw-text' }, h('strong', null, '홈 화면 위젯에도 같은 모습'), h('span', null, '공개 멤버만 · 이니셜만 · 이 기기 정보로'), C.suggest('제안')),
        icon('right', 20, 'row-chev')),
      h('div', { class: 'moment-actions' },
        C.btn('완료', () => LA.app.tab('today'), { kind: 'primary', cls: 'btn--block' })),
      h('button', { type: 'button', class: 'suggest-card', onclick: () => LA.app.toast('제안 기능 · 출시 범위 밖이에요(사진 인증·강제 공유 없음)') },
        C.suggest(), h('span', null, '아침 한 장 남기기 — 원할 때만, 그룹에 보낼지 매번 선택')));
    return { node: root, tab: null, dark: true };
  };

  /* ── 기록(사진 기록 격자 응용) ── */
  const RES = {
    dismiss: { label: '해제', full: '해제', icon: 'check', sky: 'meadow' },
    snooze: { label: '스누즈', full: '스누즈', icon: 'zz', sky: 'mist' },
    timeout: { label: '자동 종료', full: '자동 종료(미응답)', icon: 'clock', sky: null },
    unknown: { label: '미확인', full: '결과 미확인', icon: 'info', sky: null },
    group: { label: '그룹 명령', full: '그룹 명령 적용', icon: 'users', sky: 'sea' },
    test: { label: '시험 울림', full: '시험 울림', icon: 'sound', sky: 'dawn' }
  };
  SC.RES = RES;
  SC.history = function history() {
    const all = st().history.slice().sort((x, y) => y.at - x.at);
    const list = U.hfilter ? all.filter((e) => e.result === U.hfilter) : all;
    const fl = U.hfilter ? RES[U.hfilter].full : '모든 결과';
    const fbtn = h('button', { type: 'button', class: 'pill pill--top', 'aria-haspopup': 'menu', 'aria-expanded': 'false', 'aria-label': '결과 필터: ' + fl }, icon('history', 18), h('span', null, fl), icon('down', 16, 'pill-chev'));
    fbtn.addEventListener('click', () => LA.app.menu(fbtn, [{ k: null, label: '모든 결과' }].concat(Object.keys(RES).map((k) => ({ k, label: RES[k].full }))).map((f) => ({
      label: f.label, checked: (U.hfilter || null) === f.k, lead: h('span', { class: 'menu-ic' }, icon(f.k ? RES[f.k].icon : 'history', 18)),
      onclick: () => { U.hfilter = f.k; LA.app.render('fade'); }
    }))));
    const root = h('div', { class: 'scr scr-history' }, topBar(fbtn, C.circle('download', '내 기록 내보내기(JSON)', () => LA.app.exportJSON())),
      h('h1', { class: 'big-title', tabindex: '-1', 'data-focus': '' }, '기록'),
      h('p', { class: 'big-sub' }, '내 해제·스누즈만 · 30일 보관'));
    if (!list.length) {
      root.append(h('div', { class: 'empty' }, h('div', { class: 'empty-art', 'aria-hidden': 'true' }, C.art()), h('p', { class: 'empty-title' }, '아직 기록이 없어요'), h('p', { class: 'empty-sub' }, '알람이 울리고 끝나면 여기에 남아요')));
    }
    const byDay = new Map();
    list.forEach((e) => { const d = new Date(e.at); const k = d.toDateString(); if (!byDay.has(k)) byDay.set(k, { d, items: [] }); byDay.get(k).items.push(e); });
    byDay.forEach(({ d, items }) => {
      root.append(h('section', { class: 'hday', 'aria-label': LA.dayLabel(d) },
        h('h2', { class: 'hday-title' }, LA.dayLabel(d)),
        h('ul', { class: 'hgrid', role: 'list' }, items.map((e) => {
          const R = RES[e.result];
          const label = LA.fmtDate(new Date(e.at)) + ' ' + e.name + ' · ' + R.full + (e.snoozes && e.result !== 'snooze' ? ' · 스누즈 ' + e.snoozes + '회 후' : '') + ' · ' + (e.source === 'account' ? '계정 기록' : '이 기기');
          return h('li', null, h('button', { type: 'button', class: 'htile', 'data-res': e.result, 'data-sky': R.sky || null, 'aria-label': label, onclick: () => LA.sheets.historyDetail(e) },
            R.sky ? C.art() : null,
            h('span', { class: 'htile-src', 'aria-hidden': 'true' }, icon(e.source === 'account' ? 'user' : 'phone', 14)),
            h('span', { class: 'htile-time', 'aria-hidden': 'true' }, LA.fmtDate(new Date(e.at))),
            h('span', { class: 'htile-name', 'aria-hidden': 'true' }, e.name),
            h('span', { class: 'htile-res', 'aria-hidden': 'true' }, icon(R.icon, 14), R.label)));
        }))));
    });
    root.append(h('p', { class: 'foot-note' }, icon('info', 14), '해제는 기상 증명이 아니에요. ‘그룹 명령 적용’은 다른 멤버의 그룹 해제가 내 알람에 적용된 것으로, 내 응답과 구분해요.'));
    return { node: root, tab: 'history' };
  };
})();
