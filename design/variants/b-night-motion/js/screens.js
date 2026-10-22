/* 시안 B Android 화면 렌더러. 모든 사용자 입력(이름 등)은 h()의 텍스트 노드로만 들어간다. */
(function () {
  'use strict';
  const B = window.B;
  const h = B.h, icon = B.icon;
  const S = B.S = {};

  /* ── 공통 컴포넌트 ── */
  function sw(o) {
    return h('button', {
      class: 'sw' + (o.on ? ' on' : ''), type: 'button', role: 'switch', 'aria-checked': String(!!o.on),
      'aria-label': o.label, 'data-k': o.k, disabled: o.disabled,
      on: { click: (e) => { e.stopPropagation(); o.onToggle(); } }
    }, h('span', { class: 'sw-track' }, h('span', { class: 'sw-knob' })));
  }
  S.sw = sw;

  function radioKeys(e) {
    const keys = ['ArrowRight', 'ArrowLeft', 'ArrowDown', 'ArrowUp'];
    if (keys.indexOf(e.key) < 0) return;
    e.preventDefault();
    const group = e.currentTarget.parentElement;
    const opts = Array.from(group.querySelectorAll('[role=radio]:not([disabled])'));
    let i = opts.indexOf(e.currentTarget);
    const fwd = (e.key === 'ArrowRight' || e.key === 'ArrowDown') !== (document.documentElement.dir === 'rtl');
    i = (i + (fwd ? 1 : -1) + opts.length) % opts.length;
    opts[i].click();
  }
  function seg(o) {
    const anySel = o.options.some(x => x.v === o.value && !x.disabled);
    return h('div', { class: 'seg' + (o.cls ? ' ' + o.cls : ''), role: 'radiogroup', 'aria-label': o.label },
      o.options.map((x, idx) => {
        const sel = x.v === o.value;
        return h('button', {
          type: 'button', class: 'seg-opt' + (sel ? ' sel' : ''), role: 'radio', 'aria-checked': String(sel),
          tabindex: sel || (!anySel && idx === 0) ? 0 : -1, disabled: x.disabled, 'data-k': o.k + '-' + x.v,
          'aria-describedby': x.describedby,
          on: { click: () => { if (!sel) o.onChange(x.v); }, keydown: radioKeys }
        }, x.label);
      }));
  }
  S.seg = seg;

  function badge(text, kind, ic) {
    return h('span', { class: 'badge' + (kind ? ' b-' + kind : '') }, ic ? icon(ic, 14) : null, text);
  }
  function note(kind, ic, ...kids) {
    return h('div', { class: 'note n-' + kind }, icon(ic, 20), h('div', { class: 'note-body' }, kids));
  }
  S.note = note;
  function section(title, action, ...kids) {
    return h('section', { class: 'sec-card', 'aria-label': title, 'data-flip': 'sec-' + title },
      h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' }, title), action || null), kids);
  }
  function textBtn(label, ic, onClick, k, cls) {
    return h('button', { type: 'button', class: 'btn-text' + (cls ? ' ' + cls : ''), 'data-k': k, on: { click: onClick } }, ic ? icon(ic, 20) : null, label);
  }
  function primary(label, onClick, k, o) {
    o = o || {};
    return h('button', { type: 'button', class: 'btn-primary' + (o.cls ? ' ' + o.cls : ''), 'data-k': k, disabled: o.disabled, on: { click: onClick } }, o.ic ? icon(o.ic, 22) : null, label);
  }
  function secondary(label, onClick, k, o) {
    o = o || {};
    return h('button', { type: 'button', class: 'btn-secondary' + (o.cls ? ' ' + o.cls : ''), 'data-k': k, disabled: o.disabled, on: { click: onClick } }, o.ic ? icon(o.ic, 22) : null, label);
  }
  S.primary = primary; S.secondary = secondary; S.textBtn = textBtn;
  function iconBtn(ic, label, onClick, k, dot) {
    return h('button', { type: 'button', class: 'icon-btn', 'aria-label': label, 'data-k': k, on: { click: onClick } }, icon(ic, 24), dot ? h('span', { class: 'dot', 'aria-hidden': 'true' }) : null);
  }
  S.iconBtn = iconBtn;
  function subBar(title, back, action) {
    return h('div', { class: 'sub-bar' },
      iconBtn('chevL', '뒤로', back || B.back, 'back'),
      h('h1', { class: 'sub-title', tabindex: '-1' }, title),
      action || h('span', { class: 'sub-spacer' }));
  }
  function avatar(m) {
    return h('span', { class: 'avatar' + (m.me ? ' me' : ''), 'aria-hidden': 'true' }, m.ini || m.name.slice(0, 1));
  }
  function readinessIssues() {
    const r = B.state.readiness;
    return Object.keys(r).filter(k => r[k] !== 'ok').length;
  }
  S.readinessIssues = readinessIssues;

  /* 알람 카드: 일출 그라데이션 피부 + 어두운 시각 알약 + 스위치(개인=켜기, 그룹=내 참여). */
  function alarmCard(al, opts) {
    opts = opts || {};
    const g = B.groupOf(al);
    const active = B.isActive(al);
    const time = B.fmtTime(al.hour, al.minute);
    const name = al.name || (al.kind === 'group' ? '그룹 알람' : '알람');
    const meta = [B.daysLabel(al.days)];
    if (g && !opts.inGroup) meta.push(g.name);
    const badges = [];
    if (al.kind === 'group' && !al.joined) badges.push(badge('참여 안 함', 'muted'));
    if (al.kind === 'personal' && !al.enabled) badges.push(badge('꺼짐', 'muted'));
    if (al.occ.state === 'snoozed' && al.occ.until) badges.push(badge('스누즈 중 · ' + B.fmtClock(new Date(al.occ.until)), 'warn', 'snooze'));
    if (al.sync === 'pending') badges.push(badge(al.kind === 'group' ? '초안 · 공유 대기' : '동기화 대기', 'warn'));
    if (al.remoteUnconfirmed) badges.push(badge('원격 미확인', 'warn', 'info'));
    if (al.tz !== B.state.settings.tz) badges.push(badge('다른 시간대', '', 'globe'));
    if (al.kind === 'group' && al.joined && al.dismissScope === 'group') badges.push(badge('해제 · 그룹 전체', '', 'users'));
    if (al.kind === 'group' && al.joined && al.snoozeScope === 'group') badges.push(badge('스누즈 · 그룹 전체', '', 'users'));
    const swLabel = al.kind === 'group' ? name + ' — 내 참여' : name + ' — 켜기';
    /* 모션: 하늘 피부는 별도 층(.al-sky > .al-skin)이라 켜고 끌 때 해처럼 뜨고 진다. 빛(.al-glow)은 켜기·추가 때만. */
    return h('article', { class: 'al-card sky-' + al.sky + (active ? '' : ' off'), 'data-id': al.id, 'data-flip': 'al-' + al.id },
      h('span', { class: 'al-sky', 'aria-hidden': 'true' }, h('span', { class: 'al-skin' }), h('span', { class: 'al-glow' })),
      h('button', {
        type: 'button', class: 'al-main', 'data-k': 'card-' + al.id,
        'aria-label': time + ', ' + name + ', ' + B.daysSpoken(al.days) + (g ? ', ' + g.name + ' 그룹 알람' : ', 개인 알람') + '. 편집',
        on: { click: () => opts.web ? B.webOpenEdit(al.id) : B.go('edit', { id: al.id }) }
      },
      h('span', { class: 'al-time' }, time),
      h('span', { class: 'al-text' },
        h('span', { class: 'al-name' }, name),
        h('span', { class: 'al-meta' }, al.kind === 'group' ? icon('users', 14) : null, meta.join(' · ')))),
      sw({ on: active, label: swLabel, k: 'sw-' + al.id, onToggle: () => B.toggleAlarm(al.id) }),
      badges.length ? h('div', { class: 'al-badges' }, badges) : null);
  }
  S.alarmCard = alarmCard;

  function skyStars(cls) {
    return h('div', { class: 'stars' + (cls ? ' ' + cls : ''), 'aria-hidden': 'true' });
  }
  S.skyStars = skyStars;

  /* ── 첫 시작 ── */
  S.welcome = function () {
    const st = B.state;
    return { cls: 'scr-welcome', nav: false, darkTop: true, body: h('div', { class: 'welcome dark-scope' },
      skyStars('dense'),
      h('div', { class: 'welcome-top' }, B.logo(40), h('span', { class: 'wordmark' }, 'let’s alarm')),
      h('div', { class: 'welcome-copy' },
        h('h1', { class: 'display', tabindex: '-1' }, '같이 일어나는', h('br'), '아침을 만들어요'),
        h('p', { class: 'lead' }, '계정 없이 바로 알람을 쓸 수 있어요. 그룹 알람은 만 16세 이상 확인과 Google 로그인 뒤에 열려요.')),
      h('div', { class: 'welcome-actions' },
        h('div', { class: 'horizon-sun', 'aria-hidden': 'true' }),
        primary('바로 알람 만들기', () => { st.onboarded = true; B.go('edit', { id: 'new' }, { replace: true }); }, 'w-local', { ic: 'plus' }),
        secondary('계정·그룹으로 시작 (만 16세 이상)', () => B.openSheet('age', { then: 'today' }), 'w-account', { ic: 'users' }),
        textBtn('초대 링크를 받았어요', 'link', () => B.go('invite'), 'w-invite'),
        h('p', { class: 'fine' }, '생년월일·신분증은 받지 않아요. 16세 미만이어도 이 기기의 알람은 그대로 쓸 수 있어요.')))
    };
  };

  /* ── 오늘 ── */
  S.today = function () {
    const st = B.state;
    const up = B.upcoming();
    const next = up[0];
    const issues = readinessIssues();
    const snoozed = st.alarms.filter(a => a.occ.state === 'snoozed');
    const personal = st.alarms.filter(a => a.kind === 'personal');
    const group = st.alarms.filter(a => a.kind === 'group');
    const pendingFan = st.alarms.filter(a => a.pendingFanout).length;
    const now = new Date();
    let glow = 0.25;
    if (next) glow = Math.max(0.25, Math.min(1, 1 - (next.at - now) / (12 * 3600000)));

    const hero = h('section', { class: 'hero', 'aria-label': '다음 알람', style: { '--glow': glow.toFixed(2) } },
      skyStars(),
      h('div', { class: 'hero-horizon', 'aria-hidden': 'true' }),
      h('div', { class: 'top-bar' },
        h('div', { class: 'brand' }, B.logo(28), h('span', { class: 'wordmark sm' }, 'let’s alarm')),
        h('div', { class: 'top-actions' },
          iconBtn('plus', '알람 추가', () => B.go('edit', { id: 'new' }), 'add-top'),
          iconBtn('gear', issues ? '설정·기기 준비 상태, 확인 필요 ' + issues + '개' : '설정·기기 준비 상태', () => B.go('settings'), 'settings', issues > 0))),
      next
        ? h('div', { class: 'hero-copy' },
          h('p', { class: 'kicker' }, '다음 알람 · ' + B.relDay(next.at) + ' ' + B.fmtClock(next.at)),
          h('h1', { class: 'countdown', tabindex: '-1', 'data-live': 'countdown' }, B.countdown(next.at - now) + ' 후 울려요'),
          h('p', { class: 'hero-sub' },
            (next.a.name || '알람') + (next.a.kind === 'group' ? ' · ' + (B.groupOf(next.a) || {}).name : ' · 개인') +
            ' · 울릴 기기 ' + st.devices.filter(d => d.kind === 'android' && d.receive).length + '대'))
        : h('div', { class: 'hero-copy' },
          h('p', { class: 'kicker' }, '오늘'),
          h('h1', { class: 'countdown', tabindex: '-1' }, '예정된 알람이 없어요'),
          h('p', { class: 'hero-sub' }, '알람을 켜거나 새로 만들어 보세요.')),
      h('div', { class: 'hero-chips' },
        h('button', { type: 'button', class: 'chip-ready' + (issues ? ' warn' : ''), 'data-k': 'ready-chip', on: { click: () => B.go('settings') } },
          icon(issues ? 'alert' : 'shield', 18), issues ? '울림 준비 · ' + issues + '개 확인 필요' : '울림 준비 완료'),
        !st.online ? h('span', { class: 'chip-off' }, icon('wifiOff', 18), '오프라인') : null));

    const list = h('div', { class: 'today-list' });
    if (!st.online) {
      list.appendChild(note('warn', 'wifiOff', h('strong', null, '오프라인이에요. '),
        '이 기기에 예약된 알람은 그대로 울려요. ' + (pendingFan ? '그룹 전달 ' + pendingFan + '건은 연결되면 시도해요.' : '그룹 일정 변경은 초안으로만 저장돼요.')));
    }
    snoozed.forEach(a => {
      list.appendChild(h('div', { class: 'snooze-strip', 'data-flip': 'ss-' + a.id },
        icon('snooze', 22),
        h('div', { class: 'ss-text' },
          h('strong', null, (a.name || '알람') + ' 스누즈 중'),
          h('span', null, B.fmtClock(new Date(a.occ.until)) + '에 다시 울려요 · 남은 스누즈 ' + (3 - a.occ.snoozeCount) + '회')),
        h('button', { type: 'button', class: 'btn-chip', 'data-k': 'rering-' + a.id, on: { click: () => B.ring(a.id) } }, '지금 다시 울리기')));
    });
    if (!st.alarms.length) {
      list.appendChild(h('div', { class: 'empty' },
        h('div', { class: 'empty-sun', 'aria-hidden': 'true' }),
        h('p', { class: 'empty-title' }, '첫 알람을 만들어 보세요'),
        h('p', { class: 'empty-sub' }, '로그인 없이 이 기기에 바로 저장돼요.'),
        primary('알람 만들기', () => B.go('edit', { id: 'new' }), 'empty-add', { ic: 'plus' })));
    }
    if (group.length) {
      list.appendChild(section('그룹 알람',
        textBtn('함께 보기', 'chevR', () => B.go('together'), 'to-together', 'trail'),
        h('p', { class: 'sec-hint' }, '스위치는 ‘내 참여’예요. 그룹에 가입해도 알람은 직접 켜야 울려요.'),
        h('div', { class: 'card-stack' }, group.sort(byTime).map(a => alarmCard(a)))));
    }
    if (personal.length) {
      list.appendChild(section('내 알람',
        textBtn('추가', 'plus', () => B.go('edit', { id: 'new' }), 'add-sec', 'trail'),
        h('div', { class: 'card-stack' }, personal.sort(byTime).map(a => alarmCard(a)))));
    }
    return { cls: 'scr-today', nav: 'today', body: h('div', { class: 'today' }, hero, list) };
  };
  function byTime(a, b) { return (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute); }

  /* ── 알람 편집(보라 그라데이션 하단 시트) ── */
  S.edit = function () {
    const st = B.state;
    const d = B.draft;
    if (!d) return S.today();
    const isNew = d._new;
    const defEditable = isNew || B.canEditDef(d);
    const g = d.kind === 'group' ? B.groupOf(d) : null;
    const adminGroups = st.groups.filter(x => x.role === 'owner' || x.role === 'admin');
    const upd = (fn) => { fn(d); B.render(); };

    const head = h('div', { class: 'sheet-head' },
      h('button', { type: 'button', class: 'btn-text', 'data-k': 'e-cancel', on: { click: () => B.cancelEdit() } }, '취소'),
      h('h1', { class: 'sheet-title', tabindex: '-1' }, isNew ? '새 알람' : '알람 편집'),
      h('button', { type: 'button', class: 'btn-text strong', 'data-k': 'e-save-top', on: { click: () => B.saveEdit() } }, '저장'));

    const nameCard = h('div', { class: 'e-card' },
      h('label', { class: 'e-label', for: 'e-name' }, '이름'),
      h('input', { id: 'e-name', class: 'e-input', type: 'text', maxlength: '40', autocomplete: 'off', placeholder: '예: 출근 준비',
        value: d.name, disabled: !defEditable, 'data-k': 'e-name', on: { input: (e) => { d.name = e.target.value; } } }));

    const step = (field, delta) => upd(x => {
      if (field === 'h') x.hour = (x.hour + delta + 24) % 24;
      else x.minute = (x.minute + delta + 60) % 60;
    });
    const numIn = (field) => h('input', {
      class: 'time-num', type: 'number', inputmode: 'numeric', min: '0', max: field === 'h' ? '23' : '59',
      value: B.pad(field === 'h' ? d.hour : d.minute), 'aria-label': field === 'h' ? '시' : '분', 'data-k': 'e-' + field,
      disabled: !defEditable,
      on: { change: (e) => {
        let v = parseInt(e.target.value, 10);
        if (isNaN(v)) v = 0;
        v = Math.max(0, Math.min(field === 'h' ? 23 : 59, v));
        upd(x => { if (field === 'h') x.hour = v; else x.minute = v; });
      } }
    });
    const col = (field, label) => h('div', { class: 'time-col' },
      h('button', { type: 'button', class: 'step', 'aria-label': label + ' 올리기', 'data-k': 'up-' + field, disabled: !defEditable, on: { click: () => step(field, field === 'h' ? 1 : 5) } }, icon('chevU', 24)),
      numIn(field),
      h('button', { type: 'button', class: 'step', 'aria-label': label + ' 내리기', 'data-k': 'dn-' + field, disabled: !defEditable, on: { click: () => step(field, field === 'h' ? -1 : -5) } }, icon('chevD', 24)));
    const nx = B.nextN(d, 3);
    const timeCard = h('div', { class: 'e-card e-time' },
      h('p', { class: 'e-label' }, '울릴 시각 (24시간)'),
      h('div', { class: 'time-row' }, col('h', '시'), h('span', { class: 'time-colon', 'aria-hidden': 'true' }, ':'), col('m', '분')),
      h('p', { class: 'e-next' }, nx[0] ? B.relDay(nx[0]) + ' ' + B.fmtClock(nx[0]) + ' · ' + B.countdown(nx[0] - new Date()) + ' 후' : '반복 요일을 고르세요'),
      !defEditable ? note('lock', 'lock', '그룹 일정(시각·요일·이름·시간대)은 관리자만 바꿀 수 있어요. 아래 ‘내 설정’은 바꿀 수 있어요.') : null);

    const dayBtns = h('div', { class: 'days', role: 'group', 'aria-label': '반복 요일' },
      [0, 1, 2, 3, 4, 5, 6].map(i => {
        const on = d.days.indexOf(i) >= 0;
        return h('button', {
          type: 'button', class: 'day' + (on ? ' on' : '') + (i === 0 ? ' sun' : ''), 'aria-pressed': String(on), 'aria-label': B.DAY_FULL[i],
          'data-k': 'day-' + i, disabled: !defEditable,
          on: { click: () => upd(x => { x.days = on ? x.days.filter(v => v !== i) : x.days.concat(i); }) }
        }, B.DAY[i]);
      }));
    const presets = [['매일', [0, 1, 2, 3, 4, 5, 6]], ['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['한 번', []]];
    const repeatCard = h('div', { class: 'e-card' },
      h('p', { class: 'e-label', id: 'rep-l' }, '반복 · ' + B.daysLabel(d.days)),
      dayBtns,
      h('div', { class: 'preset-row' }, presets.map(([l, v]) =>
        h('button', { type: 'button', class: 'btn-chip' + (v.slice().sort().join() === d.days.slice().sort().join() ? ' sel' : ''), 'data-k': 'pre-' + l, disabled: !defEditable,
          'aria-pressed': String(v.slice().sort().join() === d.days.slice().sort().join()),
          on: { click: () => upd(x => { x.days = v.slice(); }) } }, l))),
      h('div', { class: 'e-row' },
        h('label', { class: 'e-row-label', for: 'e-tz' }, icon('globe', 20), '시간대'),
        h('select', { id: 'e-tz', class: 'e-select', 'data-k': 'e-tz', disabled: !defEditable, on: { change: (e) => upd(x => { x.tz = e.target.value; }) } },
          B.ZONES.map(([v, l]) => h('option', { value: v, selected: v === d.tz }, l)))),
      d.tz !== st.settings.tz ? h('p', { class: 'e-help' }, '기기 시간대와 달라요. 다음 울림은 shared가 이 시간대 기준으로 계산해 내 시간으로 보여줘요(시안은 단순 표시).') : null);

    let kindCard;
    if (isNew) {
      const loginOk = st.loggedIn;
      kindCard = h('div', { class: 'e-card' },
        h('p', { class: 'e-label', id: 'kind-l' }, '종류'),
        seg({ label: '알람 종류', value: d.kind, k: 'kind', options: [
          { v: 'personal', label: '개인 · 내 기기' },
          { v: 'group', label: '그룹', disabled: !loginOk || !adminGroups.length }
        ], onChange: (v) => upd(x => {
          x.kind = v;
          if (v === 'group') { x.groupId = adminGroups[0].id; x.joined = false; } else { x.groupId = null; x.dismissScope = 'self'; x.snoozeScope = 'self'; x.allowRemoteDismiss = false; x.allowRemoteSnooze = false; }
        }) }),
        !loginOk ? h('div', { class: 'e-inline' },
          h('p', { class: 'e-help' }, '그룹 알람은 만 16세 이상 확인과 Google 로그인 뒤 쓸 수 있어요.'),
          textBtn('계정으로 시작', 'chevR', () => B.openSheet('age', {}), 'kind-login', 'trail')) : null,
        loginOk && !adminGroups.length ? h('p', { class: 'e-help' }, '그룹 알람은 그룹의 소유자·관리자만 만들 수 있어요.') : null,
        d.kind === 'group' ? h('div', { class: 'e-row' },
          h('label', { class: 'e-row-label', for: 'e-group' }, icon('users', 20), '그룹'),
          h('select', { id: 'e-group', class: 'e-select', 'data-k': 'e-group', on: { change: (e) => upd(x => { x.groupId = e.target.value; }) } },
            adminGroups.map(x => h('option', { value: x.id, selected: x.id === d.groupId }, x.name)))) : null,
        d.kind === 'group' ? h('p', { class: 'e-help' }, '시각·요일·이름은 그룹 공통이고, 참여·소리·스누즈·해제 범위는 멤버마다 따로 정해요. 작성자도 참여는 기본 꺼짐이에요.') : null);
    } else {
      kindCard = h('div', { class: 'e-card e-kind-static' },
        icon(d.kind === 'group' ? 'users' : 'phone', 22),
        h('div', null,
          h('p', { class: 'e-strong' }, d.kind === 'group' ? '그룹 알람 · ' + (g ? g.name : '') : '개인 알람'),
          h('p', { class: 'e-help' }, d.kind === 'group' ? '관리: ' + (g ? g.admin : '') + ' · 개정 r' + d.revision + ' · 내 설정은 나에게만 적용돼요' : '그룹에 보이지 않아요 · ' + (st.loggedIn ? '내 알람 기기에 동기화' : '이 기기에만 저장'))));
    }

    const skyCard = h('div', { class: 'e-card' },
      h('p', { class: 'e-label', id: 'sky-l' }, '카드 하늘'),
      h('div', { class: 'sky-pick', role: 'radiogroup', 'aria-labelledby': 'sky-l' },
        B.SKIES.map(s => {
          const sel = d.sky === s.id;
          return h('button', { type: 'button', class: 'sky-opt' + (sel ? ' sel' : ''), role: 'radio', 'aria-checked': String(sel), tabindex: sel ? 0 : -1,
            'data-k': 'sky-' + s.id, on: { click: () => upd(x => { x.sky = s.id; }), keydown: radioKeys } },
          h('span', { class: 'sky-dot sky-' + s.id, 'aria-hidden': 'true' }), h('span', { class: 'sky-name' }, s.name));
        })),
      h('p', { class: 'e-help' }, '목록에서 알람을 구분하는 색이에요. 내 화면에만 적용돼요.'));

    const soundCard = h('div', { class: 'e-card' },
      h('p', { class: 'e-label' }, '이 기기의 소리 · 스누즈'),
      seg({ label: '울림 방식', value: d.sound, k: 'snd', options: [
        { v: 'both', label: '소리+진동' }, { v: 'sound', label: '소리' }, { v: 'vibrate', label: '진동' }],
      onChange: (v) => upd(x => { x.sound = v; }) }),
      seg({ label: '스누즈 간격', value: d.snoozeMin, k: 'snz', cls: 'mt', options: [
        { v: 5, label: '5분' }, { v: 10, label: '10분' }, { v: 15, label: '15분' }],
      onChange: (v) => upd(x => { x.snoozeMin = v; }) }),
      h('p', { class: 'e-help' }, '한 회차에 스누즈는 최대 3번이에요. 울림은 10분 동안 응답이 없으면 자동으로 멈춰요.'));

    let mine = null;
    if (d.kind === 'group') {
      const consent = (type) => {
        const key = type === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
        const on = d[key];
        return h('div', { class: 'e-switch-row' },
          h('div', { class: 'esr-text' },
            h('p', { class: 'e-strong', id: 'c-' + type }, type === 'dismiss' ? '다른 멤버의 해제 받기' : '다른 멤버의 스누즈 받기'),
            h('p', { class: 'e-help' }, type === 'dismiss'
              ? '켜면 다른 멤버가 ‘그룹 전체 해제’를 할 때 내 알람도 멈춰요. 늦잠 위험이 있어요.'
              : '내 알람이 지금 울리는 중일 때만 적용돼요. 원격 스누즈는 회차당 최대 2번, 내가 직접 할 1번은 항상 남겨요. 같은 사람은 60초에 한 번.')),
          sw({ on, label: type === 'dismiss' ? '다른 멤버의 해제 받기' : '다른 멤버의 스누즈 받기', k: 'c-' + type,
            onToggle: () => on ? B.revokeConsent(type) : B.openSheet('consent', { type }) }));
      };
      mine = h('div', { class: 'e-card e-mine' },
        h('p', { class: 'e-label' }, '내 설정 · 나에게만 적용'),
        h('div', { class: 'e-switch-row' },
          h('div', { class: 'esr-text' },
            h('p', { class: 'e-strong' }, '이 알람에 참여'),
            h('p', { class: 'e-help' }, '참여해야 내 기기에서 울려요. 그룹 일정이 바뀌어도 참여는 유지되고 변경을 알려드려요.')),
          sw({ on: d.joined, label: '이 알람에 참여', k: 'e-join', onToggle: () => upd(x => { x.joined = !x.joined; }) })),
        h('p', { class: 'e-sub-label', id: 'ds-l' }, '내가 해제할 때'),
        seg({ label: '내가 해제할 때 범위', value: d.dismissScope, k: 'ds', options: [
          { v: 'self', label: '내 기기만' },
          { v: 'group', label: '그룹 전체', disabled: !d.allowRemoteDismiss, describedby: d.allowRemoteDismiss ? null : 'ds-why' }],
        onChange: (v) => upd(x => { x.dismissScope = v; }) }),
        !d.allowRemoteDismiss ? h('p', { class: 'e-help', id: 'ds-why' }, '‘그룹 전체’는 아래 ‘다른 멤버의 해제 받기’를 켠 사람만 쓸 수 있어요.') : null,
        h('p', { class: 'e-sub-label' }, '내가 스누즈할 때'),
        seg({ label: '내가 스누즈할 때 범위', value: d.snoozeScope, k: 'ss', options: [
          { v: 'self', label: '내 기기만' },
          { v: 'group', label: '그룹 전체', disabled: !d.allowRemoteSnooze, describedby: d.allowRemoteSnooze ? null : 'ss-why' }],
        onChange: (v) => upd(x => { x.snoozeScope = v; }) }),
        !d.allowRemoteSnooze ? h('p', { class: 'e-help', id: 'ss-why' }, '‘그룹 전체’는 아래 ‘다른 멤버의 스누즈 받기’를 켠 사람만 쓸 수 있어요.') : null,
        note('info', 'users', '‘그룹 전체’는 이 알람에 참여하고 같은 받기 동의를 켠 멤버에게만 전달돼요. 모두에게 바로 적용된다는 보장은 없어요.'),
        h('div', { class: 'e-divider', role: 'presentation' }),
        consent('dismiss'),
        consent('snooze'),
        h('p', { class: 'e-help' }, '받기 동의는 둘 다 기본 꺼짐이에요. 끄면 이 기기에서 바로 차단되지만, 꺼진 사실이 닿기 전의 오프라인 기기에는 이미 받은 명령이 적용될 수 있어요.'));
    }

    const devs = st.devices.filter(x => x.kind === 'android' && x.receive);
    const willRing = B.isActive(d);
    const preview = h('div', { class: 'e-card e-preview' },
      h('p', { class: 'e-label' }, '다음 울림'),
      willRing && nx.length
        ? h('ol', { class: 'next-list' }, nx.map((t, i) => h('li', null,
          h('span', { class: 'nl-day' }, B.relDay(t)), h('span', { class: 'nl-time' }, B.fmtClock(t)), i === 0 ? h('span', { class: 'nl-in' }, B.countdown(t - new Date()) + ' 후') : null)))
        : h('p', { class: 'e-help' }, d.kind === 'group' ? '참여하지 않아 내 기기에서는 울리지 않아요.' : '꺼져 있어 울리지 않아요.'),
      willRing ? h('p', { class: 'e-devs' }, icon('phone', 18), '울릴 기기: ' + devs.map(x => x.name + (x.me ? ' (이 기기)' : '')).join(', ')) : null,
      !st.online && d.kind === 'group' && defEditable ? note('warn', 'wifiOff', '오프라인이라 그룹 일정은 초안으로만 저장돼요. 서버가 확정하기 전에는 ‘공유 완료’로 표시하지 않아요.') : null);

    const foot = h('div', { class: 'sheet-foot' },
      primary('저장', () => B.saveEdit(), 'e-save'),
      !isNew && defEditable ? textBtn(d.kind === 'group' ? '그룹 알람 삭제' : '알람 삭제', 'trash', () => B.deleteAlarm(d.id), 'e-del', 'danger') : null);

    return { cls: 'scr-edit', nav: false, sheet: true, body: h('div', { class: 'edit-sheet sheet-scope', role: 'form', 'aria-label': isNew ? '새 알람' : '알람 편집' },
      h('div', { class: 'grabber', 'aria-hidden': 'true' }), head,
      h('div', { class: 'sheet-body' }, nameCard, timeCard, repeatCard, kindCard, mine, soundCard, skyCard, preview, foot)) };
  };

  /* ── 울림 화면 ── */
  S.ring = function () {
    const st = B.state;
    const r = st.ringing;
    const al = r && (r.test ? r.testAlarm : B.alarmById(r.alarmId));
    if (!al) return S.today();
    const g = al.kind === 'group' ? B.groupOf(al) : null;
    const locked = st.locked;
    const now = new Date();
    const left = Math.max(0, 600 - Math.floor((Date.now() - r.start) / 1000));
    const used = al.occ.snoozeCount || 0;
    const canSnooze = used < 3;
    const dScope = g && al.dismissScope === 'group' ? 'group' : 'self';
    const sScope = g && al.snoozeScope === 'group' ? 'group' : 'self';
    const scopeLabel = (s) => s === 'group' ? '그룹 전체 (동의한 멤버만)' : '내 기기만';
    const name = locked ? '알람' : (al.name || '알람');
    let groupNote = null;
    if (!locked && (dScope === 'group' || sScope === 'group')) {
      groupNote = st.online
        ? '그룹 전달은 받기 동의를 켠 참여 멤버에게만 시도해요. 원격 스누즈는 지금 울리는 멤버에게만, 바로 적용된다는 보장은 없어요.'
        : '오프라인이에요. 이 기기는 바로 멈추고, 그룹 전달은 연결되면 시도해요(미확인으로 표시).';
    }
    return { cls: 'scr-ring', nav: false, full: true, body: h('div', {
      class: 'ring dark-scope', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-time', 'aria-describedby': 'ring-name' },
    h('div', { class: 'ring-night', 'aria-hidden': 'true' }),
    skyStars('dense'),
    h('div', { class: 'ring-top' },
      h('span', { class: 'ring-chip' }, icon('bell', 18), r.test ? '시험 울림' : '지금 울리는 중'),
      g && !locked ? h('span', { class: 'ring-chip ghost' }, icon('users', 18), g.name) : null,
      locked ? h('span', { class: 'ring-chip ghost' }, icon('lock', 18), '잠금 화면') : null),
    h('div', { class: 'ring-clock' },
      h('h1', { class: 'ring-time', id: 'ring-time', tabindex: '-1' }, r.test ? B.fmtClock(now) : B.fmtTime(al.hour, al.minute)),
      h('p', { class: 'ring-date' }, B.dateLong(now)),
      h('p', { class: 'ring-name', id: 'ring-name' }, name),
      locked ? h('p', { class: 'ring-lockhint' }, '잠금을 풀면 그룹·범위 정보를 볼 수 있어요') : null,
      h('div', { class: 'autostop' },
        h('div', { class: 'as-bar', 'aria-hidden': 'true' }, h('span', { class: 'as-fill', 'data-live': 'asfill', style: { transform: 'scaleX(' + (left / 600).toFixed(4) + ')' } })),
        h('p', { class: 'as-text', 'data-live': 'autostop' }, Math.floor(left / 60) + ':' + B.pad(left % 60) + ' 뒤 자동으로 멈춰요 · 미응답으로 기록'))),
    h('div', { class: 'ring-actions' },
      h('div', { class: 'horizon-sun', 'aria-hidden': 'true' }),
      h('button', { type: 'button', class: 'ring-dismiss', 'data-k': 'r-dismiss', on: { click: () => B.act('dismiss', dScope) } },
        h('span', { class: 'rb-main' }, '해제'),
        h('span', { class: 'rb-sub' }, locked ? '범위 · 잠금 해제 후 표시' : '범위 · ' + scopeLabel(dScope))),
      h('button', { type: 'button', class: 'ring-snooze', 'data-k': 'r-snooze', disabled: !canSnooze, on: { click: () => B.act('snooze', sScope) } },
        h('span', { class: 'rb-main' }, icon('snooze', 22), canSnooze ? al.snoozeMin + '분 스누즈' : '스누즈를 모두 썼어요'),
        h('span', { class: 'rb-sub' },
          (locked ? '범위 · 잠금 해제 후 표시' : '범위 · ' + scopeLabel(sScope)) + ' · ',
          h('span', { class: 'snz-dots', 'aria-label': '남은 스누즈 ' + (3 - used) + '회' },
            [0, 1, 2].map(i => h('span', { class: 'sd' + (i < 3 - used ? ' on' : ''), 'aria-hidden': 'true' }))),
          h('span', { 'aria-hidden': 'true' }, ' 남은 ' + (3 - used) + '회'))),
      h('button', { type: 'button', class: 'ring-escape', 'data-k': 'r-device', on: { click: () => B.act('dismiss', 'device') } }, '이 기기만 해제'),
      groupNote ? h('p', { class: 'ring-note' }, groupNote) : null)) };
  };

  /* ── 함께 ── */
  S.together = function () {
    const st = B.state;
    const body = h('div', { class: 'tab-page' });
    const joinedCount = st.alarms.filter(a => a.kind === 'group' && a.joined).length;
    body.appendChild(h('div', { class: 'page-head' },
      skyStars('faint'),
      h('div', { class: 'ph-row' },
        h('h1', { class: 'display', tabindex: '-1' }, '함께'),
        st.loggedIn ? iconBtn('plus', '새 그룹 만들기', () => B.openSheet('newGroup', {}), 'new-group') : null),
      h('p', { class: 'page-sub' }, st.loggedIn ? '그룹 ' + st.groups.length + '개 · 내가 참여 중인 그룹 알람 ' + joinedCount + '개' : '가족·친구와 같은 시각에 일어나요')));
    st.invites.forEach(inv => {
      body.appendChild(h('div', { class: 'invite-card' },
        h('div', { class: 'ic-top' }, B.constellation(inv.groupId, inv.memberCount, 52),
          h('div', null,
            h('p', { class: 'ic-kicker' }, '받은 초대'),
            h('p', { class: 'ic-title' }, inv.inviter + '님이 ‘' + inv.name + '’에 초대했어요'),
            h('p', { class: 'ic-sub' }, '멤버 ' + inv.memberCount + '명 · ' + inv.expiresDays + '일 후 만료'))),
        h('button', { type: 'button', class: 'btn-cream', 'data-k': 'inv-' + inv.id, on: { click: () => B.go('invite', { id: inv.id }) } }, '미리보기')));
    });
    if (!st.loggedIn) {
      body.appendChild(h('div', { class: 'sec-card empty-group' },
        B.constellation('empty', 5, 96),
        h('p', { class: 'empty-title' }, '그룹은 계정이 있어야 써요'),
        h('p', { class: 'empty-sub' }, '만 16세 이상인지 직접 확인한 뒤 Google로 로그인해요. 생년월일·신분증은 받지 않아요.'),
        primary('계정으로 시작', () => B.openSheet('age', {}), 'g-login')));
    } else {
      st.groups.forEach(g => {
        const als = st.alarms.filter(a => a.groupId === g.id);
        const joined = als.filter(a => a.joined).length;
        const nextAl = als.filter(a => a.joined).map(a => ({ a, at: B.nextOccurrence(a) })).filter(x => x.at).sort((x, y) => x.at - y.at)[0];
        const me = g.members.find(m => m.me);
        body.appendChild(h('article', { class: 'group-card', 'data-flip': 'gc-' + g.id },
          h('button', { type: 'button', class: 'gc-main', 'data-k': 'grp-' + g.id, on: { click: () => B.go('group', { id: g.id }) },
            'aria-label': g.name + ', 멤버 ' + g.members.length + '명, 알람 ' + als.length + '개 중 ' + joined + '개 참여. 자세히' },
          B.constellation(g.id, g.members.length, 56),
          h('span', { class: 'gc-text' },
            h('span', { class: 'gc-name' }, g.name),
            h('span', { class: 'gc-meta' }, '멤버 ' + g.members.length + '명 · 나: ' + roleName(me ? me.role : 'member'))),
          icon('chevR', 22, 'gc-chev')),
          h('div', { class: 'gc-next sky-' + (nextAl ? nextAl.a.sky : 'none') },
            nextAl
              ? [h('span', { class: 'al-time sm' }, B.fmtTime(nextAl.a.hour, nextAl.a.minute)), h('span', { class: 'gcn-text' }, (nextAl.a.name || '그룹 알람') + ' · ' + B.relDay(nextAl.at))]
              : h('span', { class: 'gcn-text' }, '참여 중인 알람이 없어요')),
          h('p', { class: 'gc-foot' }, '알람 ' + als.length + '개 중 ' + joined + '개 참여 · 내 응답 공개 ' + (g.shareResponse ? '켜짐' : '꺼짐'))));
      });
    }
    return { cls: 'scr-together', nav: 'together', body };
  };
  function roleName(r) { return r === 'owner' ? '소유자' : r === 'admin' ? '관리자' : '멤버'; }
  S.roleName = roleName;

  /* ── 그룹 상세 ── */
  S.respChip = respChip;
  function respChip(resp) {
    switch (resp.type) {
      case 'dismiss': return badge('해제함 · ' + resp.at, 'ok', 'check');
      case 'snooze': return badge('스누즈 ' + resp.n + '회 · ' + resp.at, 'warn', 'snooze');
      case 'ringing': return badge('울리는 중 · ' + resp.at + ' 기기 보고', 'lav', 'bell');
      case 'applied': return badge('그룹 명령 적용 · ' + resp.by + '님의 해제', 'outline', 'users');
      case 'appliedSnooze': return badge('그룹 명령 적용 · ' + resp.by + '님의 스누즈', 'outline', 'users');
      case 'pending': return badge('전달 중…', 'outline');
      case 'missed': return badge('자동 종료 · ' + resp.at, 'muted');
      default: return badge('아직 기록 없음', 'muted');
    }
  }
  S.group = function (params) {
    const st = B.state;
    const g = st.groups.find(x => x.id === params.id);
    if (!g) return S.together();
    const als = st.alarms.filter(a => a.groupId === g.id);
    const rd = g.round && B.alarmById(g.round.alarmId);
    const isAdmin = g.role === 'owner' || g.role === 'admin';
    const visible = g.members.filter(m => !m.me && m.share);
    const hidden = g.members.filter(m => !m.me && !m.share).length;
    const me = g.members.find(m => m.me);
    const updatedMin = g.round ? Math.max(0, Math.round((Date.now() - g.round.updated) / 60000)) : 0;

    const roundRows = [];
    if (me) {
      const myResp = g.round && g.round.resp.me;
      roundRows.push(h('li', { class: 'm-row' }, avatar(me),
        h('span', { class: 'm-name' }, me.name, h('span', { class: 'm-role' }, ' · 나')),
        g.shareResponse ? respChip(myResp || {}) : badge('공개 안 함 · 내 기록에만', 'muted', 'eyeOff')));
    }
    visible.forEach(m => {
      roundRows.push(h('li', { class: 'm-row' }, avatar(m),
        h('span', { class: 'm-name' }, m.name, m.role !== 'member' ? h('span', { class: 'm-role' }, ' · ' + roleName(m.role)) : null),
        respChip((g.round && g.round.resp[m.id]) || {})));
    });
    if (hidden) {
      roundRows.push(h('li', { class: 'm-row hidden-row' },
        h('span', { class: 'avatar ghost', 'aria-hidden': 'true' }, icon('eyeOff', 18)),
        h('span', { class: 'm-name' }, hidden + '명 · 현황 비공개'),
        h('span', { class: 'm-help' }, '공개를 켠 멤버만 보여요')));
    }

    return { cls: 'scr-group', nav: 'together', body: h('div', { class: 'tab-page' },
      subBar(g.name, () => B.go('together'), iconBtn('link', '초대 링크 만들기', () => B.openSheet('inviteLink', { groupId: g.id }), 'inv-link')),
      h('div', { class: 'group-hero' },
        skyStars('faint'),
        B.constellation(g.id, g.members.length, 112),
        h('p', { class: 'gh-meta' }, '멤버 ' + g.members.length + '명 · 관리 ' + g.admin + ' · 나: ' + roleName(g.role))),
      rd ? section('현재 회차', h('span', { class: 'sec-meta' }, '업데이트 ' + (updatedMin < 1 ? '방금' : updatedMin < 60 ? updatedMin + '분 전' : Math.round(updatedMin / 60) + '시간 전')),
        h('div', { class: 'round-head sky-' + rd.sky },
          h('span', { class: 'al-time sm' }, B.fmtTime(rd.hour, rd.minute)),
          h('span', { class: 'gcn-text' }, (rd.name || '그룹 알람') + ' · 오늘')),
        h('ul', { class: 'm-list', 'aria-label': '멤버별 응답' }, roundRows),
        h('p', { class: 'sec-hint' }, '본인이 직접 한 해제·스누즈와 ‘그룹 명령 적용’을 구분해요. 기기 울림은 최근 실행 보고가 있을 때만 표시해요.')) : null,
      section('이 그룹의 알람',
        isAdmin ? textBtn('추가', 'plus', () => B.go('edit', { id: 'new', group: g.id }), 'g-add', 'trail') : null,
        h('p', { class: 'sec-hint' }, '스위치는 ‘내 참여’예요. 켠 알람만 내 기기에서 울려요.'),
        h('div', { class: 'card-stack' }, als.length ? als.sort(byTime).map(a => alarmCard(a, { inGroup: true })) : h('p', { class: 'e-help' }, '아직 알람이 없어요.'))),
      section('내 공개 설정', null,
        h('div', { class: 'e-switch-row' },
          h('div', { class: 'esr-text' },
            h('p', { class: 'e-strong' }, '내 해제·스누즈를 그룹에 공개'),
            h('p', { class: 'e-help' }, '기본 꺼짐. 받기 동의와는 별개예요. 끄면 지난 기록도 그룹 화면에서 숨겨요.')),
          sw({ on: g.shareResponse, label: '내 해제·스누즈를 그룹에 공개', k: 'share-' + g.id,
            onToggle: () => g.shareResponse ? B.setShare(g.id, false) : B.openSheet('share', { groupId: g.id }) }))),
      h('div', { class: 'page-foot' }, textBtn('그룹 나가기', 'logout', () => B.openSheet('leave', { groupId: g.id }), 'leave-' + g.id, 'danger'))) };
  };

  /* ── 초대 미리보기 ── */
  S.invite = function (params) {
    const st = B.state;
    const inv = st.invites.find(x => x.id === params.id) || st.invites[0];
    if (!inv) {
      return { cls: 'scr-invite', nav: false, body: h('div', { class: 'tab-page' }, subBar('초대', () => B.go(st.onboarded ? 'together' : 'welcome')),
        h('div', { class: 'sec-card' }, h('p', { class: 'empty-title' }, '열린 초대가 없어요'), h('p', { class: 'empty-sub' }, '만료되었거나 이미 가입한 초대예요.'))) };
    }
    const nameInput = h('input', { id: 'inv-name', class: 'e-input', type: 'text', maxlength: '20', value: B.inviteName != null ? B.inviteName : (st.user ? st.user.name : ''),
      'data-k': 'inv-name', autocomplete: 'off', on: { input: (e) => { B.inviteName = e.target.value; } } });
    return { cls: 'scr-invite', nav: false, darkTop: true, body: h('div', { class: 'invite' },
      h('div', { class: 'invite-sky dark-scope' }, skyStars('dense'),
        h('div', { class: 'inv-bar' }, iconBtn('x', '닫기', () => B.go(st.onboarded ? 'together' : 'welcome'), 'inv-close')),
        B.constellation(inv.groupId, inv.memberCount, 120),
        h('p', { class: 'kicker' }, '초대 미리보기'),
        h('h1', { class: 'display', tabindex: '-1' }, inv.name),
        h('p', { class: 'page-sub' }, inv.inviter + '님이 초대했어요 · 멤버 ' + inv.memberCount + '명 · ' + inv.expiresDays + '일 후 만료')),
      h('div', { class: 'invite-body' },
        section('가입하면 그룹에 보이는 것', null,
          h('ul', { class: 'bullets' }, inv.shares.map(t => h('li', null, icon('check', 18), t))),
          h('p', { class: 'sec-hint' }, '수면 상태·위치·다른 그룹 정보는 공유하지 않아요. 응답 공개는 기본 꺼짐이에요.')),
        section('그룹의 알람 ' + inv.alarms.length + '개', null,
          h('div', { class: 'card-stack' }, inv.alarms.map(a => h('div', { class: 'mini-skin sky-' + a.sky },
            h('span', { class: 'al-time sm' }, B.fmtTime(a.hour, a.minute)),
            h('span', { class: 'gcn-text' }, a.name + ' · ' + B.daysLabel(a.days))))),
          note('info', 'bell', '가입해도 알람은 모두 꺼진 상태로 시작해요. 링크를 연 것만으로는 가입되거나 울리지 않아요.')),
        h('div', { class: 'sec-card' },
          h('label', { class: 'e-label', for: 'inv-name' }, '그룹에 보일 내 이름'),
          nameInput),
        !st.loggedIn ? note('lock', 'key', '가입하려면 만 16세 이상 확인과 Google 로그인이 필요해요. 아니어도 이 기기의 알람은 계속 쓸 수 있어요.') : null,
        h('div', { class: 'stack-actions' },
          st.loggedIn
            ? primary('가입하기', () => B.joinInvite(inv.id), 'inv-join')
            : primary('만 16세 이상 확인하고 계속', () => B.openSheet('age', { then: 'invite', inviteId: inv.id }), 'inv-age'),
          secondary('지금은 안 할래요', () => B.go(st.onboarded ? 'together' : 'welcome'), 'inv-later')))) };
  };

  /* ── 가입 후 참여 선택 ── */
  S.join = function (params) {
    const st = B.state;
    const g = st.groups.find(x => x.id === params.id);
    if (!g) return S.together();
    const als = st.alarms.filter(a => a.groupId === g.id);
    return { cls: 'scr-join', nav: false, body: h('div', { class: 'tab-page' },
      h('div', { class: 'page-head' }, skyStars('faint'),
        h('p', { class: 'kicker' }, g.name + ' 가입 완료'),
        h('h1', { class: 'display', tabindex: '-1' }, '참여할 알람만 켜요'),
        h('p', { class: 'page-sub' }, '모두 꺼진 상태예요. 켠 알람만 내 기기에서 울리고, 해제·스누즈 범위는 기본 ‘내 기기만’이에요.')),
      h('div', { class: 'sec-card' }, h('div', { class: 'card-stack' }, als.map(a => alarmCard(a, { inGroup: true })))),
      h('div', { class: 'stack-actions' }, primary('완료', () => B.go('group', { id: g.id }, { replace: true }), 'join-done'))) };
  };

  /* ── 기록 ── */
  const RESULT = {
    dismiss: (e) => '해제 · ' + scopeText(e.scope),
    snooze: (e) => '스누즈 ' + e.n + '회째 · ' + e.min + '분 · ' + scopeText(e.scope),
    missed: () => '자동 종료 · 10분 동안 응답 없음',
    applied: (e) => '그룹 명령 적용 · ' + e.by + '님의 ' + e.action + ' (내 응답 아님)',
    unknown: () => '결과 미확인 · 기기 실행 보고 없음',
    testOk: () => '시험 울림 · 들렸다고 확인함',
    testFail: () => '시험 울림 · 들리지 않음 → 준비 상태 확인'
  };
  function scopeText(s) { return s === 'group' ? '그룹 전체(동의한 멤버)' : s === 'device' ? '이 기기만' : '내 기기만'; }
  const FILTERS = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['missed', '자동 종료'], ['applied', '그룹 명령'], ['unknown', '미확인']];
  const R_ICON = { dismiss: 'check', snooze: 'snooze', missed: 'bell', applied: 'users', unknown: 'info', testOk: 'check', testFail: 'alert' };
  S.history = function () {
    const st = B.state;
    const f = B.histFilter || 'all';
    const items = st.history.filter(e => f === 'all' || e.result === f).sort((a, b) => b.ts - a.ts);
    const byDay = new Map();
    items.forEach(e => {
      const d = new Date(e.ts);
      const key = d.toDateString();
      if (!byDay.has(key)) byDay.set(key, { d, list: [] });
      byDay.get(key).list.push(e);
    });
    const body = h('div', { class: 'tab-page' },
      h('div', { class: 'page-head' }, skyStars('faint'),
        h('h1', { class: 'display', tabindex: '-1' }, '기록'),
        h('p', { class: 'page-sub' }, '내가 한 해제·스누즈와 다른 멤버의 그룹 명령이 적용된 것을 구분해 보여요.')),
      h('div', { class: 'filters', role: 'radiogroup', 'aria-label': '기록 필터' }, FILTERS.map(([v, l]) =>
        h('button', { type: 'button', class: 'btn-chip' + (f === v ? ' sel' : ''), role: 'radio', 'aria-checked': String(f === v), tabindex: f === v ? 0 : -1,
          'data-k': 'hf-' + v, on: { click: () => { B.histFilter = v; B.render(); }, keydown: radioKeys } }, l))));
    if (!items.length) {
      body.appendChild(h('div', { class: 'sec-card' }, h('p', { class: 'empty-title' }, '표시할 기록이 없어요'), h('p', { class: 'empty-sub' }, '알람이 울리고 응답하면 여기에 남아요.')));
    }
    byDay.forEach(({ d, list }) => {
      const rel = B.relDay(d);
      body.appendChild(section(rel === '오늘' || rel === '어제' ? rel + ' · ' + B.dateLong(d) : B.dateLong(d), null,
        h('ul', { class: 'h-list' }, list.map(e => {
          const al = B.alarmById(e.alarmId);
          return h('li', { class: 'h-row r-' + e.result },
            h('span', { class: 'h-ic sky-' + (al ? al.sky : 'moon'), 'aria-hidden': 'true' }, icon(R_ICON[e.result] || 'info', 20)),
            h('span', { class: 'h-text' },
              h('span', { class: 'h-title' }, B.fmtClock(new Date(e.ts)) + ' · ' + e.name + (e.group ? ' (' + e.group + ')' : '')),
              h('span', { class: 'h-sub' }, (RESULT[e.result] || RESULT.unknown)(e))),
            h('span', { class: 'h-src' }, e.source));
        }))));
    });
    return { cls: 'scr-history', nav: 'history', body };
  };

  /* ── 설정·기기 ── */
  const READY = [
    ['exact', 'clock', '정확한 알람', '정해진 시각에 정확히 울리려면 필요해요.'],
    ['notif', 'bell', '알림', '울림 화면과 그룹 변경 알림을 보여줘요.'],
    ['fullscreen', 'expand', '전체 화면 알림', '잠금 화면 위에 울림 화면을 띄워요.'],
    ['volume', 'volume', '알람 음량', '알람 음량이 0이면 소리가 나지 않아요.'],
    ['battery', 'battery', '배터리 최적화 예외', '일부 제조사는 백그라운드 예약을 늦출 수 있어요.'],
    ['dnd', 'moon', '방해 금지 중 알람 허용', '방해 금지 모드에서도 알람은 울리게 해요.']
  ];
  const READY_TXT = { ok: '정상', ask: '허용 필요', limited: '제한됨', check: '확인 필요' };
  S.settings = function () {
    const st = B.state;
    const androids = st.devices.filter(d => d.kind === 'android');
    const issues = readinessIssues();
    return { cls: 'scr-settings', nav: false, body: h('div', { class: 'tab-page' },
      subBar('설정·기기', () => B.back()),
      section('계정', null,
        st.loggedIn
          ? h('div', { class: 'acct' }, h('span', { class: 'avatar me lg', 'aria-hidden': 'true' }, st.user.name.slice(0, 1)),
            h('div', { class: 'acct-text' }, h('p', { class: 'e-strong' }, st.user.name), h('p', { class: 'e-help' }, 'Google · ' + st.user.email)),
            textBtn('로그아웃', 'logout', () => B.openSheet('logout', {}), 'logout', 'trail'))
          : h('div', null, h('p', { class: 'e-help' }, '로그인하지 않았어요. 알람은 이 기기에만 저장돼요.'),
            secondary('계정으로 시작 (만 16세 이상)', () => B.openSheet('age', {}), 'set-login'))),
      section('울림 준비 상태', h('span', { class: 'sec-meta' }, issues ? issues + '개 확인 필요' : '모두 정상'),
        h('ul', { class: 'ready-list' }, READY.map(([k, ic, t, why]) => {
          const v = st.readiness[k];
          return h('li', { class: 'ready-row' },
            h('span', { class: 'rr-ic ' + (v === 'ok' ? 'ok' : 'warn'), 'aria-hidden': 'true' }, icon(v === 'ok' ? 'check' : ic, 20)),
            h('span', { class: 'rr-text' }, h('span', { class: 'e-strong' }, t), h('span', { class: 'e-help' }, why)),
            v === 'ok' ? h('span', { class: 'rr-state' }, READY_TXT.ok)
              : h('button', { type: 'button', class: 'btn-chip warn', 'data-k': 'fix-' + k, 'aria-label': t + ' ' + READY_TXT[v] + ', 해결하기', on: { click: () => B.fixReady(k) } }, READY_TXT[v] + ' · 해결'));
        })),
        secondary('시험 울림 (시안: 3초 뒤)', () => B.testRing(), 'test-ring', { ic: 'bell' }),
        h('p', { class: 'sec-hint' }, '예약이 됐다는 것만으로 성공이라 하지 않아요. 실제로 들렸는지 직접 확인해요.')),
      section('알람 받을 기기', h('span', { class: 'sec-meta' }, '활성 ' + androids.filter(d => d.receive).length + ' / 5대'),
        h('ul', { class: 'dev-list' }, st.devices.map(dv => h('li', { class: 'dev-row' },
          icon(dv.kind === 'web' ? 'monitor' : 'phone', 22),
          h('span', { class: 'rr-text' },
            h('span', { class: 'e-strong' }, dv.name + (dv.me ? ' · 이 기기' : '')),
            h('span', { class: 'e-help' }, dv.kind === 'web' ? '웹은 관리 전용 · 알람이 울리지 않아요' : '적용 ' + dv.rev + ' · 마지막 접속 ' + dv.seen)),
          dv.kind === 'web' ? null : sw({ on: dv.receive, label: dv.name + ' 알람 받기', k: 'dev-' + dv.id, onToggle: () => B.toggleDevice(dv.id) }))))),
      section('표시', null,
        h('p', { class: 'e-sub-label' }, '시간 형식'),
        seg({ label: '시간 형식', value: st.settings.hourCycle, k: 'hc', options: [{ v: '24', label: '24시간' }, { v: '12', label: '12시간' }],
          onChange: (v) => { st.settings.hourCycle = v; B.render(); } }),
        h('p', { class: 'e-sub-label' }, '테마'),
        seg({ label: '테마', value: st.theme, k: 'th', options: [{ v: 'dark', label: '밤 (어둡게)' }, { v: 'light', label: '새벽 (밝게)' }],
          onChange: (v) => B.setTheme(v) }),
        h('p', { class: 'sec-hint' }, '언어: 한국어 · 시간대: 서울. 시안 B는 한국어만 담았어요.'))) };
  };
})();
