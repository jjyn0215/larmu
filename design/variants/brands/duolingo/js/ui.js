/* 공통 컴포넌트 — 입체 버튼, 선택 카드, 스위치, 진행 바, 배지, 아바타 */
(function () {
  'use strict';
  const { h, icon } = window.LA;
  const lastProgress = new Map();
  const ui = { flash: null };

  /* 입체 버튼: 아래 두께(4px) 그림자, 누르면 내려앉음 */
  function btn(label, opts = {}) {
    const { tone = 'brand', size = 'm', ic, onClick, disabled, full = true, aria, cls, fkey, type = 'button' } = opts;
    return h('button', {
      type, class: ['b3', 'b3-' + tone, 'b3-' + size, full && 'b3-full', cls], disabled: !!disabled,
      'aria-label': aria, 'data-fkey': fkey, onClick,
    }, ic ? icon(ic, size === 'xl' ? 30 : 22) : null, h('span', { class: 'b3-label' }, label));
  }

  /* 텍스트 버튼(보조 동작) — 48px 높이 */
  function link(label, onClick, opts = {}) {
    return h('button', { type: 'button', class: ['tlink', opts.tone && 'tlink-' + opts.tone, opts.cls], onClick, 'data-fkey': opts.fkey, 'aria-label': opts.aria },
      opts.ic ? icon(opts.ic, 20) : null, label);
  }

  /* 둥근 아이콘 버튼(앱 바) */
  function iconBtn(ic, aria, onClick, opts = {}) {
    return h('button', { type: 'button', class: ['ibtn', opts.cls], 'aria-label': aria, onClick, 'data-fkey': opts.fkey }, icon(ic, opts.size || 26));
  }

  /* 선택 카드(질문형 온보딩·범위 선택) */
  function choice(label, opts = {}) {
    const { selected, sub, ic, onClick, role = 'radio', tag, disabled, fkey, lead, aside } = opts;
    const isCheck = role === 'checkbox';
    return h('button', {
      type: 'button', role, 'aria-checked': selected ? 'true' : 'false', class: ['choice', selected && 'is-on', disabled && 'is-disabled'],
      'aria-disabled': disabled ? 'true' : null, onClick: disabled ? null : onClick, 'data-fkey': fkey,
    },
    lead || (ic ? h('span', { class: 'choice-ic' }, icon(ic, 24)) : null),
    h('span', { class: 'choice-txt' }, h('span', { class: 'choice-label' }, label), sub ? h('span', { class: 'choice-sub' }, sub) : null),
    aside ? h('span', { class: 'choice-aside' }, aside) : null,
    isCheck ? h('span', { class: 'choice-box', 'aria-hidden': 'true' }, selected ? icon('check', 18) : null) : null,
    tag ? h('span', { class: 'choice-tag' }, tag) : null);
  }

  /* 입체 스위치 — role=switch, 48px 터치 영역 */
  function sw(on, aria, onToggle, opts = {}) {
    const key = opts.fkey || aria;
    const el = h('button', {
      type: 'button', role: 'switch', 'aria-checked': on ? 'true' : 'false', 'aria-label': aria,
      class: ['sw', on && 'is-on', ui.flash === key && 'sw-anim'], disabled: !!opts.disabled, 'data-fkey': key,
      onClick: (e) => { e.stopPropagation(); ui.flash = key; onToggle(!on); },
    }, h('span', { class: 'sw-track' }, h('span', { class: 'sw-thumb' })));
    return el;
  }

  /* 설정 행: 제목·설명 + 스위치 */
  function swRow(title, desc, on, onToggle, opts = {}) {
    const id = 'r' + Math.random().toString(36).slice(2, 8);
    const s = sw(on, title, onToggle, opts);
    if (desc) s.setAttribute('aria-describedby', id);
    return h('div', { class: ['swrow', opts.disabled && 'is-disabled'] },
      h('div', { class: 'swrow-txt' }, h('span', { class: 'swrow-title' }, title), desc ? h('span', { class: 'swrow-desc', id }, desc) : null), s);
  }

  /* 진행 바: 두꺼운 알약 + 위쪽 광택 띠. key가 같으면 이전 값에서 이어서 스프링으로 채운다 */
  function progress(value, max, opts = {}) {
    const { tone = 'brand', label, text, key, size = 'm' } = opts;
    const pct = max ? Math.max(0, Math.min(1, value / max)) * 100 : 0;
    const fill = h('span', { class: 'pg-fill' }, h('span', { class: 'pg-shine' }));
    const el = h('div', {
      class: ['pg', 'pg-' + tone, 'pg-' + size], role: 'progressbar', 'aria-valuemin': '0', 'aria-valuemax': String(max), 'aria-valuenow': String(value),
      'aria-label': label, 'aria-valuetext': text,
    }, fill);
    const from = key && lastProgress.has(key) ? lastProgress.get(key) : 0;
    fill.style.width = from + '%';
    if (key) lastProgress.set(key, pct);
    if (from !== pct) {
      requestAnimationFrame(() => requestAnimationFrame(() => {
        fill.style.width = pct + '%';
        if (pct > from && !window.LA.motion.reduced()) fill.classList.add('pg-gain');
      }));
    } else fill.style.width = pct + '%';
    return text && size !== 's' ? h('div', { class: 'pgw' }, el, h('span', { class: 'pg-text', 'aria-hidden': 'true' }, text)) : el;
  }

  function badge(text, tone = 'plain', ic) {
    return h('span', { class: ['bdg', 'bdg-' + tone] }, ic ? icon(ic, 14) : null, text);
  }

  function sectionHead(text, aside) {
    return h('div', { class: 'sech' }, h('h2', { class: 'sech-t' }, text), aside || null);
  }

  const TONES = ['brand', 'sun', 'mint', 'sky', 'rose'];
  function avatar(name, opts = {}) {
    const n = String(name || '?');
    let sum = 0; for (const ch of n) sum += ch.codePointAt(0);
    const tone = opts.tone || TONES[sum % TONES.length];
    return h('span', { class: ['av', 'av-' + tone, opts.size && 'av-' + opts.size, opts.ring && 'av-ring'], 'aria-hidden': 'true' }, opts.lock ? icon('lock', 18) : n.slice(0, 1));
  }

  /* 화면 앱 바(뒤로·닫기 + 가운데 제목) */
  function appBar(title, opts = {}) {
    return h('header', { class: ['appbar', opts.cls] },
      opts.onBack ? iconBtn(opts.close ? 'x' : 'back', opts.close ? '닫기' : '뒤로', opts.onBack, { fkey: 'appbar-back' }) : h('span', { class: 'ibtn-ph' }),
      h('h1', { class: 'appbar-t', tabindex: '-1' }, title),
      opts.right || h('span', { class: 'ibtn-ph' }));
  }

  /* 단계 헤더: 뒤로 + 진행 바(질문형 온보딩) */
  function stepHeader(step, total, onBack) {
    return h('header', { class: 'stephead' },
      onBack ? iconBtn('back', '이전 단계', onBack, { fkey: 'step-back' }) : h('span', { class: 'ibtn-ph' }),
      progress(step, total, { key: 'onboard', label: '첫 설정 진행', text: step + ' / ' + total, size: 's' }));
  }

  /* 말풍선(마스코트 대신 자체 '해돋이 마크' 배지) */
  function bubble(text) {
    return h('div', { class: 'bubble-row' }, h('span', { class: 'bubble-mark' }, window.LA.mark(56)), h('p', { class: 'bubble' }, text));
  }

  function note(text, tone = 'plain', ic = 'info') {
    return h('p', { class: ['note', 'note-' + tone] }, icon(ic, 20), h('span', null, text));
  }

  Object.assign(ui, { btn, link, iconBtn, choice, sw, swRow, progress, badge, sectionHead, avatar, appBar, stepHeader, bubble, note });
  window.LA.ui = ui;
})();
