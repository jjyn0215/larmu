/* 웹 관리(데스크톱 브라우저) — M3 대형 화면: 내비게이션 레일 + 사이드 시트.
 * 이 브라우저는 알람을 울리지 않는다: 고정 배너, 해제·스누즈 UI 없음, 서버 계산 다음 울림·Android 적용 상태만 표시. */
'use strict';

const WEB_PAGES = [
  { id: 'schedules', label: '일정', icon: 'calendar', title: '일정', sub: '다음 울림은 서버가 계산하고, 울림은 Android 기기에서만 해요.' },
  { id: 'groups', label: '그룹', icon: 'group', title: '그룹', sub: '공개를 켠 멤버의 현황만 조회할 수 있어요.' },
  { id: 'devices', label: '기기', icon: 'devices', title: '기기', sub: '알람 받을 기기는 최대 5대 · 이 브라우저는 알람 기기가 아니에요.' },
];
let webEditing = null;

function webGo(id) {
  if (ui.webPage === id && $('#webWrap .web')) return;
  ui.webPage = id; saveUi();
  if (ui.view !== 'web') { setView('web'); return; }
  webEditing = null;
  Motion.transition('web', () => renderWeb());
}

function renderWeb(keep) {
  const wrap = $('#webWrap');
  if (!wrap || wrap.hidden) return;
  const s = S();
  const page = WEB_PAGES.find((p) => p.id === ui.webPage) || WEB_PAGES[0];
  const prevScroll = keep && $('#webContent') ? $('#webContent').scrollTop : 0;
  const rail = h('nav', { class: 'rail', 'aria-label': '웹 관리 메뉴' },
    h('button', { type: 'button', class: 'fab fab-rail', 'aria-label': '일정 추가', title: '일정 추가', onclick: () => { ui.webPage = 'schedules'; webEditing = { id: null }; renderWeb(); } }, icon('plus')),
    ...WEB_PAGES.map((p) => h('button', { type: 'button', class: 'rail-item', 'aria-current': p.id === page.id ? 'page' : null, onclick: () => webGo(p.id) },
      h('span', { class: 'nav-ind' }, icon(p.icon)), h('span', { class: 'nav-label', text: p.label }))));

  const content = h('div', { class: 'web-content', id: 'webContent' });
  if (!s.signedIn) content.append(WebSignIn());
  else if (page.id === 'schedules') content.append(WebSchedules());
  else if (page.id === 'groups') content.append(WebGroups());
  else content.append(WebDevices());

  const main = h('div', { class: 'web-main' },
    h('div', { class: 'web-banner', role: 'note' }, icon('info'),
      h('p', {}, h('strong', { text: '이 브라우저는 알람을 울리지 않아요.' }), h('span', { text: ' 알람은 Android 앱에서만 울려요. 웹에서는 일정·그룹·기기를 관리하고 허용된 현황만 볼 수 있어요.' }))),
    h('header', { class: 'web-top' },
      h('div', {}, h('h1', { class: 'web-title', text: page.title }), h('p', { class: 'web-sub', text: page.sub })),
      s.signedIn ? h('span', { class: 'web-acc' }, Avatar(s.me.name, 32), h('span', { text: s.me.name })) : null),
    content);

  const root = h('div', { class: 'web' + (webEditing ? ' has-side' : ''), role: 'region', 'aria-label': '웹 관리 미리보기(데스크톱)' },
    h('div', { class: 'web-chrome', 'aria-hidden': 'true' }, h('span', { class: 'dots' }, h('i'), h('i'), h('i')), h('span', { class: 'url', text: 'letsalarm.example/app' })),
    h('div', { class: 'web-body' }, rail, main, webEditing ? WebSideSheet() : null),
    h('div', { class: 'web-snack', id: 'webSnack', 'aria-live': 'polite' }));
  wrap.replaceChildren(root);
  if (prevScroll) $('#webContent').scrollTop = prevScroll;
  renderNotes();
}

function WebSignIn() {
  let ok = false;
  const btn = Btn('filled', 'Google 계정으로 로그인(모사)', { disabled: true, onClick: () => { const s = S(); s.signedIn = true; s.ageOk = true; Store.save(); renderWeb(); renderScreen(true); } });
  return h('section', { class: 'tcard web-signin' },
    h('h2', { class: 'sec-title', text: '로그인' }),
    h('p', { class: 'sheet-text', text: '웹 관리는 계정이 필요해요. 만 16세 이상만 쓸 수 있고, 생년월일은 묻지 않아요.' }),
    Checkbox('만 16세 이상이에요', false, (v) => { ok = v; btn.disabled = !ok; }), btn);
}

function syncChip(a) {
  if (a.sync === 'synced') return Badge(`적용됨 · rev ${a.rev || 1}`, 'secondary', 'check');
  if (a.sync === 'pending') return Badge('Android 적용 대기 · 0/1대', 'warn', 'sync');
  if (a.sync === 'draft') return Badge('초안 · 서버 확정 전', 'warn', 'offline');
  return Badge('이 기기 전용', 'neutral', 'phone');
}

function WebSchedules() {
  const s = S();
  const rows = s.alarms.filter((a) => a.kind === 'group' || a.sync !== 'local').sort(byTime);
  const hiddenLocal = s.alarms.filter((a) => a.kind === 'personal' && a.sync === 'local').length;
  const table = h('table', { class: 'wtable' },
    h('thead', {}, h('tr', {}, ...['알람', '반복', '다음 울림(서버 계산)', 'Android 적용', '내 참여', ''].map((t) => h('th', { scope: 'col', text: t })))),
    h('tbody', {}, ...rows.map((a) => {
      const g = a.kind === 'group' ? Store.group(a.groupId) : null;
      const t = isActive(a) ? nextOccurrence(a) : null;
      return h('tr', { class: webEditing && webEditing.id === a.id ? 'is-sel' : '' },
        h('td', {}, h('span', { class: 'wt-time', text: fmt.time(a.h, a.m) }), h('span', { class: 'wt-name', text: a.label }), h('span', { class: 'wt-sub', text: g ? `${g.name} · ${ROLE_KO[g.role]}` : '개인' })),
        h('td', { text: fmt.days(a.days) }),
        h('td', {}, t ? h('span', { text: `${fmt.dayHeader(t)} ${fmt.ts(t)}` }) : h('span', { class: 'wt-sub', text: a.kind === 'group' && !a.joined ? '참여 안 함' : '꺼짐' }), h('span', { class: 'wt-sub', text: 'Asia/Seoul' })),
        h('td', {}, syncChip(a)),
        h('td', {}, a.kind === 'group'
          ? Switch({ checked: a.joined, label: `${a.label} 내 참여`, onChange: (v) => { a.joined = v; Store.save(); softRefresh(); toast(v ? '참여를 켰어요 · Android 기기에 적용돼요' : '참여를 껐어요'); } })
          : Switch({ checked: a.enabled, label: `${a.label} 켜기`, onChange: (v) => { a.enabled = v; Store.save(); softRefresh(); toast(v ? '알람을 켰어요 · Android 기기에 적용돼요' : '알람을 껐어요'); } })),
        h('td', {}, IconBtn('edit', `${a.label} 편집`, () => { webEditing = { id: a.id }; renderWeb(true); })));
    })));
  return h('div', {},
    h('div', { class: 'tcard wtable-wrap' }, table),
    hiddenLocal ? Note(`로그인 전 이 기기에서 만든 로컬 알람 ${hiddenLocal}개는 웹에 보이지 않아요.`, 'neutral') : null,
    Note('해제·스누즈는 웹에서 할 수 없어요. 저장한 변경은 서버 확정 후 Android 기기에 적용돼요.', 'neutral', 'lock'));
}

/* M3 사이드 시트: 시간 입력(입력 모드) + 요일 + 이름 → 저장 → 적용 대기 → 적용됨 */
function WebSideSheet() {
  const s = S();
  const src = webEditing.id ? Store.alarm(webEditing.id) : null;
  const d = webEditing.draft || (webEditing.draft = src ? JSON.parse(JSON.stringify(src)) : { id: null, kind: 'personal', h: 7, m: 0, days: [1, 2, 3, 4, 5], label: '', enabled: true, snoozeMin: 5, sound: true, vibrate: true, tz: 'Asia/Seoul' });
  const def = canDefine(d);
  const status = h('div', { class: 'side-status', 'aria-live': 'polite' });
  const close = () => { webEditing = null; renderWeb(true); };
  const hourIn = h('input', { class: 'tp-input', inputmode: 'numeric', maxlength: 2, value: String(fmt.h12(d.h)), 'aria-label': '시(1~12)', disabled: !def });
  const minIn = h('input', { class: 'tp-input', inputmode: 'numeric', maxlength: 2, value: pad(d.m), 'aria-label': '분(0~59)', disabled: !def });
  const readTime = () => {
    const hh = parseInt(hourIn.value, 10), mm = parseInt(minIn.value, 10);
    if (hh >= 1 && hh <= 12) d.h = (hh % 12) + (d.h >= 12 ? 12 : 0);
    if (mm >= 0 && mm <= 59) d.m = mm;
    hourIn.value = String(fmt.h12(d.h)); minIn.value = pad(d.m);
  };
  hourIn.addEventListener('change', readTime); minIn.addEventListener('change', readTime);
  const per = h('div', { class: 'tp-period', role: 'radiogroup', 'aria-label': '오전/오후' }, ...[['오전', false], ['오후', true]].map(([l, pm]) => {
    const b = h('button', { type: 'button', role: 'radio', class: 'tp-per', 'aria-checked': String((d.h >= 12) === pm), disabled: !def, text: l });
    b.addEventListener('click', () => { if ((d.h >= 12) !== pm) d.h = (d.h + 12) % 24; per.querySelectorAll('.tp-per').forEach((x) => x.setAttribute('aria-checked', String(x === b))); });
    return b;
  }));
  const a0 = src;
  if (webEditing.phase === 'saving') status.append(h('div', { class: 'lin-prog', role: 'progressbar', 'aria-label': '저장 중' }), h('span', { text: '저장 중…' }));
  if (webEditing.phase === 'pending' && a0) status.append(syncChip(a0), h('span', { class: 'wt-sub', text: '서버에 저장됐어요. Android 기기가 받으면 “적용됨”으로 바뀌어요.' }));
  const save = Btn('filled', '저장', { disabled: !!webEditing.phase, onClick: () => {
    readTime();
    d.label = (d.label || '').trim().slice(0, 30) || '알람';
    let a = src;
    if (!a) { a = d; a.id = Store.uid('a'); a.rev = 0; s.alarms.push(a); webEditing.id = a.id; webEditing.draft = null; }
    else Object.assign(a, { h: d.h, m: d.m, days: d.days, label: d.label });
    a.sync = 'pending';
    Store.save();
    const ed = webEditing;
    ed.phase = 'saving'; renderWeb(true);
    setTimeout(() => {
      if (webEditing !== ed) return;
      ed.phase = 'pending'; renderWeb(true); renderScreen(true);
      setTimeout(() => {
        a.sync = 'synced'; a.rev = (a.rev || 0) + 1; Store.save();
        if (webEditing === ed) webEditing = null;
        renderWeb(true); renderScreen(true);
        toast(`적용됨 · rev ${a.rev} — Android 기기에 반영됐어요`);
      }, 2200);
    }, 900);
  } });
  const aside = h('aside', { class: 'side-sheet', 'aria-label': '일정 편집' },
    h('header', { class: 'side-head' }, h('h2', { class: 'sec-title', text: d.id ? '일정 편집' : '새 일정' }), IconBtn('close', '닫기', close)),
    h('div', { class: 'side-body' },
      !def ? Note('그룹 일정은 소유자·관리자만 바꿀 수 있어요. 내 참여는 표에서 바꿀 수 있어요.', 'neutral', 'lock') : null,
      h('p', { class: 'block-label', text: '시간' }),
      h('div', { class: 'tp-top tp-top-web' }, h('label', { class: 'tp-field' }, hourIn, h('span', { class: 'tp-sub', text: '시' })), h('span', { class: 'tp-colon', text: ':' }), h('label', { class: 'tp-field' }, minIn, h('span', { class: 'tp-sub', text: '분' })), per),
      h('p', { class: 'block-label', text: '반복' }),
      h('div', { class: 'days days-web', role: 'group', 'aria-label': '요일' }, ...[0, 1, 2, 3, 4, 5, 6].map((x) => {
        const b = h('button', { type: 'button', class: 'day' + (d.days.includes(x) ? ' is-on' : ''), 'aria-pressed': String(d.days.includes(x)), 'aria-label': DAY_KO[x] + '요일', disabled: !def, text: DAY_KO[x] });
        b.addEventListener('click', () => { d.days = d.days.includes(x) ? d.days.filter((y) => y !== x) : [...d.days, x]; b.classList.toggle('is-on'); b.setAttribute('aria-pressed', String(d.days.includes(x))); });
        return b;
      })),
      Field({ label: '알람 이름', value: d.label, readonly: !def, onInput: (v) => { d.label = v; } }),
      d.kind === 'group' ? Note('그룹 정의 변경은 앞으로의 회차에 적용돼요. 이미 울리는 회차는 각자 끝낼 때까지 유지돼요.', 'primary', 'group') : null,
      status),
    h('footer', { class: 'side-foot' }, Btn('text', '취소', { onClick: close }), def ? save : null));
  if (!webEditing.animated) { webEditing.animated = true; requestAnimationFrame(() => Motion.animate(aside, [{ transform: 'translateX(100%)' }, { transform: 'none' }], { spring: 'default-spatial' })); }
  return aside;
}

function WebGroups() {
  const s = S();
  if (!s.groups.length) return EmptyState({ n: 6, ic: 'group', title: '그룹이 없어요', body: '앱에서 그룹을 만들거나 초대 링크로 가입하세요.' });
  const sel = Store.group(ui.webGroup) || s.groups[0];
  return h('div', { class: 'web-split' },
    h('ul', { class: 'card-list web-glist', role: 'list' }, ...s.groups.map((g) => h('li', {},
      h('button', { type: 'button', class: 'row row-btn wg' + (g === sel ? ' is-sel' : ''), 'aria-current': g === sel ? 'true' : null, onclick: () => { ui.webGroup = g.id; saveUi(); Motion.transition('web', () => renderWeb(true)); } },
        GroupMark(g.name, 40), h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: g.name }), h('span', { class: 'row-sub', text: `멤버 ${g.members.length} · ${ROLE_KO[g.role]}` })))))),
    h('section', { class: 'web-gdetail' },
      h('div', { class: 'ghero ghero-web' }, GroupMark(sel.name, 56), h('div', {}, h('h2', { class: 'ghero-name', text: sel.name }), h('p', { class: 'ghero-sub', text: `멤버 ${sel.members.length} · 내 역할 ${ROLE_KO[sel.role]}` })), AvatarStack(sel.members.map((m) => m.name), 5, 32)),
      h('h3', { class: 'sec-title', text: '최근 회차 · 조회 전용' }),
      RoundCard(sel, { readOnly: true }),
      h('h3', { class: 'sec-title', text: '내 공개 설정' }),
      h('div', { class: 'tcard' }, SwitchRow({ icon: 'eye-off', title: '내 해제·스누즈를 그룹에 공개', sub: '기본 꺼짐 · 끄면 지난 현황도 그룹에서 숨겨요', checked: sel.shareResponse, onChange: (v) => { sel.shareResponse = v; Store.save(); softRefresh(); toast(v ? '응답 공개를 켰어요' : '응답 공개를 껐어요 · 지난 현황도 숨겨요'); } }))));
}

function WebDevices() {
  const s = S();
  return h('div', { class: 'tcard' }, ...s.devices.map((d) => h('div', { class: 'row' },
    h('span', { class: 'row-lead' }, icon(d.web ? 'laptop' : d.kind)),
    h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: d.name + (d.web ? ' · 이 브라우저' : (d.note ? ` · ${d.note}` : '')) }),
      h('span', { class: 'row-sub', text: d.web ? '알람 기기가 아니에요 · 조회·관리 전용' : `수신 ${d.receiving ? '켜짐' : '꺼짐'} · 적용 rev ${d.rev} · 접속 ${d.seen}` })),
    d.web ? Badge('알람 기기 아님', 'outline') : Switch({ checked: d.receiving, label: `${d.name} 알람 수신`, onChange: (v) => { d.receiving = v; Store.save(); toast(v ? `${d.name} 수신을 켰어요` : `${d.name} 수신을 껐어요`); } }))),
  Note('알람 받을 기기는 최대 5대예요. 한도를 넘으면 자동으로 빼지 않고 여기서 직접 정리해요.', 'neutral'));
}
