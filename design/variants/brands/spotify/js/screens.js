/* screens.js — Android 화면 렌더러. 모든 텍스트는 LA.h()가 텍스트 노드로 넣는다. */
'use strict';
(function () {
  const { h, icon } = LA;
  const V = (LA.V = {});
  const S = () => LA.S;
  const U = () => LA.ui;

  /* ── 색·커버 헬퍼 ── */
  LA.tone = (kind, pi, seed) => LA.headerTone(LA.dominant(kind, pi, seed), U().theme);
  LA.alarmTone = (a) => LA.tone('sun', a.cover, a.h);
  LA.groupTone = (g) => LA.tone('blend', g.cover, g.members.length);
  LA.alarmCover = (a, alt) => LA.cover('sun', a.cover, a.h, '', alt);
  LA.groupCover = (g, alt) => LA.cover('blend', g.cover, g.members.length, '', alt);
  const AV = ['#FFB067', '#C3B1FF', '#9FE2E8', '#FFC2D6', '#FFF0B8', '#8FA8FF', '#F4D9C6', '#E6A3F0'];
  V.avatar = function (name, cls, isMe) {
    let n = 0; for (const ch of name) n = (n * 31 + ch.codePointAt(0)) >>> 0;
    return h('span', { class: 'avatar ' + (cls || ''), vars: { '--av': isMe ? '#FFB067' : AV[n % AV.length] }, 'aria-hidden': 'true' }, [...name][0]);
  };

  /* ── 공통 컴포넌트 ── */
  V.sw = (on, label, onToggle, opts = {}) => h('button', {
    class: 'sw', role: 'switch', 'aria-checked': String(!!on), 'aria-label': label, id: opts.id, disabled: opts.disabled,
    onclick: (e) => { e.stopPropagation(); const b = e.currentTarget; b.setAttribute('aria-checked', String(!on)); onToggle(!on, b); },
  }, h('span', { class: 'tr' }, h('span', { class: 'kn' })));

  V.chips = (label, opts, value, onPick, idp) => h('div', { class: 'chips', role: 'radiogroup', 'aria-label': label },
    opts.map(([v, t]) => h('button', {
      class: 'chip', role: 'radio', 'aria-checked': String(v === value), id: idp + v,
      onclick: (e) => { LA.$$('.chip', e.currentTarget.parentNode).forEach((c) => c.setAttribute('aria-checked', String(c === e.currentTarget))); onPick(v); },
    }, h('span', null, t))));

  V.seg = (label, opts, value, onPick, idp) => h('div', { class: 'seg', role: 'radiogroup', 'aria-label': label },
    opts.map(([v, t, sub, dis]) => h('button', { role: 'radio', 'aria-checked': String(v === value), id: idp + v, disabled: !!dis, onclick: () => onPick(v) },
      t, sub ? h('span', { class: 's' }, sub) : null)));

  V.tabHead = (title, acts) => h('header', { class: 'tabhead' },
    h('button', { class: 'btn-av', 'aria-label': '설정·기기 열기', id: 'hd-av', onclick: () => LA.go('settings') },
      V.avatar(S().signedIn ? S().me.name : '나', LA.readinessIssues(S()).length ? 'dot' : '', true)),
    h('h1', { tabindex: '-1', class: 'scr-title' }, title),
    h('div', { class: 'acts' }, acts));

  V.tabbar = (cur) => h('nav', { class: 'tabbar', 'aria-label': '탭' },
    [['today', '오늘', 'today'], ['together', '함께', 'together'], ['history', '기록', 'history']].map(([k, t, ic]) =>
      h('button', { 'aria-current': cur === k ? 'page' : null, id: 'tab-' + k, onclick: () => LA.go(k, {}, 'tab') }, icon(ic, 26), t)));

  V.subhead = (title, opts = {}) => h('div', { class: 'subhead' + (opts.solid ? ' solid' : ''), vars: opts.tone ? { '--tone': opts.tone } : null },
    h('div', { class: 'bgfill' }),
    h('button', { class: 'iconbtn glass', 'aria-label': '뒤로', id: 'sh-back', onclick: () => LA.back() }, icon('back')),
    h('div', { class: 'ttl', 'aria-hidden': opts.solid ? null : 'true' }, title),
    opts.right || h('span', { class: 'sp' }));

  function alarmBadges(a) {
    const s = S(), u = U(), out = [];
    if (a.kind === 'group') out.push(h('span', { class: 'bdg grp' }, '그룹'));
    if (!LA.isOn(a)) out.push(h('span', { class: 'bdg off' }, a.kind === 'group' ? '참여 안 함' : '꺼짐'));
    if (u.ring && u.ring.id === a.id && u.ring.phase === 'snoozed') out.push(h('span', { class: 'bdg acc' }, icon('zz', 12), '스누즈 중'));
    if (a.syncPending) out.push(h('span', { class: 'bdg warn' }, '동기화 대기'));
    if (a.remoteUnconfirmed && LA.isOn(a)) out.push(h('span', { class: 'bdg warn' }, '원격 미확인'));
    if (a.tzNote) out.push(h('span', { class: 'bdg' }, '다른 시간대'));
    void s;
    return out;
  }
  V.alarmBadges = alarmBadges;
  function alarmSub(a) {
    const g = a.kind === 'group' ? LA.groupOf(S(), a) : null;
    return LA.fmtDays(a.days) + ' · ' + (g ? g.name : '개인');
  }

  V.alarmRow = function (a, i, opts = {}) {
    const u = U();
    const ringing = u.ring && u.ring.id === a.id && u.ring.phase === 'ringing';
    const on = LA.isOn(a);
    const label = a.name + ' ' + LA.fmtTime(a.h, a.m);
    return h('li', { class: 'row' + (ringing ? ' playing' : ''), vars: { '--i': i } },
      h('button', { class: 'main', id: 'row-' + a.id, onclick: () => LA.openEdit(a.id), 'aria-label': label + ', ' + alarmSub(a) + (on ? '' : ', 꺼짐') + ' — 편집' },
        h('span', { class: 'thumb', 'data-thumb': a.id }, LA.alarmCover(a)),
        h('span', { class: 'txt' },
          h('span', { class: 't1' }, h('span', { class: 'time' + (on ? '' : ' off') }, LA.fmtTime(a.h, a.m)), h('span', { class: 'nm' }, a.name)),
          h('span', { class: 't2' }, ringing ? h('span', { class: 'now' }, h('span', { class: 'eq', 'aria-hidden': 'true' }, h('i'), h('i'), h('i')), ' 울리는 중 ·') : null,
            alarmBadges(a), alarmSub(a)))),
      opts.noSwitch ? null : V.sw(on, a.kind === 'group' ? label + ' 내 참여' : label + ' 켜기', (v) => LA.act.toggle(a.id, v), { id: 'sw-' + a.id }),
      opts.noMore ? null : h('button', { class: 'iconbtn ghost-ic', 'aria-label': label + ' 더 보기', id: 'more-' + a.id, onclick: () => LA.alarmMenu(a.id) }, icon('more')));
  };

  /* ── 첫 시작 ── */
  V.welcome = function () {
    return h('section', { class: 'scr', 'aria-labelledby': 'w-ttl' },
      h('div', { class: 'welcome' },
        h('div', { class: 'art', 'aria-hidden': 'true' }, h('span'), h('span')),
        h('h1', { id: 'w-ttl', tabindex: '-1', class: 'scr-title' }, '같이 일어나는 알람'),
        h('p', null, '로그인 없이 바로 알람을 만들 수 있어요. 그룹은 원할 때만 함께해요.'),
        h('div', { class: 'stack' },
          h('button', { class: 'pill accent block', id: 'w-local', onclick: () => { LA.S.firstRun = false; LA.commit(); LA.openEdit(null); } }, '바로 알람 만들기'),
          h('button', { class: 'pill ghost block', id: 'w-acct', onclick: () => LA.ageSheet() }, '계정·그룹으로 시작 (만 16세 이상)'),
          h('button', { class: 'textbtn', style: { justifySelf: 'center', color: 'inherit' }, id: 'w-inv', onclick: () => { LA.S.firstRun = false; LA.commit(); LA.go('join', { inv: S().invites[0] && S().invites[0].id }); } }, '초대 링크가 있어요'))));
  };

  /* ── 오늘 ── */
  V.today = function () {
    const s = S(), u = U(), next = LA.nextRing(s);
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'today-ttl' });
    if (next) scr.appendChild(h('div', { class: 'tint soft', vars: { '--tone': LA.alarmTone(next.alarm), '--tint-h': '300px' } }));
    const issues = LA.readinessIssues(s);
    const sc = h('div', { class: 'scroll' });
    const head = V.tabHead('오늘', [
      h('button', { class: 'iconbtn', 'aria-label': issues.length ? '울림 준비 상태: ' + issues.length + '개 확인 필요' : '울림 준비 상태: 정상', id: 'hd-ready', onclick: () => LA.go('settings') },
        icon('shield'), issues.length ? h('span', { class: 'pip' }) : null),
      h('button', { class: 'iconbtn', 'aria-label': '알람 추가', id: 'hd-add', onclick: () => LA.openEdit(null) }, icon('plus', 28)),
    ]);
    head.querySelector('h1').id = 'today-ttl';
    sc.appendChild(head);

    if (!s.alarms.length) {
      sc.appendChild(h('div', { class: 'empty' }, icon('bell', 44),
        h('h2', null, '첫 알람을 만들어 볼까요?'),
        h('p', null, '알람은 로그인 없이 이 기기에 저장돼요. 그룹 알람은 나중에 계정으로 시작할 수 있어요.'),
        h('div', { class: 'stack' }, h('button', { class: 'pill', id: 'empty-add', onclick: () => LA.openEdit(null) }, icon('plus', 20), '알람 만들기'))));
      scr.appendChild(sc);
      return scr;
    }

    const f = s.prefs.filter;
    sc.appendChild(V.chips('알람 필터', [['all', '전체'], ['personal', '개인'], ['group', '그룹'], ['off', '꺼짐']], f, (v) => LA.act.pref('filter', v), 'f-'));

    // 다음 울림 타일(둘러보기 타일: 색 면 + 비스듬한 커버)
    if (next) {
      const a = next.alarm, g = a.kind === 'group' ? LA.groupOf(s, a) : null;
      const devs = s.devices.filter((d) => !d.web && d.receive).map((d) => (d.current ? '이 기기' : d.name));
      sc.appendChild(h('button', { class: 'hero-tile', id: 'hero', vars: { '--tone': LA.alarmTone(a) }, onclick: () => LA.openEdit(a.id),
        'aria-label': '다음 울림 ' + LA.fmtDate(next.at) + ' ' + LA.fmtTime(a.h, a.m) + ', ' + a.name + ', ' + LA.fmtLeft(next.at - Date.now()) + ' — 편집' },
        h('div', { class: 'kick' }, '다음 울림 · ', h('span', { 'data-left': String(next.at.getTime()) }, LA.fmtLeft(next.at - Date.now()))),
        h('div', { class: 'time' }, LA.fmtTime(a.h, a.m)),
        h('div', { class: 'name' }, a.name),
        h('div', { class: 'meta' }, g ? h('span', { class: 'bdg grp' }, '그룹 · ' + g.name) : h('span', { class: 'bdg' }, '개인'),
          h('span', null, LA.fmtDate(next.at) + ' · ' + (devs.join(', ') || '수신 기기 없음'))),
        h('span', { class: 'tilt', 'aria-hidden': 'true' }, LA.alarmCover(a))));
    } else {
      sc.appendChild(h('div', { class: 'note', style: { margin: '10px 16px' } }, icon('info'), h('span', null, h('b', null, '켜진 알람이 없어요. '), '알람을 켜거나 그룹 알람에 참여하면 여기에 다음 울림이 보여요.')));
    }

    if (issues.length && !u.promoClosed) {
      sc.appendChild(h('div', { class: 'promo', role: 'region', 'aria-label': '울림 준비 상태' },
        h('h3', null, '울림 준비 상태 ' + issues.length + '개 확인 필요'),
        h('p', null, issues.includes('notif') ? '알림 권한이 꺼져 있으면 잠금 화면에 울림이 보이지 않을 수 있어요.' : '배터리 최적화가 켜져 있으면 일부 기기에서 알람이 늦을 수 있어요.'),
        h('button', { class: 'textbtn accent', id: 'promo-go', onclick: () => LA.go('settings') }, '확인하기'),
        h('button', { class: 'iconbtn x', 'aria-label': '준비 상태 안내 닫기', id: 'promo-x', onclick: () => { u.promoClosed = true; LA.render(); } }, icon('close', 20))));
    }

    const sorts = { next: '다음 울림 순', time: '시각 순', name: '이름 순', recent: '최근 추가 순' };
    sc.appendChild(h('div', { class: 'sortrow' },
      h('button', { class: 'textbtn', id: 'sort-btn', 'aria-label': '정렬: ' + sorts[s.prefs.sort] + ' — 바꾸기', onclick: () => LA.sortSheet() }, icon('sort', 18), sorts[s.prefs.sort]),
      h('button', { class: 'iconbtn', id: 'view-btn', 'aria-label': s.prefs.view === 'list' ? '격자로 보기' : '목록으로 보기', onclick: () => LA.act.pref('view', s.prefs.view === 'list' ? 'grid' : 'list') },
        icon(s.prefs.view === 'list' ? 'grid' : 'list', 20))));

    const list = LA.sortedAlarms(s).filter((a) => f === 'all' || (f === 'off' ? !LA.isOn(a) : a.kind === f));
    if (!list.length) sc.appendChild(h('p', { class: 'fine', style: { textAlign: 'center', padding: '24px 0' } }, '이 필터에 맞는 알람이 없어요.'));
    else if (s.prefs.view === 'grid') {
      sc.appendChild(h('ul', { class: 'grid2' + (u.stagger ? ' stagger' : ''), 'aria-label': '알람' }, list.map((a, i) => h('li', { vars: { '--i': i } },
        h('button', { class: 'gcard', id: 'g-' + a.id, onclick: () => LA.openEdit(a.id), 'aria-label': a.name + ' ' + LA.fmtTime(a.h, a.m) + ', ' + alarmSub(a) + (LA.isOn(a) ? '' : ', 꺼짐') },
          h('span', { class: 'thumb', 'data-thumb': a.id }, LA.alarmCover(a)),
          h('div', { class: 't1' }, LA.fmtTime(a.h, a.m) + ' ' + a.name),
          h('div', { class: 't2' }, alarmSub(a)),
          h('div', { class: 't3' }, alarmBadges(a)))))));
    } else {
      sc.appendChild(h('ul', { class: 'rows' + (u.stagger ? ' stagger' : ''), 'aria-label': '알람' }, list.map((a, i) => V.alarmRow(a, i))));
    }
    sc.appendChild(h('p', { class: 'fine' }, '개인 알람은 내 기기에만 울리고 그룹에 보이지 않아요. 그룹 알람은 알람마다 직접 참여를 켜야 울려요.'));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 알람 편집 ── */
  V.edit = function () {
    const s = S(), u = U(), d = u.draft;
    const existing = d.id && s.alarms.find((a) => a.id === d.id);
    const g = d.kind === 'group' ? s.groups.find((x) => x.id === d.groupId) : null;
    const canDef = d.kind === 'personal' || !g || g.role !== 'member';
    const tone = LA.tone('sun', d.cover, d.h);
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'ed-ttl', vars: { '--tone': tone } },
      h('div', { class: 'tint', id: 'ed-tint', vars: { '--tone': tone, '--tint-h': '380px' } }));
    scr.appendChild(h('header', { class: 'edithead' },
      h('button', { class: 'iconbtn glass', 'aria-label': '닫기(저장 안 함)', id: 'ed-close', onclick: () => LA.closeEdit() }, icon('close')),
      h('h1', { id: 'ed-ttl', tabindex: '-1', class: 'scr-title on-tone' }, existing ? '알람 편집' : '새 알람'),
      h('button', { class: 'pill accent sm', id: 'ed-save', onclick: () => LA.act.saveDraft() }, '저장')));
    const sc = h('div', { class: 'scroll', style: { paddingBottom: '48px' } });

    sc.appendChild(h('div', { class: 'editcover' },
      h('span', { class: 'thumb', id: 'ed-cover' }, LA.cover('sun', d.cover, d.h, '', '')),
      h('div', { class: 'on-tone' }, h('div', { class: 'big tnum', id: 'ed-big' }, LA.fmtTime(d.h, d.m)),
        h('div', { id: 'ed-bigname', style: { fontWeight: 750, marginTop: '6px' } }, d.name || '이름 없는 알람'))));

    // 커버 색(공유 시트의 배경 견본 패턴)
    sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl', id: 'lbl-cover' }, '커버 색'),
      h('div', { class: 'swatches', role: 'radiogroup', 'aria-labelledby': 'lbl-cover', style: { justifyContent: 'flex-start', margin: '0 -6px' } },
        LA.PALETTES.map((p, i) => h('button', { class: 'swatch', role: 'radio', 'aria-checked': String(i === d.cover), 'aria-label': p.name, id: 'cv-' + i,
          onclick: (e) => { d.cover = i; LA.$$('.swatch', e.currentTarget.parentNode).forEach((x) => x.setAttribute('aria-checked', String(x === e.currentTarget))); LA.patchEdit(true); } },
        h('i', { vars: { '--c': p.c[0] } }))))));

    // 시간
    const hourIn = h('input', { type: 'number', inputmode: 'numeric', min: '0', max: '23', value: LA.pad(d.h), id: 'ed-h', 'aria-label': '시', disabled: !canDef,
      oninput: (e) => { const v = parseInt(e.target.value, 10); if (v >= 0 && v <= 23) { d.h = v; LA.patchEdit(true); } },
      onblur: (e) => { e.target.value = LA.pad(d.h); } });
    const minIn = h('input', { type: 'number', inputmode: 'numeric', min: '0', max: '59', value: LA.pad(d.m), id: 'ed-m', 'aria-label': '분', disabled: !canDef,
      oninput: (e) => { const v = parseInt(e.target.value, 10); if (v >= 0 && v <= 59) { d.m = v; LA.patchEdit(false); } },
      onblur: (e) => { e.target.value = LA.pad(d.m); } });
    const step = (k, dir) => () => { if (k === 'h') d.h = (d.h + dir + 24) % 24; else d.m = (d.m + dir * 5 + 60) % 60; hourIn.value = LA.pad(d.h); minIn.value = LA.pad(d.m); LA.patchEdit(k === 'h'); };
    const stepper = (k, nm) => h('div', { class: 'steps' },
      h('button', { class: 'iconbtn', 'aria-label': nm + ' 줄이기', id: 'st-' + k + '-dn', disabled: !canDef, onclick: step(k, -1) }, icon('down')),
      h('button', { class: 'iconbtn', 'aria-label': nm + ' 늘리기', id: 'st-' + k + '-up', disabled: !canDef, onclick: step(k, 1) }, h('span', { style: { display: 'inline-flex', transform: 'rotate(180deg)' } }, icon('down'))));
    sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl' }, '시간 (24시간)'),
      h('div', { class: 'timein', style: { padding: 0 } }, h('div', { class: 'col' }, hourIn, stepper('h', '시')), h('span', { class: 'colon', 'aria-hidden': 'true' }, ':'), h('div', { class: 'col' }, minIn, stepper('m', '분(5분)')))));

    // 반복
    const order = [1, 2, 3, 4, 5, 6, 0];
    sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl', id: 'lbl-days' }, '반복'),
      h('div', { class: 'days', role: 'group', 'aria-labelledby': 'lbl-days', style: { padding: 0 } }, order.map((dd) => h('button', {
        class: 'day', 'aria-pressed': String(d.days.includes(dd)), 'aria-label': LA.DAYS_FULL[dd], id: 'day-' + dd, disabled: !canDef,
        onclick: (e) => { d.days = d.days.includes(dd) ? d.days.filter((x) => x !== dd) : [...d.days, dd]; e.currentTarget.setAttribute('aria-pressed', String(d.days.includes(dd))); LA.patchEdit(false); },
      }, h('i', null, LA.DAYS[dd])))),
      canDef ? h('div', { class: 'chips', style: { padding: '4px 0 0' }, role: 'group', 'aria-label': '반복 프리셋' },
        [['매일', [0, 1, 2, 3, 4, 5, 6]], ['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['한 번', []]].map(([t, ds]) => h('button', { class: 'chip', id: 'pre-' + t,
          onclick: () => { d.days = ds.slice(); LA.rerenderKeep(); } }, h('span', null, t)))) : null));

    sc.appendChild(h('div', { class: 'field' }, h('label', { for: 'ed-name' }, '이름'),
      h('input', { class: 'input', id: 'ed-name', maxlength: '30', value: d.name, placeholder: '예: 평일 기상', disabled: !canDef, autocomplete: 'off',
        oninput: (e) => { d.name = e.target.value; const el = LA.$('#ed-bigname'); if (el) el.textContent = d.name || '이름 없는 알람'; } })));
    if (!canDef) sc.appendChild(h('div', { class: 'field' }, h('div', { class: 'note' }, icon('lock'), h('span', null, '일정(시간·요일·이름)은 그룹 Owner/Admin만 바꿀 수 있어요. 아래 내 설정은 바꿀 수 있어요.'))));

    // 종류
    const myAdminGroups = s.groups.filter((x) => x.role !== 'member');
    sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl' }, '종류'),
      V.seg('알람 종류', [['personal', '개인', '내 기기에만', !!existing && d.kind !== 'personal'], ['group', '그룹', s.signedIn ? '그룹 멤버와 함께' : '로그인 필요', !s.signedIn || (!!existing && d.kind !== 'group')]], d.kind,
        (v) => { d.kind = v; if (v === 'group' && !d.groupId && myAdminGroups[0]) d.groupId = myAdminGroups[0].id; LA.rerenderKeep(); }, 'kind-'),
      existing ? h('p', { class: 'fine', style: { margin: '6px 0 0' } }, '저장된 알람의 개인/그룹 종류는 바꿀 수 없어요.') : null,
      !s.signedIn ? h('button', { class: 'textbtn accent', style: { paddingLeft: 0 }, id: 'ed-login', onclick: () => LA.ageSheet() }, '계정·그룹으로 시작 (만 16세 이상)') : null));
    if (d.kind === 'group' && !existing) {
      sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl' }, '그룹'),
        myAdminGroups.length ? V.chips('그룹 선택', myAdminGroups.map((x) => [x.id, x.name]), d.groupId, (v) => { d.groupId = v; }, 'eg-')
          : h('div', { class: 'note' }, icon('info'), h('span', null, 'Owner/Admin인 그룹에서만 그룹 알람을 만들 수 있어요.')),
        h('div', { class: 'note acc' }, icon('users'), h('span', null, h('b', null, '참여자별 설정은 따로예요. '), '그룹은 시간·요일만 정해요. 소리·스누즈·범위·수신 허용은 멤버마다 각자 정하고, 가입만으로 울리지 않아요.'))));
    }

    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, '다음 울림')));
    sc.appendChild(h('ul', { class: 'preview', id: 'ed-preview' }, previewItems(d)));
    sc.appendChild(h('p', { class: 'fine', id: 'ed-devs' }, '적용 기기: ' + (s.devices.filter((x) => !x.web && x.receive).map((x) => (x.current ? '이 기기(' + x.name + ')' : x.name)).join(', ') || '없음') + ' · 표시 시간대 서울'));

    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, '내 소리·스누즈')));
    sc.appendChild(h('div', { class: 'setrow' }, h('div', { class: 'txt' }, h('b', null, '소리'), h('span', null, '이 기기의 알람 음량으로 울려요')), V.sw(d.sound, '소리', (v) => { d.sound = v; }, { id: 'ed-sound' })));
    sc.appendChild(h('div', { class: 'setrow' }, h('div', { class: 'txt' }, h('b', null, '진동')), V.sw(d.vibrate, '진동', (v) => { d.vibrate = v; }, { id: 'ed-vib' })));
    sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl' }, '스누즈 길이 (회차당 최대 3회)'),
      V.seg('스누즈 길이', [[5, '5분'], [10, '10분'], [15, '15분']], d.snoozeMin, (v) => { d.snoozeMin = v; LA.rerenderKeep(); }, 'snz-')));

    if (d.kind === 'group') {
      sc.appendChild(h('div', { class: 'sec' }, h('h2', null, h('span', { class: 'kick' }, '그룹 알람'), '내 참여와 범위')));
      sc.appendChild(h('div', { class: 'setrow' }, h('div', { class: 'txt' }, h('b', null, '이 알람에 참여'), h('span', null, '켜야 이 기기에서 울려요. 기본은 꺼짐이에요.')),
        V.sw(d.joined, '이 알람에 참여', (v) => { d.joined = v; }, { id: 'ed-join' })));
      const scopeOpts = (allowed) => [['self', '내 기기만', '기본'], ['group', '그룹 전체', '동의한 멤버만', !allowed]];
      sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl' }, '해제 범위'),
        V.seg('해제 범위', scopeOpts(d.allowRemoteDismiss), d.dismissScope, (v) => { d.dismissScope = v; LA.rerenderKeep(); }, 'ds-'),
        !d.allowRemoteDismiss ? h('p', { class: 'fine', style: { margin: '6px 0 0' } }, '‘그룹 전체’는 아래에서 해제 수신을 허용해야 고를 수 있어요.') : null));
      sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl' }, '스누즈 범위'),
        V.seg('스누즈 범위', scopeOpts(d.allowRemoteSnooze), d.snoozeScope, (v) => { d.snoozeScope = v; LA.rerenderKeep(); }, 'ss-'),
        !d.allowRemoteSnooze ? h('p', { class: 'fine', style: { margin: '6px 0 0' } }, '해제 동의는 스누즈 동의를 포함하지 않아요. 따로 허용해야 해요.') : null));
      sc.appendChild(h('div', { class: 'sec' }, h('h2', null, h('span', { class: 'kick' }, '기본 꺼짐 · 언제든 철회'), '다른 멤버의 명령 받기')));
      sc.appendChild(h('div', { class: 'setrow' }, h('div', { class: 'txt' }, h('b', null, '내 알람 해제 허용'), h('span', null, '다른 멤버가 ‘그룹 전체’로 해제하면 내 알람도 꺼져요')),
        V.sw(d.allowRemoteDismiss, '다른 멤버가 내 알람을 해제하는 것 허용', (v, b) => LA.consent('dismiss', v, b), { id: 'ed-ard' })));
      sc.appendChild(h('div', { class: 'setrow' }, h('div', { class: 'txt' }, h('b', null, '내 알람 스누즈 허용'), h('span', null, '지금 울리는 중일 때만, 회차당 최대 2회')),
        V.sw(d.allowRemoteSnooze, '다른 멤버가 내 알람을 스누즈하는 것 허용', (v, b) => LA.consent('snooze', v, b), { id: 'ed-ars' })));
      sc.appendChild(h('div', { class: 'field' }, h('div', { class: 'note' }, icon('info'), h('span', null,
        h('b', null, '원격 스누즈 제한 '), '현재 울리는 사람에게만 적용돼요. 이미 스누즈 중이면 연쇄되지 않고, 다른 멤버는 회차당 최대 2회, 같은 사람은 60초에 한 번만 보낼 수 있어요. 내가 직접 쓸 1회는 항상 남겨 둬요.'))));
    } else {
      sc.appendChild(h('div', { class: 'field' }, h('div', { class: 'note' }, icon('phone'), h('span', null, h('b', null, '해제·스누즈 범위: 내 기기만. '), '개인 알람은 그룹으로 전달되지 않아요.'))));
    }
    if (existing && canDef) sc.appendChild(h('div', { class: 'field' }, h('button', { class: 'pill ghost block', style: { color: 'var(--danger)' }, id: 'ed-del', onclick: () => LA.confirmDelete(d.id) }, icon('trash', 20), '알람 삭제')));
    scr.appendChild(sc);
    return scr;
  };
  function previewItems(d) {
    const out = [];
    let from = new Date();
    for (let i = 0; i < 3; i++) {
      const n = LA.nextOccurrence(d, from);
      if (!n) break;
      out.push(h('li', null, h('span', null, LA.fmtDate(n)), h('b', null, LA.fmtTime(d.h, d.m) + ' · ' + LA.fmtLeft(n - Date.now()))));
      if (!d.days.length) break;
      from = new Date(n.getTime() + 60000);
    }
    return out;
  }
  V.previewItems = previewItems;

  /* ── 함께 ── */
  V.together = function () {
    const s = S(), u = U();
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'tg-ttl' });
    const sc = h('div', { class: 'scroll' });
    const head = V.tabHead('함께', s.signedIn ? [h('button', { class: 'iconbtn', 'aria-label': '그룹 만들기·초대 링크 열기', id: 'tg-add', onclick: () => LA.togetherMenu() }, icon('plus', 28))] : []);
    head.querySelector('h1').id = 'tg-ttl';
    sc.appendChild(head);
    const invCard = (inv) => h('div', { class: 'promo', role: 'region', 'aria-label': '받은 초대' },
      h('h3', null, inv.inviter + ' 님이 ‘' + inv.group + '’에 초대했어요'),
      h('p', null, '멤버 ' + inv.members + '명 · 링크만으로는 가입되지 않아요. 미리 보고 직접 정해요.'),
      h('button', { class: 'textbtn accent', id: 'inv-' + inv.id, onclick: () => LA.go('join', { inv: inv.id }) }, '미리 보기'));
    if (!s.signedIn) {
      s.invites.forEach((inv) => sc.appendChild(invCard(inv)));
      sc.appendChild(h('div', { class: 'empty' }, icon('together', 44),
        h('h2', null, '함께 일어날 사람을 모아요'),
        h('p', null, '그룹은 계정이 필요해요. 만 16세 이상 확인 후 Google로 로그인해요. 알람만 쓸 거라면 로그인 없이 계속 쓸 수 있어요.'),
        h('div', { class: 'stack' }, h('button', { class: 'pill', id: 'tg-login', onclick: () => LA.ageSheet() }, '계정으로 시작 (만 16세 이상)'))));
      scr.appendChild(sc);
      return scr;
    }
    const gf = s.prefs.gfilter;
    sc.appendChild(V.chips('그룹 필터', [['all', '전체'], ['admin', '내가 관리'], ['joined', '참여 중']], gf, (v) => LA.act.pref('gfilter', v), 'gf-'));
    s.invites.forEach((inv) => sc.appendChild(invCard(inv)));
    const groups = s.groups.filter((g) => gf === 'all' || (gf === 'admin' ? g.role !== 'member' : s.alarms.some((a) => a.groupId === g.id && a.joined)));
    if (!s.groups.length) {
      sc.appendChild(h('div', { class: 'empty' }, icon('together', 44), h('h2', null, '아직 그룹이 없어요'), h('p', null, '그룹을 만들거나 받은 초대 링크로 가입해요.'),
        h('div', { class: 'stack' }, h('button', { class: 'pill', id: 'tg-new', onclick: () => LA.toast('그룹 만들기는 이 시안 범위 밖이에요') }, '그룹 만들기'))));
    }
    sc.appendChild(h('ul', { class: 'rows' + (u.stagger ? ' stagger' : ''), 'aria-label': '그룹' }, groups.map((g, i) => {
      const als = s.alarms.filter((a) => a.groupId === g.id);
      const joined = als.filter((a) => a.joined);
      const nx = joined.map((a) => ({ a, at: LA.nextOccurrence(a) })).filter((x) => x.at).sort((x, y) => x.at - y.at)[0];
      return h('li', { class: 'row', vars: { '--i': i } },
        h('button', { class: 'main', id: 'grp-' + g.id, onclick: () => LA.go('group', { id: g.id }) },
          h('span', { class: 'thumb', style: { width: '64px', height: '64px' } }, LA.groupCover(g)),
          h('span', { class: 'txt' },
            h('span', { class: 't1' }, h('span', { class: 'nm', style: { fontWeight: 800 } }, g.name)),
            h('span', { class: 't2' }, h('span', { class: 'bdg grp' }, '그룹'), '멤버 ' + g.members.length + '명 · ' + (g.role === 'owner' ? 'Owner' : g.role === 'admin' ? 'Admin' : '멤버')),
            h('span', { class: 't2' }, nx ? '다음 ' + LA.fmtTime(nx.a.h, nx.a.m) + ' ' + LA.DAYS[nx.at.getDay()] + ' · ' : '참여 중인 알람 없음 · ', '참여 ' + joined.length + '/' + als.length))),
        h('span', { class: 'iconbtn ghost-ic', 'aria-hidden': 'true' }, icon('right')));
    })));
    sc.appendChild(h('p', { class: 'fine' }, '그룹 가입만으로 알람이 켜지지 않아요. 알람마다 직접 참여를 켜요. 순위·수면 상태·미응답 표시는 하지 않아요.'));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 그룹 상세(블렌드·잼 응용) ── */
  const STATE_TXT = { dismissed: ['ok', '해제'], snoozed: ['', '스누즈'], ringing: ['ring', '울리는 중'], applied: ['', '그룹 명령 적용'], waiting: ['', '응답 전'] };
  V.memberState = function (m, mineState) {
    if (m.id === 'me') {
      const st = mineState || { state: 'waiting' };
      const [cls, t] = STATE_TXT[st.state] || STATE_TXT.waiting;
      return h('span', { class: 'state ' + cls }, t + (st.at ? ' ' + st.at : '') + (st.count ? ' ' + st.count + '회' : ''));
    }
    if (!m.share) return h('span', { class: 'state priv' }, icon('lock'), '비공개');
    const [cls, t] = STATE_TXT[m.state] || STATE_TXT.waiting;
    return h('span', { class: 'state ' + cls }, m.state === 'ringing' ? h('span', { class: 'eq', 'aria-hidden': 'true' }, h('i'), h('i'), h('i')) : null,
      t + (m.at && m.state !== 'ringing' ? ' ' + m.at : '') + (m.count ? ' ' + m.count + '회' : ''));
  };
  V.group = function (p) {
    const s = S(), g = s.groups.find((x) => x.id === p.id) || s.groups[0];
    if (!g) return V.together();
    const tone = LA.groupTone(g);
    const als = s.alarms.filter((a) => a.groupId === g.id);
    const cur = als.find((a) => a.id === 'g-run' || a.id === 'g-study');
    const admin = g.role !== 'member';
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'gp-ttl' }, h('div', { class: 'tint', vars: { '--tone': tone, '--tint-h': '460px' } }));
    scr.appendChild(V.subhead(g.name, { tone, right: h('button', { class: 'iconbtn glass', 'aria-label': '그룹 메뉴', id: 'gp-more', onclick: () => LA.groupMenu(g.id) }, icon('more')) }));
    const sc = h('div', { class: 'scroll', 'data-collapse': '1' });
    const pub = g.members.filter((m) => m.id !== 'me' && m.share).length;
    sc.appendChild(h('div', { class: 'ghead' },
      h('div', { class: 'art' }, LA.groupCover(g, '')),
      h('h1', { id: 'gp-ttl', tabindex: '-1', class: 'scr-title' }, g.name),
      h('p', { class: 'desc' }, '멤버 ' + g.members.length + '명 · 내 역할 ' + (g.role === 'owner' ? 'Owner' : g.role === 'admin' ? 'Admin' : '멤버') + ' · 응답 공개 ' + (pub + (g.shareMine ? 1 : 0)) + '명'),
      h('div', { class: 'who' }, h('span', { class: 'avstack', 'aria-hidden': 'true' }, g.members.slice(0, 4).map((m) => V.avatar(m.name, '', m.id === 'me'))),
        g.members.filter((m) => m.id !== 'me').slice(0, 2).map((m) => m.name).join(', ') + ' 외 ' + Math.max(0, g.members.length - 3) + '명')));
    sc.appendChild(h('div', { class: 'actrow' },
      h('button', { class: 'iconbtn', 'aria-label': '멤버 초대', id: 'gp-inv', onclick: () => LA.go('invite', { id: g.id }) }, icon('userPlus')),
      h('button', { class: 'iconbtn', 'aria-label': '내 응답 공개 설정', id: 'gp-share', onclick: () => LA.$('#gp-shareme') && LA.$('#gp-shareme').scrollIntoView({ block: 'center', behavior: LA.reduced() ? 'auto' : 'smooth' }) }, icon(g.shareMine ? 'users' : 'lock')),
      h('span', { class: 'flex' }),
      admin ? h('button', { class: 'roundbtn', 'aria-label': '새 그룹 알람', id: 'gp-add', onclick: () => LA.openEdit(null, { kind: 'group', groupId: g.id }) }, icon('plus', 28)) : null));

    if (cur) {
      const mine = LA.ui.mine[cur.id];
      sc.appendChild(h('div', { class: 'sec' }, h('h2', null, h('span', { class: 'kick' }, cur.name + ' · ' + LA.fmtTime(cur.h, cur.m) + ' 회차'), '지금 회차 응답'),
        h('span', { class: 'fine', style: { margin: 0 } }, '업데이트 ' + g.updated)));
      sc.appendChild(h('ul', { class: 'rows', 'aria-label': '멤버 응답 현황' }, g.members.map((m) => h('li', { class: 'member' },
        V.avatar(m.name, 'lg', m.id === 'me'),
        h('div', { class: 'txt' }, h('div', { class: 'nm' }, m.id === 'me' ? '나 (' + m.name + ')' : m.name),
          h('div', { class: 'rl' }, m.role + (m.tz ? ' · ' + m.tz : '') + (m.id === 'me' ? (g.shareMine ? ' · 내 응답 공개 중' : ' · 다른 멤버에게는 ‘비공개’') : ''))),
        V.memberState(m, mine)))));
      sc.appendChild(h('p', { class: 'fine' }, '공개를 켠 멤버의 응답만 보여요. 해제는 기상 증명이 아니에요. 다른 멤버의 명령으로 꺼진 경우는 ‘그룹 명령 적용’으로 따로 표시해요.'));
    }

    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, '알람')));
    sc.appendChild(h('ul', { class: 'rows', 'aria-label': '그룹 알람' }, als.map((a, i) => {
      const au = LA.memberName(s, g, a.author);
      const label = a.name + ' ' + LA.fmtTime(a.h, a.m);
      return h('li', { class: 'row', vars: { '--i': i } },
        h('button', { class: 'main', id: 'ga-' + a.id, onclick: () => LA.openEdit(a.id), 'aria-label': label + ', ' + LA.fmtDays(a.days) + ', 작성 ' + au + ' — 내 설정 열기' },
          h('span', { class: 'thumb', 'data-thumb': a.id }, LA.alarmCover(a)),
          h('span', { class: 'txt' }, h('span', { class: 't1' }, h('span', { class: 'time' + (a.joined ? '' : ' off') }, LA.fmtTime(a.h, a.m)), h('span', { class: 'nm' }, a.name)),
            h('span', { class: 't2' }, V.avatar(au, '', a.author === 'me'), LA.fmtDays(a.days) + ' · 작성 ' + au, a.joined ? null : h('span', { class: 'bdg off' }, '참여 안 함')))),
        V.sw(a.joined, label + ' 내 참여', (v) => LA.act.toggle(a.id, v), { id: 'gsw-' + a.id }));
    })));

    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, '내 설정')));
    sc.appendChild(h('div', { class: 'card', id: 'gp-shareme' },
      h('div', { class: 'line' }, h('div', { class: 'txt' }, h('b', null, '내 해제·스누즈를 그룹에 공개'), h('span', null, '기본 꺼짐. 끄면 지난 기록도 그룹에서 숨겨요. 원격 허용과는 별개예요.')),
        V.sw(g.shareMine, '내 해제·스누즈를 그룹에 공개', (v, b) => LA.shareToggle(g.id, v, b), { id: 'gp-sw-share' })),
      h('div', { class: 'line' }, h('div', { class: 'txt' }, h('b', null, '다른 멤버의 명령 받기'),
        h('span', null, '해제 허용 ' + als.filter((a) => a.joined && a.allowRemoteDismiss).length + '개 · 스누즈 허용 ' + als.filter((a) => a.joined && a.allowRemoteSnooze).length + '개 — 알람별로 바꿔요')))));
    sc.appendChild(h('div', { class: 'field' }, h('button', { class: 'pill ghost block', style: { color: 'var(--danger)' }, id: 'gp-leave', onclick: () => LA.confirmLeave(g.id) }, '그룹 나가기')));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 초대(보내기): 블렌드 초대식 ── */
  V.invite = function (p) {
    const s = S(), g = s.groups.find((x) => x.id === p.id) || s.groups[0];
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'iv-ttl' });
    scr.appendChild(V.subhead('초대', { solid: false }));
    const sc = h('div', { class: 'scroll' });
    sc.appendChild(h('div', { class: 'duo', 'aria-hidden': 'true' }, h('span', null, LA.groupCover(g)), h('span', { class: 'plus' }, icon('plus', 56))));
    sc.appendChild(h('div', { class: 'centerpage' },
      h('h1', { id: 'iv-ttl', tabindex: '-1', class: 'scr-title' }, '‘' + g.name + '’에 친구 초대'),
      h('p', { class: 'lead' }, '링크를 받은 사람은 그룹 이름·초대한 사람·멤버 수·공유되는 정보를 먼저 보고 직접 가입을 정해요. 링크를 여는 것만으로 가입되거나 알람이 켜지지 않아요.'),
      h('button', { class: 'pill', id: 'iv-share', onclick: () => LA.shareSheet(g.id) }, icon('share', 20), '초대 링크 공유')));
    sc.appendChild(h('ul', { class: 'infolist', style: { marginTop: '28px' } },
      h('li', null, icon('users'), h('span', null, h('b', null, '멤버 ' + g.members.length + '/20명'), '가입하면 다른 멤버가 내 표시 이름과 알람별 참여 여부를 봐요.')),
      h('li', null, icon('lock'), h('span', null, h('b', null, '응답 공개는 각자 켜요'), '해제·스누즈 공개는 기본 꺼짐이에요. 가입해도 바뀌지 않아요.')),
      h('li', null, icon('link'), h('span', null, h('b', null, '7일 뒤 만료'), '그룹 메뉴에서 언제든 링크를 회수할 수 있어요.'))));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 초대 미리보기(받기) ── */
  V.join = function (p) {
    const s = S(), inv = s.invites.find((x) => x.id === p.inv) || s.invites[0];
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'jn-ttl' });
    scr.appendChild(V.subhead('초대 미리보기'));
    const sc = h('div', { class: 'scroll' });
    if (!inv) {
      sc.appendChild(h('div', { class: 'empty', style: { paddingTop: '120px' } }, icon('link', 44), h('h2', { id: 'jn-ttl', tabindex: '-1', class: 'scr-title' }, '열 수 있는 초대가 없어요'), h('p', null, '링크가 만료됐거나 회수됐을 수 있어요.')));
      scr.appendChild(sc); return scr;
    }
    sc.appendChild(h('div', { class: 'duo', 'aria-hidden': 'true' }, h('span', { style: { background: '#C3B1FF' } }, V.avatar(inv.inviter, 'xl')), h('span', null, LA.cover('blend', inv.cover, inv.members, ''))));
    sc.appendChild(h('div', { class: 'centerpage' },
      h('h1', { id: 'jn-ttl', tabindex: '-1', class: 'scr-title' }, inv.inviter + ' 님이 ‘' + inv.group + '’에 초대했어요'),
      h('p', { class: 'lead' }, '가입 전에 무엇이 공유되는지 확인하세요.')));
    sc.appendChild(h('ul', { class: 'infolist' },
      h('li', null, icon('users'), h('span', null, h('b', null, '멤버 ' + inv.members + '명 · 그룹 알람 ' + inv.alarms.length + '개'), inv.alarms.map((a) => a.name + ' ' + LA.fmtTime(a.h, a.m)).join(' · '))),
      h('li', null, icon('info'), h('span', null, h('b', null, '공유되는 정보'), '표시 이름, 알람별 참여 여부. 해제·스누즈는 내가 공개를 켤 때만(기본 꺼짐).')),
      h('li', null, icon('bell'), h('span', null, h('b', null, '모든 알람이 꺼진 채 시작'), '가입 후 원하는 알람만 골라 참여해요.'))));
    sc.appendChild(h('div', { class: 'field' }, h('label', { for: 'jn-name' }, '그룹에 보일 표시 이름'),
      h('input', { class: 'input', id: 'jn-name', maxlength: '20', value: LA.ui.joinName != null ? LA.ui.joinName : s.me.name, autocomplete: 'off', oninput: (e) => { LA.ui.joinName = e.target.value; } })));
    if (!s.signedIn) sc.appendChild(h('div', { class: 'field' }, h('div', { class: 'note warn' }, icon('lock'), h('span', null, h('b', null, '가입하려면 계정이 필요해요. '), '만 16세 이상 확인 후 Google로 로그인해요. 생년월일·신분증은 받지 않아요.'))));
    sc.appendChild(h('div', { class: 'field', style: { display: 'grid', gap: '8px', justifyItems: 'center' } },
      h('button', { class: 'pill', id: 'jn-go', onclick: () => LA.act.join(inv.id) }, s.signedIn ? '가입하기' : '로그인하고 가입하기'),
      h('button', { class: 'textbtn', id: 'jn-later', onclick: () => LA.back() }, '나중에')));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 가입 직후: 참여할 알람 고르기(모두 꺼짐) ── */
  V.joinpick = function (p) {
    const s = S(), g = s.groups.find((x) => x.id === p.id);
    const als = s.alarms.filter((a) => a.groupId === g.id);
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'jp-ttl' }, h('div', { class: 'tint', vars: { '--tone': LA.groupTone(g), '--tint-h': '300px' } }));
    const sc = h('div', { class: 'scroll' });
    sc.appendChild(h('div', { class: 'ghead', style: { paddingTop: '64px' } },
      h('h1', { id: 'jp-ttl', tabindex: '-1', class: 'scr-title', style: { fontSize: '2rem' } }, '참여할 알람을 골라요'),
      h('p', { class: 'desc' }, '‘' + g.name + '’에 가입했어요. 모든 알람은 꺼진 상태예요. 켠 알람만 이 기기에서 울려요.')));
    sc.appendChild(h('ul', { class: 'rows' }, als.map((a, i) => V.alarmRow(a, i, { noMore: true }))));
    sc.appendChild(h('div', { class: 'field' }, h('button', { class: 'pill accent block', id: 'jp-done', onclick: () => LA.go('group', { id: g.id }, 'replace') }, '완료')));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 기록 ── */
  const HT = {
    dismiss: ['해제', 'check', '#FFB067', '#1E0F02'], snooze: ['스누즈', 'zz', '#C3B1FF', '#1A1233'], timeout: ['자동 종료 (미응답)', 'stop', '#34313D', '#F5F3F7'],
    unknown: ['결과 미확인', 'info', '#3A2C12', '#FFD27A'], groupApplied: ['그룹 명령 적용', 'users', '#9FE2E8', '#0E2A33'], test: ['시험 울림', 'vol', '#FFC2D6', '#3B1236'],
  };
  V.HT = HT;
  V.history = function () {
    const s = S(), u = U();
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'hs-ttl' });
    const sc = h('div', { class: 'scroll' });
    const head = V.tabHead('기록', []);
    head.querySelector('h1').id = 'hs-ttl';
    sc.appendChild(head);
    if (!s.history.length) {
      sc.appendChild(h('div', { class: 'empty' }, icon('history', 44), h('h2', null, '아직 기록이 없어요'), h('p', null, '알람이 울리면 해제·스누즈·자동 종료가 날짜별로 여기에 쌓여요.')));
      scr.appendChild(sc); return scr;
    }
    const w = LA.weekly(s);
    sc.appendChild(h('button', { class: 'storytile', id: 'story-open', onclick: (e) => LA.openStory(e.currentTarget), 'aria-label': '이번 주 요약 열기 (제안 기능): ' + w.rings + '번 울렸어요' },
      h('span', { class: 'k' }, icon('sparkle', 16), '이번 주 요약 ', h('span', { class: 'bdg' }, '제안')),
      h('div', { class: 'big' }, w.rings + '번 울렸어요'),
      h('div', { class: 's' }, '바로 해제 ' + w.direct + ' · 스누즈 후 해제 ' + w.afterSnooze + ' · 자동 종료 ' + w.timeout),
      h('span', { class: 'go', 'aria-hidden': 'true' }, '스토리로 보기')));
    const hf = s.prefs.hfilter;
    sc.appendChild(V.chips('기록 필터', [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '자동 종료'], ['groupApplied', '그룹 명령'], ['other', '기타']], hf, (v) => LA.act.pref('hfilter', v), 'hf-'));
    const items = s.history.filter((e) => hf === 'all' || (hf === 'other' ? ['unknown', 'test'].includes(e.type) : e.type === hf)).sort((a, b) => b.ts - a.ts);
    const today = LA.dayKey(new Date()), yest = LA.dayKey(new Date(Date.now() - 86400000));
    let last = null, i = 0;
    const wrap = h('div', { class: u.stagger ? 'stagger' : '' });
    let ul = null;
    for (const e of items) {
      const d = new Date(e.ts), k = LA.dayKey(d);
      if (k !== last) {
        last = k;
        wrap.appendChild(h('h3', { class: 'datehead', vars: { '--i': i } }, k === today ? '오늘' : k === yest ? '어제' : LA.fmtDate(d)));
        ul = h('ul', { class: 'rows', vars: { '--i': i } });
        wrap.appendChild(ul);
      }
      const [t, ic, bg, fg] = HT[e.type];
      const sub = [LA.fmtTime(d.getHours(), d.getMinutes())];
      if (e.type === 'dismiss' || e.type === 'snooze') sub.push(e.scope === 'group' ? '그룹 전체(동의한 멤버)' : e.scope === 'device' ? '이 기기만' : '내 기기만');
      if (e.type === 'groupApplied') sub.push((e.by || '멤버') + ' 님의 해제 — 내 응답 아님');
      if (e.type === 'timeout') sub.push('10분 동안 응답 없음');
      if (e.type === 'unknown') sub.push('기기 실행 보고 없음');
      if (e.type === 'test') sub.push(e.heard === false ? '들리지 않음' : '들렸어요(사용자 확인)');
      ul.appendChild(h('li', { class: 'row' },
        h('span', { class: 'thumb sq-ic', vars: { '--ic-bg': bg, '--ic-fg': fg }, 'aria-hidden': 'true' }, icon(ic, 26)),
        h('span', { class: 'txt' }, h('span', { class: 't1' }, h('span', { class: 'nm' }, t + ' · ' + e.alarm)),
          h('span', { class: 't2' }, h('span', { class: 'bdg' }, e.source === 'account' ? '계정' : '이 기기'), sub.join(' · ')))));
      i++;
    }
    sc.appendChild(wrap);
    if (!items.length) sc.appendChild(h('p', { class: 'fine', style: { textAlign: 'center', padding: '20px 0' } }, '이 필터에 맞는 기록이 없어요.'));
    sc.appendChild(h('p', { class: 'fine' }, '기록은 내 기기와 내 계정에서만 보여요. 해제는 기상 증명이 아니에요. 다른 멤버의 명령으로 꺼진 회차는 내 응답으로 세지 않아요.'));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 설정·기기 ── */
  const RD = [['exact', '정확한 알람', '정해진 시각에 울리기'], ['notif', '알림', '잠금 화면 울림 표시'], ['fullscreen', '전체 화면 알림', '울림 화면 띄우기'],
    ['volume', '알람 음량', '현재 70%'], ['battery', '배터리 최적화 제외', '일부 제조사는 예약을 늦춰요'], ['dnd', '방해 금지 예외', '알람은 방해 금지 중에도 울려요']];
  V.settings = function () {
    const s = S();
    const scr = h('section', { class: 'scr', 'aria-labelledby': 'st-ttl' });
    scr.appendChild(V.subhead('설정', { solid: true }));
    const sc = h('div', { class: 'scroll', style: { paddingTop: '92px' } });
    sc.appendChild(h('h1', { id: 'st-ttl', tabindex: '-1', class: 'sr scr-title' }, '설정'));
    sc.appendChild(h('div', { class: 'devrow' }, V.avatar(s.signedIn ? s.me.name : '나', 'lg', true),
      h('div', { class: 'txt' }, h('b', null, s.signedIn ? s.me.name : '로그인 안 함'), h('span', null, s.signedIn ? 'Google 계정 · 만 16세 이상 확인함' : '알람은 이 기기에만 저장돼요')),
      s.signedIn ? h('button', { class: 'pill ghost sm', id: 'st-logout', onclick: () => LA.confirmLogout() }, '로그아웃') : h('button', { class: 'pill sm', id: 'st-login', onclick: () => LA.ageSheet() }, '로그인')));
    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, h('span', { class: 'kick' }, '최대 5대 · 웹은 알람 기기가 아님'), '알람 받을 기기')));
    sc.appendChild(h('ul', { class: 'rows' }, s.devices.map((d) => h('li', { class: 'devrow' + (d.current ? ' cur' : '') },
      icon(d.web ? 'globe' : d.name.includes('Tab') ? 'tablet' : 'phone', 30, 'big'),
      h('div', { class: 'txt' }, h('b', { class: d.current ? 'cur' : '' }, d.current ? '이 기기 · ' + d.name : d.name),
        h('span', null, d.web ? '조회·관리 전용 — 울리지 않아요 · 접속 ' + d.seen : (d.receive ? '수신 켬' : '수신 끔') + ' · 적용 rev ' + d.rev + ' · 접속 ' + d.seen)),
      d.web ? null : V.sw(d.receive, d.name + ' 알람 받기', (v) => { d.receive = v; LA.commit(); LA.later(LA.render); LA.toast(v ? d.name + '에서 알람을 받아요' : d.name + '에서 더는 울리지 않아요'); }, { id: 'dev-' + d.id })))));
    const issues = LA.readinessIssues(s);
    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, h('span', { class: 'kick' }, issues.length ? issues.length + '개 확인 필요' : '모두 정상'), '울림 준비 상태')));
    sc.appendChild(h('ul', { class: 'rows' }, RD.map(([k, t, sub]) => h('li', { class: 'chk' },
      h('span', { class: 'okdot' + (s.readiness[k] ? '' : ' bad'), 'aria-hidden': 'true' }, icon(s.readiness[k] ? 'check' : 'warn')),
      h('span', { class: 'txt' }, t, h('span', null, s.readiness[k] ? sub + ' · 정상' : sub + ' · 확인 필요')),
      s.readiness[k] ? null : h('button', { class: 'pill tonal sm', id: 'fix-' + k, 'aria-label': t + ' 해결', onclick: () => LA.act.fix(k) }, '해결')))));
    sc.appendChild(h('div', { class: 'field' }, h('button', { class: 'pill block', id: 'st-test', onclick: () => LA.testRing() }, icon('vol', 20), '1분 시험 울림 (시안 5초)'),
      h('p', { class: 'fine', style: { margin: '8px 0 0' } }, '예약이 성공해도 실제로 울렸는지는 직접 확인해야 해요. 울린 뒤 “실제로 들렸나요?”에 답하면 기록돼요.')));
    if (s.signedIn) {
      sc.appendChild(h('div', { class: 'sec' }, h('h2', null, h('span', { class: 'kick' }, '기본 꺼짐'), '그룹별 응답 공개')));
      sc.appendChild(h('ul', { class: 'rows' }, s.groups.map((g) => h('li', { class: 'setrow' }, h('span', { class: 'thumb', style: { width: '44px', height: '44px' } }, LA.groupCover(g)),
        h('div', { class: 'txt' }, h('b', null, g.name), h('span', null, g.shareMine ? '내 해제·스누즈 공개 중' : '비공개')),
        V.sw(g.shareMine, g.name + ' 응답 공개', (v, b) => LA.shareToggle(g.id, v, b), { id: 'st-sh-' + g.id })))));
      const rem = s.alarms.filter((a) => a.kind === 'group' && (a.allowRemoteDismiss || a.allowRemoteSnooze));
      sc.appendChild(h('div', { class: 'sec' }, h('h2', null, h('span', { class: 'kick' }, '알람별 · 본인만 바꿀 수 있음'), '원격 허용 목록')));
      sc.appendChild(rem.length ? h('ul', { class: 'rows' }, rem.map((a) => h('li', { class: 'setrow' }, h('span', { class: 'thumb', style: { width: '44px', height: '44px' } }, LA.alarmCover(a)),
        h('div', { class: 'txt' }, h('b', null, a.name + ' ' + LA.fmtTime(a.h, a.m)), h('span', null, [a.allowRemoteDismiss ? '해제 허용' : null, a.allowRemoteSnooze ? '스누즈 허용' : null].filter(Boolean).join(' · '))),
        h('button', { class: 'pill ghost sm', id: 'rm-' + a.id, onclick: () => LA.openEdit(a.id) }, '바꾸기'))))
        : h('p', { class: 'fine' }, '다른 멤버의 명령을 받는 알람이 없어요.'));
      sc.appendChild(h('p', { class: 'fine' }, '허용을 끄면 이 기기에서 바로 막히고 서버가 받으면 대기 중인 명령도 무효가 돼요. 다만 꺼져 있던 다른 기기에 철회가 닿기 전 도착한 명령은 막을 수 없어요.'));
    }
    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, '표시')));
    sc.appendChild(h('div', { class: 'field' }, h('span', { class: 'lbl' }, '테마'), V.seg('테마', [['dark', '다크'], ['light', '라이트']], U().theme, (v) => LA.setTheme(v), 'th-')));
    sc.appendChild(h('p', { class: 'fine' }, '언어 한국어 · 시간 형식 24시간 · 기본 시간대 서울(Asia/Seoul) · 지역 형식 대한민국'));
    sc.appendChild(h('div', { class: 'sec' }, h('h2', null, '내 데이터')));
    sc.appendChild(h('ul', { class: 'menu', style: { padding: '0 12px' } },
      h('li', null, h('button', { id: 'st-export', onclick: () => LA.toast('JSON 내보내기: 내 정의·설정·응답만 포함 (시안)') }, icon('share'), h('span', null, '내 정보 열람·JSON 내보내기', h('span', { class: 'sub' }, '다른 멤버 데이터·토큰 제외')))),
      s.signedIn ? h('li', null, h('button', { class: 'danger', id: 'st-delete', onclick: () => LA.toast('계정 삭제는 재인증 후 단계별로 진행돼요 (시안)') }, icon('trash'), '계정 삭제')) : null));
    sc.appendChild(h('p', { class: 'fine' }, '운영자·문의 이메일: 출시 전 입력'));
    scr.appendChild(sc);
    return scr;
  };

  /* ── 울림(전체 화면 재생 화면) ── */
  V.np = function () {
    const s = S(), u = U(), r = u.ring;
    const a = r.test ? { id: 'test', name: '시험 울림', h: new Date().getHours(), m: new Date().getMinutes(), cover: 3, kind: 'personal', snoozeMin: 5 } : s.alarms.find((x) => x.id === r.id);
    const g = a.kind === 'group' ? LA.groupOf(s, a) : null;
    const lock = u.locked;
    const tone = LA.headerTone(LA.dominant('sun', a.cover, a.h), 'dark'); // 울림 화면은 테마와 무관하게 항상 어두운 배경 + 흰 글자
    const left = 3 - r.snoozeUsed;
    const dScope = a.kind === 'group' && a.dismissScope === 'group';
    const sScope = a.kind === 'group' && a.snoozeScope === 'group';
    const ring = r.phase === 'ringing';
    const el = h('div', { class: 'np ' + (ring ? 'ringing' : 'snoozed') + (lock ? ' locked' : ''), role: ring ? 'alertdialog' : 'dialog', 'aria-modal': 'true',
      'aria-labelledby': 'np-time', 'aria-describedby': 'np-name', vars: { '--tone': tone } },
      h('div', { class: 'npbg' }));
    const inn = h('div', { class: 'npin' });
    inn.appendChild(h('div', { class: 'nptop' },
      ring ? h('span', { class: 'sp' }) : h('button', { class: 'iconbtn', 'aria-label': '접기(스누즈는 계속)', id: 'np-collapse', onclick: () => LA.collapseNP() }, icon('down')),
      h('div', { class: 'ctr' }, ring ? (r.test ? '시험 울림' : '울리는 중') : '스누즈 중', h('b', null, lock ? '알람' : g ? g.name : '개인 알람')),
      h('span', { class: 'sp' })));
    inn.appendChild(h('div', { class: 'art' }, lock ? LA.cover('sun', 5, 7, '', '') : LA.alarmCover(a)));
    if (ring) {
      inn.appendChild(h('div', { class: 'ttlrow' }, h('div', { class: 'txt' },
        h('div', { class: 'bigtime', id: 'np-time' }, LA.fmtTime(a.h, a.m)),
        h('div', { class: 'nm', id: 'np-name' }, lock ? '알람' : a.name)),
        !lock && g ? h('span', { class: 'avstack', 'aria-hidden': 'true' }, g.members.slice(0, 3).map((m) => V.avatar(m.name, '', m.id === 'me'))) : null));
      inn.appendChild(h('div', { class: 'scrub', role: 'progressbar', 'aria-label': '자동 종료까지', 'aria-valuemin': '0', 'aria-valuemax': '600', 'aria-valuenow': '0', id: 'np-scrub' },
        h('div', { class: 'trk' }, h('i'), h('b')),
        h('div', { class: 'tm' }, h('span', { 'data-np': 'el' }, '0:00'), h('span', null, '10분 뒤 자동 종료(미응답)'), h('span', { 'data-np': 'rm' }, '-10:00'))));
      inn.appendChild(h('div', { class: 'ctrls' },
        h('button', { class: 'dismiss', id: 'np-dismiss', onclick: (e) => LA.dismiss(dScope ? 'group' : 'self', e.currentTarget), 'aria-describedby': 'np-dscope' }, icon('check', 32), '해제'),
        h('div', { class: 'scope', id: 'np-dscope' }, '범위: ', h('b', null, dScope ? '그룹 전체 (동의한 멤버)' : '내 기기만'))));
      inn.appendChild(h('button', { class: 'snz', id: 'np-snooze', disabled: left <= 0, onclick: () => LA.snooze(), 'aria-describedby': 'np-sscope' },
        icon('zz', 26), left > 0 ? '스누즈 ' + a.snoozeMin + '분' : '스누즈를 모두 썼어요',
        h('span', { class: 'dots', role: 'img', 'aria-label': '남은 스누즈 ' + left + '회 / 3회' }, [0, 1, 2].map((i) => h('i', { class: i < left ? '' : 'used' })))));
      inn.appendChild(h('div', { class: 'scope', id: 'np-sscope', style: { marginTop: '6px' } }, '범위: ', h('b', null, sScope ? '그룹 전체 (동의한 멤버 · 지금 울리는 사람만)' : '내 기기만'), ' · 남은 ' + left + '회'));
      inn.appendChild(h('button', { class: 'textbtn escape', id: 'np-escape', onclick: (e) => LA.dismiss('device', e.currentTarget) }, '이 기기만 해제'));
      if (u.multi) inn.appendChild(h('button', { class: 'pill ghost block sm', id: 'np-all', onclick: (e) => LA.dismiss('all', e.currentTarget) }, '내 현재 알람 모두 해제 (이 기기만) · 2개'));
      if (u.offline && !r.test) inn.appendChild(h('div', { class: 'npnote' }, icon('offline'), h('span', null, '오프라인이에요. 이 기기 해제·스누즈는 바로 적용돼요.' + (dScope || sScope ? ' 그룹 전달은 연결되면 시도해요(보장 안 됨).' : ''))));
      else if (!lock && g) inn.appendChild(h('div', { class: 'npcard' }, h('b', null, g.name + ' 그룹 알람 · 멤버 ' + g.members.length + '명'),
        a.remoteUnconfirmed ? '원격 정지 미확인: 다른 멤버의 명령이 이 기기에 닿았는지 아직 확인되지 않았어요. ' : '',
        '범위는 울림 화면에서 바뀌지 않아요. 알람 편집에서만 바꿀 수 있어요.'));
      if (lock) inn.appendChild(h('div', { class: 'npnote' }, icon('lock'), h('span', null, '잠금 화면에서는 일반 이름만 보여요. 잠금을 풀면 세부 정보가 보여요.')));
    } else {
      inn.appendChild(h('div', { class: 'ttlrow' }, h('div', { class: 'txt' },
        h('div', { class: 'nm', id: 'np-name', style: { marginTop: 0 } }, lock ? '알람' : a.name + ' · ' + LA.fmtTime(a.h, a.m)))));
      inn.appendChild(h('div', { class: 'bigcount', id: 'np-time', 'data-np': 'snz' }, '0:00'));
      inn.appendChild(h('div', { class: 'scope', style: { marginBottom: '14px' } }, '후 다시 울려요 · 남은 스누즈 ' + left + '회'));
      inn.appendChild(h('button', { class: 'pill light block', id: 'np-rering', onclick: () => LA.reRing() }, icon('bell', 20), '지금 다시 울리기 (시연)'));
      inn.appendChild(h('button', { class: 'pill ghost block', style: { marginTop: '10px' }, id: 'np-endsnz', onclick: (e) => LA.dismiss(dScope ? 'group' : 'self', e.currentTarget) }, '스누즈 끝내고 해제'));
      inn.appendChild(h('div', { class: 'scope', style: { marginTop: '6px' } }, '범위: ', h('b', null, dScope ? '그룹 전체 (동의한 멤버)' : '내 기기만')));
      inn.appendChild(h('button', { class: 'textbtn escape', id: 'np-escape', onclick: (e) => LA.dismiss('device', e.currentTarget) }, '이 기기만 해제'));
    }
    el.appendChild(inn);
    return el;
  };

  /* ── 미니 바 ── */
  V.mini = function () {
    const s = S(), u = U();
    if (u.ring && u.ring.phase === 'snoozed' && !u.npOpen) {
      const a = u.ring.test ? null : s.alarms.find((x) => x.id === u.ring.id);
      if (!a) return null;
      const left = 3 - u.ring.snoozeUsed;
      return h('div', { class: 'mini', vars: { '--tone': LA.alarmTone(a) } },
        h('button', { class: 'mini-hit', id: 'mini-open', 'aria-label': '스누즈 중: ' + (u.locked ? '알람' : a.name) + ', 남은 ' + left + '회 — 펼치기', onclick: () => LA.expandNP() }),
        h('span', { class: 'thumb', 'data-mini-thumb': '1' }, LA.alarmCover(a)),
        h('span', { class: 'txt' }, h('div', { class: 't1' }, '스누즈 중 · ', h('span', { 'data-np': 'snz' }, '')), h('div', { class: 't2' }, (u.locked ? '알람' : a.name) + ' · 남은 스누즈 ' + left + '회')),
        h('span', { class: 'iconbtn ib', 'aria-hidden': 'true' }, icon('zz')),
        h('span', { class: 'bar' }, h('i', { 'data-np': 'snzbar' })));
    }
    if (u.delivery) {
      const a = s.alarms.find((x) => x.id === u.delivery.id);
      if (!a) return null;
      const pend = u.delivery.phase === 'sending';
      return h('div', { class: 'mini', vars: { '--tone': LA.alarmTone(a) }, role: 'status' },
        h('span', { class: 'thumb' }, LA.alarmCover(a)),
        h('span', { class: 'txt' }, h('div', { class: 't1' }, pend ? (u.offline ? '연결되면 그룹에 전달해요' : '그룹에 해제 전달 중…') : '그룹 명령 전달 완료'),
          h('div', { class: 't2' }, pend ? a.name + ' · 이 기기는 이미 꺼졌어요' : '공개 멤버 결과만 보여요 · 비공개는 표시 안 함')),
        h('button', { class: 'iconbtn ib', 'aria-label': '그룹 보기', id: 'mini-group', onclick: () => { LA.go('group', { id: a.groupId }); } }, icon('right')),
        h('span', { class: 'bar' + (pend ? ' indet' : '') }, h('i', { style: pend ? null : { transform: 'scaleX(1)' } })));
    }
    return null;
  };
})();
