/* 웹 관리(데스크톱) — 조회·관리 전용. 해제·스누즈 UI 없음.
   Apple 웹 패턴: 얇은 반투명 글로벌 바, 사이드바(source list), 큰 제목, inset 표, 위에서 내려오는 시트. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, toggle, segmented, capsule } = LA.dom;
  const st = LA.store;
  const S = () => st.s;
  const A = () => LA.app;
  const U = () => LA.app.ui;
  const fmt = d => st.fmtTime(d.getHours(), d.getMinutes());
  const ROLE = { owner: '소유자', admin: '관리자', member: '멤버' };
  let webFilter = 'all';
  let edit = null; // { id, draft, fresh }

  function mark() {
    return h('span.w-mark', { 'aria-hidden': 'true' }, icon('sunrise', 18));
  }
  function applyState(a) {
    const ap = U().applying[a.id];
    const n = S().devices.filter(d => d.type !== 'web' && d.receive).length;
    if (!st.isActive(a)) return h('span.w-state.muted', null, '예약 없음');
    if (ap === 'pending') return h('span.w-state.warn', null, icon('history', 14), `적용 대기 0/${n}대`);
    return h('span.w-state.ok', null, icon('check', 14), `적용됨 ${n}/${n}대`);
  }
  function markApplying(id) {
    U().applying[id] = 'pending';
    setTimeout(() => { delete U().applying[id]; if (U().view === 'web') A().renderWeb(); }, 2600);
  }

  function schedule() {
    const s = S();
    const rows = s.alarms.filter(a => webFilter === 'all' || a.kind === webFilter)
      .sort((x, y) => (x.hour * 60 + x.min) - (y.hour * 60 + y.min));
    return [
      h('div.w-head', null,
        h('div', null, h('h1.w-title', null, '일정'), h('p.w-sub', null, '다음 울림은 서버가 계산한 값이에요 · 표시 시간대 서울(GMT+9)')),
        segmented([{ value: 'all', label: '전체' }, { value: 'personal', label: '개인' }, { value: 'group', label: '그룹' }], webFilter,
          v => { webFilter = v; setTimeout(() => A().renderWeb(), 240); }, '알람 종류 필터', 'wf')),
      h('div.w-table', { role: 'table', 'aria-label': '알람 일정' },
        h('div.w-tr.w-th', { role: 'row' }, ['시각', '이름 · 반복', '종류', '다음 울림', 'Android 적용', '켜기 · 참여', ''].map(t => h('span', { role: 'columnheader' }, t))),
        rows.map(a => {
          const g = a.kind === 'group' ? st.group(a.groupId) : null;
          const n = st.isActive(a) ? st.nextRing(a) : null;
          const canSched = st.canEditSchedule(a);
          return h('div.w-tr', { role: 'row' },
            h('span.w-time.tnum', { role: 'cell' }, st.fmtTime(a.hour, a.min)),
            h('span', { role: 'cell' }, h('strong', null, a.name || '알람'), h('span.w-meta', null, st.daysLabel(a.days))),
            h('span', { role: 'cell' }, g ? h('span.kind.k-group', null, icon('people', 14), g.name) : h('span.kind.k-personal', null, icon('person', 14), '개인')),
            h('span', { role: 'cell' }, n ? `${st.relDay(n)} ${fmt(n)}` : '—'),
            h('span', { role: 'cell' }, applyState(a)),
            h('span', { role: 'cell' }, toggle(st.isActive(a), {
              label: a.kind === 'group' ? `${a.name} 참여` : `${a.name} 켜기`, k: 'wsw-' + a.id,
              onChange: v => { if (a.kind === 'group') a.join = v; else a.enabled = v; markApplying(a.id); st.save(); setTimeout(() => A().renderWeb(), 280); }
            })),
            h('span', { role: 'cell' }, capsule(canSched ? '편집' : '보기', () => { edit = { id: a.id, draft: JSON.parse(JSON.stringify(a)), fresh: true }; A().renderWeb(); }, 'fill small', { 'aria-label': `${a.name} ${canSched ? '편집' : '보기'}`, 'data-k': 'we-' + a.id })));
        })),
      h('p.w-foot', null, '웹에서 바꾼 일정은 서버에 저장된 뒤 각 Android 기기에 적용돼요. 이 브라우저에는 알람이 예약되지 않아요.')
    ];
  }

  function editModal() {
    if (!edit) return null;
    const d = edit.draft;
    const a = st.alarmById(edit.id);
    if (!a) { edit = null; return null; }
    const canSched = st.canEditSchedule(a);
    const close = () => { edit = null; A().renderWeb(); };
    const save = () => {
      Object.assign(a, { hour: d.hour, min: d.min, name: d.name, days: d.days });
      markApplying(a.id);
      st.save();
      edit = null;
      A().renderWeb();
      A().toast('저장했어요 · Android 기기에 적용 중', 'check');
    };
    const box = h('div.w-modal', { role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'wm-title' },
      h('h2.w-modal-title', { id: 'wm-title' }, canSched ? '일정 편집' : '일정 보기'),
      canSched ? null : h('p.w-note', null, icon('lock', 14), '그룹 일정은 소유자·관리자만 바꿀 수 있어요. 참여는 표에서 켜고 끄세요.'),
      h('div.w-form', null,
        h('label.w-field', null, h('span', null, '시각'),
          h('input', {
            type: 'time', value: `${st.pad(d.hour)}:${st.pad(d.min)}`, disabled: !canSched, 'data-k': 'wm-time',
            onchange: e => { const [hh, mm] = e.target.value.split(':').map(Number); if (!isNaN(hh)) { d.hour = hh; d.min = mm; } }
          })),
        h('label.w-field', null, h('span', null, '이름'),
          h('input', { type: 'text', value: d.name, maxlength: '40', disabled: !canSched, 'data-k': 'wm-name', oninput: e => { d.name = e.target.value; } })),
        h('div.w-field', { role: 'group', 'aria-label': '반복 요일' }, h('span', null, '반복'),
          h('div.w-days', null, st.DAY_SHORT.map((n, i) => h('button.day.sm', {
            type: 'button', 'aria-pressed': String(!!d.days[i]), 'aria-label': st.DAY_FULL[i], disabled: !canSched, 'data-k': 'wm-d' + i,
            onclick: e => { d.days[i] = !d.days[i]; e.currentTarget.setAttribute('aria-pressed', String(d.days[i])); }
          }, h('span', null, n)))))),
      h('p.w-note', null, icon('info', 14), '해제·스누즈 범위와 원격 요청 허용은 Android 앱에서만 바꿀 수 있어요(위험 설명 확인 필요).'),
      h('div.w-modal-btns', null,
        capsule(canSched ? '취소' : '닫기', close, 'fill', { 'data-k': 'wm-cancel' }),
        canSched ? capsule('저장', save, 'tint', { 'data-k': 'wm-save' }) : null));
    const back = h('div.w-modal-back', { onclick: e => { if (e.target === back) close(); } }, box);
    back.addEventListener('keydown', e => {
      if (e.key === 'Escape') { e.stopPropagation(); close(); return; }
      if (e.key !== 'Tab') return;
      const f = [...box.querySelectorAll('button:not([disabled]), input:not([disabled])')];
      const i = f.indexOf(document.activeElement);
      if (e.shiftKey && i <= 0) { e.preventDefault(); f[f.length - 1].focus(); }
      else if (!e.shiftKey && i === f.length - 1) { e.preventDefault(); f[0].focus(); }
    });
    if (edit.fresh) {
      edit.fresh = false;
      requestAnimationFrame(() => {
        if (!LA.motion.reduced()) LA.motion.run(box, [{ transform: 'translateY(-40px)', opacity: 0 }, { transform: 'none', opacity: 1 }], LA.motion.withSpring(LA.motion.S.sheet));
        const f = box.querySelector('input:not([disabled]), button'); if (f) f.focus();
      });
    }
    return back;
  }

  function groups() {
    const s = S();
    const g = st.group(U().webGroup) || s.groups[0];
    const side = h('div.w-glist', { role: 'list', 'aria-label': '그룹' }, s.groups.map(x =>
      h('button.w-gitem', { type: 'button', role: 'listitem', 'aria-current': g && x.id === g.id ? 'true' : null, onclick: () => { U().webGroup = x.id; A().renderWeb(); }, 'data-k': 'wg-' + x.id },
        h('span.sq-ic.hue-' + x.hue, { 'aria-hidden': 'true' }, [...x.name][0]),
        h('span', null, h('strong', null, x.name), h('span.w-meta', null, `멤버 ${x.members.length}명 · 나는 ${ROLE[x.role]}`)))));
    if (!g) return [h('div.w-head', null, h('h1.w-title', null, '그룹')), h('p.w-sub', null, '가입한 그룹이 없어요.')];
    const cur = g.current && st.alarmById(g.current.alarmId);
    const alarms = s.alarms.filter(a => a.groupId === g.id);
    const detail = h('div.w-gdetail', null,
      h('h2.w-h2', null, g.name),
      h('section.w-card', { 'aria-labelledby': 'wcur' },
        h('h3.w-h3', { id: 'wcur' }, '지금 회차 응답(조회 전용)'),
        cur ? h('p.w-meta', null, `${cur.name} · ${st.fmtTime(cur.hour, cur.min)} · 업데이트 ${g.current.updated}`) : h('p.w-meta', null, '진행 중인 회차가 없어요'),
        cur ? h('ul.w-resp', null, g.members.map(m => {
          const priv = m.me ? !g.share : !m.share;
          let t = '아직 기록 없음', cls = 'muted';
          if (priv) t = '비공개';
          else if (m.status) {
            const x = m.status;
            if (x.t === 'dismiss') { t = `해제함 · ${x.at}`; cls = 'ok'; }
            else if (x.t === 'snooze') { t = `스누즈 ${x.n}회 · ${x.at}`; cls = 'sun'; }
            else if (x.t === 'applied') { t = `그룹 명령 적용 · ${x.by}님 · ${x.at}`; cls = 'group'; }
            else if (x.t === 'ringing') { t = '울리는 중'; cls = 'tint'; }
          }
          return h('li', null, h('span', null, m.me ? (m.name === '나' ? '나' : `${m.name}(나)`) : m.name, m.role !== 'member' ? h('span.w-meta', null, ` ${ROLE[m.role]}`) : null), h('span.resp-status.s-' + cls, null, priv ? icon('lock', 14) : null, t));
        })) : null,
        h('p.w-note', null, icon('bellSlash', 14), '웹에서는 해제·스누즈를 할 수 없어요. 해제는 기상 증명이 아니에요.')),
      h('section.w-card', { 'aria-labelledby': 'wga' },
        h('h3.w-h3', { id: 'wga' }, '알람 · 내 참여'),
        h('ul.w-rows', null, alarms.map(a => h('li', null,
          h('span', null, h('strong.tnum', null, st.fmtTime(a.hour, a.min)), ` ${a.name} · ${st.daysLabel(a.days)}`),
          h('span.w-row-end', null, applyState(a), toggle(a.join, { label: `${a.name} 참여`, k: 'wgj-' + a.id, onChange: v => { a.join = v; markApplying(a.id); st.save(); setTimeout(() => A().renderWeb(), 280); } })))))),
      h('section.w-card', { 'aria-labelledby': 'wgs' },
        h('h3.w-h3', { id: 'wgs' }, '내 설정'),
        h('ul.w-rows', null, h('li', null, h('span', null, '내 해제·스누즈를 그룹에 공개', h('span.w-meta', null, ' 기본 꺼짐 · 끄면 지난 기록도 숨김')),
          toggle(g.share, {
            label: '내 해제·스누즈를 그룹에 공개', k: 'wsh-' + g.id,
            confirmOn: () => A().alert({
              title: '응답을 공개할까요?', message: `‘${g.name}’ 멤버가 내 해제·스누즈 시각과 횟수를 볼 수 있어요. 수면 상태·위치는 보이지 않아요.`,
              buttons: [{ label: '취소', style: 'cancel' }, { label: '공개', style: 'default', onClick: () => { A().act.setShare(g.id, true); A().renderWeb(); } }]
            }),
            onChange: v => { A().act.setShare(g.id, v); setTimeout(() => A().renderWeb(), 280); }
          })))));
    return [h('div.w-head', null, h('div', null, h('h1.w-title', null, '그룹'), h('p.w-sub', null, '응답 공개를 켠 멤버의 현황만 보여요'))), h('div.w-cols', null, side, detail)];
  }

  function devices() {
    const s = S();
    return [
      h('div.w-head', null, h('div', null, h('h1.w-title', null, '기기'), h('p.w-sub', null, `알람 받는 기기 ${s.devices.filter(d => d.type !== 'web' && d.receive).length}/5대`))),
      h('div.w-table.dev', { role: 'table', 'aria-label': '기기' },
        h('div.w-tr.w-th', { role: 'row' }, ['기기', '종류', '알람 받기', '마지막 적용', '접속'].map(t => h('span', { role: 'columnheader' }, t))),
        s.devices.map(d => h('div.w-tr', { role: 'row' },
          h('span', { role: 'cell' }, h('strong', null, d.name), d.me ? h('span.w-meta', null, ' 이 계정의 휴대폰') : null),
          h('span', { role: 'cell' }, d.type === 'web' ? '웹 브라우저' : d.type === 'tablet' ? 'Android 태블릿' : 'Android 휴대폰'),
          h('span', { role: 'cell' }, d.type === 'web' ? h('span.w-state.muted', null, '알람 기기 아님') : (d.receive ? '켜짐' : '꺼짐')),
          h('span', { role: 'cell' }, d.rev || '—'),
          h('span', { role: 'cell' }, d.seen || '지금')))),
      h('p.w-foot', null, '기기 등록·알람 받기 켜기는 그 기기의 Android 앱에서 해요. 5대를 넘으면 자동으로 빼지 않고 직접 해제해야 해요.')
    ];
  }

  function account() {
    return [
      h('div.w-head', null, h('div', null, h('h1.w-title', null, '계정·데이터'), h('p.w-sub', null, 'Google 계정 · 만 16세 이상 확인함'))),
      h('section.w-card', null, h('ul.w-rows', null,
        h('li', null, h('span', null, '내 데이터 내보내기(JSON)', h('span.w-meta', null, ' 본인 정의·설정·응답만')), capsule('내보내기', () => A().toast('본인 데이터만 JSON으로 내보내요(시안)', 'download'), 'fill small', { 'data-k': 'w-export' })),
        h('li', null, h('span', null, '계정 삭제', h('span.w-meta', null, ' 재인증 후 진행 상태 표시')), capsule('삭제 시작', () => A().alert({ title: '계정을 삭제할까요?', message: '다시 로그인해 본인을 확인한 뒤 삭제를 시작해요.', buttons: [{ label: '취소', style: 'cancel' }, { label: '삭제 시작', style: 'destructive', onClick: () => A().toast('재인증 후 삭제 요청을 접수해요(시안)', 'info') }] }), 'danger small', { 'data-k': 'w-del' })))),
      h('p.w-foot', null, '운영자·문의 이메일: 출시 전 입력')
    ];
  }

  function login() {
    let ok = false;
    const btn = capsule('Google로 계속', () => {
      if (!ok) return;
      S().account = { name: '나' };
      st.save(); A().renderWeb(); A().toast('로그인했어요 · 이 브라우저는 알람 기기로 등록되지 않아요', 'check');
    }, 'tint wide', { disabled: true, 'data-k': 'w-login' });
    return h('div.w-login', null,
      h('div.w-card.center', null,
        mark(),
        h('h1.w-title', null, '웹 관리에 로그인'),
        h('p.w-sub', null, '일정·참여·그룹·계정을 관리해요. 알람은 울리지 않아요.'),
        h('label.w-check', null, h('input', { type: 'checkbox', 'data-k': 'w-16', onchange: e => { ok = e.target.checked; btn.disabled = !ok; } }), h('span', null, '만 16세 이상이에요')),
        btn,
        h('p.w-meta', null, '생년월일·신분증은 묻지 않아요. 16세 미만은 Android 앱에서 로그인 없이 알람을 쓸 수 있어요.')));
  }

  function render(route) {
    const s = S();
    const nav = [['schedule', 'calendar', '일정'], ['groups', 'people', '그룹'], ['devices', 'phone', '기기'], ['account', 'person', '계정·데이터']];
    const chrome = h('div.w-chrome', { 'aria-hidden': 'true' }, h('span.w-dots', null, h('i'), h('i'), h('i')), h('span.w-url', null, icon('lock', 12), 'letsalarm.app/manage'));
    const top = h('header.w-top', null,
      h('div.w-brand', null, mark(), h('span', null, 'let’s alarm'), h('span.w-brand-sub', null, '관리')),
      s.account ? h('span.w-acct', null, h('span.avatar.hue-tint', { 'aria-hidden': 'true' }, '나'), h('span', null, s.account.name)) : null);
    const banner = h('div.w-banner', { role: 'note' }, icon('bellSlash', 18),
      h('p', null, h('strong', null, '이 브라우저는 알람을 울리지 않아요.'), ' 알람은 Android 앱이 설치된 기기에서 울려요. 여기서는 일정·참여·그룹·계정만 관리해요.'));
    if (!s.account) return h('div.w-shell', null, chrome, top, banner, h('div.w-body.solo', null, h('main.w-main', null, login())));
    const side = h('nav.w-side', { 'aria-label': '관리 메뉴' }, nav.map(([r, ic, label]) =>
      h('button.w-nav', { type: 'button', 'aria-current': route === r ? 'page' : null, onclick: () => A().webGo(r), 'data-k': 'wn-' + r }, icon(ic, 18), h('span', null, label))));
    const content = route === 'groups' ? groups() : route === 'devices' ? devices() : route === 'account' ? account() : schedule();
    const main = h('main.w-main', null, content);
    return h('div.w-shell', null, chrome, top, banner, h('div.w-body', null, side, main), route === 'schedule' ? editModal() : null);
  }

  LA.web = { render };
})(window.LA);
