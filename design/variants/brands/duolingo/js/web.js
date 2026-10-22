/* 웹 관리(데스크톱) — 조회·관리 전용. 해제·스누즈 UI 없음(FR-029). */
(function () {
  'use strict';
  const { h, icon, mark, clear } = window.LA;
  const S = window.LA.store;
  const M = window.LA.motion;
  const UI = window.LA.ui;
  const st = () => S.state;
  let tab = 'schedules';
  let modal = null;

  const NAV = [['schedules', '일정', 'history'], ['groups', '그룹', 'group'], ['devices', '기기', 'phone'], ['account', '계정·데이터', 'user']];

  function rerender() {
    const host = document.querySelector('.browser-body'); if (!host) return;
    const key = document.activeElement && document.activeElement.dataset ? document.activeElement.dataset.fkey : null;
    clear(host).appendChild(render());
    UI.flash = null;
    if (key) { const again = host.querySelector('[data-fkey="' + CSS.escape(key) + '"]'); if (again) again.focus({ preventScroll: true }); }
  }

  function applyBadge(a) {
    if (a.kind === 'group' && !a.joined) return UI.badge('참여 안 함 · 예약 없음', 'mute');
    if (a.kind === 'personal' && !a.on) return UI.badge('꺼짐 · 예약 없음', 'mute');
    return a.sync === 'pending' ? UI.badge('Android 적용 대기', 'sun', 'clock') : UI.badge('적용됨 · Pixel 8', 'mint', 'check');
  }

  function row(a) {
    const g = S.groupOf(a);
    const nf = S.active(a) ? S.nextFire(a) : null;
    const canEdit = !g || g.role === 'admin';
    return h('li', { class: 'wrow' },
      h('b', { class: 'wrow-time' }, S.fmtTime(a.h, a.m)),
      h('span', { class: 'wrow-mid' },
        h('span', { class: 'wrow-n' }, h('b', null, a.label || '알람'), h('span', null, S.daysLabel(a.days) + ' · Asia/Seoul')),
        h('span', { class: 'wrow-meta' }, h('span', { class: 'wrow-next' }, '다음 울림(서버 계산) ', h('b', null, nf ? S.whenText(nf) : '—')), applyBadge(a))),
      a.kind === 'group' ? h('span', { class: 'wrow-sw' }, h('span', { class: 'wrow-k' }, '내 참여'), UI.sw(!!a.joined, (a.label || '알람') + ' 내 참여', (v) => { a.joined = v; a.sync = 'pending'; S.save(); settle(a); rerender(); }, { fkey: 'wsw-' + a.id }))
        : h('span', { class: 'wrow-sw' }, h('span', { class: 'wrow-k' }, '켜기'), UI.sw(!!a.on, (a.label || '알람') + ' 켜기', (v) => { a.on = v; a.sync = 'pending'; S.save(); settle(a); rerender(); }, { fkey: 'wsw-' + a.id })),
      UI.btn('편집', { tone: 'ghost', size: 's', full: false, disabled: !canEdit, aria: (a.label || '알람') + ' 편집' + (canEdit ? '' : ' — 관리자만'), onClick: () => openEdit(a) }));
  }

  function settle(a) {
    setTimeout(() => { if (a.sync === 'pending') { a.sync = 'synced'; S.save(); rerender(); } }, 2500);
  }

  function openEdit(a) {
    const d = { h: a.h, m: a.m, label: a.label || '', days: a.days.slice() };
    const body = () => h('div', { class: 'wmodal-body' },
      window.LA.screens.timeEditor(d, () => refresh()),
      window.LA.screens.dayChips(d.days, (days) => { d.days = days; refresh(); }),
      h('label', { class: 'field' }, h('span', { class: 'field-l' }, '이름'),
        h('input', { class: 'input', type: 'text', maxlength: '40', value: d.label, onInput: (e) => { d.label = e.target.value; } })),
      UI.note('저장하면 서버가 다음 울림을 다시 계산하고, 참여 중인 Android 기기에 적용해요. 적용되기 전까지 ‘적용 대기’로 보여요.', 'sky', 'info'));
    let box;
    function refresh() { const b = box.querySelector('.wmodal-body'); b.replaceWith(body()); }
    const close = () => { modal = null; box.remove(); };
    box = h('div', { class: 'wscrim', onClick: (e) => { if (e.target === box) close(); }, onKeydown: (e) => { if (e.key === 'Escape') close(); } },
      h('div', { class: 'wmodal', role: 'dialog', 'aria-modal': 'true', 'aria-label': (a.label || '알람') + ' 편집' },
        h('h2', { class: 'sheet-t' }, '일정 편집'),
        body(),
        h('div', { class: 'wmodal-actions' },
          UI.btn('취소', { tone: 'ghost', full: false, onClick: close }),
          UI.btn('저장', { tone: 'brand', full: false, onClick: () => {
            Object.assign(a, { h: d.h, m: d.m, days: d.days, label: d.label.trim(), sync: 'pending' }); S.save(); close(); settle(a); rerender();
          } }))));
    modal = box;
    document.querySelector('.web').appendChild(box);
    M.animate(box.firstChild, [{ transform: 'scale(.9)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: M.dur('pop'), easing: M.ease('pop') });
    box.querySelector('input, button').focus();
  }

  function schedules() {
    const s = st();
    const personal = s.alarms.filter((a) => a.kind === 'personal' && (a.migrated || a.sync === 'synced'));
    const localOnly = s.alarms.filter((a) => a.kind === 'personal' && !(a.migrated || a.sync === 'synced')).length;
    const blocks = [];
    if (personal.length) blocks.push(h('section', { class: 'wblock' }, h('div', { class: 'wunit wunit-brand' }, h('b', null, '개인 알람'), h('span', null, '내 알람 기기에만 동기화')), h('ul', { class: 'wrows' }, personal.map(row))));
    for (const g of s.groups) {
      const ga = s.alarms.filter((a) => a.groupId === g.id);
      blocks.push(h('section', { class: 'wblock' }, h('div', { class: ['wunit', 'wunit-' + g.tone] }, h('b', null, g.name), h('span', null, '그룹 · ' + (g.role === 'admin' ? '관리자' : '멤버 — 일정 수정은 관리자만'))),
        ga.length ? h('ul', { class: 'wrows' }, ga.map(row)) : h('p', { class: 'muted wpad' }, '그룹 알람이 없어요.')));
    }
    return [h('h1', { class: 'wtitle' }, '일정'),
      h('p', { class: 'muted' }, '다음 울림과 현지 시각은 서버가 계산해 보여 줘요. 이 브라우저는 계산하지 않아요.'),
      ...blocks,
      localOnly ? UI.note('이 기기에만 있는 로컬 알람 ' + localOnly + '개는 웹에 보이지 않아요(계정으로 옮긴 알람만).', 'plain', 'info') : null];
  }

  function groupStatus(g) {
    const r = (st().round || {})[g.id] || {};
    const pub = g.members.filter((m) => m.share);
    const ids = pub.map((m) => m.id).concat(g.myShare ? ['me'] : []);
    const done = ids.filter((id) => r[id] === 'dismiss' || r[id] === 'snooze').length;
    const lab = { dismiss: ['해제함', 'mint'], snooze: ['스누즈 중', 'sun'], groupApplied: ['그룹 명령 적용', 'brand-line'], pending: ['응답 전', 'mute'], timeout: ['자동 종료', 'mute'] };
    return h('div', { class: 'wcard' },
      h('div', { class: 'wcard-h' }, h('b', null, g.name + ' · 지금 회차'), h('span', { class: 'muted' }, '조회 전용')),
      ids.length ? UI.progress(done, ids.length, { tone: g.tone, label: g.name + ' 공개 멤버 응답', text: done + ' / ' + ids.length, key: 'w-' + g.id }) : h('p', { class: 'muted' }, '응답을 공개한 멤버가 없어요.'),
      h('ul', { class: 'wmini' }, pub.map((m) => { const v = r[m.id] || 'pending'; return h('li', null, UI.avatar(m.name, { size: 's' }), h('span', null, m.name), UI.badge(lab[v][0], lab[v][1])); })),
      h('p', { class: 'muted small' }, icon('eyeoff', 14), ' ' + (g.members.length - pub.length) + '명은 현황 비공개 · 순위 없음'));
  }

  function groupsTab() {
    const s = st();
    return [h('h1', { class: 'wtitle' }, '그룹'), ...s.groups.map((g) => h('section', { class: 'wblock' },
      h('div', { class: ['wunit', 'wunit-' + g.tone] }, h('b', null, g.name), h('span', null, '멤버 ' + (g.members.length + 1) + '명 · ' + (20 - g.members.length - 1) + '자리 남음')),
      h('div', { class: 'wpad' }, UI.swRow('내 해제·스누즈를 그룹에 공개', '기본 꺼짐. 끄면 지난 기록도 그룹에서 숨겨요.', !!g.myShare, (v) => { g.myShare = v; S.save(); rerender(); }, { fkey: 'wshare-' + g.id }),
        h('p', { class: 'muted small' }, '다른 멤버의 해제·스누즈 받기(수신 동의)는 위험 설명 확인이 필요해 Android 앱에서만 바꿔요.')))),
    s.groups.length ? null : h('p', { class: 'muted' }, '가입한 그룹이 없어요.')];
  }

  function devicesTab() {
    return [h('h1', { class: 'wtitle' }, '기기'),
      h('ul', { class: 'card rows' },
        h('li', { class: 'crow' }, h('span', { class: 'htile htile-brand' }, icon('phone', 20)), h('span', { class: 'hrow-n' }, h('b', null, 'Pixel 8'), h('span', null, '알람 받음 · revision 12 적용 · 3분 전 접속')), UI.badge('알람 기기 1/5', 'brand')),
        h('li', { class: 'crow' }, h('span', { class: 'htile htile-mute' }, icon('laptop', 20)), h('span', { class: 'hrow-n' }, h('b', null, '이 브라우저'), h('span', null, '관리 전용 · 알람 기기로 셀 수 없어요'))))];
  }

  function accountTab() {
    return [h('h1', { class: 'wtitle' }, '계정·데이터'),
      h('ul', { class: 'card rows' },
        h('li', { class: 'crow' }, h('span', { class: 'hrow-n' }, h('b', null, '내 데이터 열람·내보내기(JSON)'), h('span', null, '내 정의·설정·응답만 포함, 다른 사람 데이터·토큰 제외')), UI.btn('내보내기', { tone: 'ghost', size: 's', full: false, onClick: () => {} })),
        h('li', { class: 'crow' }, h('span', { class: 'hrow-n' }, h('b', null, '계정 삭제'), h('span', null, '재인증 후 단계별 진행 상태를 보여 줘요')), UI.btn('삭제 요청', { tone: 'rose', size: 's', full: false, onClick: () => {} })),
        h('li', { class: 'crow' }, h('span', { class: 'hrow-n' }, h('b', null, '운영자·문의 이메일'), h('span', null, '출시 전 입력'))))];
  }

  function render() {
    const s = st();
    const main = !s.signedIn ? [h('div', { class: 'wlogin' }, h('h1', { class: 'wtitle' }, '웹 관리에 로그인'), h('p', { class: 'muted' }, '만 16세 이상 확인 후 Google 계정으로 로그인해요(시안 모사).'),
      UI.btn('만 16세 이상이에요 · Google로 계속', { tone: 'brand', full: false, onClick: () => { s.signedIn = true; s.me.display = s.me.display || '지우'; S.save(); rerender(); } }))]
      : tab === 'schedules' ? schedules() : tab === 'groups' ? groupsTab() : tab === 'devices' ? devicesTab() : accountTab();
    const right = s.signedIn ? h('aside', { class: 'wright', 'aria-label': '현황' },
      ...s.groups.slice(0, 2).map(groupStatus),
      h('div', { class: 'wcard' }, h('div', { class: 'wcard-h' }, h('b', null, '다음 울림'), h('span', { class: 'muted' }, 'Android')),
        (() => { const nx = S.nextActive(); return nx ? h('p', { class: 'wnext' }, h('b', null, S.fmtTime(nx.at.getHours(), nx.at.getMinutes())), h('span', null, S.whenText(nx.at).split(' ')[0] + ' · ' + nx.alarm.label + ' · Pixel 8')) : h('p', { class: 'muted' }, '예정 없음'); })())) : null;
    return h('div', { class: 'web' },
      h('aside', { class: 'wside' },
        h('div', { class: 'wlogo' }, mark(36), h('b', null, 'let’s alarm')),
        h('nav', { 'aria-label': '웹 관리 메뉴' }, h('ul', null, NAV.map(([k, l, ic]) => h('li', null,
          h('button', { type: 'button', class: ['wnav', tab === k && 'is-on'], 'aria-current': tab === k ? 'page' : null, 'data-fkey': 'wnav-' + k, onClick: () => { tab = k; rerender(); } }, icon(ic, 24), l)))))),
      h('div', { class: 'wmain' },
        h('div', { class: 'wbanner', role: 'note' }, h('span', { class: 'wbanner-ic' }, icon('bell', 22)),
          h('div', null, h('b', null, '이 브라우저는 알람을 울리지 않아요'), h('span', null, '울림·해제·스누즈는 Android 앱에서만 해요. 여기서는 일정·참여·그룹·계정을 관리하고 현황을 봐요.'))),
        h('div', { class: 'wcols' }, h('section', { class: 'wcenter' }, main), right)));
  }

  window.LA.web = { render };
})();
