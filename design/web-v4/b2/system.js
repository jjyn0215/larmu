/* system.html: every B2 element by state, light and dark side by side. Live components work (they share components.js);
   "open" states are drawn in place as static copies. */
(function () {
  const { icon, esc, t, D } = Proto;
  Proto.start({ code: 'B2 시스템', render: () => '' });
  document.documentElement.classList.add('idle');
  const store = { sel: 'g1', zone: '서울', sound: '맑은 종', snooze: 5, t24: '06:30', t12: '18:45', date: { y: 2026, m: 12, d: 12 } };
  const rerender = () => draw();
  ['L', 'D'].forEach((s) => {
    UI.binds['sys.sel' + s] = { get: () => store.sel, set: (v) => { store.sel = v; } };
    UI.binds['sys.zone' + s] = (v) => { store.zone = v; };
    UI.binds['sys.sound' + s] = (v) => { store.sound = v; };
    UI.binds['sys.snooze' + s] = (v) => { store.snooze = v; };
    UI.binds['sys.snooze' + s + ':fmt'] = (n) => t('min', { n });
    UI.binds['sys.t24' + s] = { get: () => store.t24, set: (v) => { store.t24 = v; } };
    UI.binds['sys.t12' + s] = { get: () => store.t12, set: (v) => { store.t12 = v; } };
    UI.binds['sys.date' + s] = { get: () => store.date, set: (v) => { store.date = v; } };
    UI.binds['sys.menu' + s] = () => Proto.toast(t('done'));
  });
  UI.binds.none = { get: () => '06:30', set: () => {} };
  Proto.render = () => draw(); // components re-render through Proto.render

  const groups = [['', t('personal')], ...D.groups.map((g) => [g.id, g.name])];
  /* the six colours the server stores (0..5, ui-contract/tokens.json orb.palette); 3 to 5 are new in B2 (web v4 plan U8) */
  const GROUP_COLORS = [['coral', '코랄'], ['violet', '바이올렛'], ['teal', '틸'], ['amber', '앰버'], ['rose', '로즈'], ['blue', '블루']];
  const cell = (cap, html, cls = '') => `<div class="st ${cls}"><span class="cap">${cap}</span>${html}</div>`;
  const S = ['기본', '호버', '포커스', '눌림', '비활성', '오류', '로딩'];
  const spin = icon('refresh', 18, 'spin-ic');
  const staticList = (id, opts, sel, active) => `<div class="pop static"><ul class="listbox" role="listbox" aria-label="${id}">${opts.map((o, i) => `<li class="opt ${i === active ? 'active' : ''}" role="option" aria-selected="${String(o[0]) === String(sel)}"><span>${esc(o[1])}</span>${o[2] ? `<small>${esc(o[2])}</small>` : ''}${icon('check', 16, 'ok-ic')}</li>`).join('')}</ul></div>`;
  const pickBtn = (label, ic, attrs = '', cls = '') => `<button type="button" class="pick ${cls}" ${attrs}>${ic ? icon(ic, 18, 'ic') : ''}<span class="pv">${esc(label)}</span>${icon('down', 16, 'chev')}</button>`;
  const staticCal = () => {
    const first = (new Date(2026, 11, 1).getDay() + 6) % 7; const cells = [];
    for (let i = 0; i < first; i++) cells.push('<span></span>');
    for (let d = 1; d <= 31; d++) cells.push(`<button type="button" class="num ${d === 9 ? 'today' : ''}" aria-selected="${d === 12}" ${d < 9 ? 'disabled' : ''} tabindex="-1">${d}</button>`);
    return `<div class="pop static"><div class="cal"><div class="cal-h"><span class="icon-btn">${icon('left', 18)}</span><h3>2026년 12월</h3><span class="icon-btn">${icon('right', 18)}</span></div><div class="cal-g">${t('days').map((d) => `<span class="cal-d">${d}</span>`).join('')}${cells.join('')}</div></div></div>`;
  };

  const SECTIONS = [
    ['tokens-color', '색', '하늘 단계(위, 가운데, 아래) 위의 표면, 글자, 강조, 상태, 그룹 색. 값은 이 칸의 테마에서 읽은 실제 값이다.', () => {
      const groupsOf = [
        ['하늘과 표면', ['sky-1', 'sky-2', 'sky-3', 'surface-glass', 'surface-solid', 'surface-sunken', 'surface-pressed', 'surface-selected', 'surface-inverse', 'surface-danger', 'scrim']],
        ['선', ['border-glass', 'border', 'border-strong']],
        ['글자', ['text', 'text-2', 'text-3', 'text-link', 'text-disabled', 'text-inverse']],
        ['강조와 상태', ['accent-a', 'accent-b', 'on-accent', 'focus', 'danger', 'ok', 'warn', 'info']],
        ['그룹', ['group-coral', 'group-violet', 'group-teal', 'group-amber', 'group-rose', 'group-blue', 'group-me']],
      ];
      return groupsOf.map(([h, list]) => `<div class="st full"><span class="cap">${h}</span><div class="sw" style="width:100%">${list.map((n) => `<div><i style="background:var(--${n})"></i>--${n}<code data-tok="--${n}"></code></div>`).join('')}</div></div>`).join('');
    }],
    ['tokens-type', '글꼴', 'Pretendard. 일본어와 중국어는 시스템 글꼴. 크기 12~56과 울림 시각(88~144, 화면 폭에 따라).', () => `<div class="typ st full">${[['fs-xs', 12], ['fs-sm', 13], ['fs-md', 14], ['fs-base', 16], ['fs-lg', 18], ['fs-xl', 20], ['fs-2xl', 24], ['fs-3xl', 28], ['fs-4xl', 36], ['fs-5xl', 44], ['fs-6xl', 56]].map(([n]) => `<div><code>--${n}</code><span style="font-size:var(--${n});font-weight:var(--fw-semibold)">다음 울림 06:30 Next ring 次のアラーム</span></div>`).join('')}
      <div><code>굵기</code><span><b style="font-weight:var(--fw-regular)">400</b> <b style="font-weight:var(--fw-medium)">500</b> <b style="font-weight:var(--fw-semibold)">600</b> <b style="font-weight:var(--fw-bold)">700</b> <b style="font-weight:var(--fw-heavy)">800</b></span></div></div>`],
    ['tokens-space', '간격과 모서리', '8px 격자, 세밀한 곳만 4px. 모서리는 판 24, 컨트롤 12, 작은 것 8, 원형, 스위치와 슬라이더 트랙.', () => `<div class="bars st full">${['sp-half', 'sp-1', 'sp-1h', 'sp-2', 'sp-3', 'sp-4', 'sp-5', 'sp-6', 'sp-8'].map((n) => `<div><code>--${n}</code><i style="width:var(--${n})"></i><span data-tok="--${n}"></span></div>`).join('')}</div>
      <div class="radii st full">${['r-panel', 'r', 'r-sm', 'r-round', 'r-track'].map((n) => `<div><i style="border-radius:var(--${n})${n === 'r-round' ? ';width:56px' : ''}${n === 'r-track' ? ';height:20px;margin:var(--sp-2) var(--sp-0)' : ''}"></i>--${n}</div>`).join('')}</div>`],
    ['tokens-elev', '그림자, 유리, 모션', '유리는 하늘 위 판에만 한 겹. 겹쳐 뜨는 것은 불투명 면과 그림자. 모션 줄이기에서는 지속이 1ms, 이동 거리가 0이 된다.', () => `<div class="elev st full">${[['shadow-panel', 'surface-glass', '판(유리)'], ['shadow-pop', 'surface-solid', '팝오버'], ['shadow-overlay', 'surface-solid', '시트, 대화상자'], ['shadow-accent', 'accent-b', '주 버튼 호버'], ['shadow-knob', 'surface-solid', '스위치 손잡이']].map(([s, bg, l]) => `<div><i style="box-shadow:var(--${s});background:var(--${bg})"></i>--${s}<span>${l}</span></div>`).join('')}</div>
      <div class="mot st full">${[['dur-fast', 'ease-std', '호버, 눌림'], ['dur', 'ease-out', '팝오버, 스위치'], ['dur-slow', 'ease-out', '시트, 패널']].map(([d, e, l]) => `<div><code>--${d} --${e}</code><span data-tok="--${d}"></span><i style="animation-duration:calc(var(--${d}) * 4);animation-timing-function:var(--${e})"></i><span>${l}</span></div>`).join('')}</div>`],
    ['buttons', '버튼', '주, 보조, 텍스트, 위험, 아이콘. 높이 44(작게 36이고 누르는 영역은 44, 크게 48), 모서리 12(작게 8).', (s) => {
      const v = [['주', 'btn primary', t('save')], ['보조', 'btn', t('cancel')], ['텍스트', 'btn text', t('more')], ['위험', 'btn danger', t('delete')]];
      return v.map(([n, c, l]) => `<div class="st full"><span class="cap">${n}</span><div class="states" style="width:100%">${cell(S[0], `<button type="button" class="${c}">${l}</button>`)}${cell(S[1], `<button type="button" class="${c} is-hover">${l}</button>`)}${cell(S[2], `<button type="button" class="${c} is-focus">${l}</button>`)}${cell(S[3], `<button type="button" class="${c} is-active">${l}</button>`)}${cell(S[4], `<button type="button" class="${c}" disabled>${l}</button>`)}${cell(S[6], `<button type="button" class="${c} is-loading" aria-busy="true">${spin}<span>${t('loading')}</span></button>`)}</div></div>`).join('')
        + `<div class="st full"><span class="cap">아이콘</span><div class="states" style="width:100%">${cell(S[0], `<button type="button" class="icon-btn" aria-label="${t('theme')}" data-tip="${t('theme')}">${icon('sun')}</button>`)}${cell(S[1], `<button type="button" class="icon-btn is-hover" aria-label="${t('theme')}">${icon('sun')}</button>`)}${cell(S[2], `<button type="button" class="icon-btn is-focus" aria-label="${t('theme')}">${icon('sun')}</button>`)}${cell('켜짐', `<button type="button" class="icon-btn" aria-pressed="true" aria-label="${t('play')}">${icon('volume')}</button>`)}${cell(S[4], `<button type="button" class="icon-btn" disabled aria-label="${t('theme')}">${icon('sun')}</button>`)}</div></div>`;
    }],
    ['inputs', '입력, 텍스트영역', '라벨은 위 12px 굵게, 오류는 아래 한 줄. 포커스는 테두리 대신 3px 링.', (s) => `<div class="states" style="width:100%">
      ${cell(S[0], `<label class="field" style="width:100%"><span class="field-l">${t('f.name')}</span><input class="input" placeholder="알람"></label>`, 'wide')}
      ${cell(S[1], `<input class="input is-hover" value="기상" aria-label="${t('f.name')}">`)}${cell(S[2], `<input class="input is-focus" value="기상" aria-label="${t('f.name')}">`)}
      ${cell(S[5], `<label class="field" style="width:100%"><span class="field-l">${t('f.name')}</span><input class="input" aria-invalid="true" value="" aria-describedby="err${s}"><span class="field-e" id="err${s}">${icon('alert', 14)}이름을 적어 주세요</span></label>`, 'wide')}
      ${cell(S[4], `<input class="input" disabled value="기상" aria-label="${t('f.name')}">`)}
      ${cell('텍스트영역', `<textarea class="textarea" aria-label="메모">아이 등교 준비</textarea>`, 'wide')}${cell('텍스트영역 오류', `<textarea class="textarea" aria-invalid="true" aria-label="메모"></textarea>`, 'wide')}</div>`],
    ['select', '드롭다운', '직접 만든 listbox 팝오버. ↑↓로 이동, Enter로 고르기, Esc로 닫기, 글자를 치면 그 글자로 시작하는 항목으로 간다. 600 미만에서는 같은 목록이 바텀시트로 열린다. 다크에서도 시스템 흰 목록이 나오지 않는다.', (s) => `<div class="states" style="width:100%">
      ${cell('동작함', UI.select({ id: 'sel' + s, label: t('f.group'), value: store.sel, bind: 'sys.sel' + s, options: groups }), 'wide')}
      ${cell(S[1], pickBtn('우리집', '', '', 'is-hover'))}${cell(S[2], pickBtn('우리집', '', '', 'is-focus'))}
      ${cell(S[5], pickBtn('고르세요', '', 'aria-invalid="true"'))}${cell(S[4], pickBtn('개인', '', 'disabled'))}
      ${cell('열림', pickBtn('우리집', '', 'aria-expanded="true"') + staticList('g', groups, 'g1', 2), 'wide')}
      ${cell('작게', UI.select({ id: 'role' + s, label: t('col.role'), value: 'member', bind: 'sys.sel' + s, size: 'sm', options: [['admin', t('role.admin')], ['member', t('role.member')]] }))}</div>`],
    ['combo', '검색되는 콤보박스 (시간대)', '열면 검색 칸에 초점. 이름, 영문, UTC 값으로 찾는다. ↑↓, Enter, Esc.', (s) => `<div class="states" style="width:100%">
      ${cell('동작함', UI.combo({ id: 'zone' + s, label: t('f.zone'), value: store.zone, bind: 'sys.zone' + s, options: UI.ZONES }), 'wide')}
      ${cell('“뉴” 검색', `<div class="pop static" style="width:100%"><div class="pop-search is-focus">${icon('search', 16)}<input value="뉴" aria-label="${t('search')}"></div><ul class="listbox" role="listbox" aria-label="zone"><li class="opt active" role="option" aria-selected="false"><span>뉴델리</span><small>UTC+5:30</small>${icon('check', 16, 'ok-ic')}</li><li class="opt" role="option" aria-selected="false"><span>뉴욕</span><small>UTC−5</small>${icon('check', 16, 'ok-ic')}</li></ul></div>`, 'wide')}
      ${cell('결과 없음', `<div class="pop static" style="width:100%"><div class="pop-search">${icon('search', 16)}<input value="xyz" aria-label="${t('search')}"></div><p class="opt-empty">—</p></div>`, 'wide')}</div>`],
    ['sound', '미리듣기 있는 목록 (소리)', '라디오 줄과 미리듣기 버튼이 따로 있다. 고르면 바로 반영되고 완료나 Esc로 닫는다.', (s) => `<div class="states" style="width:100%">
      ${cell('동작함', UI.sound({ id: 'snd' + s, label: t('f.sound'), value: store.sound, bind: 'sys.sound' + s, options: D.sounds }), 'wide')}
      ${cell('열림, 재생 중', `<div class="pop static" style="width:100%"><div class="snd">${D.sounds.map((x, i) => `<div class="snd-row"><label><input type="radio" class="radio" name="sndst${s}" ${i === 1 ? 'checked' : ''}>${x}</label><button type="button" class="icon-btn" aria-pressed="${i === 1}" aria-label="${x} ${t('play')}">${icon('play', 18, 'play-ic')}<span class="eq"><i></i><i></i><i></i></span></button></div>`).join('')}</div><div class="pop-foot"><button type="button" class="btn primary sm">${t('done')}</button></div></div>`, 'wide')}</div>`],
    ['choice', '체크박스, 라디오, 스위치', '체크박스는 여러 개, 라디오는 하나, 스위치는 즉시 켜고 끄는 설정.', (s) => `<div class="states" style="width:100%">
      ${cell('꺼짐', UI.check({ label: '개인' }))}${cell('켜짐', UI.check({ label: '우리집', checked: true }))}${cell('일부', `<label class="chk"><input type="checkbox" class="check" data-indet>전체</label>`)}
      ${cell(S[1], `<label class="chk"><input type="checkbox" class="check is-hover">개인</label>`)}${cell(S[2], `<label class="chk"><input type="checkbox" class="check is-focus" checked>개인</label>`)}
      ${cell(S[4], UI.check({ label: '개인', disabled: true }))}${cell('비활성 켜짐', UI.check({ label: '개인', disabled: true, checked: true }))}${cell(S[5], `<label class="chk"><input type="checkbox" class="check" aria-invalid="true">약관 동의</label>`)}
      ${cell('라디오', `<div role="radiogroup" aria-label="r" class="row-c"><label class="chk"><input type="radio" class="radio" name="r${s}" checked>24시간</label><label class="chk"><input type="radio" class="radio" name="r${s}">12시간</label></div>`, 'wide')}
      ${cell('라디오 포커스, 비활성', `<div class="row-c"><label class="chk"><input type="radio" class="radio is-focus" name="r2${s}">A</label><label class="chk"><input type="radio" class="radio" disabled name="r3${s}">B</label></div>`)}
      ${cell('스위치 꺼짐', `<button type="button" class="switch" role="switch" aria-checked="false" aria-label="s"><i></i></button>`)}${cell('켜짐', `<button type="button" class="switch" role="switch" aria-checked="true" aria-label="s"><i></i></button>`)}
      ${cell(S[1], `<button type="button" class="switch is-hover" role="switch" aria-checked="true" aria-label="s"><i></i></button>`)}${cell(S[2], `<button type="button" class="switch is-focus" role="switch" aria-checked="false" aria-label="s"><i></i></button>`)}${cell(S[4], `<button type="button" class="switch" role="switch" aria-checked="false" disabled aria-label="s"><i></i></button>`)}</div>`],
    ['seg', '세그먼트, 탭', '세그먼트는 같은 화면의 보기 전환, 탭은 같은 종류의 대상 사이 이동. 둘 다 고른 것은 반전 면.', (s) => `<div class="states" style="width:100%">
      ${cell('세그먼트', `<span class="seg" role="radiogroup" aria-label="v"><button type="button" role="radio" aria-checked="true">${icon('list', 18)}<span>${t('view.list')}</span></button><button type="button" role="radio" aria-checked="false">${icon('week', 18)}<span>${t('view.week')}</span></button></span>`, 'wide')}
      ${cell('호버, 포커스, 비활성', `<span class="seg"><button type="button" aria-pressed="true">24시간</button><button type="button" class="is-hover">12시간</button><button type="button" class="is-focus">자동</button><button type="button" disabled>없음</button></span>`, 'wide')}
      ${cell('탭', `<div class="tabs" role="tablist" aria-label="g">${D.groups.map((g, i) => `<button type="button" role="tab" class="tab ${i === 1 ? 'is-hover' : ''} ${i === 2 ? 'is-focus' : ''}" aria-selected="${i === 0}" tabindex="${i === 0 ? 0 : -1}"><i class="orb o-${g.color}"></i>${g.name}</button>`).join('')}</div>`, 'full')}</div>`],
    ['time', '시각 입력', '시와 분은 spinbutton. ↑↓로 1씩(분 단추는 5분), PageUp/PageDown으로 크게, 숫자를 바로 쳐도 된다. 12시간이면 오전/오후 라디오.', (s) => `<div class="states" style="width:100%">
      ${cell('24시간', UI.time({ id: 't24' + s, time: store.t24, bind: 'sys.t24' + s }), 'wide')}${cell('12시간', UI.time({ id: 't12' + s, time: store.t12, h12: true, bind: 'sys.t12' + s }), 'wide')}
      ${cell('작게', UI.time({ id: 'ts' + s, time: store.t24, bind: 'sys.t24' + s, sm: true }), 'wide')}</div>`],
    ['days', '요일 선택', '토글 단추(aria-pressed). 고르면 아래 줄에 평일, 주말, 매일 같은 요약이 생긴다.', () => `<div class="states" style="width:100%">${cell('평일', `<div class="days" style="width:320px">${t('days').map((d, i) => `<button type="button" class="day" aria-pressed="${i < 5}">${d}</button>`).join('')}</div><p class="rep">${t('rep.weekdays')}</p>`, 'full')}
      ${cell('호버, 포커스, 비활성', `<div class="row-c"><button type="button" class="day is-hover">토</button><button type="button" class="day is-focus" aria-pressed="true">일</button><button type="button" class="day" disabled>월</button></div>`, 'wide')}</div>`],
    ['date', '날짜 선택', '달력 팝오버(role=dialog, 날짜는 grid). ←→↑↓로 하루, 일주일, PageUp/PageDown으로 달, Home/End로 주의 처음과 끝, Enter로 고르기. 지난 날은 비활성.', (s) => `<div class="states" style="width:100%">${cell('동작함', UI.date({ id: 'date' + s, label: t('f.date'), value: store.date, bind: 'sys.date' + s }), 'wide')}${cell('열림', pickBtn(UI.fmtDate(store.date), 'week', 'aria-expanded="true"') + staticCal(), 'wide')}</div>`],
    ['slider', '슬라이더 (다시 울림)', '네이티브 range를 토큰으로 칠했다. 키보드는 브라우저 기본(←→, Home/End, PageUp/PageDown).', (s) => `<div class="states" style="width:100%">${cell('동작함', UI.slider({ id: 'sl' + s, label: t('f.snooze'), min: 1, max: 30, value: store.snooze, bind: 'sys.snooze' + s, fmt: (n) => t('min', { n }) }), 'wide')}
      ${cell(S[2], `<input type="range" class="slider is-focus" min="1" max="30" value="10" style="--val:31%" aria-label="s">`, 'wide')}${cell(S[4], `<input type="range" class="slider" min="1" max="30" value="5" style="--val:14%" disabled aria-label="s">`, 'wide')}</div>`],
    ['menu', '메뉴 (더 보기)', '…단추가 메뉴를 연다. ↑↓, Home/End, 글자 이동, Enter, Esc. 위험한 항목은 구분선 아래 빨간 글자.', (s) => `<div class="states" style="width:100%">${cell('동작함', UI.menu({ id: 'menu' + s, label: t('g.more'), items: [{ label: t('g.newInvite'), icon: 'link', ui: 'sys.menu' + s }, { label: t('g.rename'), icon: 'edit', ui: 'sys.menu' + s }, { sep: true }, { label: t('g.leave'), icon: 'logout', danger: true, ui: 'sys.menu' + s }] }))}
      ${cell('열림', `<div class="pop static"><ul class="menu" role="menu" aria-label="m"><li role="none"><button type="button" role="menuitem" class="mi is-hover">${icon('link', 18)}<span>${t('g.newInvite')}</span></button></li><li role="none"><button type="button" role="menuitem" class="mi">${icon('edit', 18)}<span>${t('g.rename')}</span></button></li><li class="menu-sep" role="separator"></li><li role="none"><button type="button" role="menuitem" class="mi danger">${icon('logout', 18)}<span>${t('g.leave')}</span></button></li></ul></div>`, 'wide')}
      ${cell('툴팁', `<div class="row-c"><button type="button" class="icon-btn is-focus" aria-label="${t('theme')}">${icon('moon')}</button><span class="tip static" role="tooltip">${t('theme')}</span></div>`, 'wide')}</div>`],
    ['feedback', '토스트, 띠', '토스트는 가운데 칸 아래, 실행 취소 하나만. 띠는 필수(해결해야 울림이 동작)와 보조(알아 두면 좋은 것) 둘뿐이고 한 번에 하나만 보인다.', () => `<div class="states" style="width:100%">
      ${cell('토스트, 실행 취소', `<div class="toast static" role="status"><span>${t('deleted')}</span><button type="button" class="toast-act">${t('undo')}</button><button type="button" class="toast-x" aria-label="${t('close')}">${icon('x', 16)}</button></div>`, 'full')}
      ${cell('토스트', `<div class="toast static" role="status"><span>${t('saved')}</span><button type="button" class="toast-x" aria-label="${t('close')}">${icon('x', 16)}</button></div>`, 'wide')}
      ${cell('필수 띠', `<div class="banner req" style="width:100%">${icon('alert', 20)}<p><strong>알림이 꺼져 있어요</strong></p><button type="button" class="btn sm">허용하기</button></div>`, 'full')}
      ${cell('보조 띠', `<div class="banner aux" style="width:100%">${icon('bell', 20)}<p>탭이 열려 있을 때만 울려요</p><button type="button" class="icon-btn" aria-label="${t('close')}">${icon('x', 18)}</button></div>`, 'full')}</div>`],
    ['dialog', '대화상자', '되돌릴 수 없는 일에만 쓴다. 초점 가두기, Esc, 바깥 누르기로 닫힘. 위험한 단추가 오른쪽 끝.', (s) => `<div class="states" style="width:100%">${cell('정적', `<div class="dlg-stage" style="width:100%"><div class="scrim"></div><div class="dlg static" role="dialog" aria-label="d"><h2>${t('confirmDelete')}</h2><p>${t('confirmDeleteBody')}</p><div class="dlg-a"><button type="button" class="btn">${t('cancel')}</button><button type="button" class="btn danger">${t('a.delete')}</button></div></div></div>`, 'full')}
      ${cell('동작함', `<button type="button" class="btn danger" data-sys-dialog>${t('a.delete')}</button>`)}</div>`],
    ['panels', '인스펙터 패널, 바텀시트', '인스펙터는 1024 이상 오른쪽 고정(유리), 600~1023은 겹쳐 뜨는 불투명 패널. 600 미만은 바텀시트(목록 선택, 메뉴, 달력 모두).', () => `<div class="states" style="width:100%">
      ${cell('인스펙터', `<aside class="panel insp mini-insp"><header class="ed-h"><h2>${t('edit.title')}</h2><button type="button" class="icon-btn" aria-label="${t('close')}">${icon('x', 18)}</button></header><div class="insp-b">${UI.time({ id: 'mi', time: '06:30', bind: 'none', sm: true })}<label class="field"><span class="field-l">${t('f.name')}</span><input class="input" value="기상"></label><div class="frs"><div class="fr"><span class="fr-l">${icon('users', 18)}<span>${t('f.group')}</span></span>${pickBtn(t('personal'))}</div></div></div><footer class="ed-f"><span></span><span class="ed-fe"><button type="button" class="btn">${t('cancel')}</button><button type="button" class="btn primary">${t('save')}</button></span></footer></aside>`, 'wide')}
      ${cell('바텀시트 (390)', `<div class="phone"><div class="scrim"></div><div class="bsheet"><div class="bs-grip"></div><div class="bs-h"><h2>${t('f.group')}</h2><button type="button" class="icon-btn" aria-label="${t('close')}">${icon('x', 20)}</button></div><div class="bs-b"><ul class="listbox" role="listbox" aria-label="g">${groups.map((o, i) => `<li class="opt ${i === 1 ? 'active' : ''}" role="option" aria-selected="${i === 1}"><span>${o[1]}</span>${icon('check', 16, 'ok-ic')}</li>`).join('')}</ul></div></div></div>`, 'wide')}</div>`],
    ['states', '빈 상태, 오류, 로딩', '빈 상태는 그림 하나와 한 줄, 행동 하나. 오류는 원인 한 줄과 다시 시도. 로딩은 실제 배치 모양의 스켈레톤(모션 줄이기에서는 멈춤).', () => `<div class="states" style="width:100%">
      ${cell('빈 상태', `<div class="state" style="padding:var(--sp-2)"><span class="st-ic">${icon('bell', 26)}</span><h2>${t('empty.title')}</h2><p>${t('empty.body')}</p><button type="button" class="btn primary">${icon('plus', 18)}<span>${t('new')}</span></button></div>`, 'wide')}
      ${cell('오류', `<div class="state" style="padding:var(--sp-2)"><span class="st-ic danger">${icon('offline', 26)}</span><h2>${t('error.title')}</h2><p>${t('error.body')}</p><button type="button" class="btn primary">${icon('refresh', 18)}<span>${t('error.retry')}</span></button></div>`, 'wide')}
      ${cell('로딩', `<div style="display:grid;gap:var(--sp-1);width:100%" aria-busy="true"><span class="skel" style="width:40%;height:12px"></span><span class="skel" style="width:60%;height:40px"></span>${[1, 2, 3].map(() => `<div style="display:flex;gap:var(--sp-2);align-items:center"><span class="skel" style="width:64px;height:24px"></span><span class="skel" style="flex:1;height:16px"></span><span class="skel" style="width:48px;height:28px"></span></div>`).join('')}</div>`, 'full')}</div>`],
    ['identity', '아바타, 그룹 색 점', '아바타는 이니셜과 그룹 색 고리(글자는 늘 본문 색이라 대비가 그룹 색에 좌우되지 않는다). 그룹 점은 장식이 아니라 그룹 표시이고 늘 이름과 함께 쓴다.', () => `<div class="states" style="width:100%">
      ${cell('아바타', `<div class="row-c"><span class="av me lg">하</span><span class="av g-coral">박</span><span class="av g-teal">정</span><span class="av g-violet">최</span><span class="av sm g-coral">김</span></div>`, 'wide')}
      ${cell('그룹 점', `<div class="row-c">${D.groups.map((g) => `<span class="row-c" style="gap:var(--sp-1)"><i class="orb o-${g.color}"></i>${g.name}</span>`).join('')}<span class="row-c" style="gap:var(--sp-1)"><i class="orb o-me"></i>${t('personal')}</span></div>`, 'wide')}
      ${cell('크게', `<i class="orb o-coral big"></i>`)}
      ${cell('그룹 색 6가지 (서버 번호 0~5, 확인 대기)', `<div class="gcol">${GROUP_COLORS.map(([c, n], i) => `<div><i class="orb o-${c} big"></i><span class="av g-${c}">${n[0]}</span><svg width="20" height="20" viewBox="0 0 20 20" aria-hidden="true"><path class="s-${c}" d="M10 1l2.6 6.2 6.4.5-4.9 4.2 1.5 6.3L10 14.8 4.4 18.2l1.5-6.3L1 7.7l6.4-.5z"/></svg><span><b>${i}</b> ${n}</span><code>--group-${c}</code><code data-tok="--group-${c}"></code></div>`).join('')}</div>`, 'full')}</div>`],
    ['rows', '표, 목록 행', '행 높이 64, 사이는 1px 선, 고른 행은 복숭아빛 면. 줄 전체가 링크면 이름에 stretch 링크를 두고 스위치는 위에 올린다.', () => `<div class="st full"><span class="cap">일정 행</span><div style="width:100%"><div class="lhead"><span>${t('f.time')}</span><span>${t('f.name')}</span><span>${t('f.days')}</span><span>${t('f.group')}</span><span>${t('next')}</span><span></span></div>
      ${[[0, false], [1, true], [2, false]].map(([i, sel]) => { const a = Proto.alarm([2, 3, 6][i]); const g = Proto.group(a.group); return `<div class="row ${sel ? 'sel' : ''} ${a.on ? '' : 'is-off'}"><span class="c-time"><span class="num">${a.time}</span></span><span class="c-name"><a href="#" class="stretch">${a.name}</a></span><span class="c-rep">${Proto.rep(a)}</span><span class="c-grp"><i class="orb o-${g ? g.color : 'me'}"></i>${g ? g.name : t('personal')}</span><span class="c-next">${Proto.next(a)}</span><span class="c-sw"><button type="button" class="switch" role="switch" aria-checked="${a.on}" aria-label="${a.name}"><i></i></button></span></div>`; }).join('')}</div></div>
      <div class="st full"><span class="cap">목록 행</span><ul style="width:100%">${D.members.g1.slice(0, 3).map((m) => `<li class="li"><span class="av g-coral">${m.name[0]}</span><span class="li-t"><strong>${m.name}${m.me ? `<span class="tag-me">${t('me')}</span>` : ''}</strong><small>${t('g.joined', { d: m.joined })}<span class="sep"></span>${m.seen}</small></span><span class="li-r">${t('role.' + m.role)}</span></li>`).join('')}</ul></div>`],
    ['badges', '배지 대신 쓰는 표기', '알약 모양 배지는 쓰지 않는다. 상태는 아이콘과 색 글자, 개수는 제목 옆의 흐린 숫자, “나”는 이름 뒤 작은 글자, 구분은 가운데 점 대신 얇은 세로선.', () => `<div class="do-dont st full" style="width:100%">
      <div><span class="cap">상태</span><span class="status ok">${icon('check', 16)}${t('d.applied')}</span><span class="status warn">${icon('clock', 16)}${t('d.pending')}</span><span class="status danger">${icon('alert', 16)}알림 차단</span><span class="status off">${icon('x', 16)}${t('off')}</span></div>
      <div><span class="cap">개수, 나, 구분</span><h3 class="sh">${t('g.members')}<span class="count">4</span></h3><span>김하늘<span class="tag-me">${t('me')}</span></span><small style="color:var(--text-3)">${t('role.owner')}<span class="sep"></span>4명<span class="sep"></span>${t('g.alarms')} 3</small></div></div>`],
    ['motion', '모션', '모든 움직임은 tokens.css의 지속과 곡선만 쓴다. 재생을 누르면 그 자리에서 다시 돈다. 모션 줄이기(시스템 설정, 또는 프로토타입의 시뮬레이션)에서는 이동과 반복이 멈추고 짧은 페이드만 남는다.', (s) => {
      const rows = [
        ['view', '화면 전환', 'enter', '--dur-fade, --dur-slow', '--ease-out', 'view'],
        ['panel', '인스펙터, 겹쳐 뜨는 패널(열림과 닫힘 대칭)', 'both', '--dur-slow', '--ease-out / --ease-in', 'panel'],
        ['pop', '드롭다운, 메뉴, 팝오버', 'both', '--dur / --dur-fast', '--ease-out / --ease-in', 'up'],
        ['tip', '툴팁', 'both', '--dur-fade', '--ease-std', 'fade'],
        ['dialog', '대화상자', 'both', '--dur', '--ease-out / --ease-in', 'dialog'],
        ['sheet', '바텀시트(390)', 'both', '--dur-slow', '--ease-out / --ease-in', 'sheet'],
        ['toast', '토스트 들어오고 나감', 'both', '--dur', '--ease-out / --ease-in', 'toast'],
        ['row', '목록 항목 추가와 삭제(높이 접힘)', 'both', '--dur-slow', '--ease-out', 'row'],
        ['switch', '스위치, 체크, 라디오', 'toggle', '--dur', '--ease-out', ''],
        ['seg', '세그먼트 인디케이터, 탭 밑줄', 'toggle', '--dur', '--ease-out', ''],
        ['band', '띠 접힘과 펼침', 'toggle', '--dur-slow', '--ease-out', ''],
        ['press', '호버와 눌림', 'press', '--dur-fast', '--ease-std', ''],
        ['shimmer', '스켈레톤 쉬머', 'loop', '--dur-shimmer', 'linear', ''],
        ['qr', 'QR 남은 시간(2분, 기능 시간)', 'loop', '--dur-qr', 'linear', ''],
        ['dawn', '울림: 하늘 밝아짐, 해 떠오름', 'loop', '--dur-dawn, --dur-sunrise', '--ease-std, --ease-out', ''],
        ['breathe', '울림: 끄기 숨쉬기', 'loop', '--dur-breathe', '--ease-breathe', ''],
        ['hold', '울림: 보류 링 카운트다운(5초, 기능 시간)', 'loop', '--dur-hold', 'linear', ''],
        ['sun', '궤도 위 해, 지금 시각 선', 'toggle', '--dur-tick', 'linear', ''],
        ['theme', '라이트/다크 크로스페이드', 'note', '--dur-slow', '--ease-std', ''],
      ];
      const stage = (k, kind) => {
        if (k === 'switch') return `<button type="button" class="switch" role="switch" aria-checked="true" aria-label="s" data-mo><i></i></button><label class="chk"><input type="checkbox" class="check" checked>체크</label>`;
        if (k === 'seg') return `<span class="seg" data-ind data-mo-seg>${'<i class="ind" data-morph-skip aria-hidden="true"></i>'}<button type="button" aria-pressed="true">목록</button><button type="button" aria-pressed="false">주간</button><button type="button" aria-pressed="false">월간</button></span>`;
        if (k === 'band') return `<div class="band-wrap" data-open="true" data-mo-band style="width:100%"><div class="band-in"><div class="banner aux">${icon('bell', 18)}<p>놓친 알람 1개</p></div></div></div>`;
        if (k === 'press') return `<button type="button" class="btn primary">눌러 보기</button><button type="button" class="btn">호버</button>`;
        if (k === 'shimmer') return `<span class="skel" style="width:100%;height:16px"></span>`;
        if (k === 'qr') return `<div class="qr-life mo-qr"><i></i></div>`;
        if (k === 'dawn') return `<div class="mo-ring"><i class="ring-dawn"></i><i class="ring-sun mo-sun"></i></div>`;
        if (k === 'breathe') return `<button type="button" class="ring-stop mo-stop">끄기</button>`;
        if (k === 'hold') return `<svg class="mo-hold" viewBox="0 0 120 120" width="72" height="72" aria-hidden="true"><circle cx="60" cy="60" r="54" class="hold-bg"/><circle cx="60" cy="60" r="54" class="hold-fg"/></svg>`;
        if (k === 'sun') return `<div class="mo-track"><i class="mo-dot sun-dot"></i></div>`;
        if (k === 'theme') return `<span class="field-h">테마 단추를 누르면 View Transitions로 전체가 교차 페이드</span>`;
        if (k === 'row') return `<ul class="mo-rows" style="width:100%"><li class="li" data-anim="row">첫 줄</li><li class="li" data-anim="row" data-mo-row>지워졌다 돌아오는 줄</li><li class="li">셋째 줄</li></ul>`;
        if (k === 'tip') return `<span class="tip static" data-anim="fade" data-mo-el>툴팁</span>`;
        if (k === 'pop') return `<div class="pop static" data-anim="up" data-mo-el style="min-width:160px"><div class="opt">항목</div><div class="opt">항목</div></div>`;
        if (k === 'sheet') return `<div class="mo-sheet"><div class="bsheet static" data-anim="sheet" data-mo-el><div class="bs-grip"></div><div class="bs-h"><h2>시트</h2></div></div></div>`;
        if (k === 'dialog') return `<div class="dlg static" data-anim="dialog" data-mo-el style="width:220px"><h2>대화상자</h2></div>`;
        if (k === 'toast') return `<div class="toast static" data-anim="toast" data-mo-el><span>삭제했어요</span><button type="button" class="toast-act">실행 취소</button></div>`;
        if (k === 'panel') return `<div class="mo-panel-box"><aside class="panel mo-panel" data-anim="panel" data-mo-el>인스펙터</aside></div>`;
        return `<div class="mo-box" data-anim="${kind}" data-mo-el>화면</div>`;
      };
      return `<div class="mo-list st full">${rows.map(([k, l, how, d, e, kind]) => `<div class="mo-row" data-mo="${k}" data-how="${how}"><div class="mo-meta"><strong>${l}</strong><code>${d}</code><code>${e}</code></div><div class="mo-stage">${stage(k, kind)}</div>${how === 'note' ? '' : `<button type="button" class="btn sm" data-play="${k}">${icon('play', 14)}<span>재생</span></button>`}</div>`).join('')}</div>`;
    }],
    ['basics', '스크롤바, 포커스 링, 링크', '스크롤바는 평소 4px, 영역에 올리면 6px, 막대에 올리거나 끌면 8px(진하게). 사이드바, 인스펙터, 드롭다운, 시트, 주간 격자(가로, 세로)가 모두 같은 규칙. 포커스 링은 3px 복숭아색, 2px 띄움(입력은 띄움 없음). 링크는 늘 밑줄.', () => `<div class="states" style="width:100%">
      ${['', 'sb-hover', 'sb-thumb-hover', 'sb-active'].map((c, j) => cell(['스크롤바 평소', '영역에 올림', '막대에 올림', '끄는 중'][j], `<div class="scroll-demo ${c}" tabindex="0">${Array.from({ length: 12 }, (_, i) => `<p>${i + 1}. 아이 등교 준비</p>`).join('')}</div>`)).join('')}
      ${cell('포커스 링', `<div class="focus-demo"><button type="button" class="btn is-focus">${t('cancel')}</button><button type="button" class="day is-focus">월</button><input class="input is-focus" value="기상" style="width:140px" aria-label="n"></div>`, 'wide')}
      ${cell('링크', `<div class="row-c"><a class="link" href="#basics">개인정보 처리방침</a><a class="link is-hover" href="#basics">호버</a><a class="link is-focus" href="#basics">포커스</a></div>`, 'wide')}</div>`],
  ];

  function draw() {
    const back = document.activeElement && document.activeElement.id;
    const spec = (s, th) => `<div class="spec" data-theme="${th}"><div class="spec-sky"></div><span class="spec-tag">${th === 'light' ? '라이트' : '다크'}</span><div class="panel">${s}</div></div>`;
    document.getElementById('sys').innerHTML = `<div class="sys"><nav class="toc" aria-label="목차"><a class="brand" href="../b2/">${Proto.logo(24)}<span>Larmu B2</span></a>${SECTIONS.map(([id, title]) => `<a href="#${id}">${title}</a>`).join('')}</nav>
      <main class="sys-main"><header class="sys-head"><h1>B2 디자인 시스템</h1><p>모든 요소를 상태별로, 라이트와 다크를 나란히. 값은 tokens.css의 변수뿐이다.</p></header>
      ${SECTIONS.map(([id, title, note, fn]) => `<section class="sys-sec" id="${id}" aria-labelledby="${id}-h"><h2 id="${id}-h">${title}</h2><p>${note}</p><div class="pair">${spec(fn('L'), 'light')}${spec(fn('D'), 'dark')}</div></section>`).join('')}</main></div>`;
    document.querySelectorAll('[data-tok]').forEach((el) => { el.textContent = getComputedStyle(el.closest('.spec')).getPropertyValue(el.dataset.tok).trim(); });
    document.querySelectorAll('[data-indet]').forEach((el) => { el.indeterminate = true; });
    if (back) { const n = document.getElementById(back); if (n) n.focus(); }
    UI.afterRender();
    Morph.indicators();
  }
  document.addEventListener('click', (e) => {
    const b = e.target.closest('[data-play]'); if (!b) return;
    const row = b.closest('.mo-row'); const k = b.dataset.play; const how = row.dataset.how;
    const el = row.querySelector('[data-mo-el]');
    if (el) { el.classList.add('leaving'); setTimeout(() => { el.classList.remove('leaving'); Morph.enter(el); }, Morph.durOf(el, '--dur-slow') + 200); return; }
    if (k === 'row') { const r = row.querySelector('[data-mo-row]'); const h = r.offsetHeight; r.style.height = h + 'px'; r.getBoundingClientRect(); r.classList.add('leaving'); requestAnimationFrame(() => { r.style.height = '0px'; });
      setTimeout(() => { r.classList.remove('leaving'); r.style.height = '0px'; r.getBoundingClientRect(); r.style.height = h + 'px'; setTimeout(() => { r.style.height = ''; }, 400); }, 700); return; }
    if (k === 'switch') { row.querySelectorAll('.switch').forEach((x) => x.setAttribute('aria-checked', x.getAttribute('aria-checked') === 'true' ? 'false' : 'true')); row.querySelectorAll('.check').forEach((x) => { x.checked = !x.checked; }); return; }
    if (k === 'seg') { const bs = [...row.querySelectorAll('[data-mo-seg] button')]; const i = bs.findIndex((x) => x.getAttribute('aria-pressed') === 'true'); bs.forEach((x, j) => x.setAttribute('aria-pressed', String(j === (i + 1) % bs.length))); Morph.indicators(row); return; }
    if (k === 'band') { const w = row.querySelector('[data-mo-band]'); w.dataset.open = w.dataset.open === 'true' ? 'false' : 'true'; return; }
    if (k === 'sun') { row.querySelector('.mo-track').classList.toggle('on'); return; }
    row.querySelectorAll('.mo-stage *').forEach((x) => { x.style.animation = 'none'; x.getBoundingClientRect(); x.style.animation = ''; });
  });
  document.addEventListener('click', (e) => { if (e.target.closest('[data-sys-dialog]')) UI.dialog({ title: t('confirmDelete'), body: t('confirmDeleteBody'), actions: [{ label: t('cancel') }, { label: t('a.delete'), cls: 'danger' }] }); });
  draw();
  if (location.hash.length > 1) { const el = document.getElementById(location.hash.slice(1)); if (el) el.scrollIntoView(); }
})();
