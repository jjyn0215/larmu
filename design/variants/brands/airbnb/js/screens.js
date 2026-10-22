/* Android 앱 화면 렌더러. 각 함수는 .screen에 넣을 노드 배열을 돌려준다.
   상태 변경은 window.App의 액션으로만 한다. 문자열은 UI.h가 텍스트 노드로 넣는다. */
(function () {
  'use strict';
  const { h, icon, sw, seg, avatar, badge, dot } = UI;
  const St = Store;
  const app = () => window.App;

  const photoSrc = (k) => St.PHOTOS[k] || St.PHOTOS.lake;
  const img = (k, alt = '') => h('img', { src: photoSrc(k), alt, decoding: 'async', draggable: 'false' });
  const groupOf = (S, id) => S.groups.find((g) => g.id === id);
  const canEditGroup = (g) => g && (g.role === 'owner' || g.role === 'admin');
  const ROLE = { owner: 'Owner', admin: 'Admin', member: 'Member' };

  function bigTitle(text, right) {
    return h('header', { class: 'big-head' }, h('h1', { class: 'big-title', tabindex: '-1', 'data-focus-title': '1' }, text), right || null);
  }
  function secTitle(text, extra) {
    return h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' }, text), extra || null);
  }
  function circleBtn(ic, label, onclick, cls = '') {
    return h('button', { type: 'button', class: 'circle-btn ' + cls, 'aria-label': label, onclick }, icon(ic, 20));
  }
  function avatarStack(members, max = 3) {
    const shown = members.slice(0, max);
    return h('span', { class: 'av-stack', 'aria-hidden': 'true' }, shown.map((m) => avatar(m, 32, 'av-ring')),
      members.length > max ? h('span', { class: 'avatar av-ring av-more', style: { width: '32px', height: '32px' } }, '+' + (members.length - max)) : null);
  }
  function floatTiles(icons) {
    return h('div', { class: 'tiles', 'aria-hidden': 'true' }, icons.map((ic, i) => h('span', { class: 'tile tile-' + i }, icon(ic, 34))));
  }
  function emptyState({ tiles, title, body, actions }) {
    return h('section', { class: 'empty' }, floatTiles(tiles), h('h2', { class: 'empty-title' }, title), h('p', { class: 'empty-body' }, body), h('div', { class: 'empty-actions' }, actions));
  }
  function note(text, tone = '', ic = 'info') {
    return h('p', { class: 'note ' + (tone ? 'note-' + tone : '') }, icon(ic, 18), h('span', null, text));
  }
  function thick() { return h('hr', { class: 'thick' }); }

  function devicesLine(S) {
    if (!S.loggedIn) return '이 기기에서만 울려요 · 로그인 없음';
    const on = S.devices.filter((d) => d.on && !d.web).map((d) => d.name.replace(/^이 기기 · .*/, '이 기기'));
    const off = S.devices.filter((d) => !d.on && !d.web).length;
    return on.join(' · ') + '에서 울려요' + (off ? ` · ${off}대 수신 꺼짐` : '');
  }
  function issues(S) { return Object.values(S.ready).filter((v) => !v).length; }

  function alarmBadges(S, a) {
    const out = [];
    const on = St.active(a);
    if (!on) out.push(badge(a.kind === 'group' ? '참여 안 함' : '꺼짐', 'muted'));
    if (a.pendingSync) out.push(badge('동기화 대기', 'warn'));
    const snz = S.snooze[a.id];
    if (snz && snz.until) out.push(badge('스누즈 중 · ' + snz.until + ' 다시', 'accent'));
    if (a.kind === 'group' && S.offline && (a.dismissScope === 'group' || a.snoozeScope === 'group')) out.push(badge('원격 미확인', 'warn'));
    return out;
  }

  /* ───────── 오늘 ───────── */
  function nextAlarm(S) {
    let best = null;
    S.alarms.filter(St.active).forEach((a) => {
      const t = St.nextRing(a);
      if (t && (!best || t < best.t)) best = { a, t };
    });
    return best;
  }

  function today(S, ui) {
    const A = app();
    const n = issues(S);
    const out = [];
    out.push(h('div', { class: 'top-search' },
      h('button', {
        type: 'button', class: 'search-pill', id: 'searchPill', 'aria-haspopup': 'dialog',
        onclick: (e) => A.openCreate(e.currentTarget),
      }, h('span', { class: 'pill-ic' }, icon('plus', 20)),
        h('span', { class: 'pill-txt' }, h('b', null, '새 알람 만들기'), h('small', null, '언제 · 반복 · 누구와'))),
      h('button', {
        type: 'button', class: 'circle-btn circle-btn-l', 'aria-label': (S.loggedIn ? '프로필·울림 준비 상태' : '프로필·로그인') + (n ? `, 확인 필요 ${n}개` : ''),
        onclick: () => A.go('profile'),
      }, S.loggedIn ? avatar(S.me, 36) : icon('user', 22), n ? h('span', { class: 'nub', 'aria-hidden': 'true' }) : null)));

    const cats = [
      { v: 'all', label: '전체', ic: 'sunrise' }, { v: 'personal', label: '개인', ic: 'user' },
      { v: 'group', label: '그룹', ic: 'users' }, { v: 'off', label: '꺼짐', ic: 'moon' },
    ];
    out.push(h('div', { class: 'cat-bar', role: 'tablist', 'aria-label': '알람 분류' }, cats.map((c) => {
      const on = ui.cat === c.v;
      return h('button', {
        type: 'button', role: 'tab', class: 'cat', 'aria-selected': on ? 'true' : 'false', 'aria-controls': 'alarmList',
        'data-key': 'cat:' + c.v, onclick: (e) => A.setCat(c.v, e.currentTarget),
      }, h('span', { class: 'cat-ic' }, icon(c.ic, 26)), h('span', { class: 'cat-label' }, c.label),
        on ? h('span', { class: 'cat-ind', 'data-flip': 'cat-ind', 'data-flip-scale': 'x', 'aria-hidden': 'true' }) : null);
    })));

    if (!S.alarms.length) {
      out.push(emptyState({
        tiles: ['clock', 'sunrise', 'bell'],
        title: '첫 알람을 만들어 보세요',
        body: '로그인 없이 이 기기에서 바로 울려요. 그룹 알람은 나중에 만 16세 이상 계정으로 시작할 수 있어요.',
        actions: [
          h('button', { type: 'button', class: 'btn btn-accent', onclick: () => A.openCreate(document.getElementById('searchPill')) }, '알람 만들기'),
          !S.loggedIn ? h('button', { type: 'button', class: 'link-btn', onclick: (e) => A.openSheet('age', {}, e.currentTarget) }, '계정·그룹으로 시작 (만 16세 이상)') : null,
        ],
      }));
      return out;
    }

    const nx = nextAlarm(S);
    if (nx && (ui.cat === 'all' || (ui.cat === 'personal' && nx.a.kind === 'personal') || (ui.cat === 'group' && nx.a.kind === 'group'))) out.push(heroCard(S, nx.a, nx.t));
    else if (!nx && ui.cat === 'all') out.push(h('div', { class: 'card-flat' }, h('p', { class: 'title-s' }, '켜진 알람이 없어요'), h('p', { class: 'meta' }, '아래 목록에서 스위치를 켜면 다음 울림이 여기에 보여요.')));

    if (ui.cat === 'all') {
      out.push(h('button', { type: 'button', class: 'ready-card', onclick: () => A.go('profile') },
        h('span', { class: 'ready-ic' + (n ? ' is-warn' : '') }, icon(n ? 'alert' : 'shield', 22)),
        h('span', { class: 'ready-txt' }, h('b', null, n ? `울림 준비 상태 · 확인 ${n}개 필요` : '울림 준비 완료'),
          h('small', null, n ? '전체 화면 알림·배터리 설정이 울림을 막을 수 있어요' : '1분 시험 울림으로 실제로 들리는지 확인해 보세요')),
        icon('chevR', 20)));
    }

    const list = S.alarms.filter((a) => ui.cat === 'all' || (ui.cat === 'personal' && a.kind === 'personal') || (ui.cat === 'group' && a.kind === 'group') || (ui.cat === 'off' && !St.active(a)))
      .sort((x, y) => (x.h * 60 + x.m) - (y.h * 60 + y.m));
    out.push(secTitle(`알람 ${list.length}개`));
    if (!list.length) out.push(h('p', { class: 'empty-inline' }, ui.cat === 'off' ? '꺼진 알람이 없어요.' : '이 분류에 알람이 없어요.'));
    out.push(h('ul', { class: 'alarm-list', id: 'alarmList', role: 'tabpanel', 'aria-label': '알람 목록' }, list.map((a) => alarmRow(S, a))));

    if (S.loggedIn && S.groups.length && ui.cat !== 'personal') {
      out.push(h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' },
        h('button', { type: 'button', class: 'sec-link', onclick: () => A.tab('together') }, '함께하는 그룹', icon('chevR', 20)))));
      out.push(h('div', { class: 'carousel', role: 'list' }, S.groups.map((g) => h('div', { role: 'listitem' },
        h('button', { type: 'button', class: 'mini-card', onclick: (e) => A.openGroup(g.id, e.currentTarget.querySelector('.mini-photo')) },
          h('span', { class: 'mini-photo', 'data-hero': g.id }, img(g.photos[0]), h('span', { class: 'photo-pill photo-pill-s' }, nextGroupLabel(S, g))),
          h('span', { class: 'mini-name' }, g.name),
          h('span', { class: 'mini-meta' }, `멤버 ${g.members.length + 1}명 · ${ROLE[g.role]}`))))));
    }
    out.push(h('div', { class: 'float-space' }));
    return out;
  }

  function nextGroupLabel(S, g) {
    const al = S.alarms.filter((a) => a.groupId === g.id && a.joined);
    let best = null;
    al.forEach((a) => { const t = St.nextRing(a); if (t && (!best || t < best)) best = t; });
    return best ? '다음 ' + St.fmt(best.getHours(), best.getMinutes()) : '참여 중인 알람 없음';
  }

  function heroCard(S, a, t) {
    const A = app();
    const g = a.kind === 'group' ? groupOf(S, a.groupId) : null;
    const snz = S.snooze[a.id];
    return h('article', { class: 'hero-card', 'aria-label': '다음 울림' },
      h('button', {
        type: 'button', class: 'hero-photo', 'data-thumb': a.id, 'aria-label': `다음 울림 ${St.fmt(a.h, a.m)} ${a.name} 편집`,
        onclick: (e) => A.openEdit(a.id, e.currentTarget),
      }, img(a.photo), h('span', { class: 'photo-pill' }, snz && snz.until ? '스누즈 중' : '다음 울림'),
        h('span', { class: 'photo-circle', 'aria-hidden': 'true' }, icon('pencil', 18))),
      h('div', { class: 'hero-body' },
        h('div', { class: 'hero-row' }, h('span', { class: 'time-l' }, St.fmt(a.h, a.m)), h('span', { class: 'rel' }, St.rel(t))),
        h('p', { class: 'title-s' }, a.name),
        h('p', { class: 'meta' }, `${St.dayWord(t)} · ${St.daysLabel(a.days)} · ${g ? '그룹 · ' + g.name : '개인 알람'}`),
        h('p', { class: 'meta' }, dot('ok', devicesLine(S))),
        snz && snz.until ? h('div', { class: 'hero-actions' },
          h('span', { class: 'meta' }, `스누즈 ${snz.used}/3회 사용 · ${snz.until}에 다시 울려요`),
          h('button', { type: 'button', class: 'btn btn-dark btn-s', onclick: () => A.startRing(a.id) }, '지금 다시 울리기')) : null));
  }

  function alarmRow(S, a) {
    const A = app();
    const on = St.active(a);
    const g = a.kind === 'group' ? groupOf(S, a.groupId) : null;
    const bs = alarmBadges(S, a);
    return h('li', { class: 'alarm-row' + (on ? '' : ' is-off'), 'data-flip': 'row-' + a.id, 'data-flip-enter': '1', 'data-flip-scale': 'none' },
      h('button', { type: 'button', class: 'row-main', 'aria-label': `${St.fmt(a.h, a.m)} ${a.name}, ${St.daysLabel(a.days)}, ${g ? '그룹 ' + g.name : '개인'} — 편집`, onclick: (e) => A.openEdit(a.id, e.currentTarget.querySelector('.row-thumb')) },
        h('span', { class: 'row-thumb', 'data-thumb': a.id }, img(a.photo), g ? h('span', { class: 'thumb-badge' }, icon('users', 14)) : null),
        h('span', { class: 'row-text' },
          h('span', { class: 'time-m' }, St.fmt(a.h, a.m)),
          h('span', { class: 'row-name' }, a.name),
          h('span', { class: 'row-meta' }, `${St.daysLabel(a.days)} · ${g ? g.name : '개인'}`),
          bs.length ? h('span', { class: 'badges' }, bs) : null)),
      sw({ checked: on, label: `${a.name} ${St.fmt(a.h, a.m)} ${a.kind === 'group' ? '내 참여' : '켜기'}`, key: 'sw-' + a.id, onChange: (v, el) => A.toggleAlarm(a.id, v, el) }));
  }

  /* ───────── 함께 ───────── */
  function together(S) {
    const A = app();
    const out = [bigTitle('함께')];
    if (!S.loggedIn) {
      out.push(emptyState({
        tiles: ['users', 'link', 'shield'],
        title: '그룹은 계정이 필요해요',
        body: '만 16세 이상 자기 확인 후 Google로 로그인하면 그룹을 만들거나 초대를 받을 수 있어요. 로그인하지 않아도 내 알람은 계속 울려요.',
        actions: [h('button', { type: 'button', class: 'btn btn-dark', onclick: (e) => A.openSheet('age', {}, e.currentTarget) }, '계속하기 (만 16세 이상)')],
      }));
      return out;
    }
    S.invites.forEach((inv) => out.push(h('div', { class: 'alert-card' },
      h('span', { class: 'alert-ic' }, icon('link', 20)),
      h('div', { class: 'alert-txt' },
        h('p', { class: 'alert-title' }, `${inv.inviter}님이 ‘${inv.group}’에 초대했어요`),
        h('p', { class: 'meta' }, `링크만으로는 가입되지 않아요 · ${inv.expires}`),
        h('button', { type: 'button', class: 'link-btn link-btn-inline', onclick: () => A.openInvite(inv.id, null) }, '초대 미리보기')))));

    out.push(h('div', { class: 'wish-grid' },
      S.groups.map((g) => {
        const al = S.alarms.filter((a) => a.groupId === g.id);
        const joined = al.filter((a) => a.joined).length;
        return h('button', { type: 'button', class: 'wish-card', 'aria-label': `${g.name}, 멤버 ${g.members.length + 1}명, 참여 ${joined}/${al.length}`, onclick: (e) => A.openGroup(g.id, e.currentTarget.querySelector('.collage')) },
          h('span', { class: 'collage collage-' + Math.min(4, g.photos.length), 'data-hero': g.id }, g.photos.slice(0, 4).map((p) => img(p)),
            h('span', { class: 'collage-av' }, avatarStack([S.me].concat(g.members), 3))),
          h('span', { class: 'wish-name' }, g.name),
          h('span', { class: 'wish-meta' }, `내 참여 ${joined}/${al.length} · ${nextGroupLabel(S, g)}`));
      }),
      h('button', { type: 'button', class: 'wish-card wish-new', onclick: () => A.toast('그룹 만들기 흐름은 이 시안에서 생략했어요') },
        h('span', { class: 'collage collage-new' }, icon('plus', 32)),
        h('span', { class: 'wish-name' }, '새 그룹'), h('span', { class: 'wish-meta' }, '초대 링크로 멤버 모으기'))));
    out.push(note('그룹에 가입해도 알람은 모두 꺼진 상태로 시작해요. 알람마다 직접 참여를 켜요.'));
    return out;
  }

  /* ───────── 그룹 상세 ───────── */
  function statusLine(m) {
    switch (m.status) {
      case 'dismissed': return dot('ok', `해제 · ${m.at} · 본인 행동`);
      case 'applied': return dot('info', `그룹 명령 적용 · ${m.by}의 해제 · ${m.at}`);
      case 'snoozed': return dot('accent', `스누즈 · ${m.at}${m.snoozeLeft != null ? ' · 남은 ' + m.snoozeLeft + '회' : ''}`);
      case 'ringing': return dot('accent', '울리는 중');
      case 'pending': return dot('warn', '그룹 명령 전달 중 · 적용 미확인');
      default: return dot('muted', '아직 응답 없음');
    }
  }

  function group(S, ui) {
    const A = app();
    const g = groupOf(S, ui.route.id);
    if (!g) return [bigTitle('그룹을 찾을 수 없어요')];
    const al = S.alarms.filter((a) => a.groupId === g.id);
    const main = al[0];
    const myLast = main ? S.history.find((x) => x.alarmId === main.id && sameDay(x.at)) : null;
    const allMembers = [S.me].concat(g.members);

    const meRow = h('li', { class: 'resp-row' }, avatar(S.me, 44),
      h('div', { class: 'resp-txt' }, h('p', { class: 'resp-name' }, `${S.me.name} (나)`),
        g.myShare ? (myLast ? statusLine({ status: myLast.kind === 'dismiss' ? 'dismissed' : myLast.kind === 'snooze' ? 'snoozed' : myLast.kind === 'groupCmd' ? 'applied' : 'waiting', at: hhmm(myLast.at), by: '멤버' })
          : dot('muted', '아직 응답 없음'))
          : h('span', { class: 'dotline' }, icon('eyeOff', 16), '공개 꺼짐 · 그룹에는 ‘현황 비공개’로 보여요')));
    const rows = g.members.map((m) => h('li', { class: 'resp-row' }, avatar(m, 44),
      h('div', { class: 'resp-txt' }, h('p', { class: 'resp-name' }, m.name, h('span', { class: 'role' }, ROLE[m.role])),
        m.share ? statusLine(m) : h('span', { class: 'dotline is-private' }, icon('eyeOff', 16), '현황 비공개'))));
    const privateN = g.members.filter((m) => !m.share).length + (g.myShare ? 0 : 1);

    return [
      h('div', { class: 'detail-hero collage collage-' + Math.min(4, g.photos.length), 'data-hero-target': g.id }, g.photos.slice(0, 4).map((p) => img(p)),
        h('div', { class: 'hero-btns' }, circleBtn('back', '뒤로', () => A.back(), 'on-photo'),
          circleBtn('share', '멤버 보기·초대하기', (e) => A.openSheet('members', { groupId: g.id }, e.currentTarget), 'on-photo'))),
      h('div', { class: 'detail-body' + (ui.enter ? ' enter' : '') },
        h('h1', { class: 'detail-title', tabindex: '-1', 'data-focus-title': '1' }, g.name),
        h('p', { class: 'detail-sub' }, `그룹 시간대 ${g.zone} · 내 역할 ${ROLE[g.role]}`),
        h('div', { class: 'stats' },
          h('div', { class: 'stat' }, h('b', null, String(allMembers.length)), h('span', null, '멤버')),
          h('div', { class: 'stat' }, h('b', null, `${al.filter((a) => a.joined).length}/${al.length}`), h('span', null, '내 참여')),
          h('div', { class: 'stat' }, h('b', null, nextGroupLabel(S, g).replace('다음 ', '')), h('span', null, '다음 울림'))),
        h('div', { class: 'collab-row' },
          h('button', { type: 'button', class: 'pill-btn', onclick: (e) => A.openSheet('members', { groupId: g.id }, e.currentTarget), 'aria-label': `멤버 ${allMembers.length}명 보기, 초대하기` },
            avatarStack(allMembers, 3), h('span', { class: 'pill-plus', 'aria-hidden': 'true' }, icon('plus', 18))),
          h('span', { class: 'pill-static' }, `일정 ${al.length}개`)),
        thick(),
        secTitle(main ? `오늘 ${St.fmt(main.h, main.m)} 회차 응답` : '현재 회차 응답', h('span', { class: 'sec-aside' }, `업데이트 ${g.updated}`)),
        h('ul', { class: 'resp-list' }, meRow, rows),
        privateN ? h('p', { class: 'meta resp-summary' }, `${privateN}명 현황 비공개`) : null,
        note('해제는 기상 증명이 아니에요. ‘그룹 명령 적용’은 다른 멤버의 해제가 그 기기에 적용됐다는 뜻이고 본인의 응답이 아니에요. 수면 상태·순위는 보여주지 않아요.'),
        thick(),
        secTitle('알람'),
        h('ul', { class: 'alarm-list' }, al.map((a) => alarmRow(S, a))),
        canEditGroup(g) ? null : note('그룹 일정은 Owner·Admin만 바꿀 수 있어요. 내 참여·범위·동의는 언제든 바꿀 수 있어요.', '', 'lock'),
        thick(),
        secTitle('내 공개 설정'),
        h('div', { class: 'set-row' },
          h('div', { class: 'set-txt' }, h('p', { class: 'set-title', id: 'shareLbl' }, '내 해제·스누즈를 이 그룹에 공개'),
            h('p', { class: 'meta', id: 'shareDesc' }, '기본 꺼짐. 원격 해제·스누즈 동의와는 따로예요. 끄면 지난 현황도 그룹에서 숨겨요.')),
          sw({ checked: g.myShare, label: '내 해제·스누즈를 이 그룹에 공개', describedBy: 'shareDesc', key: 'share-' + g.id, onChange: (v, el) => A.setShare(g.id, v, el) })),
        h('button', { type: 'button', class: 'list-link danger', onclick: (e) => A.openSheet('leave', { groupId: g.id }, e.currentTarget) }, icon('logout', 22), h('span', null, '그룹 나가기'), icon('chevR', 20)),
        h('div', { class: 'float-space' })),
    ];
  }

  const sameDay = (ts) => { const a = new Date(ts), b = new Date(); return a.toDateString() === b.toDateString(); };
  const hhmm = (ts) => { const d = new Date(ts); return St.fmt(d.getHours(), d.getMinutes()); };

  /* ───────── 알람 편집 ───────── */
  function stepper(label, value, onMinus, onPlus, disabled, key) {
    return h('div', { class: 'stepper-row' },
      h('span', { class: 'stepper-label' }, label),
      h('div', { class: 'stepper' },
        h('button', { type: 'button', class: 'step-btn', 'aria-label': label + ' 줄이기', disabled: !!disabled, onclick: onMinus, 'data-key': key + '-', onkeydown: null }, icon('minus', 18)),
        h('span', { class: 'step-val', 'aria-live': 'polite' }, value),
        h('button', { type: 'button', class: 'step-btn', 'aria-label': label + ' 늘리기', disabled: !!disabled, onclick: onPlus, 'data-key': key + '+' }, icon('plus', 18))));
  }

  function timeBlock(d, locked, rerender) {
    const bump = (dh, dm) => () => {
      let t = d.h * 60 + d.m + dh * 60 + dm;
      t = (t + 1440) % 1440; d.h = Math.floor(t / 60); d.m = t % 60; rerender();
    };
    return h('div', { class: 'time-block' },
      h('p', { class: 'time-xl-edit', 'aria-label': `시각 ${d.h}시 ${d.m}분` }, St.fmt(d.h, d.m)),
      stepper('시', St.pad(d.h) + '시', bump(-1, 0), bump(1, 0), locked, 'th'),
      stepper('분 (5분 단위)', St.pad(d.m) + '분', bump(0, -5), bump(0, 5), locked, 'tm'),
      h('div', { class: 'chips', role: 'group', 'aria-label': '빠른 선택' }, [[6, 30], [7, 0], [7, 30], [8, 0]].map(([hh, mm]) => {
        const on = d.h === hh && d.m === mm;
        return h('button', { type: 'button', class: 'chip', 'aria-pressed': on ? 'true' : 'false', disabled: !!locked, 'data-key': 'q' + hh + mm, onclick: () => { d.h = hh; d.m = mm; rerender(); } }, St.fmt(hh, mm));
      })));
  }

  function daysBlock(d, locked, rerender) {
    const preset = St.daysLabel(d.days);
    const pv = preset === '매일' ? 'all' : preset === '평일' ? 'wk' : preset === '주말' ? 'we' : preset === '한 번' ? 'once' : 'custom';
    const order = [1, 2, 3, 4, 5, 6, 0];
    return h('div', { class: 'days-block' },
      seg({
        label: '반복 프리셋', value: pv, key: 'preset', small: true,
        options: [{ v: 'once', label: '한 번' }, { v: 'wk', label: '평일' }, { v: 'we', label: '주말' }, { v: 'all', label: '매일' }].map((o) => Object.assign(o, { disabled: locked })),
        onChange: (v) => { d.days = v === 'all' ? [0, 1, 2, 3, 4, 5, 6] : v === 'wk' ? [1, 2, 3, 4, 5] : v === 'we' ? [0, 6] : []; rerender(); },
      }),
      h('div', { class: 'day-chips', role: 'group', 'aria-label': '요일' }, order.map((x) => {
        const on = d.days.includes(x);
        return h('button', {
          type: 'button', class: 'day-chip', 'aria-pressed': on ? 'true' : 'false', 'aria-label': St.DAY[x] + '요일', disabled: !!locked, 'data-key': 'day' + x,
          onclick: () => { d.days = on ? d.days.filter((y) => y !== x) : d.days.concat(x); rerender(); },
        }, St.DAY[x]);
      })));
  }

  function nameField(d, locked, id) {
    const counter = h('span', { class: 'counter', 'aria-hidden': 'true' }, `${d.name.length}/24`);
    const input = h('input', { id, class: 'input', type: 'text', maxlength: '24', value: d.name, disabled: !!locked, autocomplete: 'off', 'data-key': 'name' });
    input.addEventListener('input', () => { d.name = input.value; counter.textContent = `${input.value.length}/24`; });
    return h('div', { class: 'field' }, h('label', { class: 'field-label', for: id }, '이름'), input, counter);
  }

  function edit(S, ui) {
    const A = app();
    const d = ui.edit;
    if (!d) return [bigTitle('알람을 찾을 수 없어요')];
    const g = d.kind === 'group' ? groupOf(S, d.groupId) : null;
    const locked = g && !canEditGroup(g);
    const rr = () => A.rerender();
    const nexts = St.nextRings(d, 3);
    const first = nexts[0];

    const groupSection = g ? [
      thick(),
      secTitle('그룹에서 나의 설정'),
      h('div', { class: 'set-row' },
        h('div', { class: 'set-txt' }, h('p', { class: 'set-title' }, '내 참여'), h('p', { class: 'meta', id: 'joinDesc' }, '켜면 이 알람이 내 기기에서 울려요. 기본 꺼짐이에요.')),
        sw({ checked: d.joined, label: '내 참여', describedBy: 'joinDesc', key: 'joined', onChange: (v) => { d.joined = v; setTimeout(rr, 360); } })),
      h('div', { class: 'scope-block' },
        h('p', { class: 'set-title', id: 'dsl' }, '해제하면'),
        seg({
          label: '해제 범위', value: d.dismissScope, key: 'dscope',
          options: [{ v: 'self', label: '내 기기만', sub: '기본' }, { v: 'group', label: '그룹 전체', sub: '동의한 멤버만', disabled: !d.allowRemoteDismiss }],
          onChange: (v) => { d.dismissScope = v; rr(); },
        }),
        !d.allowRemoteDismiss ? h('p', { class: 'meta hint' }, '‘다른 멤버의 해제 허용’을 켠 사람만 그룹 전체로 해제할 수 있어요.') : null),
      h('div', { class: 'scope-block' },
        h('p', { class: 'set-title' }, '스누즈하면'),
        seg({
          label: '스누즈 범위', value: d.snoozeScope, key: 'sscope',
          options: [{ v: 'self', label: '내 기기만', sub: '기본' }, { v: 'group', label: '그룹 전체', sub: '지금 울리는 멤버만', disabled: !d.allowRemoteSnooze }],
          onChange: (v) => { d.snoozeScope = v; rr(); },
        }),
        !d.allowRemoteSnooze ? h('p', { class: 'meta hint' }, '‘다른 멤버의 스누즈 허용’을 켠 사람만 그룹 전체로 스누즈할 수 있어요.') : null),
      h('div', { class: 'set-row' },
        h('div', { class: 'set-txt' }, h('p', { class: 'set-title' }, '다른 멤버가 내 알람을 해제하는 것 허용'), h('p', { class: 'meta', id: 'rdDesc' }, '기본 꺼짐 · 깨기 전에 꺼질 수 있어요(늦잠 위험).')),
        sw({ checked: d.allowRemoteDismiss, label: '다른 멤버가 내 알람을 해제하는 것 허용', describedBy: 'rdDesc', key: 'rd', onChange: (v, el) => A.setConsent('dismiss', v, el) })),
      h('div', { class: 'set-row' },
        h('div', { class: 'set-txt' }, h('p', { class: 'set-title' }, '다른 멤버가 내 알람을 스누즈하는 것 허용'), h('p', { class: 'meta', id: 'rsDesc' }, '지금 울리는 알람에만 · 원격은 최대 2회 · 내가 직접 쓸 1회는 남겨요 · 같은 사람은 60초 간격.')),
        sw({ checked: d.allowRemoteSnooze, label: '다른 멤버가 내 알람을 스누즈하는 것 허용', describedBy: 'rsDesc', key: 'rs', onChange: (v, el) => A.setConsent('snooze', v, el) })),
      note('동의를 끄면 이 기기에서 바로 차단돼요. 연결이 끊긴 다른 기기에는 다시 연결된 뒤 적용돼요.'),
    ] : [];

    return [
      h('div', { class: 'detail-hero detail-hero-s', 'data-thumb-target': d.id }, img(d.photo),
        h('div', { class: 'hero-btns' }, circleBtn('back', '뒤로', () => A.back(), 'on-photo'),
          (!g || canEditGroup(g)) && !ui.editIsNew ? circleBtn('trash', '알람 삭제', (e) => A.openSheet('delete', { alarmId: d.id }, e.currentTarget), 'on-photo') : null)),
      h('div', { class: 'detail-body' + (ui.enter ? ' enter' : '') },
        h('p', { class: 'kind-pill' }, icon(g ? 'users' : 'user', 16), g ? `그룹 알람 · ${g.name} · 내 역할 ${ROLE[g.role]}` : (S.loggedIn ? '개인 알람 · 내 기기들' : '개인 알람 · 이 기기')),
        h('h1', { class: 'detail-title left', tabindex: '-1', 'data-focus-title': '1' }, d.name || '알람'),
        locked ? note('그룹 일정(시각·요일·이름)은 Owner·Admin만 바꿀 수 있어요.', '', 'lock') : null,
        timeBlock(d, locked, rr),
        thick(),
        secTitle('반복'),
        daysBlock(d, locked, rr),
        nameField(d, locked, 'editName'),
        thick(),
        secTitle('이 기기에서'),
        h('div', { class: 'set-row' }, h('div', { class: 'set-txt' }, h('p', { class: 'set-title' }, icon('volume', 20), '소리')),
          sw({ checked: d.sound, label: '소리', key: 'sound', onChange: (v) => { d.sound = v; } })),
        h('div', { class: 'set-row' }, h('div', { class: 'set-txt' }, h('p', { class: 'set-title' }, icon('vibrate', 20), '진동')),
          sw({ checked: d.vibrate, label: '진동', key: 'vib', onChange: (v) => { d.vibrate = v; } })),
        h('div', { class: 'scope-block' }, h('p', { class: 'set-title' }, '스누즈 길이'),
          seg({ label: '스누즈 길이', value: d.snoozeMin, key: 'snz', options: [5, 10, 15].map((v) => ({ v, label: v + '분' })), onChange: (v) => { d.snoozeMin = v; rr(); } }),
          h('p', { class: 'meta hint' }, '회차마다 총 3회까지. 10분 동안 응답이 없으면 자동으로 멈춰요.')),
        groupSection,
        thick(),
        secTitle('다음 울림 미리보기'),
        h('ul', { class: 'preview-list' }, nexts.length ? nexts.map((t) => h('li', null, h('span', null, St.dayWord(t)), h('b', null, St.fmt(t.getHours(), t.getMinutes())))) : h('li', null, '요일을 하나 이상 고르거나 ‘한 번’을 선택하세요')),
        h('p', { class: 'meta' }, dot('ok', devicesLine(S))),
        g && d.pendingSync ? note('서버에 보낸 변경이 아직 모든 기기에 적용되지 않았어요(동기화 대기).', 'warn', 'sync') : null,
        h('div', { class: 'float-space' })),
      h('div', { class: 'sticky-foot' },
        h('div', { class: 'foot-info' }, h('span', { class: 'foot-label' }, '다음 울림'),
          h('b', { class: 'foot-value' }, first ? `${St.dayWord(first)} ${St.fmt(first.getHours(), first.getMinutes())}` : '없음'),
          h('span', { class: 'foot-sub' }, first ? St.rel(first) : '')),
        h('button', { type: 'button', class: 'btn btn-accent btn-cta', onclick: () => A.saveEdit() }, '저장')),
    ];
  }

  /* ───────── 기록 ───────── */
  const KIND = {
    dismiss: { label: '해제', ic: 'check', tone: 'ok' },
    snooze: { label: '스누즈', ic: 'zzz', tone: 'accent' },
    timeout: { label: '자동 종료(미응답)', ic: 'clock', tone: 'warn' },
    unknown: { label: '결과 미확인', ic: 'info', tone: 'muted' },
    groupCmd: { label: '그룹 명령 적용', ic: 'users', tone: 'info' },
    test: { label: '시험 울림', ic: 'play', tone: 'muted' },
  };

  function history(S, ui) {
    const A = app();
    const filters = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '미응답'], ['groupCmd', '그룹 명령'], ['test', '시험']];
    const items = S.history.filter((x) => ui.histFilter === 'all' || x.kind === ui.histFilter || (ui.histFilter === 'timeout' && x.kind === 'unknown')).sort((a, b) => b.at - a.at);
    const out = [bigTitle('기록', circleBtn('search', '기록 검색(시안에서는 장식)', () => A.toast('검색은 제안 기능이에요(PRD 범위 밖)')))];
    out.push(h('div', { class: 'filter-chips', role: 'radiogroup', 'aria-label': '기록 필터' }, filters.map(([v, l]) => {
      const on = ui.histFilter === v;
      return h('button', { type: 'button', role: 'radio', 'aria-checked': on ? 'true' : 'false', class: 'fchip', 'data-key': 'hf:' + v, onclick: () => A.setHistFilter(v) }, l);
    })));
    if (!items.length) {
      out.push(emptyState({
        tiles: ['history', 'check', 'zzz'], title: S.history.length ? '이 조건의 기록이 없어요' : '아직 기록이 없어요',
        body: '알람이 울리고 해제·스누즈·자동 종료되면 날짜별로 여기에 남아요. 시험 울림도 ‘들렸어요’를 확인해야 기록돼요.',
        actions: [S.history.length ? h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.setHistFilter('all') }, '전체 보기') : h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.startTest() }, '1분 시험 울림')],
      }));
      return out;
    }
    let lastDay = '';
    const list = h('div', { class: 'hist' });
    items.forEach((x) => {
      const d = new Date(x.at);
      const dw = St.dayWord(d);
      if (dw !== lastDay) { list.appendChild(h('h2', { class: 'hist-day' }, dw)); lastDay = dw; }
      const k = KIND[x.kind] || KIND.unknown;
      const scope = x.kind === 'groupCmd' ? '본인 응답 아님' : x.scope === 'group' ? '그룹 전체(동의한 멤버)' : x.scope === 'device' ? '이 기기만' : x.kind === 'test' ? (x.heard ? '들렸어요' : '안 들렸어요') : '내 기기만';
      list.appendChild(h('div', { class: 'hist-row', 'data-flip': 'h-' + x.id, 'data-flip-enter': '1', 'data-flip-scale': 'none' },
        h('span', { class: 'hist-thumb' }, img(x.photo), h('span', { class: 'hist-badge tone-' + k.tone }, icon(k.ic, 14))),
        h('div', { class: 'hist-txt' },
          h('div', { class: 'hist-top' }, h('span', { class: 'hist-name' }, x.name), h('span', { class: 'hist-time' }, hhmm(x.at))),
          h('p', { class: 'hist-line' }, `${k.label} · ${scope}`),
          dot(k.tone, `${x.src} · ${x.occ} 회차`))));
    });
    out.push(list);
    out.push(note('해제는 기상 증명이 아니에요. ‘그룹 명령 적용’은 다른 멤버가 보낸 해제가 내 기기에 적용된 기록이에요.'));
    return out;
  }

  /* ───────── 프로필·준비 상태 ───────── */
  const READY = [
    ['exact', '정확한 알람', '정해진 시각에 정확히 울리도록 허용'],
    ['notif', '알림', '울림 알림과 그룹 변경 알림'],
    ['fsi', '전체 화면 알림', '잠금 화면 위에 울림 화면 띄우기'],
    ['battery', '배터리 최적화 제외', '제조사 절전이 예약을 지우지 않게'],
    ['dnd', '방해 금지 예외', '방해 금지 중에도 알람 소리'],
  ];
  function profile(S) {
    const A = app();
    const out = [h('div', { class: 'top-bar' }, circleBtn('back', '뒤로', () => A.back())), bigTitle('프로필')];
    out.push(h('div', { class: 'profile-card' },
      h('span', { class: 'profile-av' }, S.loggedIn ? avatar(S.me, 88) : h('span', { class: 'avatar avatar-anon', style: { width: '88px', height: '88px' } }, icon('user', 40)),
        S.loggedIn ? h('span', { class: 'profile-badge', 'aria-hidden': 'true' }, icon('shield', 16)) : null),
      h('p', { class: 'profile-name' }, S.loggedIn ? S.me.name : '로그인 없이 사용 중'),
      h('p', { class: 'meta' }, S.loggedIn ? 'Google 로그인 · 만 16세 이상 확인' : '알람은 이 기기에만 저장돼요'),
      !S.loggedIn ? h('button', { type: 'button', class: 'btn btn-dark btn-s', onclick: (e) => A.openSheet('age', {}, e.currentTarget) }, '계정·그룹으로 시작 (만 16세 이상)') : null));
    out.push(secTitle('울림 준비 상태'));
    out.push(h('ul', { class: 'ready-list' }, READY.map(([k, t, desc]) => {
      const ok = S.ready[k];
      return h('li', null, h('button', { type: 'button', class: 'ready-row', onclick: (e) => A.openSheet('ready', { key: k }, e.currentTarget) },
        h('span', { class: 'ready-row-txt' }, h('b', null, t), h('span', { class: 'meta' }, desc), dot(ok ? 'ok' : 'danger', ok ? '완료' : '필요')),
        icon('chevR', 20)));
    })));
    out.push(h('button', { type: 'button', class: 'btn btn-outline btn-block', onclick: () => A.startTest() }, icon('play', 18), '1분 시험 울림'));
    out.push(h('p', { class: 'meta center' }, '예약이 됐다고 울림이 보장되진 않아요. 들렸는지 직접 확인해야 기록돼요.'));
    if (S.loggedIn) {
      out.push(thick());
      out.push(secTitle('알람 받을 기기', h('span', { class: 'sec-aside' }, `${S.devices.filter((d) => d.on && !d.web).length}/5대`)));
      out.push(h('ul', { class: 'device-list' }, S.devices.map((d) => h('li', { class: 'device-row' },
        h('span', { class: 'device-ic' }, icon(d.kind === 'web' ? 'globe' : d.kind, 22)),
        h('div', { class: 'set-txt' }, h('p', { class: 'set-title' }, d.name), h('p', { class: 'meta' }, d.web ? '조회·관리 전용 · 알람 기기 아님' : `${d.on ? '수신 켜짐' : '수신 꺼짐'} · ${d.rev} · 접속 ${d.seen}`)),
        d.web ? null : sw({ checked: d.on, label: d.name + ' 알람 수신', key: 'dev-' + d.id, onChange: (v) => A.setDevice(d.id, v) })))));
      out.push(thick());
      out.push(h('button', { type: 'button', class: 'list-link', onclick: () => A.exportJson() }, icon('download', 22), h('span', null, '내 데이터 내보내기 (JSON)'), icon('chevR', 20)));
      out.push(h('button', { type: 'button', class: 'list-link', onclick: () => A.logout() }, icon('logout', 22), h('span', null, '로그아웃'), icon('chevR', 20)));
    }
    out.push(h('div', { class: 'float-space' }));
    return out;
  }

  /* ───────── 초대 미리보기 ───────── */
  function invite(S, ui) {
    const A = app();
    const inv = A.findInvite(ui.route.id);
    return [
      h('div', { class: 'detail-hero', 'data-hero-target': 'inv-' + inv.id }, img(inv.photo),
        h('div', { class: 'hero-btns' }, circleBtn('back', '뒤로', () => A.back(), 'on-photo')),
        h('span', { class: 'photo-count' }, '초대 미리보기')),
      h('div', { class: 'detail-body' + (ui.enter ? ' enter' : '') },
        h('h1', { class: 'detail-title', tabindex: '-1', 'data-focus-title': '1' }, inv.group),
        h('p', { class: 'detail-sub' }, `${inv.inviter}님의 초대 · ${inv.expires}`),
        h('div', { class: 'stats' },
          h('div', { class: 'stat' }, h('b', null, String(inv.members)), h('span', null, '멤버')),
          h('div', { class: 'stat' }, h('b', null, String(inv.alarms.length)), h('span', null, '그룹 알람')),
          h('div', { class: 'stat' }, h('b', null, '서울'), h('span', null, '그룹 시간대'))),
        h('div', { class: 'host-row' }, avatar({ name: inv.inviter, color: inv.inviterColor }, 48),
          h('div', null, h('p', { class: 'set-title' }, `${inv.inviter}님이 초대했어요`), h('p', { class: 'meta' }, 'Owner · 그룹 일정 관리'))),
        thick(),
        secTitle('가입하면 공유되는 것'),
        h('ul', { class: 'offer-list' },
          offer('user', '표시 이름', '가입할 때 직접 정해요. 이메일은 보이지 않아요.'),
          offer('bell', '알람별 참여 여부', '가입 직후 모든 알람은 꺼져 있어요.'),
          offer('eyeOff', '해제·스누즈 응답', '그룹별 공개 설정, 기본 꺼짐.'),
          offer('hand', '다른 멤버의 원격 해제·스누즈', '알람마다 따로 동의하기 전에는 적용되지 않아요.')),
        thick(),
        secTitle('이 그룹의 알람'),
        h('ul', { class: 'preview-list' }, inv.alarms.map((a) => h('li', null, h('span', null, `${a.name} · ${St.daysLabel(a.days)}`), h('b', null, St.fmt(a.h, a.m))))),
        note('초대 링크를 연 것만으로는 가입되거나 알람이 켜지지 않아요.'),
        h('div', { class: 'float-space' })),
      h('div', { class: 'sticky-foot' },
        h('div', { class: 'foot-info' }, h('b', { class: 'foot-value' }, '가입해도 알람은 꺼짐'), h('span', { class: 'foot-sub' }, '원하는 알람만 직접 켜요')),
        h('button', { type: 'button', class: 'btn btn-accent btn-cta', onclick: (e) => A.acceptInvite(inv.id, e.currentTarget) }, '가입하기')),
    ];
  }
  function offer(ic, t, d) { return h('li', { class: 'offer' }, icon(ic, 24), h('div', null, h('p', { class: 'set-title' }, t), h('p', { class: 'meta' }, d))); }

  /* ───────── 참여 단계 플로우 ───────── */
  function join(S, ui) {
    const A = app();
    const j = ui.join;
    const inv = A.findInvite(j.inviteId);
    const steps = 3;
    let body;
    if (j.step === 0) {
      const input = h('input', { id: 'joinName', class: 'input input-l', type: 'text', maxlength: '16', value: j.name, autocomplete: 'off', 'data-key': 'joinName' });
      input.addEventListener('input', () => { j.name = input.value; const nb = document.getElementById('joinNext'); if (nb) nb.disabled = !input.value.trim(); });
      body = [h('h1', { class: 'step-title', tabindex: '-1', 'data-focus-title': '1' }, '그룹에서 보일 이름을 정해요'),
        h('p', { class: 'step-sub' }, `‘${inv.group}’ 멤버 ${inv.members}명에게 이 이름이 보여요.`),
        h('label', { class: 'field-label', for: 'joinName' }, '표시 이름'), input,
        note('이메일·Google 프로필 사진은 그룹에 공유하지 않아요.')];
    } else if (j.step === 1) {
      body = [h('h1', { class: 'step-title', tabindex: '-1', 'data-focus-title': '1' }, '참여할 알람만 켜세요'),
        h('p', { class: 'step-sub' }, '모두 꺼진 상태로 시작해요. 나중에 그룹 화면에서 언제든 바꿀 수 있어요.'),
        h('div', { class: 'option-list' }, inv.alarms.map((a) => h('div', { class: 'option-card' + (j.picks[a.id] ? ' is-on' : '') },
          h('div', { class: 'option-txt' }, h('p', { class: 'option-time' }, St.fmt(a.h, a.m)), h('p', { class: 'set-title' }, a.name), h('p', { class: 'meta' }, St.daysLabel(a.days))),
          sw({ checked: !!j.picks[a.id], label: `${a.name} 참여`, key: 'pick-' + a.id, onChange: (v, el) => { j.picks[a.id] = v; el.closest('.option-card').classList.toggle('is-on', v); } }))))];
    } else {
      const opt = (v, t, d) => h('button', {
        type: 'button', role: 'radio', class: 'option-card option-radio' + (j.share === v ? ' is-on' : ''), 'aria-checked': j.share === v ? 'true' : 'false', 'data-key': 'jshare' + v,
        onclick: () => { j.share = v; A.rerender(); },
      }, h('div', { class: 'option-txt' }, h('p', { class: 'set-title' }, t), h('p', { class: 'meta' }, d)), h('span', { class: 'radio-dot', 'aria-hidden': 'true' }));
      body = [h('h1', { class: 'step-title', tabindex: '-1', 'data-focus-title': '1' }, '응답을 공개할까요?'),
        h('p', { class: 'step-sub' }, '내가 해제·스누즈한 사실을 이 그룹 멤버에게 보여줄지 정해요. 원격 해제·스누즈 동의와는 별개예요.'),
        h('div', { class: 'option-list', role: 'radiogroup', 'aria-label': '응답 공개' },
          opt(false, '공개 안 함 (기본)', '그룹에는 ‘현황 비공개’로 보여요.'),
          opt(true, '내 해제·스누즈 공개', '본인 행동과 그룹 명령 적용을 구분해 보여줘요. 끄면 지난 현황도 숨겨요.'))];
    }
    const segs = [];
    for (let i = 0; i < steps; i++) {
      segs.push(h('span', { class: 'prog-seg' }, h('span', { class: 'prog-fill', 'data-prog': String(i), style: { width: i < j.step ? '100%' : i === j.step ? '50%' : '0%' } })));
    }
    return [
      h('div', { class: 'step-top' },
        h('button', { type: 'button', class: 'pill-outline', onclick: () => A.cancelJoin() }, '나가기'),
        h('button', { type: 'button', class: 'pill-outline', onclick: () => A.toast('가입해도 알람은 꺼진 채로 시작해요. 동의는 알람마다 따로예요.') }, '도움말')),
      h('div', { class: 'step-body' }, body),
      h('div', { class: 'step-foot' },
        h('div', { class: 'prog', role: 'progressbar', 'aria-label': '가입 단계', 'aria-valuemin': '1', 'aria-valuemax': String(steps), 'aria-valuenow': String(j.step + 1), 'aria-valuetext': `${steps}단계 중 ${j.step + 1}단계` }, segs),
        h('div', { class: 'step-actions' },
          j.step > 0 ? h('button', { type: 'button', class: 'link-btn', onclick: () => A.joinStep(-1) }, '뒤로') : h('span'),
          j.step < steps - 1 ? h('button', { type: 'button', id: 'joinNext', class: 'btn btn-dark', disabled: j.step === 0 && !j.name.trim(), onclick: () => A.joinStep(1) }, '다음')
            : h('button', { type: 'button', class: 'btn btn-accent', onclick: () => A.finishJoin() }, '가입 완료'))),
    ];
  }

  /* ───────── 새 알람 검색 시트(검색 바 → 풀스크린) ───────── */
  function createSheet(S, ui) {
    const A = app();
    const d = ui.draft;
    const rr = () => A.rerender();
    const who = d.who === 'me' ? '나만 (개인)' : (groupOf(S, d.who) || {}).name;
    const card = (key, label, value, content) => {
      const open = d.open === key;
      if (!open) {
        return h('button', { type: 'button', class: 'sc-card sc-collapsed', style: ui.cardVT ? { viewTransitionName: 'sc-' + key } : null, 'data-key': 'sc-' + key, onclick: () => A.openCard(key) },
          h('span', { class: 'sc-k' }, label), h('span', { class: 'sc-v' }, value));
      }
      return h('section', { class: 'sc-card sc-open', style: ui.cardVT ? { viewTransitionName: 'sc-' + key } : null, 'aria-labelledby': 'sc-h-' + key }, content);
    };
    const whoOpts = [h('button', {
      type: 'button', role: 'radio', 'aria-checked': d.who === 'me' ? 'true' : 'false', class: 'option-card option-radio' + (d.who === 'me' ? ' is-on' : ''), 'data-key': 'who-me',
      onclick: () => { d.who = 'me'; rr(); },
    }, h('div', { class: 'option-txt' }, h('p', { class: 'set-title' }, '나만 · 개인 알람'), h('p', { class: 'meta' }, S.loggedIn ? '내 기기들에서만 울려요. 그룹에 보이지 않아요.' : '이 기기에서만 울려요. 로그인 없이 쓸 수 있어요.')), icon('user', 26))];
    if (S.loggedIn) {
      S.groups.forEach((g) => {
        const ok = canEditGroup(g);
        whoOpts.push(h('button', {
          type: 'button', role: 'radio', 'aria-checked': d.who === g.id ? 'true' : 'false', disabled: !ok, class: 'option-card option-radio' + (d.who === g.id ? ' is-on' : ''), 'data-key': 'who-' + g.id,
          onclick: () => { d.who = g.id; rr(); },
        }, h('div', { class: 'option-txt' }, h('p', { class: 'set-title' }, `${g.name} · 그룹 알람`), h('p', { class: 'meta' }, ok ? '멤버마다 직접 참여해야 울려요. 내 참여도 꺼진 채 시작해요.' : 'Owner·Admin만 그룹 알람을 만들 수 있어요.')), icon('users', 26)));
      });
    } else {
      whoOpts.push(h('button', { type: 'button', class: 'option-card', onclick: (e) => A.openSheet('age', {}, e.currentTarget) },
        h('div', { class: 'option-txt' }, h('p', { class: 'set-title' }, '그룹과 함께'), h('p', { class: 'meta' }, '만 16세 이상 계정이 필요해요 · 로그인하기')), icon('lock', 26)));
    }
    const order = ['when', 'repeat', 'who'];
    const isLast = d.open === 'who';
    return h('div', { class: 'create', role: 'dialog', 'aria-modal': 'true', 'aria-label': '새 알람 만들기', id: 'createSheet' },
      h('div', { class: 'create-top' }, h('span', { class: 'create-title' }, '새 알람'), circleBtn('close', '닫기', () => A.closeCreate())),
      h('div', { class: 'create-cards' },
        card('when', '언제', St.fmt(d.h, d.m), [h('h2', { class: 'sc-h', id: 'sc-h-when' }, '언제 울릴까요?'), timeBlock(d, false, rr)]),
        card('repeat', '반복', St.daysLabel(d.days) + (d.name ? ' · ' + d.name : ''), [h('h2', { class: 'sc-h', id: 'sc-h-repeat' }, '어떤 요일에요?'), daysBlock(d, false, rr), nameField(d, false, 'draftName')]),
        card('who', '누구와', who, [h('h2', { class: 'sc-h', id: 'sc-h-who' }, '누구와 함께해요?'), h('div', { class: 'option-list', role: 'radiogroup', 'aria-label': '알람 종류' }, whoOpts)])),
      h('div', { class: 'create-foot' },
        h('button', { type: 'button', class: 'link-btn', onclick: () => A.resetDraft() }, '초기화'),
        isLast ? h('button', { type: 'button', class: 'btn btn-accent', onclick: () => A.saveCreate() }, icon('check', 20), '저장')
          : h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.openCard(order[order.indexOf(d.open) + 1]) }, '다음')));
  }

  /* ───────── 바텀 시트들 ───────── */
  function sheet(S, ui) {
    const A = app();
    const sh = ui.sheet;
    const close = h('button', { type: 'button', class: 'circle-btn sheet-x', 'aria-label': '닫기', onclick: () => A.closeSheet() }, icon('close', 20));
    const wrap = (title, body, foot, opts = {}) => h('div', { class: 'sheet' + (opts.tall ? ' sheet-tall' : ''), role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'sheetTitle' },
      h('div', { class: 'sheet-head' + (opts.bigTitle ? ' sheet-head-big' : '') }, close, h('h2', { id: 'sheetTitle', class: opts.bigTitle ? 'sheet-title-big' : 'sheet-title' }, title)),
      h('div', { class: 'sheet-body' }, body), foot ? h('div', { class: 'sheet-foot' }, foot) : null);

    switch (sh.kind) {
      case 'consent': {
        const a = S.alarms.find((x) => x.id === sh.data.alarmId) || ui.edit;
        const isD = sh.data.type === 'dismiss';
        const ok = !!sh.data.agree;
        const cb = h('input', { type: 'checkbox', id: 'agree', class: 'check', 'data-key': 'agree' });
        cb.checked = ok;
        cb.addEventListener('change', () => { sh.data.agree = cb.checked; const b = document.getElementById('consentOk'); if (b) b.disabled = !cb.checked; });
        return wrap(isD ? '다른 멤버의 원격 해제를 허용할까요?' : '다른 멤버의 원격 스누즈를 허용할까요?', [
          h('div', { class: 'sum-row' }, h('span', { class: 'sum-thumb' }, img(a.photo)), h('div', null, h('p', { class: 'set-title' }, a.name), h('p', { class: 'meta' }, `${St.fmt(a.h, a.m)} · ${St.daysLabel(a.days)} · ${(groupOf(S, a.groupId) || {}).name || ''}`))),
          thick(),
          h('h3', { class: 'sec-title' }, '이렇게 돼요'),
          h('ul', { class: 'offer-list' },
            isD ? offer('users', '동의한 멤버가 ‘그룹 전체’로 해제하면', '내 기기의 이 알람도 멈춰요. 이 알람의 지금 회차에만 적용돼요.')
              : offer('users', '동의한 멤버가 ‘그룹 전체’로 스누즈하면', '지금 울리는 중일 때만 내 알람도 스누즈돼요. 이미 스누즈 중이면 바뀌지 않아요.'),
            offer('alert', '늦잠 위험', isD ? '내가 깨지 않았는데 꺼질 수 있어요. 해제는 기상 증명이 아니에요.' : '원격 스누즈는 최대 2회, 내가 직접 쓸 1회는 남겨요. 같은 사람은 60초 간격.'),
            offer('shield', '언제든 철회', '끄면 이 기기에서 바로 차단돼요. 다시 켜도 예전 명령은 되살아나지 않아요.')),
          h('label', { class: 'check-row', for: 'agree' }, cb, h('span', null, '위험을 이해했어요'))],
        [h('button', { type: 'button', class: 'link-btn', onclick: () => A.closeSheet() }, '취소'),
          h('button', { type: 'button', id: 'consentOk', class: 'btn btn-dark', disabled: !ok, onclick: () => A.confirmConsent() }, '허용하기')], { tall: true, bigTitle: true });
      }
      case 'members': {
        const g = groupOf(S, sh.data.groupId);
        if (sh.data.mode === 'invite') {
          return wrap(`‘${g.name}’에 초대`, [
            h('div', { class: 'link-box' }, icon('link', 22), h('span', { class: 'link-txt' }, 'letsalarm.app/i/••••••'), h('span', { class: 'badge badge-muted' }, '7일 후 만료')),
            h('ul', { class: 'offer-list' },
              offer('user', '받는 사람은 먼저 미리보기를 봐요', '그룹 이름·초대한 사람·멤버 수·공유되는 정보'),
              offer('bell', '가입해도 알람은 꺼짐', '알람마다 직접 참여를 켜야 울려요'),
              offer('shield', '만 16세 이상 계정만 가입', '초대 링크만으로는 가입되지 않아요'))],
          [h('button', { type: 'button', class: 'btn btn-outline', onclick: () => A.toast('초대 링크를 복사했어요(시안)') }, icon('copy', 18), '링크 복사'),
            h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.toast('공유 시트를 열어요(시안)') }, icon('share', 18), '공유')]);
        }
        const all = [Object.assign({}, S.me, { role: g.role, me: true })].concat(g.members);
        return wrap(g.name, [h('ul', { class: 'member-list' }, all.map((m) => h('li', { class: 'member-row' }, avatar(m, 48),
          h('div', null, h('p', { class: 'set-title' }, m.me ? `${m.name} (나)` : m.name), h('p', { class: 'meta' }, ROLE[m.role]))))),
          h('p', { class: 'meta' }, `멤버 ${all.length}/20명`)],
        [h('button', { type: 'button', class: 'btn btn-dark btn-block', onclick: () => { sh.data.mode = 'invite'; A.rerender(); } }, '초대하기')]);
      }
      case 'share': {
        const g = groupOf(S, sh.data.groupId);
        return wrap('내 응답을 공개할까요?', [
          h('p', { class: 'body' }, `‘${g.name}’ 멤버가 내 해제·스누즈 시각을 볼 수 있어요.`),
          h('ul', { class: 'offer-list' },
            offer('check', '본인 행동과 그룹 명령 적용을 구분해 보여줘요', '다른 멤버가 보낸 해제는 내 응답으로 표시하지 않아요.'),
            offer('eyeOff', '끄면 지난 현황도 숨겨요', '내 기록과 기기 동기화는 그대로예요.'),
            offer('info', '원격 해제·스누즈 동의와는 별개예요', '공개해도 다른 멤버가 내 알람을 끌 수는 없어요.'))],
        [h('button', { type: 'button', class: 'link-btn', onclick: () => A.closeSheet() }, '취소'),
          h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.confirmShare() }, '공개하기')]);
      }
      case 'age':
        return wrap('만 16세 이상인가요?', [
          h('p', { class: 'body' }, '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 받지 않아요.'),
          note('아니어도 괜찮아요. 로그인 없이 이 기기 알람은 계속 쓸 수 있어요.')],
        [h('button', { type: 'button', class: 'link-btn', onclick: () => { A.closeSheet(); A.toast('로그인 없이 이 기기 알람을 계속 쓸 수 있어요'); } }, '아니요'),
          h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.openSheet('google', sh.data, null, true) }, '네, 16세 이상이에요')]);
      case 'google':
        return wrap('계정 선택', [
          h('p', { class: 'body' }, 'Google 계정으로 계속해요(시안 모사 — 실제는 Credential Manager의 공식 버튼).'),
          h('button', { type: 'button', class: 'acct-row', onclick: () => A.login() }, h('span', { class: 'avatar', style: { width: '44px', height: '44px', background: '#F6D7C3', fontSize: '18px' } }, '하'),
            h('span', null, h('b', null, '하늘'), h('span', { class: 'meta' }, '예시 계정')), icon('chevR', 20)),
          S.alarms.length ? note(`이 기기의 알람 ${S.alarms.length}개는 로그인 후 내 계정으로 옮길지 고를 수 있어요. 옮기지 않으면 이 기기에만 남아요.`) : null], null);
      case 'heard':
        return wrap('실제로 들렸나요?', [h('p', { class: 'body' }, '예약이 됐다고 울림이 보장되진 않아요. 직접 들었는지 확인해야 시험 성공으로 기록해요.')],
          [h('button', { type: 'button', class: 'btn btn-outline', onclick: () => A.heard(false) }, '아니요, 못 들었어요'),
            h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.heard(true) }, '네, 들렸어요')]);
      case 'delete': {
        const a = S.alarms.find((x) => x.id === sh.data.alarmId);
        return wrap('알람을 삭제할까요?', [
          h('div', { class: 'sum-row' }, h('span', { class: 'sum-thumb' }, img(a.photo)), h('div', null, h('p', { class: 'set-title' }, a.name), h('p', { class: 'meta' }, `${St.fmt(a.h, a.m)} · ${St.daysLabel(a.days)}`))),
          thick(),
          h('p', { class: 'body' }, a.kind === 'group' ? '그룹의 모든 멤버에게서 앞으로의 회차가 사라져요. 이미 울리는 중인 회차는 각자 끝내요.' : '앞으로의 울림이 모두 취소돼요. 지난 기록은 남아요.')],
        [h('button', { type: 'button', class: 'btn btn-danger btn-block', onclick: () => A.deleteAlarm(a.id) }, '삭제')], { bigTitle: true });
      }
      case 'leave': {
        const g = groupOf(S, sh.data.groupId);
        return wrap(`‘${g.name}’에서 나갈까요?`, [h('p', { class: 'body' }, '이 그룹 알람의 내 예약이 모든 내 기기에서 취소돼요. 그룹 일정은 다른 멤버에게 그대로 남아요.')],
          [h('button', { type: 'button', class: 'link-btn', onclick: () => A.closeSheet() }, '취소'),
            h('button', { type: 'button', class: 'btn btn-danger', onclick: () => { A.closeSheet(); A.toast('나가기는 이 시안에서 실행하지 않아요'); } }, '나가기')]);
      }
      case 'ready': {
        const [k, t, desc] = READY.find((r) => r[0] === sh.data.key);
        const ok = S.ready[k];
        return wrap(t, [
          h('p', { class: 'body' }, desc + '.'),
          dot(ok ? 'ok' : 'danger', ok ? '허용됨' : '허용 필요'),
          note(k === 'battery' ? '일부 제조사는 절전 모드에서 예약을 지워요. 설정을 바꿔도 1분 시험 울림으로 다시 확인하세요.' : '거부해도 알람 편집은 할 수 있어요. 다만 울림이 늦거나 안 보일 수 있어요.')],
        [ok ? h('button', { type: 'button', class: 'btn btn-outline btn-block', onclick: () => A.closeSheet() }, '확인')
          : h('button', { type: 'button', class: 'btn btn-dark btn-block', onclick: () => A.fixReady(k) }, '설정 열기 (모사)')]);
      }
      default:
        return wrap('', [], null);
    }
  }

  /* ───────── 울림 ───────── */
  function ring(S, ui) {
    const A = app();
    const r = ui.ring;
    const a = r.test ? { id: 'test', name: '시험 울림', h: new Date().getHours(), m: new Date().getMinutes(), photo: 'lake', kind: 'personal', snoozeMin: 5 } : S.alarms.find((x) => x.id === r.alarmId);
    const g = a.kind === 'group' ? groupOf(S, a.groupId) : null;
    const used = (S.snooze[a.id] || {}).used || 0;
    const left = 3 - used;
    const dScope = g && a.dismissScope === 'group' ? '그룹 전체 · 동의한 멤버만' : '내 기기만';
    const sScope = g && a.snoozeScope === 'group' ? '그룹 전체 · 지금 울리는 멤버만' : '내 기기만';
    const lock = S.lockScreen && !r.test;
    const now = new Date();
    return h('div', { class: 'ring', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ringTime', 'aria-describedby': 'ringName', id: 'ringRoot' },
      h('div', { class: 'ring-bg' }, img(a.photo)),
      h('div', { class: 'ring-shade' }),
      h('div', { class: 'ring-content' },
        h('div', { class: 'ring-top' },
          h('span', { class: 'ring-chip' }, icon(lock ? 'lock' : 'bell', 16), lock ? '알람' : r.test ? '시험 울림 · 이 기기' : g ? `그룹 · ${g.name}` : '개인 알람'),
          h('span', { class: 'ring-chip ring-chip-ghost', id: 'ringCountdown' }, '10:00 후 자동 종료')),
        h('div', { class: 'ring-main' },
          h('p', { class: 'ring-now' }, `지금 ${St.fmt(now.getHours(), now.getMinutes())}`),
          h('h2', { class: 'ring-time', id: 'ringTime' }, St.fmt(a.h, a.m)),
          h('p', { class: 'ring-name', id: 'ringName' }, lock ? '잠금을 풀면 자세한 내용이 보여요' : a.name)),
        S.offline && !r.test ? h('p', { class: 'ring-note' }, icon('wifiOff', 18), '오프라인 · 이 기기 해제·스누즈는 바로 돼요. 그룹 전달은 연결된 뒤 시도해요.') : null,
        !S.offline && g && (a.dismissScope === 'group' || a.snoozeScope === 'group') ? h('p', { class: 'ring-note' }, icon('info', 18), '그룹 범위는 동의한 멤버에게만 가요. 적용 여부는 각 기기에서 확인돼요.') : null,
        h('div', { class: 'ring-actions' },
          h('button', { type: 'button', class: 'ring-dismiss', id: 'ringDismiss', onclick: (e) => A.dismiss('scope', e.currentTarget) },
            h('span', { class: 'rd-label' }, '해제'), h('span', { class: 'rd-sub' }, '범위: ' + (r.test ? '이 기기' : dScope))),
          r.test ? null : h('button', { type: 'button', class: 'ring-snooze', disabled: left <= 0, onclick: () => A.snooze() },
            h('span', { class: 'rs-label' }, left > 0 ? `${a.snoozeMin}분 스누즈` : '스누즈를 모두 썼어요'),
            h('span', { class: 'rs-sub' }, left > 0 ? `남은 ${left}회 · 범위: ${sScope}` : '해제만 할 수 있어요'),
            h('span', { class: 'snz-dots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('span', { class: 'snz-dot' + (i < left ? ' on' : '') })))),
          r.test ? null : h('button', { type: 'button', class: 'ring-escape', onclick: (e) => A.dismiss('device', e.currentTarget) }, '이 기기만 해제'),
          h('p', { class: 'ring-foot' }, '해제는 기상 증명이 아니에요'))));
  }

  window.Screens = { today, together, group, edit, history, profile, invite, join, createSheet, sheet, ring, KIND };
})();
