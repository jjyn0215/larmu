/* widgets.js — 홈 화면 위젯(제안) 렌더러: 소형 2×2, 중형 4×2.
   위젯은 이 기기에 저장된 마지막 projection만 그린다. 비공개 멤버는 자물쇠 + ‘비공개’만, 상태·시각 없음. */
'use strict';
(function () {
  const { h, icon, avatar } = LA;
  const W = (LA.widgets = {});
  const SHORT = { dismiss: '해제', snooze: '스누즈', group: '그룹 명령', ringing: '울림', none: '응답 전' };

  /* 위젯에 보여 줄 대상 알람: 설정 그룹의 다음 알람(없으면 전체 다음 알람) */
  W.target = function target() {
    const st = LA.store.state;
    const cfg = st.widget;
    const list = LA.store.ordered(cfg.groupId && LA.store.group(cfg.groupId) ? cfg.groupId : null).filter(LA.store.active);
    return list[0] || LA.store.next();
  };
  function nameOf(a, cfg) {
    if (!a) return '';
    if (!cfg.showName) return a.kind === 'group' ? '그룹 알람' : '알람';
    return a.name;
  }
  function face(p, cfg, st, size) {
    // 위젯은 기본으로 이니셜만(이름 숨김). 이름은 접근성 라벨로만.
    return avatar(p, { size, state: st, label: (cfg.initials ? p.name.slice(0, 1) : p.name) + (st && st !== 'none' ? ' · ' + LA.STATE_TEXT[st] : '') });
  }
  function header(a) {
    const o = a && LA.store.state.occ[a.id];
    if (!o) return '다음 회차';
    const d = new Date(o.at);
    return LA.dayLabel(d).replace(/ \(.\)/, '') + ' ' + LA.fmtDate(d) + ' 회차';
  }

  W.small = function small(opt = {}) {
    const st = LA.store.state, cfg = st.widget;
    const a = W.target();
    const now = new Date();
    const next = a ? LA.nextOcc(a, now) : null;
    const g = a && a.groupId ? LA.store.group(a.groupId) : null;
    const sum = a && a.kind === 'group' ? LA.store.summary(a) : null;
    const showResp = cfg.showResponses && sum && sum.occ;
    const rs = showResp ? LA.store.responses(a).filter((r) => !r.me && r.st !== 'private' && r.st !== 'none') : [];
    return h('button', { class: 'wg wg--s', 'data-frame': cfg.frame, 'data-sky': a ? a.sky : 'dawn', type: 'button', 'data-widget': 'small', 'aria-label': '소형 위젯: ' + (a ? LA.fmt(a.h, a.m) + ' ' + nameOf(a, cfg) : '알람 없음') + (showResp ? ', 공개 멤버 ' + sum.pubResponded + '명 응답' : '') + ' — 앱 열기', onclick: opt.onOpen },
      h('span', { class: 'wg-sky', 'aria-hidden': 'true' }),
      a ? [
        h('span', { class: 'wg-top w-anim' }, LA.logo(16), h('span', null, next ? LA.dayLabel(next, now).replace(/ \(.\)/, '') : '')),
        h('span', { class: 'wg-time w-anim' }, LA.fmt(a.h, a.m)),
        h('span', { class: 'wg-name w-anim' }, g && cfg.showName ? g.name : nameOf(a, cfg)),
        showResp
          ? h('span', { class: 'wg-foot w-anim' },
              h('span', { class: 'wg-faces' }, rs.slice(0, 3).map((r) => face(r.p, cfg, r.st, 26))),
              h('span', { class: 'wg-count' }, '공개 ' + sum.pubResponded + '명'))
          : h('span', { class: 'wg-foot w-anim' }, h('span', { class: 'wg-until' }, next ? LA.until(next - now) : ''))
      ] : h('span', { class: 'wg-empty' }, '알람 없음')
    );
  };

  W.medium = function medium(opt = {}) {
    const st = LA.store.state, cfg = st.widget;
    const a = W.target();
    const now = new Date();
    const next = a ? LA.nextOcc(a, now) : null;
    const g = a && a.groupId ? LA.store.group(a.groupId) : null;
    const isGroup = a && a.kind === 'group';
    const sum = isGroup ? LA.store.summary(a) : null;
    const showResp = cfg.showResponses && isGroup;
    const rs = showResp ? LA.store.responses(a) : [];
    const label = '중형 위젯: ' + (a ? LA.fmt(a.h, a.m) + ' ' + nameOf(a, cfg) : '알람 없음') +
      (showResp && sum.occ ? ', 공개 멤버 ' + sum.pubResponded + '명 응답, 비공개 ' + sum.privateCount + '명' : '') + ' — 앱 열기';
    return h('button', { class: 'wg wg--m', 'data-frame': cfg.frame, 'data-sky': a ? a.sky : 'dawn', type: 'button', 'data-widget': 'medium', 'aria-label': label, onclick: opt.onOpen },
      h('span', { class: 'wg-sky', 'aria-hidden': 'true' }),
      a ? h('span', { class: 'wg-m-grid' },
        h('span', { class: 'wg-m-left' },
          h('span', { class: 'wg-top w-anim' }, LA.logo(16), h('span', null, '다음 알람')),
          h('span', { class: 'wg-time w-anim' }, LA.fmt(a.h, a.m)),
          h('span', { class: 'wg-name w-anim' }, nameOf(a, cfg)),
          h('span', { class: 'wg-until w-anim' }, next ? LA.dayLabel(next, now).replace(/ \(.\)/, '') + ' · ' + LA.until(next - now) : '')),
        showResp
          ? h('span', { class: 'wg-m-right' },
              h('span', { class: 'wg-m-head w-anim' }, (g && cfg.showName ? g.name : '그룹') + ' · ' + header(a)),
              h('span', { class: 'wg-m-faces w-anim' }, rs.map((r) => h('span', { class: 'wg-m-face' },
                face(r.p, cfg, r.me ? r.st : r.st, 40),
                h('span', { class: 'wg-m-cap', 'aria-hidden': 'true', 'data-st': r.st }, r.me ? '나' : (r.st === 'private' ? '비공개' : (cfg.initials ? (SHORT[r.st] || '—') : r.p.name)))))),
              h('span', { class: 'wg-m-sum w-anim' },
                sum.occ ? '공개 멤버 ' + sum.pubResponded + '명 응답' : '아직 이번 회차 전',
                sum.privateCount ? h('span', { class: 'wg-lock' }, icon('lock', 12), '비공개 ' + sum.privateCount) : null))
          : h('span', { class: 'wg-m-right wg-m-solo' },
              h('span', { class: 'wg-m-head w-anim' }, a.kind === 'group' ? '응답 표시 꺼짐' : '개인 알람'),
              h('span', { class: 'wg-m-faces w-anim' }, h('span', { class: 'wg-m-face' }, avatar(LA.store.me(), { size: 40, decorative: true }), h('span', { class: 'wg-m-cap' }, '나'))),
              h('span', { class: 'wg-m-sum w-anim' }, a.kind === 'group' ? '위젯 설정에서 켤 수 있어요' : '나만 보는 알람')))
        : h('span', { class: 'wg-empty' }, '켜진 알람이 없어요')
    );
  };
})();
