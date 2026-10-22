/* screens2.js — 앱 화면 2: 함께 · 그룹 상세 · 초대 · 초대 미리보기/가입 · 홈 위젯 미리보기(제안) · 나/설정 · 첫 시작 */
'use strict';
(function () {
  const { h, icon, avatar } = LA;
  const C = LA.c, U = LA.ui, SC = LA.screens;
  const store = () => LA.store;
  const st = () => LA.store.state;

  /* ── 함께 ── */
  SC.together = function together() {
    const gs = st().groups;
    const people = new Set(); gs.forEach((g) => g.members.forEach((m) => m !== st().meId && people.add(m)));
    const root = h('div', { class: 'scr scr-together' },
      SC.topBar(h('span', { class: 'pill pill--top pill--static' }, icon('together', 18), h('span', null, '함께')),
        C.circle('plus', '그룹 만들기', () => LA.app.toast('그룹 만들기는 이 시안 범위 밖이에요'), { disabled: !st().signedIn })),
      h('h1', { class: 'big-title', tabindex: '-1', 'data-focus': '' }, '함께 깨는 사람들'));
    if (!st().signedIn) {
      root.append(h('div', { class: 'empty empty--together' },
        h('div', { class: 'ghost-faces', 'aria-hidden': 'true' }, ['peach', 'lilac', 'mint', 'rose', 'sky'].map((t, i) => h('span', { class: 'ghost-face tone-' + t, style: { '--i': i } }))),
        h('p', { class: 'empty-title' }, '그룹은 계정이 필요해요'),
        h('p', { class: 'empty-sub' }, '만 16세 이상 자기 확인 후 Google로 로그인해요. 생년월일은 묻지 않아요.'),
        C.btn('계정 연결하기', () => LA.app.startAccount(), { kind: 'primary' }),
        h('button', { type: 'button', class: 'linkbtn', onclick: () => LA.app.go('join', { id: 'inv-run' }) }, '초대 링크가 있어요')));
      return { node: root, tab: 'together' };
    }
    root.append(h('p', { class: 'big-sub' }, '그룹 ' + gs.length + '개 · 멤버 ' + people.size + '명'));
    st().invites.forEach((inv) => {
      const from = store().person(inv.from);
      root.append(h('button', { type: 'button', class: 'invite-card', onclick: () => LA.app.go('join', { id: inv.id }) },
        h('span', { class: 'invite-av' }, avatar(from, { size: 56, decorative: true })),
        h('span', { class: 'invite-text' }, h('strong', null, from.name + '님이 ‘' + inv.group.name + '’에 초대했어요'), h('span', null, '멤버 ' + inv.group.members.length + '명 · 알람 ' + inv.alarms.length + '개 · 가입해도 알람은 꺼진 채로')),
        h('span', { class: 'invite-go' }, '보기', icon('right', 16))));
    });
    root.append(h('ul', { class: 'gcards', role: 'list' }, gs.map((g) => {
      const alarms = st().alarms.filter((a) => a.groupId === g.id);
      const joined = alarms.filter((a) => a.joined);
      const next = joined.map((a) => ({ a, n: LA.nextOcc(a, new Date()) })).filter((x) => x.n).sort((x, y) => x.n - y.n)[0];
      const lastA = alarms.find((a) => st().occ[a.id]);
      const sum = lastA ? store().summary(lastA) : null;
      return h('li', null, h('button', { type: 'button', class: 'gcard', 'data-sky': g.sky, onclick: (e) => LA.app.go('group', { id: g.id }, { share: [{ from: e.currentTarget.querySelector('.gcard-faces'), name: 'g-faces', to: '.device .ghero-faces' }] }) },
        C.art(),
        h('span', { class: 'gcard-faces' }, LA.cluster(store().members(g), { size: 60, max: 5, label: g.name + ' 멤버' })),
        h('span', { class: 'gcard-name' }, g.name),
        h('span', { class: 'gcard-meta' }, '멤버 ' + g.members.length + '명 · ' + (g.role === 'admin' ? '관리자' : g.role === 'owner' ? '소유자' : '멤버') + ' · 내 공개 ' + (g.share ? '켬' : '꺼짐')),
        h('span', { class: 'gcard-rows' },
          h('span', { class: 'gcard-row' }, icon('clock', 16), next ? LA.dayLabel(next.n).replace(/ \(.\)/, '') + ' ' + LA.fmtDate(next.n) + ' · ' + next.a.name : '참여 중인 알람 없음'),
          h('span', { class: 'gcard-row' }, icon('bell', 16), '알람 ' + alarms.length + '개 중 ' + joined.length + '개 참여'),
          sum && sum.occ ? h('span', { class: 'gcard-row gcard-row--resp' }, icon('users', 16), '최근 회차 · 공개 멤버 ' + sum.pubResponded + '명 응답') : null)));
    })));
    return { node: root, tab: 'together' };
  };

  /* ── 그룹 상세 ── */
  SC.group = function group(params) {
    const g = store().group(params.id);
    if (!g) return SC.together();
    const alarms = st().alarms.filter((a) => a.groupId === g.id);
    const members = store().members(g);
    if (!U.gAlarm || !alarms.find((a) => a.id === U.gAlarm)) U.gAlarm = (alarms.find((a) => st().occ[a.id]) || alarms[0] || {}).id;
    const a = store().alarm(U.gAlarm);
    const root = h('div', { class: 'scr scr-group', 'data-sky': g.sky },
      h('div', { class: 'ghero-bg', 'aria-hidden': 'true' }),
      h('header', { class: 'topbar' }, C.circle('back', '뒤로', () => LA.app.back()), h('span', { class: 'topbar-spacer' }),
        C.circle('more', '그룹 메뉴', () => LA.sheets.groupMenu(g))),
      h('div', { class: 'ghero' },
        h('div', { class: 'ghero-faces', role: 'img', 'aria-label': '멤버 ' + members.length + '명: ' + members.map((p) => (p.id === st().meId ? '나' : p.name)).join(', ') },
          members.map((p, i) => h('span', { class: 'ghero-face', style: { '--i': i } }, avatar(p, { size: 76, decorative: true })))),
        h('h1', { class: 'ghero-name', tabindex: '-1', 'data-focus': '' }, g.name),
        h('p', { class: 'ghero-meta' }, '멤버 ' + members.length + '명 · 내 역할 ' + (g.role === 'admin' ? '관리자' : '멤버'))),
      h('div', { class: 'actions-row' },
        act('userPlus', '초대', () => LA.app.go('invite', { id: g.id })),
        act(g.share ? 'eye' : 'eyeOff', g.share ? '공개 켬' : '공개 꺼짐', () => LA.sheets.share(g), g.share ? 'on' : null),
        g.role === 'admin' ? act('plus', '알람 추가', () => LA.app.go('edit', { id: null, groupId: g.id }, { kind: 'up' })) : null,
        act('door', '나가기', () => LA.sheets.leave(g))));
    if (a) {
      const o = st().occ[a.id];
      const sum = store().summary(a);
      const rs = store().responses(a);
      const sec = C.section(o ? '이번 회차 응답' : '다음 회차', [
        alarms.length > 1 ? h('div', { class: 'chips', role: 'radiogroup', 'aria-label': '알람 고르기' }, alarms.map((x) => {
          const b = h('button', { type: 'button', role: 'radio', class: 'chip', 'aria-checked': x.id === a.id ? 'true' : 'false', tabindex: x.id === a.id ? '0' : '-1' }, LA.fmt(x.h, x.m) + ' ' + x.name);
          b.addEventListener('click', () => { U.gAlarm = x.id; LA.app.render('none'); });
          return b;
        })) : null,
        h('p', { class: 'resp-sum', 'aria-live': 'polite' },
          o ? [h('strong', null, '공개 멤버 ' + sum.pubResponded + '명 응답'), sum.privateCount ? h('span', { class: 'sum-lock' }, icon('lock', 13), '비공개 ' + sum.privateCount + '명') : null,
            h('span', { class: 'resp-upd' }, LA.dayLabel(new Date(o.at)).replace(/ \(.\)/, '') + ' ' + LA.fmtDate(new Date(o.at)) + ' 회차 · 업데이트 ' + LA.fmtDate(new Date(o.updated || o.at)))]
            : '울리면 공개를 켠 멤버의 해제·스누즈만 보여요'),
        h('ul', { class: 'resp-list', role: 'list' }, rs.map((r) => {
          const key = a.id + ':' + r.p.id + ':' + r.st + ':' + (o ? o.at : 0);
          const fresh = o && r.st !== 'private' && r.st !== 'none' && LA.motion.isNew(key);
          const stTxt = r.st === 'private' ? '비공개' : (o || r.st === 'ringing' ? LA.STATE_TEXT[r.st] : '');
          return h('li', { class: 'resp' + (r.me ? ' is-me' : '') },
            avatar(r.p, { size: 52, state: o || r.st === 'private' || r.st === 'ringing' ? r.st : null, cls: fresh ? 'is-new' : '' }),
            h('span', { class: 'resp-text' },
              h('span', { class: 'resp-name' }, r.me ? '나 (' + r.p.name + ')' : r.p.name, r.p.id === g.owner ? h('span', { class: 'resp-role' }, '소유자') : null),
              h('span', { class: 'resp-sub' }, r.me ? (g.share ? '그룹에 공개 중' : '다른 멤버에게는 ‘비공개’') : (r.st === 'private' ? '응답 공개 꺼짐' : '응답 공개 켬'))),
            stTxt ? h('span', { class: 'resp-st', 'data-st': r.st }, r.st === 'private' ? icon('lock', 14) : null, stTxt,
              r.at && r.st !== 'private' && (r.st === 'dismiss' || r.st === 'snooze' || r.st === 'group') ? h('span', { class: 'resp-at' }, ' ' + LA.fmtDate(new Date(r.at))) : null) : null);
        })),
        h('p', { class: 'sec-foot' }, icon('info', 14), '해제는 기상 증명이 아니에요 · 순서는 멤버 목록 순서예요')
      ], { cls: 'sec--flat' });
      root.append(sec);
    }
    root.append(C.section('알람', alarms.length ? h('ul', { class: 'alist', role: 'list' }, alarms.map((x) =>
      h('li', { class: 'arow', 'data-sky': x.sky },
        h('button', { type: 'button', class: 'arow-main', 'aria-label': LA.fmt(x.h, x.m) + ' ' + x.name + ' · ' + LA.daysText(x.days) + ' — 편집', onclick: () => LA.app.go('edit', { id: x.id }, { kind: 'up' }) },
          h('span', { class: 'arow-sky', 'aria-hidden': 'true' }, C.art()),
          h('span', { class: 'arow-time' }, LA.fmt(x.h, x.m)),
          h('span', { class: 'arow-text' }, h('span', { class: 'arow-name' }, x.name), h('span', { class: 'arow-days' }, LA.daysText(x.days) + (x.joined ? ' · 참여 중' : ' · 참여 안 함')))),
        C.switch(x.joined, () => { store().toggleActive(x.id); LA.app.toast(store().alarm(x.id).joined ? '참여했어요 · 내 기기에만 예약돼요' : '참여를 껐어요'); LA.app.render('none'); return true; }, { label: '내 참여: ' + x.name })))) : C.note('아직 알람이 없어요'), { cls: 'sec--flat' }));
    root.append(C.section('내 응답 공개', [
      C.rowSwitch('내 해제·스누즈를 그룹에 공개', g.share ? '켜짐 · 공개 멤버에게 상태와 시각이 보여요' : '꺼짐(기본) · 다른 멤버에게는 ‘비공개’', g.share, (v) => {
        if (v) { LA.sheets.share(g); return false; }
        store().setShare(g.id, false); LA.app.toast('공개를 껐어요 · 지난 기록도 그룹에서 숨겨요'); LA.app.render('none'); return true;
      }, { icon: 'eye' })
    ], { cls: 'sec--flat' }));
    return { node: root, tab: null };
  };
  function act(ic, label, onclick, on) {
    return h('button', { type: 'button', class: 'act' + (on ? ' is-on' : ''), onclick }, h('span', { class: 'act-ic', 'aria-hidden': 'true' }, icon(ic, 24)), h('span', { class: 'act-label' }, label));
  }

  /* ── 초대 ── */
  SC.invite = function invite(params) {
    const g = store().group(params.id);
    if (!g) return SC.together();
    const members = store().members(g);
    const root = h('div', { class: 'scr scr-invite', 'data-sky': g.sky },
      h('header', { class: 'topbar' }, C.circle('back', '뒤로', () => LA.app.back()), h('span', { class: 'topbar-spacer' }), h('span', { class: 'topbar-spacer' })),
      h('div', { class: 'inv-hero' },
        h('div', { class: 'inv-faces', 'aria-hidden': 'true' }, LA.cluster(members, { size: 64, max: 4, label: g.name }), h('span', { class: 'inv-plus' }, icon('plus', 28))),
        h('h1', { class: 'big-title', tabindex: '-1', 'data-focus': '' }, g.name + '에 초대'),
        h('p', { class: 'big-sub' }, '멤버 ' + members.length + '/20 · 링크는 7일 뒤 만료')),
      h('div', { class: 'share-row', role: 'group', 'aria-label': '초대 링크 보내기' },
        shareBtn('link', '링크 복사', () => LA.app.copyLink()),
        shareBtn('msg', '메시지', () => LA.app.toast('메시지 앱으로 보내기(모사)')),
        shareBtn('mail', '이메일', () => LA.app.toast('이메일로 보내기(모사)')),
        shareBtn('share', '더 보기', () => LA.app.toast('시스템 공유 시트(모사)'))),
      h('div', { class: 'linkcard' }, h('span', { class: 'linkcard-url' }, icon('link', 18), 'letsalarm.app/i/••••••'), C.btn('복사', () => LA.app.copyLink(), { kind: 'soft', cls: 'btn--s' })),
      C.section('초대받는 사람에게 보이는 것', h('ul', { class: 'facts', role: 'list' },
        fact('users', '그룹 이름 · 멤버 수 ' + members.length + '명 · 초대한 사람 ‘' + store().me().name + '’'),
        fact('bell', '가입해도 알람은 모두 꺼진 채로 시작해요'),
        fact('eyeOff', '응답 공개는 각자 선택 · 기본 꺼짐'),
        fact('lock', '링크만 눌러서는 가입되지 않아요 · 확인 후 가입')), { cls: 'sec--flat' }),
      C.section('보낸 초대 링크', h('div', { class: 'row' }, h('span', { class: 'row-ic', 'aria-hidden': 'true' }, icon('link', 20)),
        h('span', { class: 'row-text' }, h('span', { class: 'row-title' }, '활성 링크 1개'), h('span', { class: 'row-sub' }, '6일 남음 · 지금까지 1명 가입')),
        C.btn('회수', () => LA.app.toast('링크를 회수했어요 · 이미 가입한 멤버는 그대로'), { kind: 'ghost', cls: 'btn--s' })), { cls: 'sec--flat' }));
    return { node: root, tab: null };
  };
  function shareBtn(ic, label, onclick) {
    return h('button', { type: 'button', class: 'share-btn', onclick }, h('span', { class: 'share-ic', 'aria-hidden': 'true' }, icon(ic, 26)), h('span', { class: 'share-label' }, label));
  }
  function fact(ic, text) { return h('li', { class: 'fact' }, h('span', { class: 'fact-ic', 'aria-hidden': 'true' }, icon(ic, 18)), h('span', null, text)); }

  /* ── 초대 미리보기 → 가입 → 참여할 알람 고르기(모두 꺼짐) ── */
  SC.join = function join(params) {
    const inv = st().invites.find((i) => i.id === params.id);
    const joinedG = params.joined ? store().group(params.joined) : null;
    if (joinedG) return pickAlarms(joinedG);
    if (!inv) {
      const root = h('div', { class: 'scr scr-join' }, h('header', { class: 'topbar' }, C.circle('back', '뒤로', () => LA.app.back())),
        h('div', { class: 'empty' }, h('p', { class: 'empty-title', tabindex: '-1', 'data-focus': '' }, '초대가 만료됐거나 이미 처리됐어요'), C.btn('함께로', () => LA.app.tab('together'))));
      return { node: root, tab: null };
    }
    const from = store().person(inv.from);
    const members = inv.group.members.map((id) => store().person(id));
    const nameIn = h('input', { class: 'field', type: 'text', maxlength: '16', value: store().me().name, 'aria-label': '이 그룹에서 쓸 표시 이름', autocomplete: 'off' });
    const root = h('div', { class: 'scr scr-join', 'data-sky': inv.group.sky },
      h('div', { class: 'ghero-bg', 'aria-hidden': 'true' }),
      h('header', { class: 'topbar' }, C.circle('close', '닫기', () => LA.app.back()), h('span', { class: 'topbar-spacer' }), h('span', { class: 'topbar-spacer' })),
      h('div', { class: 'join-hero' },
        h('span', { class: 'join-from' }, avatar(from, { size: 96, decorative: true }), h('span', { class: 'join-from-ring', 'aria-hidden': 'true' })),
        h('p', { class: 'join-kicker' }, from.name + '님이 초대했어요'),
        h('h1', { class: 'big-title', tabindex: '-1', 'data-focus': '' }, inv.group.name),
        h('p', { class: 'big-sub' }, '멤버 ' + members.length + '명 · 알람 ' + inv.alarms.length + '개'),
        LA.cluster(members, { size: 36, max: 5, label: '멤버: ' + members.map((p) => p.name).join(', ') })),
      C.section('가입하면 공유되는 것', h('ul', { class: 'facts', role: 'list' },
        fact('user', '표시 이름만 그룹에 보여요(이메일·사진 없음)'),
        fact('bell', '알람은 모두 꺼진 채로 시작 · 원하는 것만 켜요'),
        fact('eyeOff', '내 해제·스누즈 공개는 기본 꺼짐'),
        fact('users', '다른 멤버의 원격 해제·스누즈는 알람마다 따로 허용해야 적용')), { cls: 'sec--flat' }),
      h('label', { class: 'field-wrap' }, h('span', { class: 'field-label' }, '이 그룹에서 쓸 표시 이름'), nameIn),
      h('div', { class: 'join-actions' },
        C.btn('가입하기', () => {
          const go = () => { const g = store().acceptInvite(inv.id, nameIn.value.trim() || store().me().name); LA.app.replace('join', { joined: g.id }); };
          if (!st().signedIn) LA.app.startAccount(go); else go();
        }, { kind: 'primary', icon: 'check' }),
        C.btn('나중에', () => LA.app.back(), { kind: 'ghost' })),
      !st().signedIn ? C.note('가입하려면 만 16세 이상 확인과 Google 로그인이 필요해요', { icon: 'lock' }) : null);
    return { node: root, tab: null };
  };
  function pickAlarms(g) {
    const alarms = st().alarms.filter((a) => a.groupId === g.id);
    const root = h('div', { class: 'scr scr-join', 'data-sky': g.sky },
      h('header', { class: 'topbar' }, h('span', { class: 'topbar-spacer' }), h('span', { class: 'topbar-spacer' }), h('span', { class: 'topbar-spacer' })),
      h('div', { class: 'join-hero join-hero--done' },
        h('span', { class: 'moment-medal', 'aria-hidden': 'true' }, icon('check', 36)),
        h('h1', { class: 'big-title', tabindex: '-1', 'data-focus': '' }, g.name + '에 가입했어요'),
        h('p', { class: 'big-sub' }, '어떤 알람에 참여할까요? 지금은 모두 꺼져 있어요.')),
      h('ul', { class: 'alist alist--pick', role: 'list' }, alarms.map((x) => h('li', { class: 'arow', 'data-sky': x.sky },
        h('span', { class: 'arow-main' }, h('span', { class: 'arow-sky', 'aria-hidden': 'true' }, C.art()), h('span', { class: 'arow-time' }, LA.fmt(x.h, x.m)),
          h('span', { class: 'arow-text' }, h('span', { class: 'arow-name', id: 'pk-' + x.id }, x.name), h('span', { class: 'arow-days' }, LA.daysText(x.days)))),
        C.switch(x.joined, () => { store().toggleActive(x.id); return true; }, { labelledby: 'pk-' + x.id })))),
      h('div', { class: 'join-actions' }, C.btn('완료', () => { LA.app.toast('참여를 저장했어요'); LA.app.reset('group', { id: g.id }); }, { kind: 'primary' })));
    return { node: root, tab: null };
  }

  /* ── 홈 화면 위젯 미리보기(제안) ── */
  SC.widgets = function widgets() {
    const open = (e) => LA.app.launchFrom(e.currentTarget);
    const appIcon = (ic, label, tone) => h('span', { class: 'hs-app', 'aria-hidden': 'true' }, h('span', { class: 'hs-app-ic tone-' + tone }, icon(ic, 26)), h('span', { class: 'hs-app-label' }, label));
    const root = h('div', { class: 'scr scr-widgets' },
      h('div', { class: 'hs-wall', 'aria-hidden': 'true' }, h('span', { class: 'hs-blob hs-blob--1' }), h('span', { class: 'hs-blob hs-blob--2' }), h('span', { class: 'hs-blob hs-blob--3' })),
      h('header', { class: 'hs-top' }, C.circle('back', '앱으로', () => LA.app.back(), { cls: 'cbtn--glass' }),
        h('h1', { class: 'hs-title', tabindex: '-1', 'data-focus': '' }, '홈 화면 위젯'), C.suggest('제안 · PRD 밖')),
      h('div', { class: 'hs-grid' },
        h('div', { class: 'hs-cell hs-cell--m' }, LA.widgets.medium({ onOpen: open })),
        h('div', { class: 'hs-cell hs-cell--s' }, LA.widgets.small({ onOpen: open })),
        h('div', { class: 'hs-apps' }, appIcon('calendar', '캘린더', 'sky'), appIcon('msg', '메시지', 'mint'), appIcon('sun', '날씨', 'butter'), appIcon('home', '집', 'clay')),
        h('div', { class: 'hs-apps hs-apps--row' }, appIcon('play', '음악', 'rose'), appIcon('search', '검색', 'lilac'), h('span', { class: 'hs-app', 'aria-hidden': 'true' }, h('span', { class: 'hs-app-ic hs-app-ic--logo' }, LA.logo(40)), h('span', { class: 'hs-app-label' }, 'let’s alarm')), appIcon('settings', '설정', 'sand'))),
      h('div', { class: 'hs-dots', 'aria-hidden': 'true' }, h('span', { class: 'is-on' }), h('span'), h('span')),
      h('div', { class: 'hs-dock' },
        h('button', { type: 'button', class: 'btn btn--glass', onclick: () => LA.sheets.widgetSettings() }, icon('settings', 20), h('span', null, '위젯 설정')),
        h('button', { type: 'button', class: 'btn btn--glass', onclick: () => LA.app.ringNow() }, icon('bell', 20), h('span', null, '울림 시연'))),
      h('p', { class: 'hs-note' }, icon('lock', 14), '위젯은 이 기기의 마지막 정보로 그려요 · 비공개 멤버는 ‘비공개’로만'));
    requestAnimationFrame(() => LA.motion.widgetUpdate(root));
    return { node: root, tab: null, dark: true };
  };

  /* ── 나 · 설정 · 준비 상태 · 기기 ── */
  SC.settings = function settings(params) {
    const me = store().me();
    const signed = st().signedIn;
    const r = st().ready;
    const READY = [
      ['exact', '정확한 알람', '정시에 울리려면 필요해요'], ['notif', '알림', '울림·스누즈 상태를 보여요'],
      ['fsi', '전체 화면 알림', '잠금 화면 위로 울림 화면을 띄워요'], ['volume', '알람 음량', '지금 70%'],
      ['battery', '배터리 최적화 제외', '제조사 절전이 울림을 늦출 수 있어요'], ['dnd', '방해 금지 예외', '알람은 방해 금지에서도 울려요']
    ];
    const root = h('div', { class: 'scr scr-settings' },
      h('header', { class: 'topbar' }, C.circle('back', '뒤로', () => LA.app.back()), h('span', { class: 'topbar-title' }, '나'), h('span', { class: 'topbar-spacer' })),
      h('div', { class: 'me-hero' }, avatar(me, { size: 96, decorative: true }),
        h('h1', { class: 'me-name', tabindex: '-1', 'data-focus': '' }, signed ? me.name : '로그인하지 않음'),
        h('p', { class: 'me-sub' }, signed ? 'Google 계정 연결됨 · 만 16세 이상 확인' : '이 기기에서만 · 알람은 그대로 울려요'),
        !signed ? C.btn('계정 연결하기 (16+)', () => LA.app.startAccount(), { kind: 'primary', cls: 'btn--s' }) : null),
      C.section('위젯', [
        h('div', { class: 'wcards' },
          h('button', { type: 'button', class: 'wcard', onclick: () => LA.app.go('widgets') }, h('span', { class: 'wcard-prev wcard-prev--s', 'aria-hidden': 'true' }, h('span', null, '06:30')), h('span', { class: 'wcard-label' }, '소형 2×2')),
          h('button', { type: 'button', class: 'wcard', onclick: () => LA.app.go('widgets') }, h('span', { class: 'wcard-prev wcard-prev--m', 'aria-hidden': 'true' }, h('span', null, '06:30'), h('span', { class: 'wcard-dots' }, h('i'), h('i'), h('i'))), h('span', { class: 'wcard-label' }, '중형 4×2'))),
        C.rowLink('홈 위젯 미리보기와 설정', '제안 · 공개 응답만, 이니셜만', () => LA.app.go('widgets'), { icon: 'widget' })
      ], { icon: 'widget' }),
      C.section('울림 준비 상태', [
        h('ul', { class: 'ready', role: 'list' }, READY.map(([k, t, s]) => h('li', { class: 'row' + (r[k] ? '' : ' row--warn') },
          h('span', { class: 'row-ic ' + (r[k] ? 'row-ic--ok' : 'row-ic--warn'), 'aria-hidden': 'true' }, icon(r[k] ? 'check' : 'warn', 20)),
          h('span', { class: 'row-text' }, h('span', { class: 'row-title' }, t), h('span', { class: 'row-sub' }, r[k] ? s : '확인 필요 · ' + s)),
          r[k] ? h('span', { class: 'row-ok' }, '정상') : C.btn('해결', () => { store().patch((x) => { x.ready[k] = true; }, 'ready'); LA.app.toast(t + ' · 설정했어요(모사)'); LA.app.render('none'); }, { kind: 'soft', cls: 'btn--s' })))),
        C.btn('1분 시험 울림', () => LA.app.testRing(), { kind: 'primary', icon: 'play', cls: 'btn--block' }),
        h('p', { class: 'sec-foot' }, icon('info', 14), '시연에서는 5초 뒤 울리고, 끝나면 “실제로 들렸나요?”를 물어요.')
      ], { id: 'ready', icon: 'shield' }),
      signed ? C.section('알람 받을 기기', [
        h('ul', { class: 'devlist', role: 'list' }, st().devices.map((d) => h('li', null, C.rowSwitch(d.name, (d.on ? '수신 켬' : '수신 끔') + ' · 적용 rev ' + d.rev + ' · ' + d.seen, d.on, (v) => { d.on = v; store().patch(() => {}, 'dev'); LA.app.toast(d.name + (v ? ' 수신 켬' : ' 수신 끔')); return true; }, { icon: d.kind })))),
        h('p', { class: 'sec-foot' }, icon('globe', 14), '웹 브라우저는 알람 기기가 아니에요 · 기기는 최대 5대')
      ], { icon: 'device' }) : null,
      signed && st().groups.length ? C.section('그룹별 응답 공개', st().groups.map((g) => C.rowSwitch(g.name, g.share ? '켬 · 공개 멤버에게 보여요' : '꺼짐(기본)', g.share, (v) => {
        if (v) { LA.sheets.share(g); return false; }
        store().setShare(g.id, false); LA.app.toast('공개를 껐어요 · 지난 기록도 숨겨요'); LA.app.render('none'); return true;
      }, { icon: 'eye' })), { icon: 'eye' }) : null,
      signed ? C.section('다른 멤버의 행동 받기', st().alarms.filter((a) => a.kind === 'group' && a.joined).map((a) =>
        C.rowLink(LA.fmt(a.h, a.m) + ' ' + a.name, '해제 허용 ' + (a.allowDismiss ? '켬' : '꺼짐') + ' · 스누즈 허용 ' + (a.allowSnooze ? '켬' : '꺼짐'), () => LA.app.go('edit', { id: a.id }, { kind: 'up' }), { icon: 'users' })), { icon: 'users' }) : null,
      C.section('화면', [h('div', { class: 'row row--stack' }, h('span', { class: 'row-title' }, '테마'),
        C.seg('테마', [{ value: 'dark', label: '다크', icon: 'moon' }, { value: 'light', label: '라이트', icon: 'sun' }], U.theme, (v) => { LA.app.setTheme(v); }))], { icon: 'sun' }),
      C.section('계정과 데이터', [
        C.rowLink('내 데이터 내보내기(JSON)', signed ? '내 정의·설정·응답만 · 다른 멤버 제외' : '이 기기 알람·기록', () => LA.app.exportJSON(), { icon: 'download' }),
        signed ? C.rowLink('로그아웃', '계정 예약은 이 기기에서 바로 지워요', () => LA.sheets.signOut(), { icon: 'door' }) : null,
        signed ? C.rowLink('계정 삭제', '재인증 후 7일 안에 삭제', () => LA.app.toast('계정 삭제는 기존 시안 흐름과 같아요(재인증·단계 표시)'), { icon: 'trash', tone: 'danger' }) : null,
        C.rowLink('운영자·문의', '발행 전 입력', () => LA.app.toast('운영자 이름·문의 이메일은 발행 전에 채워요'), { icon: 'info' })
      ], { icon: 'user' }));
    if (params && params.anchor) requestAnimationFrame(() => { const el = root.querySelector('#' + params.anchor); if (el) el.scrollIntoView({ block: 'start' }); });
    return { node: root, tab: null };
  };

  /* ── 첫 시작 ── */
  SC.welcome = function welcome() {
    const root = h('div', { class: 'scr scr-welcome' },
      h('div', { class: 'wel-glow', 'aria-hidden': 'true' }),
      h('div', { class: 'wel-phone', 'aria-hidden': 'true' },
        h('span', { class: 'wel-widget' }, h('span', { class: 'wel-w-time' }, '06:30'),
          h('span', { class: 'wel-w-faces' }, ['rose', 'sky', 'peach'].map((t, i) => h('span', { class: 'wel-w-face tone-' + t, style: { '--i': i } }))), h('span', { class: 'wel-w-lock' }, icon('lock', 10))),
        Array.from({ length: 14 }, (_, i) => h('span', { class: 'wel-ic', style: { '--i': i } })),
        h('span', { class: 'wel-dock' })),
      h('div', { class: 'wel-brand' }, LA.logo(36), h('span', { class: 'wel-word' }, 'let’s alarm')),
      h('h1', { class: 'wel-title', tabindex: '-1', 'data-focus': '' }, '함께 깨는 아침을', h('br'), '홈 화면에서'),
      h('p', { class: 'wel-sub' }, '알람은 각자의 기기에서 울리고, 응답 공개는 각자 정해요.'),
      h('div', { class: 'wel-actions' },
        C.btn('바로 알람 만들기', () => { store().patch((s) => { s.onboarded = true; }, 'onb'); LA.app.reset('edit', { id: null }); }, { kind: 'primary', cls: 'btn--block btn--xl' }),
        C.btn('계정·그룹으로 시작 · 만 16세 이상', () => LA.app.startAccount(() => LA.app.reset('together')), { kind: 'ghost', cls: 'btn--block' }),
        h('button', { type: 'button', class: 'linkbtn', onclick: () => { store().patch((s) => { s.onboarded = true; }, 'onb'); LA.app.go('join', { id: 'inv-run' }); } }, '초대 링크가 있어요')),
      h('p', { class: 'wel-foot' }, '로그인 없이도 이 기기에서 바로 써요 · 생년월일은 묻지 않아요'));
    return { node: root, tab: null, dark: true };
  };
})();
