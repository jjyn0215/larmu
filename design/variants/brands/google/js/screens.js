/* Android 앱 화면: 오늘 · 알람 편집(+시간 선택기) · 함께 · 그룹 상세 · 초대 · 기록 + 시트 */
'use strict';

const SCOPE_TEXT = { SELF: '내 기기만', GROUP: '그룹 전체 · 동의한 멤버만', DEVICE: '이 기기만' };
const ROLE_KO = { Owner: '소유자', Admin: '관리자', Member: '멤버' };
const byTime = (a, b) => a.h * 60 + a.m - (b.h * 60 + b.m);

/* ══ 오늘 ══════════════════════════════════════ */
function TodayScreen() {
  const s = S();
  const el = h('div', {});
  el.append(TopBar('오늘', { actions: tabActions() }), Hero());
  const issues = s.readiness.filter((x) => !x.ok).length;
  el.append(h('div', { class: 'quick-row' },
    h('button', { type: 'button', class: 'btn btn-tonal quick' + (issues ? ' is-warn' : ''), onclick: openReadiness },
      icon(issues ? 'shield-alert' : 'shield'), h('span', { text: issues ? `울림 준비 · 확인 ${issues}` : '울림 준비 완료' })),
    h('button', { type: 'button', class: 'btn btn-tonal quick', onclick: startTest }, icon('play'), h('span', { text: '1분 시험 울림' }))));

  const f = s.filter;
  el.append(h('div', { class: 'chips', role: 'group', 'aria-label': '알람 종류 필터' },
    ...[['all', '전체'], ['personal', '개인'], ['group', '그룹']].map(([v, l]) => Chip({ label: l, selected: f === v, onClick: () => { s.filter = v; Store.save(); renderScreen(true); } }))));

  const list = s.alarms.filter((a) => f === 'all' || a.kind === f).sort(byTime);
  if (!list.length) {
    el.append(EmptyState({ n: 9, ic: 'alarm', title: s.alarms.length ? '이 종류의 알람이 없어요' : '첫 알람을 만들어 보세요',
      body: '로그인 없이 바로 만들 수 있어요. 알람은 이 기기에서 울려요.',
      actions: [Btn('filled', '알람 만들기', { icon: 'plus', onClick: (e) => openEdit(null, e.currentTarget) })] }));
  } else {
    el.append(h('ul', { class: 'card-list', role: 'list' }, ...list.map(AlarmCard)));
  }
  el.append(h('div', { class: 'fab-space' }));
  return el;
}

function deviceLine(a) {
  const s = S();
  const rx = s.devices.filter((d) => !d.web && (d.receiving || d.id === 'd1'));
  if (a.kind === 'personal' && a.sync === 'local') return '이 기기(Pixel 8)에서 울려요';
  return `울릴 기기: ${rx.map((d) => d.name).join(', ')} (${rx.length}대)`;
}

function Hero() {
  const nr = nextRing();
  const card = h('section', { class: 'hero', 'aria-label': '다음 울림' });
  const deco = h('div', { class: 'hero-art', 'aria-hidden': 'true' }, shapeSvg(9, 0.07, 'hero-shape'));
  if (!nr) {
    deco.append(icon('moon', 'hero-ic'));
    card.append(deco, h('p', { class: 'hero-kicker', text: '다음 울림' }), h('p', { class: 'hero-empty', text: '켜진 알람이 없어요' }),
      h('p', { class: 'hero-sub', text: '알람을 켜면 남은 시간과 울릴 기기를 여기서 보여 줘요.' }));
    return card;
  }
  const a = nr.a; const d = new Date(nr.t);
  const g = a.kind === 'group' ? Store.group(a.groupId) : null;
  deco.append(icon(d.getHours() >= 5 && d.getHours() < 12 ? 'sun' : 'moon', 'hero-ic'));
  append(card, [deco,
    h('p', { class: 'hero-kicker', text: nr.snoozed ? '스누즈 중 · 다시 울림' : '다음 울림' }),
    h('p', { class: 'hero-time' }, h('span', { class: 'hero-period', text: fmt.period(d.getHours()) }), h('span', { class: 'hero-clock', text: fmt.clock(d.getHours(), d.getMinutes()) })),
    h('p', { class: 'hero-remain', id: 'heroRemain', dataset: { t: String(nr.t) }, text: `${fmt.dayHeader(nr.t)} · ${fmt.remain(nr.t - Date.now())}` }),
    h('div', { class: 'hero-tags' },
      Badge(g ? `그룹 · ${g.name}` : '개인 알람', 'hero', g ? 'group' : 'lock'),
      Badge(a.label, 'hero', 'label')),
    h('p', { class: 'hero-dev' }, icon('phone'), h('span', { text: deviceLine(a) })),
    nr.snoozed ? Btn('filled', '지금 다시 울리기(시연)', { icon: 'alarm', cls: 'hero-btn', onClick: () => startRing(a.id, { fromSnooze: true }) }) : null]);
  return card;
}

function alarmBadges(a) {
  const s = S(); const out = [];
  if (a.kind === 'personal' && !a.enabled) out.push(Badge('꺼짐', 'neutral'));
  if (a.kind === 'group' && !a.joined) out.push(Badge('참여 안 함', 'neutral'));
  if (a.kind === 'group' && a.joined && !a.enabled) out.push(Badge('그룹에서 일시 중지', 'neutral'));
  if (a.sync === 'pending') out.push(Badge('동기화 대기', 'warn', 'sync'));
  if (a.sync === 'draft') out.push(Badge('초안 · 서버 확정 전', 'warn', 'offline'));
  if (s.pendingRemote[a.id]) out.push(Badge('원격 미확인', 'warn', 'remote'));
  const sn = s.snooze[a.id];
  if (sn) out.push(Badge(`스누즈 중 · ${fmt.ts(sn.until)}`, 'primary', 'snooze'));
  if (a.kind === 'group' && a.joined && (a.dismissScope === 'GROUP' || a.snoozeScope === 'GROUP')) out.push(Badge('그룹 범위', 'tertiary', 'remote'));
  return out;
}

function AlarmCard(a) {
  const g = a.kind === 'group' ? Store.group(a.groupId) : null;
  const on = isActive(a);
  const li = h('li', { class: 'acard' + (on ? ' is-on' : ''), dataset: { id: a.id } });
  const badges = alarmBadges(a);
  li.append(
    h('button', { type: 'button', class: 'card-open', 'aria-label': `${a.label}, ${fmt.time(a.h, a.m)}, ${fmt.days(a.days)} — 편집`, onclick: () => openEdit(a.id, li) }),
    h('div', { class: 'acard-main' },
      h('p', { class: 'acard-time' }, h('span', { class: 'acard-period', text: fmt.period(a.h) }), h('span', { text: fmt.clock(a.h, a.m) })),
      h('p', { class: 'acard-meta' }, a.kind === 'group' ? icon('group') : null, h('span', { text: `${a.label} · ${fmt.days(a.days)}` })),
      g ? h('p', { class: 'acard-group', text: `${g.name} · ${ROLE_KO[g.role]}` }) : null,
      badges.length ? h('div', { class: 'badges' }, ...badges) : null),
    Switch({ checked: on, label: a.kind === 'group' ? `${a.label} 내 참여` : `${a.label} 켜기`, onChange: (v) => toggleAlarm(a, v) }));
  return li;
}

function toggleAlarm(a, v) {
  const s = S();
  const undo = () => { apply(!v); Store.save(); renderScreen(true); };
  const apply = (val) => {
    if (a.kind === 'group') a.joined = val; else a.enabled = val;
    if (!val) delete s.snooze[a.id];
    if (a.kind === 'personal' && s.signedIn && a.sync !== 'local') a.sync = s.online ? 'synced' : 'pending';
  };
  apply(v); Store.save(); softRefresh();
  const t = nextOccurrence(a);
  if (a.kind === 'group') {
    toast(v ? `참여했어요 · ${t ? fmt.remain(t - Date.now()) : ''} 내 기기에서 울려요` : '참여를 껐어요 · 이 기기 예약을 바로 취소했어요', { action: '실행 취소', onAction: undo });
  } else {
    toast(v ? `알람을 켰어요 · ${t ? fmt.remain(t - Date.now()) : ''} 울려요` : '알람을 껐어요', { action: '실행 취소', onAction: undo });
  }
}

/* ══ 알람 편집(전체 화면 대화상자) ═══════════════ */
let draft = null;
let editOrigin = null;

function openEdit(id, fromEl, preset) {
  const s = S();
  const a = id ? Store.alarm(id) : null;
  if (id && !a) return;
  draft = a ? JSON.parse(JSON.stringify(a)) : {
    id: null, kind: 'personal', h: 7, m: 0, days: [1, 2, 3, 4, 5], label: '', tz: 'Asia/Seoul', sound: true, vibrate: true, snoozeMin: 5,
    enabled: true, groupId: null, joined: false, dismissScope: 'SELF', snoozeScope: 'SELF', allowRemoteDismiss: false, allowRemoteSnooze: false, ...preset,
  };
  editOrigin = { id, back: s.route.name === 'edit' ? lastTabRoute : s.route, fromFab: fromEl && fromEl.classList.contains('fab') };
  closeOverlays();
  go({ name: 'edit', id }, { kind: 'ct', from: fromEl && fromEl.isConnected ? fromEl : null, ctSelf: true });
}

function closeEdit(msg) {
  const back = editOrigin ? editOrigin.back : { name: 'today' };
  const targetId = draft && draft.id;
  const fromFab = editOrigin && editOrigin.fromFab;
  const ed = $('#screenHost .screen');
  go(back, {
    kind: 'ct-back', from: ed,
    target: () => (targetId && $(`#screenHost [data-id="${targetId}"]`)) || (fromFab ? $('#fab') : null),
  }).finished.then(() => { draft = null; });
  if (msg) setTimeout(() => toast(msg.text, msg.opts), 280);
}

function canDefine(a) {
  if (a.kind === 'personal') return true;
  const g = Store.group(a.groupId);
  return !g || g.role === 'Owner' || g.role === 'Admin';
}

function EditScreen() {
  const a = draft; const s = S();
  const isNew = !a.id;
  const g = a.kind === 'group' ? Store.group(a.groupId) : null;
  const def = canDefine(a);
  const el = h('div', { class: 'edit' });
  el.append(h('header', { class: 'topbar topbar-dialog' },
    IconBtn('close', '닫기(저장 안 함)', () => closeEdit()),
    h('h1', { class: 'topbar-title', text: isNew ? '새 알람' : (a.kind === 'group' ? '그룹 알람' : '알람 편집') }),
    Btn('filled', '저장', { cls: 'btn-save', onClick: saveEdit })));

  const body = h('div', { class: 'edit-body' });
  body.append(h('button', { type: 'button', class: 'time-display', disabled: !def, onclick: openTimePicker, 'aria-label': `시간 ${fmt.time(a.h, a.m)}${def ? ', 바꾸기' : ', 그룹 관리자만 바꿀 수 있음'}` },
    h('span', { class: 'td-period', text: fmt.period(a.h) }), h('span', { class: 'td-clock', text: fmt.clock(a.h, a.m) }), icon(def ? 'clock' : 'lock', 'td-ic')));
  if (!def) body.append(Note('그룹 일정(시간·반복·이름)은 소유자·관리자만 바꿀 수 있어요. 아래 “내 설정”은 나만의 설정이에요.', 'neutral', 'lock'));

  // 반복
  const sum = h('span', { class: 'sec-aside', text: fmt.days(a.days) });
  const dayBtns = [0, 1, 2, 3, 4, 5, 6].map((d) => {
    const b = h('button', { type: 'button', class: 'day' + (a.days.includes(d) ? ' is-on' : ''), 'aria-pressed': String(a.days.includes(d)), 'aria-label': DAY_KO[d] + '요일', disabled: !def, text: DAY_KO[d] });
    b.addEventListener('click', () => {
      a.days = a.days.includes(d) ? a.days.filter((x) => x !== d) : [...a.days, d];
      b.classList.toggle('is-on'); b.setAttribute('aria-pressed', String(a.days.includes(d)));
      sum.textContent = fmt.days(a.days); refreshPreview();
    });
    return b;
  });
  const preset = (days) => () => { a.days = days; dayBtns.forEach((b, i) => { const on = days.includes(i); b.classList.toggle('is-on', on); b.setAttribute('aria-pressed', String(on)); }); sum.textContent = fmt.days(a.days); refreshPreview(); };
  body.append(h('section', { class: 'sec' }, h('h2', { class: 'sec-title' }, h('span', { text: '반복' }), sum),
    h('div', { class: 'days', role: 'group', 'aria-label': '요일' }, ...dayBtns),
    def ? h('div', { class: 'chips chips-tight' }, Chip({ label: '평일', onClick: preset([1, 2, 3, 4, 5]), pressed: false }), Chip({ label: '주말', onClick: preset([0, 6]), pressed: false }), Chip({ label: '매일', onClick: preset([0, 1, 2, 3, 4, 5, 6]), pressed: false }), Chip({ label: '한 번', onClick: preset([]), pressed: false })) : null));

  body.append(h('section', { class: 'sec' }, Field({ label: '알람 이름', value: a.label, readonly: !def, onInput: (v) => { a.label = v; } }),
    ListRow({ icon: 'globe', title: '시간대', sub: tzLabel(a.tz), onClick: def ? openTzSheet : null })));

  // 종류
  if (isNew) {
    const admins = s.groups.filter((x) => x.role !== 'Member');
    const kindSeg = Segmented([{ value: 'personal', label: '개인' }, { value: 'group', label: '그룹', disabled: !s.signedIn || !admins.length }], a.kind, (v) => {
      a.kind = v; if (v === 'group' && !a.groupId) a.groupId = admins[0].id; if (v === 'personal') a.groupId = null;
      renderScreen(true);
    }, '알람 종류');
    const sec = h('section', { class: 'sec' }, h('h2', { class: 'sec-title', text: '종류' }), kindSeg);
    if (!s.signedIn) sec.append(Note('그룹 알람은 로그인(만 16세 이상) 후 소유자·관리자인 그룹에서 만들 수 있어요.', 'neutral'));
    else if (!admins.length) sec.append(Note('소유자·관리자인 그룹이 없어요. 멤버는 그룹 알람을 만들 수 없어요.', 'neutral'));
    if (a.kind === 'group') {
      sec.append(h('div', { class: 'chips chips-tight', role: 'radiogroup', 'aria-label': '그룹 선택' }, ...admins.map((x) => {
        const c = Chip({ label: x.name, selected: a.groupId === x.id, onClick: () => { a.groupId = x.id; renderScreen(true); }, pressed: false });
        c.setAttribute('role', 'radio'); c.setAttribute('aria-checked', String(a.groupId === x.id));
        return c;
      })));
    }
    body.append(sec);
  }
  if (a.kind === 'group') {
    body.append(Note('그룹 알람은 시간·반복·이름만 함께 써요. 소리·스누즈·범위·원격 허용은 멤버마다 따로 정해요. 서버에 저장된 뒤 참여한 멤버 기기에 적용돼요.', 'primary', 'group'));
  }

  // 내 설정
  const mine = h('section', { class: 'sec' }, h('h2', { class: 'sec-title', text: a.kind === 'group' ? '내 설정 · 나에게만 적용' : '소리와 스누즈' }));
  if (a.kind === 'group') {
    mine.append(SwitchRow({ icon: 'alarm', title: '이 알람에 참여', sub: '켜면 내 알람 기기에 예약돼요. 가입만으로는 켜지지 않아요.', checked: a.joined, onChange: (v) => { a.joined = v; } }));
  }
  mine.append(
    SwitchRow({ icon: 'music', title: '소리', sub: '새벽 종소리 · 이 기기 음량', checked: a.sound, onChange: (v) => { a.sound = v; } }),
    SwitchRow({ icon: 'vibrate', title: '진동', checked: a.vibrate, onChange: (v) => { a.vibrate = v; } }),
    h('div', { class: 'field-block' }, h('p', { class: 'block-label', text: '스누즈 간격' }),
      Segmented([5, 10, 15].map((n) => ({ value: n, label: `${n}분` })), a.snoozeMin, (v) => { a.snoozeMin = v; }, '스누즈 간격'),
      h('p', { class: 'block-help', text: '한 회차에 스누즈는 최대 3번이에요.' })));
  body.append(mine);

  if (a.kind === 'group') body.append(ScopeSection(a));

  body.append(h('div', { id: 'previewBox' }, PreviewCard(a)));

  if (!isNew) {
    if (a.kind === 'personal' || def) body.append(Btn('text', a.kind === 'group' ? '그룹 알람 삭제(모든 멤버)' : '알람 삭제', { icon: 'delete', cls: 'btn-danger', onClick: deleteAlarm }));
  }
  el.append(body);
  return el;
}

function ScopeSection(a) {
  const sec = h('section', { class: 'sec' }, h('h2', { class: 'sec-title', text: '해제·스누즈 범위' }),
    h('p', { class: 'sec-help', text: '“그룹 전체”는 같은 행동을 허용한 참여 멤버에게만 전해져요. 해제와 스누즈는 따로 정해요.' }));
  const block = (title, key, allowKey, hint) => {
    const id = 'hint-' + key;
    return h('div', { class: 'field-block' }, h('p', { class: 'block-label', text: title }),
      Segmented([{ value: 'SELF', label: '내 기기만' }, { value: 'GROUP', label: '그룹 전체', disabled: !a[allowKey], describedBy: id }], a[key], (v) => { a[key] = v; }, title),
      h('p', { class: 'block-help', id, text: a[allowKey] ? '그룹 전체 = 동의한 참여 멤버만. 성공·즉시 반영은 보장되지 않아요.' : hint }));
  };
  sec.append(
    block('해제 범위', 'dismissScope', 'allowRemoteDismiss', '그룹 전체로 보내려면 먼저 아래 “다른 멤버의 해제 허용”을 켜야 해요.'),
    block('스누즈 범위', 'snoozeScope', 'allowRemoteSnooze', '그룹 전체로 보내려면 먼저 아래 “다른 멤버의 스누즈 허용”을 켜야 해요.'),
    h('h2', { class: 'sec-title sec-title-sub', text: '다른 멤버의 원격 행동 받기' }),
    SwitchRow({ icon: 'remote', title: '다른 멤버가 내 알람 해제', sub: '기본 꺼짐 · 늦잠 위험이 있어요', checked: a.allowRemoteDismiss, onChange: (v, sw) => consentToggle(a, 'dismiss', v, sw) }),
    SwitchRow({ icon: 'snooze', title: '다른 멤버가 내 알람 스누즈', sub: '기본 꺼짐 · 울리는 중일 때만, 회차당 최대 2회', checked: a.allowRemoteSnooze, onChange: (v, sw) => consentToggle(a, 'snooze', v, sw) }));
  return sec;
}

function consentToggle(a, type, v, sw) {
  const allowKey = type === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
  const scopeKey = type === 'dismiss' ? 'dismissScope' : 'snoozeScope';
  if (!v) {
    a[allowKey] = false;
    const reverted = a[scopeKey] === 'GROUP';
    a[scopeKey] = 'SELF';
    softRefresh(300);
    toast(`원격 ${type === 'dismiss' ? '해제' : '스누즈'} 허용을 껐어요${reverted ? ' · 범위를 “내 기기만”으로 돌렸어요' : ''}. 이 기기에서 바로 차단돼요.`);
    return true;
  }
  openConsentSheet(type, () => { a[allowKey] = true; setSwitch(sw, true); softRefresh(300); });
  return false;
}

function openConsentSheet(type, onOk) {
  const isD = type === 'dismiss';
  openSheet({
    title: isD ? '다른 멤버가 내 알람을 해제하도록 허용할까요?' : '다른 멤버가 내 알람을 스누즈하도록 허용할까요?',
    build: (b, close) => {
      let ok = false;
      const allow = Btn('filled', '허용', { disabled: true, onClick: () => { close(); onOk(); toast(isD ? '원격 해제를 허용했어요 · 언제든 끌 수 있어요' : '원격 스누즈를 허용했어요 · 언제든 끌 수 있어요'); } });
      b.append(
        h('div', { class: 'risk' }, icon('warn'), h('p', { text: isD ? '늦잠 위험: 내가 일어나지 않았는데도 다른 멤버의 해제로 내 알람이 멈출 수 있어요.' : '스누즈가 겹치면 예상보다 늦게 일어날 수 있어요.' })),
        h('ul', { class: 'bullets' },
          ...(isD
            ? ['“그룹 전체”로 해제한 멤버의 명령이 내 기기의 현재 울림을 멈출 수 있어요.', '다음 회차는 바뀌지 않아요.', '끄면 이 기기에서 바로 차단돼요. 오프라인인 다른 내 기기에는 늦게 반영될 수 있어요.']
            : ['지금 울리는 중일 때만 적용돼요. 이미 스누즈 중이면 바뀌지 않아요.', '다른 멤버의 원격 스누즈는 회차당 최대 2회, 내가 직접 누를 1회는 항상 남겨 둬요.', '같은 사람은 같은 회차에 60초에 한 번만 보낼 수 있어요.']).map((t) => h('li', { text: t }))),
        Checkbox('위 내용을 이해했어요', false, (v) => { ok = v; allow.disabled = !ok; }),
        h('div', { class: 'sheet-actions' }, Btn('text', '취소', { onClick: () => close() }), allow));
    },
  });
}

function tzLabel(tz) { return ({ 'Asia/Seoul': '서울 (GMT+9)', 'America/Los_Angeles': '로스앤젤레스 (GMT-7, 서머타임)', 'Asia/Kolkata': '콜카타 (GMT+5:30)' })[tz] || tz; }

function openTzSheet() {
  openSheet({ title: '시간대', build: (b, close) => {
    ['Asia/Seoul', 'America/Los_Angeles', 'Asia/Kolkata'].forEach((tz) => {
      b.append(h('button', { type: 'button', class: 'row row-btn' + (draft.tz === tz ? ' is-sel' : ''), 'aria-pressed': String(draft.tz === tz), onclick: () => { draft.tz = tz; close(); renderScreen(true); } },
        h('span', { class: 'row-lead' }, icon(draft.tz === tz ? 'check' : 'globe')), h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: tzLabel(tz) }), h('span', { class: 'row-sub', text: tz }))));
    });
    b.append(Note('시안은 기기 시간대로 계산해요. 실제 다음 회차·DST 판정은 공통 도메인이 해요.', 'neutral'));
  } });
}

function PreviewCard(a) {
  const next = upcoming(a, 3);
  return h('section', { class: 'preview' },
    h('h2', { class: 'sec-title', text: '저장하면' }),
    next.length
      ? h('ol', { class: 'preview-list' }, ...next.map((t, i) => h('li', {}, h('span', { class: 'pv-n', text: i ? `${i + 1}` : '다음' }), h('span', { text: `${fmt.dayHeader(t)} ${fmt.ts(t)}` }))))
      : h('p', { class: 'row-sub', text: '반복 요일을 고르면 다음 울림을 보여 줘요.' }),
    h('p', { class: 'preview-dev' }, icon('phone'), h('span', { text: deviceLine(a) })),
    h('p', { class: 'preview-dev' }, icon('laptop'), h('span', { text: '웹 브라우저는 알람을 울리지 않아요' })));
}
function refreshPreview() { const box = $('#previewBox'); if (box && draft) box.replaceChildren(PreviewCard(draft)); }

function saveEdit() {
  const a = draft; const s = S();
  a.label = (a.label || '').trim().slice(0, 30) || (a.kind === 'group' ? '그룹 알람' : '알람');
  if (a.kind === 'group' && !a.groupId) { toast('그룹을 골라 주세요'); return; }
  const isNew = !a.id;
  if (isNew) { a.id = Store.uid(a.kind === 'group' ? 'g' : 'a'); a.rev = 0; s.alarms.push(a); }
  else { const i = s.alarms.findIndex((x) => x.id === a.id); s.alarms[i] = a; }
  let text;
  if (a.kind === 'group') {
    if (!s.online) { a.sync = 'draft'; text = '오프라인이라 초안으로 보관했어요 · 연결되면 서버 확정 후 공유해요'; }
    else {
      a.sync = 'pending'; text = '저장했어요 · 서버 확정 후 멤버 기기에 적용 중';
      const id = a.id;
      setTimeout(() => { const x = Store.alarm(id); if (x && x.sync === 'pending') { x.sync = 'synced'; x.rev = (x.rev || 0) + 1; Store.save(); softRefresh(0); } }, 2200);
    }
  } else {
    a.sync = s.signedIn ? (s.online ? 'synced' : 'pending') : 'local';
    const t = nextOccurrence(a);
    text = !a.enabled ? '저장했어요 · 꺼져 있어서 울리지 않아요' : (t ? `${fmt.remain(t - Date.now())} 울려요` : '저장했어요');
  }
  Store.save();
  closeEdit({ text });
}

function deleteAlarm() {
  const a = draft; const s = S();
  const doDelete = () => {
    const idx = s.alarms.findIndex((x) => x.id === a.id);
    const removed = s.alarms.splice(idx, 1)[0];
    delete s.snooze[a.id];
    Store.save();
    draft.id = null;
    closeEdit({ text: '알람을 삭제했어요', opts: { action: '실행 취소', onAction: () => { s.alarms.splice(idx, 0, removed); Store.save(); renderScreen(true); } } });
  };
  if (a.kind === 'group') {
    openDialog({ icon: 'delete', title: '그룹 알람을 삭제할까요?', build: (b) => b.append(h('p', { text: '모든 멤버의 앞으로 회차가 사라져요. 이미 울리고 있는 울림은 각자 끝낼 때까지 유지돼요.' })),
      actions: [['text', '취소'], ['text', '삭제', doDelete, 'btn-danger']] });
  } else doDelete();
}

/* ══ 시간 선택기(M3: 다이얼 ⇄ 입력) ═══════════════ */
function openTimePicker() {
  if (!draft) return;
  let H = draft.h, M = draft.m, mode = 'dial', unit = 'hour';
  openDialog({
    cls: 'tp', label: '시간 선택',
    build: (body, close) => {
      const draw = () => {
        body.replaceChildren(h('p', { class: 'tp-head', text: mode === 'dial' ? '시간 선택' : '시간 입력' }));
        const top = h('div', { class: 'tp-top' });
        if (mode === 'dial') {
          const box = (u, txt, lbl) => h('button', { type: 'button', class: 'tp-box' + (unit === u ? ' is-on' : ''), 'aria-pressed': String(unit === u), 'aria-label': lbl, onclick: () => { unit = u; draw(); } }, txt);
          top.append(box('hour', String(fmt.h12(H)), `시 ${fmt.h12(H)}, 다이얼에서 고르기`), h('span', { class: 'tp-colon', text: ':' }), box('minute', pad(M), `분 ${M}, 다이얼에서 고르기`));
        } else {
          const inp = (u, val, lbl) => {
            const i = h('input', { class: 'tp-input', inputmode: 'numeric', maxlength: 2, 'aria-label': lbl, value: val });
            i.addEventListener('focus', () => i.select());
            i.addEventListener('keydown', (e) => {
              if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
                e.preventDefault(); const d = e.key === 'ArrowUp' ? 1 : -1;
                if (u === 'hour') { const p = H >= 12; let x = ((fmt.h12(H) - 1 + d + 12) % 12) + 1; H = (x % 12) + (p ? 12 : 0); i.value = String(fmt.h12(H)); }
                else { M = (M + d + 60) % 60; i.value = pad(M); }
              }
            });
            i.addEventListener('change', () => {
              const n = parseInt(i.value, 10);
              if (u === 'hour') { if (n >= 1 && n <= 12) H = (n % 12) + (H >= 12 ? 12 : 0); i.value = String(fmt.h12(H)); }
              else { if (n >= 0 && n <= 59) M = n; i.value = pad(M); }
            });
            return h('label', { class: 'tp-field' }, i, h('span', { class: 'tp-sub', text: u === 'hour' ? '시' : '분' }));
          };
          top.append(inp('hour', String(fmt.h12(H)), '시(1~12)'), h('span', { class: 'tp-colon', text: ':' }), inp('minute', pad(M), '분(0~59)'));
        }
        const per = h('div', { class: 'tp-period', role: 'radiogroup', 'aria-label': '오전/오후' },
          ...[['오전', false], ['오후', true]].map(([l, pm]) => h('button', { type: 'button', role: 'radio', class: 'tp-per', 'aria-checked': String((H >= 12) === pm), text: l,
            onclick: () => { if ((H >= 12) !== pm) { H = (H + 12) % 24; draw(); } } })));
        top.append(per);
        body.append(top);
        if (mode === 'dial') body.append(Dial());
        body.append(h('div', { class: 'tp-actions' },
          IconBtn(mode === 'dial' ? 'keyboard' : 'clock', mode === 'dial' ? '키보드로 입력' : '다이얼로 고르기', () => { mode = mode === 'dial' ? 'input' : 'dial'; draw(); const f = body.querySelector('.tp-input'); if (f) f.focus(); }),
          h('span', { class: 'grow' }),
          Btn('text', '취소', { onClick: () => close() }),
          Btn('text', '확인', { onClick: () => { const ins = body.querySelectorAll('.tp-input'); ins.forEach((i) => i.dispatchEvent(new Event('change'))); draft.h = H; draft.m = M; close(); renderScreen(true); } })));
      };

      const Dial = () => {
        const R = 100, C = 128;
        const dial = h('div', { class: 'dial', tabindex: '0', role: 'slider', 'aria-label': unit === 'hour' ? '시 다이얼' : '분 다이얼',
          'aria-valuemin': unit === 'hour' ? 1 : 0, 'aria-valuemax': unit === 'hour' ? 12 : 59 });
        const hand = h('div', { class: 'dial-hand' }, h('span', { class: 'dial-knob' }));
        const nums = h('div', { class: 'dial-nums' + (unit === 'minute' ? ' is-min' : '') });
        const labels = unit === 'hour' ? [12, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11] : [0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55];
        labels.forEach((v, i) => {
          const ang = (i * 30 * Math.PI) / 180;
          nums.append(h('span', { class: 'dial-num', dataset: { v: String(v) }, style: { left: C + R * Math.sin(ang) - 24 + 'px', top: C - R * Math.cos(ang) - 24 + 'px' }, text: unit === 'hour' ? String(v) : pad(v) }));
        });
        dial.append(h('span', { class: 'dial-center' }), hand, nums);
        const val = () => (unit === 'hour' ? fmt.h12(H) : M);
        const angOf = () => (unit === 'hour' ? (fmt.h12(H) % 12) * 30 : M * 6);
        let cur = angOf();
        const paint = (deg) => {
          hand.style.transform = `rotate(${deg}deg)`;
          const v = val();
          nums.querySelectorAll('.dial-num').forEach((n) => n.classList.toggle('is-sel', Number(n.dataset.v) === v));
          hand.classList.toggle('is-between', unit === 'minute' && M % 5 !== 0);
          dial.setAttribute('aria-valuenow', String(v));
          dial.setAttribute('aria-valuetext', unit === 'hour' ? `${fmt.period(H)} ${v}시` : `${v}분`);
          const boxes = body.querySelectorAll('.tp-box');
          if (boxes[0]) boxes[0].firstChild.textContent = String(fmt.h12(H));
          if (boxes[1]) boxes[1].firstChild.textContent = pad(M);
        };
        const setFromAngle = (deg) => {
          if (unit === 'hour') { let x = Math.round(deg / 30) % 12; if (x === 0) x = 12; H = (x % 12) + (H >= 12 ? 12 : 0); }
          else M = Math.round(deg / 6) % 60;
        };
        const springTo = (target) => {
          let from = cur; let diff = ((target - from + 540) % 360) - 180;
          const to = from + diff; cur = to;
          Motion.spring(from, to, 'fast-spatial', (x) => { hand.style.transform = `rotate(${x}deg)`; });
          paint(to);
        };
        paint(cur);
        const angleAt = (e) => {
          const r = dial.getBoundingClientRect();
          const x = e.clientX - (r.left + r.width / 2), y = e.clientY - (r.top + r.height / 2);
          return ((Math.atan2(x, -y) * 180) / Math.PI + 360) % 360;
        };
        let dragging = false;
        dial.addEventListener('pointerdown', (e) => { dragging = true; dial.setPointerCapture(e.pointerId); setFromAngle(angleAt(e)); springTo(angOf()); });
        dial.addEventListener('pointermove', (e) => {
          if (!dragging) return;
          const raw = angleAt(e);
          setFromAngle(raw);
          cur = unit === 'minute' ? raw - (raw % 6) : angOf();
          paint(cur);
        });
        dial.addEventListener('pointerup', () => {
          if (!dragging) return; dragging = false;
          if (unit === 'hour') { unit = 'minute'; setTimeout(() => { draw(); Motion.animate(body.querySelector('.dial-nums'), [{ opacity: 0, transform: 'scale(.9)' }, { opacity: 1, transform: 'none' }], { spring: 'default-spatial' }); }, 160); }
        });
        dial.addEventListener('keydown', (e) => {
          const d = { ArrowUp: 1, ArrowRight: 1, ArrowDown: -1, ArrowLeft: -1 }[e.key];
          if (!d) return;
          e.preventDefault();
          if (unit === 'hour') { const x = ((fmt.h12(H) - 1 + d + 12) % 12) + 1; H = (x % 12) + (H >= 12 ? 12 : 0); }
          else M = (M + d + 60) % 60;
          springTo(angOf());
        });
        return dial;
      };
      draw();
    },
  });
}

/* ══ 함께 ══════════════════════════════════════ */
function TogetherScreen() {
  const s = S();
  const el = h('div', {});
  el.append(TopBar('함께', { actions: tabActions() }));
  if (!s.signedIn) {
    el.append(EmptyState({ n: 6, ic: 'group', title: '친구·가족과 같은 시각에 일어나요',
      body: '그룹 알람은 계정이 필요해요. 만 16세 이상이면 Google 계정으로 로그인할 수 있어요. 개인 알람은 로그인 없이 계속 쓸 수 있어요.',
      actions: [Btn('filled', '시작하기', { onClick: () => startSignIn() }), Btn('text', '받은 초대 보기', { onClick: () => go({ name: 'invite', id: (s.invites[0] || {}).id || 'inv1' }) })] }));
    return el;
  }
  s.invites.forEach((inv) => el.append(InviteCard(inv)));
  if (!s.groups.length) {
    el.append(EmptyState({ n: 6, ic: 'group', title: '아직 그룹이 없어요', body: '새 그룹을 만들거나, 받은 초대 링크로 참여하세요.' }));
  } else {
    el.append(h('h2', { class: 'list-head', text: `내 그룹 ${s.groups.length}` }), h('ul', { class: 'card-list', role: 'list' }, ...s.groups.map(GroupCard)));
  }
  el.append(Note('그룹에 가입해도 알람은 저절로 켜지지 않아요. 알람마다 직접 참여를 켜요.', 'neutral'));
  el.append(h('div', { class: 'fab-space' }));
  return el;
}

function InviteCard(inv) {
  return h('section', { class: 'invite-card', 'aria-label': '받은 초대' },
    h('div', { class: 'invite-top' }, h('span', { class: 'invite-ic' }, icon('person-add')),
      h('div', {}, h('p', { class: 'invite-title', text: `${inv.inviter} 님이 ‘${inv.group}’에 초대했어요` }),
        h('p', { class: 'invite-sub', text: `멤버 ${inv.members} · 알람 ${inv.alarms.length}개 · ${inv.expires}` }))),
    h('div', { class: 'invite-actions' },
      Btn('text', '나중에', { onClick: () => toast('초대는 만료 전까지 여기 남아 있어요') }),
      Btn('filled', '미리보기', { onClick: () => go({ name: 'invite', id: inv.id }) })));
}

function GroupCard(g) {
  const s = S();
  const alarms = s.alarms.filter((a) => a.groupId === g.id);
  const next = alarms.filter(isActive).map((a) => ({ a, t: nextOccurrence(a) })).filter((x) => x.t).sort((x, y) => x.t - y.t)[0];
  const li = h('li', { class: 'gcard', dataset: { gid: g.id } });
  li.append(
    h('button', { type: 'button', class: 'card-open', 'aria-label': `${g.name} 그룹 열기`, onclick: () => go({ name: 'group', id: g.id }, { kind: 'ct', from: li, ctSelf: true }) }),
    h('div', { class: 'gcard-head' }, GroupMark(g.name, 52),
      h('div', { class: 'gcard-text' }, h('h3', { class: 'gcard-name', text: g.name }), h('p', { class: 'gcard-sub', text: `멤버 ${g.members.length} · 내 역할 ${ROLE_KO[g.role]}` })),
      AvatarStack(g.members.map((m) => m.name), 3, 28)),
    h('div', { class: 'badges' },
      next ? Badge(`다음 ${fmt.whenShort(next.t)} · ${next.a.label}`, 'primary', 'alarm') : Badge('켜진 참여 알람 없음', 'neutral', 'alarm'),
      Badge(`참여 ${alarms.filter((a) => a.joined).length}/${alarms.length}`, 'neutral'),
      g.shareResponse ? Badge('내 응답 공개', 'tertiary') : Badge('내 응답 비공개', 'neutral', 'eye-off')));
  return li;
}

/* ══ 그룹 상세 ═══════════════════════════════ */
function GroupScreen(r) {
  const s = S(); const g = Store.group(r.id);
  const el = h('div', { class: 'group' });
  const back = () => go({ name: 'together' }, { kind: 'ct-back', from: $('#screenHost .screen'), target: () => $(`#screenHost [data-gid="${r.id}"]`) });
  if (!g) { el.append(TopBar('그룹', { back: () => go({ name: 'together' }), variant: 'small' }), EmptyState({ title: '그룹을 찾을 수 없어요', body: '나갔거나 삭제된 그룹이에요.' })); return el; }
  const admin = g.role !== 'Member';
  const alarms = s.alarms.filter((a) => a.groupId === g.id).sort(byTime);
  el.append(TopBar(g.name, { back, variant: 'small' }));
  el.append(h('section', { class: 'ghero' },
    GroupMark(g.name, 72),
    h('h2', { class: 'ghero-name', text: g.name }),
    h('p', { class: 'ghero-sub', text: `멤버 ${g.members.length} · 내 역할 ${ROLE_KO[g.role]}` }),
    AvatarStack(g.members.map((m) => m.name), 5, 32),
    h('div', { class: 'ghero-actions' },
      admin ? Btn('tonal', '초대', { icon: 'person-add', onClick: () => openInviteLink(g) }) : null,
      Btn('tonal', g.shareResponse ? '응답 공개 중' : '응답 비공개', { icon: g.shareResponse ? 'check' : 'eye-off', onClick: () => { const t = $('#shareRow'); if (t) { scrollToIn(t); t.querySelector('.m3-switch').focus({ preventScroll: true }); } } })),
    admin ? null : h('p', { class: 'ghero-note', text: '초대는 소유자·관리자만 할 수 있어요.' })));

  el.append(Section('최근 회차', RoundCard(g)));

  const sched = h('section', { class: 'sec' }, h('h2', { class: 'sec-title' }, h('span', { text: '일정' }), h('span', { class: 'sec-aside', text: '내 참여는 알람마다' })));
  if (!alarms.length) sched.append(h('p', { class: 'row-sub', text: '아직 그룹 알람이 없어요.' }));
  else sched.append(h('ul', { class: 'card-list', role: 'list' }, ...alarms.map(AlarmCard)));
  if (admin) sched.append(Btn('text', '그룹 알람 추가', { icon: 'plus', onClick: (e) => openEdit(null, e.currentTarget, { kind: 'group', groupId: g.id, joined: true }) }));
  el.append(sched);

  const shareRow = SwitchRow({ icon: 'eye-off', title: '내 해제·스누즈를 그룹에 공개', sub: '기본 꺼짐. 끄면 지난 기록도 그룹에서 숨겨요. 내 기록은 나에게 남아요.', checked: g.shareResponse, onChange: (v, sw) => {
    if (v) { openShareSheet(g, () => { g.shareResponse = true; Store.save(); setSwitch(sw, true); softRefresh(); toast('응답 공개를 켰어요'); }); return false; }
    g.shareResponse = false; Store.save(); softRefresh();
    toast('공개를 껐어요 · 지난 현황도 그룹에서 숨겨요', { action: '실행 취소', onAction: () => { g.shareResponse = true; Store.save(); renderScreen(true); } });
    return true;
  } });
  shareRow.id = 'shareRow';
  el.append(Section('내 공개 설정', shareRow));
  el.append(h('div', { class: 'danger-zone' }, Btn('text', '그룹 나가기', { icon: 'logout', cls: 'btn-danger', onClick: () => leaveGroup(g) })));
  return el;
}

const STATE_VIEW = {
  ringing: (st) => Badge('울리는 중', 'primary', 'alarm'),
  dismissed: (st) => Badge(`해제${st.at ? ' ' + fmt.ts(st.at) : ''}`, 'secondary', 'check'),
  group: (st) => Badge('그룹 명령 적용', 'tertiary', 'remote'),
  snoozed: (st) => Badge(`스누즈 ${st.n || 1}회${st.remote ? ' · 원격' : ''}`, 'secondary', 'snooze'),
  timeout: () => Badge('자동 종료', 'neutral', 'timeout'),
  none: () => Badge('기록 없음', 'neutral'),
};

function RoundCard(g, { readOnly } = {}) {
  const rd = g.round;
  if (!rd) return h('div', { class: 'tcard tcard-empty' }, icon('info'), h('p', { text: '아직 울린 회차가 없어요.' }));
  const a = Store.alarm(rd.alarmId) || { label: '그룹 알람' };
  let hidden = 0;
  const live = Object.values(rd.states).some((x) => x.s === 'ringing');
  const rows = g.members.map((m) => {
    const st = rd.states[m.id] || { s: 'none' };
    const visible = m.me || m.share;
    if (!visible) hidden++;
    const sub = m.me ? (g.shareResponse ? '나 · 그룹에 공개 중' : '나 · 나에게만 보여요(그룹에는 비공개)') : (ROLE_KO[m.role] || '멤버');
    return h('li', { class: 'mrow' }, Avatar(m.name, 40),
      h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: m.name + (m.me ? ' (나)' : '') }),
        h('span', { class: 'row-sub', text: visible && st.s === 'group' ? `${st.by} 님의 해제가 적용됨 · 본인 응답 아님` : sub })),
      visible ? STATE_VIEW[st.s](st) : Badge('비공개', 'outline', 'eye-off'));
  });
  return h('div', { class: 'tcard round' },
    h('div', { class: 'round-head' },
      h('div', {}, h('p', { class: 'round-title', text: `${a.label} · ${fmt.whenShort(rd.when)}` }),
        h('p', { class: 'round-sub' }, live ? h('span', { class: 'live-dot', 'aria-hidden': 'true' }) : null, h('span', { text: `업데이트 ${fmt.ts(rd.updated)}${live ? ' · 진행 중' : ''}` })))),
    h('ul', { class: 'mlist', role: 'list' }, ...rows),
    hidden ? h('p', { class: 'round-hidden' }, icon('eye-off'), h('span', { text: `${hidden}명은 현황 비공개예요` })) : null,
    Note(readOnly ? '조회 전용이에요. 웹에서는 해제·스누즈를 할 수 없어요. 해제는 기상 증명이 아니에요.' : '해제는 기상 증명이 아니에요. 공개를 켠 멤버의 해제·스누즈만 보여요. 순위나 비교는 하지 않아요.', 'neutral'));
}

function openShareSheet(g, onOk) {
  openSheet({ title: `내 응답을 ‘${g.name}’에 공개할까요?`, build: (b, close) => {
    b.append(h('ul', { class: 'bullets' },
      h('li', { text: '보이는 것: 내가 해제·스누즈한 시각, 그룹 명령이 내게 적용됐는지' }),
      h('li', { text: '보이지 않는 것: 수면 상태, 위치, 기기 정보' }),
      h('li', { text: '해제는 기상 증명이 아니에요. 그룹에는 순위나 비교가 없어요.' }),
      h('li', { text: '언제든 끌 수 있고, 끄면 지난 현황도 그룹에서 숨겨요.' })),
    h('div', { class: 'sheet-actions' }, Btn('text', '취소', { onClick: () => close() }), Btn('filled', '공개하기', { onClick: () => { close(); onOk(); } })));
  } });
}

function openInviteLink(g) {
  openSheet({ title: '초대 링크', build: (b) => {
    b.append(h('div', { class: 'link-box' }, icon('link'), h('span', { class: 'link-text', text: 'https://invite.example/LA-7KQ2X9' })),
      h('div', { class: 'sheet-actions sheet-actions-start' },
        Btn('filled', '링크 복사', { icon: 'copy', onClick: () => toast('링크를 복사했어요(시안 — 실제 복사 없음)') }),
        Btn('text', '링크 회수', { onClick: () => toast('링크를 회수했어요. 이 링크로는 더 가입할 수 없어요') })),
      h('ul', { class: 'bullets' },
        h('li', { text: '7일 뒤 만료돼요. 언제든 회수할 수 있어요.' }),
        h('li', { text: '링크를 열어도 바로 가입되지 않아요. 받은 사람이 미리보기를 보고 직접 가입해요.' }),
        h('li', { text: '가입한 멤버의 알람 참여는 꺼진 상태로 시작해요.' })));
  } });
}

function leaveGroup(g) {
  openDialog({ icon: 'logout', title: `‘${g.name}’에서 나갈까요?`,
    build: (b) => b.append(h('p', { text: '이 그룹 알람의 예약을 이 기기에서 바로 취소해요. 내 기록은 나에게 남아요.' })),
    actions: [['text', '취소'], ['text', '나가기', () => {
      const s = S();
      s.groups = s.groups.filter((x) => x.id !== g.id);
      s.alarms = s.alarms.filter((a) => a.groupId !== g.id);
      Store.save();
      go({ name: 'together' });
      setTimeout(() => toast(`‘${g.name}’에서 나갔어요`), 250);
    }, 'btn-danger']] });
}

function openCreateGroup() {
  openSheet({ title: '새 그룹', build: (b, close) => {
    let name = '';
    const f = Field({ label: '그룹 이름', onInput: (v) => { name = v; } });
    f.querySelector('input').setAttribute('data-autofocus', '');
    b.append(f, h('p', { class: 'sheet-text', text: '내가 소유자가 돼요. 만든 뒤 초대 링크를 보낼 수 있어요.' }),
      h('div', { class: 'sheet-actions' }, Btn('text', '취소', { onClick: () => close() }), Btn('filled', '만들기', { onClick: () => {
        const n = name.trim().slice(0, 24);
        if (!n) { toast('그룹 이름을 입력하세요'); return; }
        const s = S();
        const g = { id: Store.uid('gr'), name: n, role: 'Owner', shareResponse: false, members: [{ id: 'me', name: s.me.name, me: true, role: 'Owner' }], round: null };
        s.groups.push(g); Store.save(); close();
        go({ name: 'group', id: g.id });
        setTimeout(() => toast(`‘${n}’ 그룹을 만들었어요`), 250);
      } })));
  } });
}

/* ══ 초대 미리보기 → 참여 선택 ═════════════════ */
function InviteScreen(r) {
  const s = S();
  const inv = s.invites.find((x) => x.id === r.id);
  const el = h('div', { class: 'invite' });
  const close = () => go(s.signedIn ? { name: 'together' } : lastTabRoute);
  el.append(h('header', { class: 'topbar topbar-dialog' }, IconBtn('close', '닫기', close), h('h1', { class: 'topbar-title', text: '초대' })));
  if (!inv) { el.append(EmptyState({ ic: 'link', title: '초대를 열 수 없어요', body: '만료됐거나 회수된 초대예요. 보낸 사람에게 새 링크를 요청하세요.' })); return el; }
  const body = h('div', { class: 'invite-body' });
  if (r.step !== 'choose') {
    body.append(h('section', { class: 'ihero' }, GroupMark(inv.group, 88),
      h('h2', { class: 'ihero-name', text: inv.group }),
      h('p', { class: 'ihero-sub', text: `${inv.inviter} 님이 초대했어요` }),
      h('div', { class: 'badges badges-center' }, Badge(`멤버 ${inv.members}`, 'neutral', 'group'), Badge(`알람 ${inv.alarms.length}개`, 'neutral', 'alarm'), Badge(inv.expires, 'neutral', 'timeout'))));
    let display = s.me.name;
    body.append(Section('가입하면 이렇게 공유돼요',
      h('div', { class: 'share-list' },
        ListRow({ icon: 'account', title: '표시 이름', sub: '그룹 멤버에게 보여요' }),
        Field({ label: '표시 이름', value: display, maxlength: 20, onInput: (v) => { display = v; } }),
        ListRow({ icon: 'alarm', title: '알람 참여', sub: '모든 알람이 꺼진 상태로 시작해요. 원하는 것만 켜요.' }),
        ListRow({ icon: 'eye-off', title: '해제·스누즈 공개', sub: '기본 비공개. 그룹 설정에서 직접 켤 수 있어요.' }),
        ListRow({ icon: 'remote', title: '원격 해제·스누즈 받기', sub: '기본 꺼짐. 알람마다 따로 허용해요.' }))));
    body.append(Note('링크를 연 것만으로는 가입되거나 알람이 켜지지 않아요.', 'primary', 'info'));
    el.append(body, h('div', { class: 'bottom-actions' },
      Btn('text', '거절', { onClick: () => { s.invites = s.invites.filter((x) => x !== inv); Store.save(); close(); setTimeout(() => toast('초대를 거절했어요'), 250); } }),
      Btn('filled', '가입하기', { onClick: () => {
        const proceed = () => { if (display.trim()) s.me.name = display.trim().slice(0, 20); Store.save(); go({ name: 'invite', id: inv.id, step: 'choose' }); };
        if (!s.signedIn) startSignIn(proceed); else proceed();
      } })));
    return el;
  }
  const picks = inv.alarms.map(() => false);
  body.append(h('section', { class: 'ihero ihero-small' }, GroupMark(inv.group, 56), h('h2', { class: 'ihero-name', text: '원하는 알람만 켜세요' }),
    h('p', { class: 'ihero-sub', text: '지금 켜지 않아도 그룹 화면에서 언제든 켤 수 있어요.' })),
  h('div', { class: 'tcard' }, ...inv.alarms.map((x, i) => SwitchRow({ icon: 'alarm', title: `${fmt.time(x.h, x.m)} · ${x.label}`, sub: fmt.days(x.days), checked: false, onChange: (v) => { picks[i] = v; } }))));
  el.append(body, h('div', { class: 'bottom-actions' }, Btn('filled', '완료', { onClick: () => {
    const g = { id: Store.uid('gr'), name: inv.group, role: 'Member', shareResponse: false, round: null,
      members: [{ id: 'me', name: s.me.name, me: true, role: 'Member' }, { id: 'i1', name: inv.inviter, role: 'Admin', share: true, allowD: true, allowS: true },
        { id: 'i2', name: '지호', role: 'Owner', share: false }, { id: 'i3', name: '유나', role: 'Member', share: true }, { id: 'i4', name: '태오', role: 'Member', share: false }, { id: 'i5', name: '하린', role: 'Member', share: false }] };
    s.groups.push(g);
    inv.alarms.forEach((x, i) => s.alarms.push(groupAlarm({ id: Store.uid('g'), groupId: g.id, h: x.h, m: x.m, days: x.days, label: x.label, joined: picks[i], rev: 3 })));
    s.invites = s.invites.filter((x) => x !== inv);
    Store.save();
    go({ name: 'group', id: g.id });
    setTimeout(() => toast(`‘${g.name}’에 가입했어요 · 켠 알람 ${picks.filter(Boolean).length}개`), 250);
  } })));
  return el;
}

/* ══ 기록 ══════════════════════════════════════ */
const HIST = {
  dismiss: { ic: 'alarm-off', t: () => '해제', tone: 'secondary' },
  snooze: { ic: 'snooze', t: (e) => `스누즈${e.n ? ` ${e.n}회째` : ''}`, tone: 'secondary' },
  timeout: { ic: 'timeout', t: () => '자동 종료 · 응답 없음', tone: 'neutral' },
  group: { ic: 'remote', t: () => '그룹 명령 적용', tone: 'tertiary' },
  test: { ic: 'play', t: (e) => (e.heard === false ? '시험 울림 · 안 들렸어요' : '시험 울림 · 들렸어요'), tone: 'primary' },
  unknown: { ic: 'info', t: () => '결과 미확인', tone: 'neutral' },
};

function HistoryScreen() {
  const s = S();
  const el = h('div', {});
  el.append(TopBar('기록', { actions: tabActions() }));
  const f = s.histFilter;
  el.append(h('div', { class: 'chips chips-scroll', role: 'group', 'aria-label': '기록 필터' },
    ...[['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '자동 종료'], ['group', '그룹 명령'], ['test', '시험 울림']]
      .map(([v, l]) => Chip({ label: l, selected: f === v, onClick: () => { s.histFilter = v; Store.save(); renderScreen(true); } }))));
  const list = s.history.filter((e) => f === 'all' || e.type === f).sort((a, b) => b.at - a.at);
  const dayKey = (t) => new Date(t).toDateString();
  const days = new Map();
  for (let i = 0; i < 5; i++) { const d = new Date(); d.setDate(d.getDate() - i); days.set(d.toDateString(), { t: d.getTime(), items: [] }); }
  list.forEach((e) => { const k = dayKey(e.at); if (!days.has(k)) days.set(k, { t: e.at, items: [] }); days.get(k).items.push(e); });
  for (const { t, items } of days.values()) {
    el.append(h('h2', { class: 'day-head', text: fmt.dayHeader(t) }));
    if (!items.length) el.append(h('div', { class: 'tcard tcard-empty' }, icon('info'), h('p', { text: '이 날은 기록이 없어요' })));
    else el.append(h('ul', { class: 'seg-list', role: 'list' }, ...items.map(HistItem)));
  }
  el.append(Note('이 기기와 계정의 기록을 합쳐 보여요. 해제는 기상 증명이 아니에요. 다른 멤버의 명령 적용은 내 응답으로 세지 않아요.', 'neutral'));
  return el;
}

function HistItem(e) {
  const v = HIST[e.type] || HIST.unknown;
  return h('li', { class: 'hitem' },
    h('span', { class: `hitem-ic tone-${v.tone}` }, icon(v.ic)),
    h('span', { class: 'row-text' },
      h('span', { class: 'row-title', text: `${v.t(e)} · ${e.label}` }),
      h('span', { class: 'row-sub', text: [fmt.ts(e.at), e.type === 'test' ? null : SCOPE_TEXT[e.scope], e.source].filter(Boolean).join(' · ') }),
      e.type === 'group' ? h('span', { class: 'row-sub', text: `${e.by} 님의 해제가 내 기기에 적용됨 · 내 응답 아님` }) : null,
      e.pending ? h('span', { class: 'badges' }, Badge(e.offline ? '그룹 전달 미확인 · 오프라인' : '그룹에 전달 중', 'warn', 'sync')) : null,
      e.delivered ? h('span', { class: 'badges' }, Badge(`그룹 전달 완료 · ${e.delivered}`, 'tertiary', 'remote')) : null));
}

/* ══ 시트: 울림 준비·기기 / 계정 ═══════════════ */
function openReadiness() {
  openSheet({ title: '울림 준비 상태', build: (b, close) => {
    const draw = () => {
      const s = S();
      const issues = s.readiness.filter((x) => !x.ok).length;
      b.replaceChildren(
        h('p', { class: 'sheet-text', text: issues ? `확인할 항목이 ${issues}개 있어요. 해결하지 않아도 알람 편집은 할 수 있어요.` : '모든 항목이 준비됐어요. 시험 울림으로 실제 소리를 확인해 보세요.' }),
        h('ul', { class: 'seg-list', role: 'list' }, ...s.readiness.map((x) => {
          const why = h('p', { class: 'why', hidden: true, text: x.why });
          return h('li', { class: 'hitem ready' + (x.ok ? '' : ' is-bad') },
            h('span', { class: `hitem-ic tone-${x.ok ? 'secondary' : 'error'}` }, icon(x.ok ? 'check' : 'warn')),
            h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: x.label }), h('span', { class: 'row-sub', text: x.ok ? '정상' : x.problem }),
              h('button', { type: 'button', class: 'link-btn', 'aria-expanded': 'false', onclick: (e) => { why.hidden = !why.hidden; e.currentTarget.setAttribute('aria-expanded', String(!why.hidden)); }, text: '왜 필요한가요?' }), why),
            x.ok ? null : Btn('tonal', x.fix, { onClick: () => { x.ok = true; Store.save(); draw(); softRefresh(0); toast('알람 음량을 70%로 올렸어요(시안)'); } }));
        })),
        h('h3', { class: 'sheet-sub', text: '알람 받을 기기' }),
        h('ul', { class: 'seg-list', role: 'list' }, ...s.devices.map((d) => h('li', { class: 'hitem' },
          h('span', { class: 'hitem-ic tone-neutral' }, icon(d.web ? 'laptop' : d.kind)),
          h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: d.name + (d.note ? ` · ${d.note}` : '') }),
            h('span', { class: 'row-sub', text: d.web ? '조회·관리 전용 · 알람을 울리지 않아요' : `수신 ${d.receiving ? '켜짐' : '꺼짐'} · 적용 rev ${d.rev} · 접속 ${d.seen}` })),
          d.web ? Badge('알람 기기 아님', 'outline') : Switch({ checked: d.receiving, label: `${d.name} 알람 수신`, onChange: (v) => { d.receiving = v; Store.save(); softRefresh(); toast(v ? `${d.name}에서도 울려요` : `${d.name} 수신을 껐어요`); } })))),
        h('p', { class: 'sheet-text', text: '알람 받을 기기는 계정당 최대 5대예요. 다른 기기를 자동으로 빼지 않아요.' }),
        h('div', { class: 'sheet-actions' }, Btn('filled', '1분 시험 울림', { icon: 'play', onClick: () => { close(); startTest(); } })));
    };
    draw();
  } });
}

function openAccount() {
  const s = S();
  openSheet({ title: '계정', build: (b, close) => {
    b.append(h('div', { class: 'acc-head' }, Avatar(s.me.name, 56), h('div', {}, h('p', { class: 'row-title', text: s.me.name }), h('p', { class: 'row-sub', text: s.me.email }))),
      h('div', { class: 'tcard' },
        ListRow({ icon: 'globe', title: '언어', sub: '한국어' }),
        ListRow({ icon: 'clock', title: '시간 형식 · 지역', sub: '12시간(오전/오후) · 서울' }),
        ListRow({ icon: 'download', title: '내 데이터 JSON 내보내기', sub: '내 알람·설정·기록만(다른 멤버 데이터 제외)', onClick: exportJson }),
        ListRow({ icon: 'logout', title: '로그아웃', sub: '계정 알람 예약을 이 기기에서 지워요', onClick: () => { close(); confirmSignOut(); } })));
  } });
}

function exportJson() {
  const s = S();
  const data = { exportedAt: new Date().toISOString(), me: { name: s.me.name }, alarms: s.alarms.map(({ id, kind, h: hh, m, days, label, tz, snoozeMin, dismissScope, snoozeScope, allowRemoteDismiss, allowRemoteSnooze, joined, enabled }) => ({ id, kind, time: `${pad(hh)}:${pad(m)}`, days, label, tz, snoozeMin, dismissScope, snoozeScope, allowRemoteDismiss, allowRemoteSnooze, joined, enabled })), history: s.history.map(({ at: t, label, type, scope, source }) => ({ at: new Date(t).toISOString(), label, type, scope, source })) };
  const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
  const a = h('a', { href: url, download: 'letsalarm-my-data.json' });
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
  toast('내 데이터 파일을 만들었어요');
}

function confirmSignOut() {
  openDialog({ icon: 'logout', title: '로그아웃할까요?', build: (b) => b.append(h('p', { text: '계정 알람과 그룹 알람 예약을 이 기기에서 바로 지워요. 로그인 전 이 기기에서 만든 알람은 남아요.' })),
    actions: [['text', '취소'], ['text', '로그아웃', () => {
      const s = S();
      s.signedIn = false;
      s.alarms = s.alarms.filter((a) => a.kind === 'personal' && a.sync === 'local');
      s.groups = []; s.snooze = {}; s.pendingRemote = {};
      Store.save(); go({ name: 'today' });
      setTimeout(() => toast('로그아웃했어요 · 계정 예약을 이 기기에서 지웠어요'), 250);
    }, 'btn-danger']] });
}

/* ══ 16+ 확인 → 계정 선택(모사) → 로컬 알람 이전 ═══ */
function startSignIn(after) {
  openSheet({ title: '만 16세 이상인가요?', build: (b, close) => {
    b.append(h('p', { class: 'sheet-text', text: '계정과 그룹 기능은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않고 스스로 확인만 받아요.' }),
      h('ul', { class: 'bullets' }, h('li', { text: '로그인하지 않아도 개인 알람은 이 기기에서 그대로 울려요.' }), h('li', { text: '16세 미만이면 계정·그룹 없이 로컬 알람만 쓸 수 있어요.' })),
      h('div', { class: 'sheet-actions' },
        Btn('text', '아니요', { onClick: () => { close(); toast('로그인 없이 개인 알람을 계속 쓸 수 있어요'); } }),
        Btn('filled', '네, 16세 이상이에요', { onClick: () => { close(); setTimeout(() => chooseAccount(after), 240); } })));
  } });
}

function chooseAccount(after) {
  openDialog({ title: '계정 선택', icon: 'account', label: '로그인할 계정 선택(시스템 계정 선택기 모사)', build: (b, close) => {
    b.append(h('p', { class: 'dlg-text', text: 'Let’s alarm에 로그인할 Google 계정을 고르세요.' }),
      h('button', { type: 'button', class: 'account-row', 'data-autofocus': '', onclick: () => { close(); finishSignIn(after); } }, Avatar('민서', 40), h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: '민서' }), h('span', { class: 'row-sub', text: 'minseo@example.com' }))),
      h('button', { type: 'button', class: 'account-row', onclick: () => toast('시안에서는 계정 하나만 보여요') }, h('span', { class: 'avatar avatar-add' }, icon('person-add')), h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: '다른 계정 사용' }))));
  }, actions: [['text', '취소']] });
}

function finishSignIn(after) {
  const s = S();
  s.signedIn = true; s.ageOk = true;
  Store.save(); renderScreen(true);
  const locals = s.alarms.filter((a) => a.kind === 'personal' && a.sync === 'local');
  if (!locals.length) { toast('로그인했어요'); if (after) after(); return; }
  setTimeout(() => openSheet({ title: `이 기기의 알람 ${locals.length}개를 계정으로 옮길까요?`, build: (b, close) => {
    const picked = new Set();
    b.append(h('p', { class: 'sheet-text', text: '옮긴 알람은 내 알람 기기(최대 5대)에 동기화돼요. 그룹에는 보이지 않아요. 옮기지 않은 알람은 이 기기에만 남아요.' }),
      ...locals.map((a) => Checkbox(`${fmt.time(a.h, a.m)} · ${a.label} (${fmt.days(a.days)})`, false, (v) => { if (v) picked.add(a.id); else picked.delete(a.id); })),
      h('div', { class: 'sheet-actions' },
        Btn('text', '이 기기에만 두기', { onClick: () => { close(); toast('로그인했어요 · 알람은 이 기기에만 남겨 뒀어요'); if (after) after(); } }),
        Btn('filled', '옮기기', { onClick: () => {
          locals.forEach((a) => { if (picked.has(a.id)) a.sync = 'synced'; });
          Store.save(); close(); softRefresh(0);
          toast(`로그인했어요 · 알람 ${picked.size}개를 계정으로 옮겼어요`);
          if (after) after();
        } })));
  } }), 220);
}
