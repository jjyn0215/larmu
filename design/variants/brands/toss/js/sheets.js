/* 바텀 시트. 각 함수는 { title, sub, body, actions } 를 돌려주고 셸(app.js)이 떠 있는 시트로 감싼다.
   sc = { props, close(), refresh(), step(mutate), ctx } */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, checkMark, chip } = LA;
  const st = LA.store;
  const S = () => st.s;
  const U = () => LA.screens._;

  function cta(label, onclick, o = {}) {
    return h('button.cta.press' + (o.tone ? '.' + o.tone : ''), { type: 'button', onclick, disabled: o.disabled, 'data-fk': o.fk || 'sh-cta' }, label);
  }
  function textBtn(label, onclick, fk) { return h('button.cta-text.press', { type: 'button', onclick, 'data-fk': fk || 'sh-cta2' }, label); }
  function sumRows(rows) {
    return h('dl.sum-rows', null, rows.filter(Boolean).map(([k, v]) => h('div.sum-row', null, h('dt', null, k), h('dd', null, v))));
  }

  /* 새 알람 — 단계형 확인 시트(“…채울까요?” 확인 화면 패턴을 시트로) */
  function confirmAlarm(p, sc) {
    const d = p.entry.draft;
    const g = d.kind === 'group' ? st.group(d.groupId) : null;
    const s = S();
    return {
      title: [st.daysLabel(d.days) + ' ', h('span', { style: { color: 'var(--primary-ink)' } }, st.timeLabel(d.h, d.m)), '에\n깨워드릴까요?'],
      body: [
        sumRows([
          ['종류', g ? '그룹 알람 · ' + g.name : '개인 알람'],
          ['이름', d.name || '없음'],
          ['소리', d.sound + (d.vibrate ? ' · 진동' : '')],
          ['스누즈', d.snoozeMin + '분 · 최대 3번'],
          ['울릴 기기', g ? '참여하면 이 기기' : '이 기기 · Galaxy S24'],
          g && ['내가 해제하면', st.SCOPE[d.dismissScope]],
          g && ['내가 스누즈하면', st.SCOPE[d.snoozeScope]],
          g && ['원격 해제·스누즈 받기', (d.allowRemoteDismiss ? '해제 허용' : '해제 안 받음') + ' · ' + (d.allowRemoteSnooze ? '스누즈 허용' : '스누즈 안 받음')]
        ]),
        g && !s.online ? h('div.notice.warn', { style: { margin: '14px 24px 0' } }, icon('wifiOff', 18), h('div', null, '오프라인이라 그룹에는 아직 저장되지 않아요. 연결되면 보내고, 그 전엔 ‘공유 완료’로 표시하지 않아요.')) : null,
        g ? h('div.notice', { style: { margin: '14px 24px 0' } }, icon('info', 18), h('div', null, '만든 사람의 참여도 기본은 꺼짐이에요. 만든 뒤 ‘내 참여’를 켜면 이 기기에서 울려요.')) : null
      ],
      actions: [cta(g ? '그룹 알람 만들기' : '만들기', () => { sc.close(true); sc.ctx.act.createAlarm(d); }, { fk: 'cf-ok' }), textBtn('다시 고칠게요', () => sc.close())]
    };
  }

  /* 원격 해제/스누즈 받기 동의 — 2단계(위험 확인 → 최종 확인), 기본 꺼짐 */
  const RISK = {
    dismiss: ['동의한 멤버가 ‘그룹 전체’로 해제하면 내 알람도 꺼져요', '누군가 껐다고 내가 일어난 건 아니에요 — 늦잠 위험이 있어요', '오프라인이면 늦게 적용되거나 결과를 모를 수 있어요'],
    snooze: ['지금 울리고 있을 때만 적용돼요 · 스누즈 중엔 안 받아요', '다른 멤버는 최대 2번, 내가 직접 쓰는 1번은 남겨 둬요', '같은 사람은 이 회차에 60초에 한 번만 보낼 수 있어요']
  };
  function consent(p, sc) {
    const kind = p.kind;
    const word = kind === 'dismiss' ? '해제' : '스누즈';
    const target = p.draft || st.alarm(p.id);
    if (!p.step) { p.step = 'risk'; p.checked = new Set(); }
    if (p.step === 'risk') {
      const all = p.checked.size === RISK[kind].length;
      return {
        title: '다른 멤버가 내 알람을\n' + word + '해도 될까요?',
        sub: p.thenScope ? '‘그룹 전체’로 ' + word + '하려면 나도 다른 멤버의 ' + word + '를 받아야 해요.' : (target.name ? '‘' + target.name + '’ 알람에만 적용돼요.' : '이 알람에만 적용돼요.'),
        body: [
          h('div', { role: 'group', 'aria-label': '확인할 내용', style: { marginTop: '14px' } }, RISK[kind].map((t, i) =>
            h('button.consent-row.press', { type: 'button', role: 'checkbox', 'aria-checked': String(p.checked.has(i)), 'data-fk': 'risk-' + i,
              onclick: () => { p.checked.has(i) ? p.checked.delete(i) : p.checked.add(i); sc.refresh(); } },
              checkMark(), h('span.row-main', null, h('span.opt-tag', null, '[필수]'), t)))),
          h('p.sheet-sub', { style: { fontSize: '13px', color: 'var(--ink-3)' } }, '동의는 나만 바꿀 수 있고 언제든 바로 끌 수 있어요.')
        ],
        actions: [
          cta(all ? '다음' : '모두 확인했어요', () => { if (!all) { RISK[kind].forEach((_, i) => p.checked.add(i)); sc.refresh(); return; } sc.step(() => { p.step = 'final'; }); }, { fk: 'risk-next' }),
          textBtn('동의하지 않을래요', () => sc.close())
        ]
      };
    }
    const time = st.timeLabel(target.h, target.m);
    return {
      title: '‘' + (target.name || time) + '’에서만\n원격 ' + word + '를 받을게요',
      body: [sumRows([
        ['알람', st.daysLabel(target.days) + ' ' + time],
        ['허용', '다른 멤버의 ' + word + (kind === 'snooze' ? ' · 최대 2번' : '')],
        p.thenScope && ['내가 ' + word + '하면', st.SCOPE.group],
        ['끄는 법', '알람 상세에서 바로 끌 수 있어요']
      ])],
      actions: [cta('허용하기', () => { sc.close(true); sc.ctx.act.consent(p, kind); }, { fk: 'consent-ok' }), textBtn('이전으로', () => sc.step(() => { p.step = 'risk'; }, true))]
    };
  }

  /* 기존 알람 범위 바꾸기 */
  function scope(p, sc) {
    const a = st.alarm(p.id);
    const kind = p.kind;
    const cur = kind === 'dismiss' ? a.dismissScope : a.snoozeScope;
    const allowed = kind === 'dismiss' ? a.allowRemoteDismiss : a.allowRemoteSnooze;
    const pick = v => {
      if (v === 'group' && !allowed) { sc.close(true); sc.ctx.sheet('consent', { id: a.id, kind, thenScope: true }); return; }
      sc.close(); sc.ctx.act.setScope(a.id, kind, v);
    };
    const U2 = U();
    return {
      title: kind === 'dismiss' ? '내가 해제하면\n누구 알람까지 끌까요?' : '내가 스누즈하면\n누구에게 보낼까요?',
      body: [h('div.opts', { role: 'radiogroup', 'aria-label': kind === 'dismiss' ? '해제 범위' : '스누즈 범위', style: { marginTop: '18px' } },
        U2.scopeOpt('self', cur, '내 기기만', '기본 · 내 기기에서만 적용돼요', () => pick('self')),
        U2.scopeOpt('group', cur, '그룹 전체(동의한 멤버)', allowed ? '동의한 참여 멤버에게만 가요' : '먼저 원격 ' + (kind === 'dismiss' ? '해제' : '스누즈') + ' 받기에 동의해야 해요', () => pick('group'))),
        kind === 'dismiss' ? h('p.sheet-sub', { style: { fontSize: '13px' } }, '해제는 기상 증명이 아니에요. 울림 화면에서 이 설정을 몰래 바꾸지 않아요.') : h('p.sheet-sub', { style: { fontSize: '13px' } }, '다른 멤버에게는 지금 울릴 때만, 최대 2번까지 가요.')],
      actions: [textBtn('닫기', () => sc.close())]
    };
  }

  /* 응답 공개 켜기 */
  function share(p, sc) {
    const g = st.group(p.id);
    return {
      title: '내 해제·스누즈를\n‘' + g.name + '’에 공개할까요?',
      body: [
        sumRows([['공개돼요', '해제·스누즈한 시각, 명령 적용 여부'], ['공개 안 돼요', '수면 상태, 개인 알람, 다른 그룹'], ['끄면', '지난 기록도 그룹에서 숨겨요']]),
        h('div.notice', { style: { margin: '14px 24px 0' } }, icon('info', 18), h('div', null, '공개는 원격 해제·스누즈 동의와 따로예요. 공개해도 다른 멤버가 내 알람을 끌 수는 없어요.'))
      ],
      actions: [cta('공개하기', () => { sc.close(); sc.ctx.act.setShare(g.id, true); }, { fk: 'share-ok' }), textBtn('지금은 안 할게요', () => sc.close())]
    };
  }

  function shareInfo(p, sc) {
    return {
      title: '그룹에 보이는 정보',
      body: [sumRows([
        ['항상 보여요', '표시 이름 · 역할 · 참여한 알람'],
        ['공개를 켜면', '해제·스누즈 시각 · 명령 적용'],
        ['보이지 않아요', '수면 상태 · 개인 알람 · 기기'],
        ['순위·비난', '보여 주지 않아요']
      ]), h('p.sheet-sub', { style: { fontSize: '13px' } }, '공개는 그룹마다 따로, 기본은 꺼져 있어요. 꺼진 멤버는 ‘비공개’로만 보여요.')],
      actions: [cta('확인', () => sc.close(), { fk: 'si-ok' })]
    };
  }

  function inviteSend(p, sc) {
    const g = st.group(p.id);
    return {
      title: '링크를 보내서\n‘' + g.name + '’에 초대해요',
      sub: '받은 사람이 미리보기를 보고 직접 확인해야 들어와요. 링크만으로는 가입되지 않아요.',
      body: [h('div.linkbox', { 'aria-label': '초대 링크' }, 'letsalarm.example/i/R8KQ2M'),
        h('p.sheet-sub', { style: { fontSize: '13px' } }, '7일 뒤 만료돼요 · 멤버는 최대 20명'), ],
      actions: [cta('링크 복사하기', () => { sc.close(); sc.ctx.toast('링크를 복사했어요(시안)'); }, { fk: 'inv-copy', }),
        textBtn('링크 회수하기', () => { sc.close(); sc.ctx.toast('링크를 회수했어요. 이미 들어온 멤버는 그대로예요'); }, 'inv-revoke')]
    };
  }

  function days(p, sc) {
    const a = st.alarm(p.id);
    if (!p.days) p.days = a.days.slice();
    return {
      title: '어떤 요일에 울릴까요?',
      body: [U().daysPicker(p.days, v => { p.days = v; sc.refresh(); }),
        a.kind === 'group' ? h('div.notice.warn', { style: { margin: '14px 24px 0' } }, icon('people', 18), h('div', null, '그룹 멤버 모두의 일정이 바뀌어요. 참여는 그대로 두고 바뀐 걸 알려 드려요.')) : null],
      actions: [cta('바꾸기', () => { sc.close(); sc.ctx.act.updateAlarm(a.id, { days: p.days }, st.daysLabel(p.days) + '로 바꿨어요'); }, { fk: 'days-ok' })]
    };
  }

  function name(p, sc) {
    const a = st.alarm(p.id);
    if (p.value == null) p.value = a.name || '';
    return {
      title: '알람 이름을 붙여 주세요',
      body: [h('div.text-field', { style: { margin: '18px 24px 0' } },
        h('label.field-label', { for: 'nm' }, '이름'),
        h('input', { id: 'nm', type: 'text', maxlength: '24', value: p.value, placeholder: '예: 출근, 한강 러닝', autocomplete: 'off', 'data-fk': 'nm',
          oninput: e => { p.value = e.target.value; }, onkeydown: e => { if (e.key === 'Enter') save(); } })),
        h('p.sheet-sub', { style: { fontSize: '13px' } }, '잠금 화면에서는 이름 대신 ‘알람’으로 보여요.'),
        h('div.chips', { style: { margin: '6px 24px 0' } }, ['출근', '운동', '약 먹기'].map(t => chip(t, () => { p.value = t; sc.refresh(); }, { attrs: { 'data-fk': 'nm-' + t } })))],
      actions: [cta('저장하기', save, { fk: 'nm-ok' })]
    };
    function save() { sc.close(); sc.ctx.act.updateAlarm(a.id, { name: p.value.trim() }, p.value.trim() ? '이름을 ‘' + p.value.trim() + '’로 바꿨어요' : '이름을 지웠어요'); }
  }

  /* 화면 설정 체크 목록 패턴 — 고르면 바로 적용하고 닫는다 */
  function choice(p, sc) {
    return {
      title: p.title,
      body: [h('div', { role: 'radiogroup', 'aria-label': p.title.replace('\n', ' '), style: { marginTop: '12px' } }, p.options.map(o =>
        h('button.row.press', { type: 'button', role: 'radio', 'aria-checked': String(o.value === p.value), 'data-fk': 'ch-' + o.value,
          onclick: () => { sc.close(); p.onPick(o.value); } },
          h('div.row-main', null, h('span.row-title', { style: { fontWeight: o.value === p.value ? 700 : 500 } }, o.label), o.sub ? h('span.row-sub', null, o.sub) : null),
          o.value === p.value ? h('span.tick', null, icon('check', 24)) : null)))],
      actions: []
    };
  }

  function heard(p, sc) {
    return {
      title: '실제로 소리가\n들렸나요?',
      sub: '예약이 됐다고 울린 건 아니에요. 직접 들은 경우에만 성공으로 기록해요.',
      body: [],
      actions: [h('div.cta-pair', null,
        cta('안 들렸어요', () => { sc.close(true); sc.ctx.act.heard(false); }, { tone: 'gray', fk: 'heard-no' }),
        cta('네, 들렸어요', () => { sc.close(true); sc.ctx.act.heard(true); }, { fk: 'heard-yes' }))]
    };
  }

  function confirm(p, sc) {
    return {
      title: p.title, sub: p.sub, body: [],
      actions: [h('div.cta-pair', null, cta('취소', () => sc.close(), { tone: 'gray', fk: 'cf-cancel' }), cta(p.cta, () => { sc.close(true); p.onOk(); }, { tone: p.danger ? 'danger' : null, fk: 'cf-yes' }))]
    };
  }

  function remoteList(p, sc) {
    const list = S().alarms.filter(a => a.kind === 'group' && (a.allowRemoteDismiss || a.allowRemoteSnooze));
    return {
      title: '원격 허용한 알람',
      sub: list.length ? '끄면 이 기기에서 바로 막아요. 오프라인인 다른 내 기기에는 늦게 닿을 수 있어요.' : '다른 멤버가 해제·스누즈할 수 있는 알람이 없어요.',
      body: [h('div', { style: { marginTop: '10px' } }, list.map(a => h('div.row', null,
        h('div.row-main', null, h('span.row-title', null, (a.name || '알람') + ' · ' + st.timeLabel(a.h, a.m)),
          h('span.row-sub', null, [a.allowRemoteDismiss && '해제', a.allowRemoteSnooze && '스누즈'].filter(Boolean).join('·') + ' 받는 중')),
        LA.pill('모두 끄기', () => { if (a.allowRemoteDismiss) sc.ctx.act.revoke(a.id, 'dismiss', true); if (a.allowRemoteSnooze) sc.ctx.act.revoke(a.id, 'snooze', true); sc.ctx.toast('원격 허용을 모두 껐어요'); sc.refresh(); }, { fk: 'rl-' + a.id, aria: (a.name || '알람') + ' 원격 허용 모두 끄기' }))))],
      actions: [cta('닫기', () => sc.close(), { tone: 'gray', fk: 'rl-close' })]
    };
  }

  LA.sheets = { confirmAlarm, consent, scope, share, shareInfo, inviteSend, days, name, choice, heard, confirm, remoteList };
})(window.LA);
