/* 바텀 시트·대화상자. 각 함수는 { title, body, variant } 를 돌려준다. App.sheet()가 틀(포커스 가두기·Esc)을 씌운다. */
(function () {
  'use strict';
  const { h, icon } = window.Dom;
  const U = window.UI;
  const Art = window.Art;
  const St = window.Store;
  const A = () => window.App;

  function iconHead(ic, tone) { return h('span', { class: 'sh-icon tone-' + (tone || 'honey'), 'aria-hidden': 'true' }, icon(ic, 28)); }
  function list(items) {
    return h('ul', { class: 'promise compact' }, items.map(([ic, t, d]) => h('li', { class: 'pr' },
      h('span', { class: 'pr-ic', 'aria-hidden': 'true' }, icon(ic, 20)),
      h('span', { class: 'pr-txt' }, h('span', { class: 'pr-t', text: t }), d ? h('span', { class: 'pr-d', text: d }) : null))));
  }

  /* 16+ 자기 확인 (Calm의 테두리 알약 선택) */
  function age(p) {
    if (p.step === 'no') {
      return { title: '괜찮아요, 그대로 쓰면 돼요', body: [
        h('div', { class: 'sh-art' }, Art.windowScene()),
        h('p', { class: 'lede center', text: '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 로그인 없이도 이 기기 알람은 지금처럼 울려요.' }),
        U.btn('알겠어요', { cls: 'big', onclick: () => A().closeSheet() }),
      ] };
    }
    return { title: '만 16세 이상인가요?', body: [
      iconHead('sun'),
      h('p', { class: 'lede center', text: '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.' }),
      h('div', { class: 'stack-btns' },
        U.btn('네, 만 16세 이상이에요', { kind: 'outline', cls: 'big', onclick: () => A().sheet('google', p) }),
        U.btn('아니요', { kind: 'outline', cls: 'big', onclick: () => A().sheet('age', Object.assign({}, p, { step: 'no' })) })),
    ] };
  }

  /* Google 계정 선택(모사) → 로컬 알람 옮기기(FR-003) */
  function google(p) {
    const S = A().S;
    if (p.step === 'migrate') {
      const local = S.alarms.filter((a) => a.kind === 'personal');
      const picks = p.picks || (p.picks = local.map((a) => a.id));
      return { title: '이 기기 알람을 계정으로 옮길까요?', body: [
        h('p', { class: 'lede', text: '옮긴 알람은 내 다른 알람 기기에도 울려요. 옮기지 않은 알람은 이 기기에만 남아요.' }),
        h('ul', { class: 'pick-list' }, local.map((a) => {
          const on = picks.includes(a.id);
          return h('li', null, h('button', { type: 'button', role: 'checkbox', 'aria-checked': String(on), class: 'pick' + (on ? ' on' : ''),
            onclick: () => { p.picks = on ? picks.filter((x) => x !== a.id) : [...picks, a.id]; A().sheet('google', p); } },
          Art.emblem(a.emblem, 44), h('span', { class: 'row-txt' }, h('span', { class: 'pick-time', text: St.fmt(a.h, a.m) }), h('span', { class: 'row-d', text: a.name || '알람' })),
          h('span', { class: 'pick-check', 'aria-hidden': 'true' }, icon('check', 18))));
        })),
        U.btn(picks.length ? picks.length + '개 옮기기' : '옮기지 않고 계속', { cls: 'big', onclick: () => A().act.login(p) }),
      ] };
    }
    return { title: 'Google 계정 선택', variant: 'system', body: [
      h('p', { class: 'sys-sub', text: 'Let’s alarm(으)로 계속' }),
      h('button', { type: 'button', class: 'acct', onclick: () => {
        const local = S.alarms.filter((a) => a.kind === 'personal');
        if (local.length) A().sheet('google', Object.assign({}, p, { step: 'migrate' })); else A().act.login(p);
      } }, U.avatar('하', 0, 40), h('span', { class: 'row-txt' }, h('span', { class: 'row-l', text: '하늘' }), h('span', { class: 'row-d', text: 'sky.morning@example.com (모사)' }))),
      h('p', { class: 'sys-fine', text: '시안의 모사 화면이에요. 실제 로그인·네트워크 요청은 없어요.' }),
    ] };
  }

  /* 원격 해제/스누즈 허용 동의 */
  function consent(p) {
    const isD = p.kind === 'dismiss';
    const ok = !!p.understood;
    const chk = h('button', { type: 'button', role: 'checkbox', 'aria-checked': String(ok), class: 'check-row' + (ok ? ' on' : ''),
      onclick: () => A().sheet('consent', Object.assign({}, p, { understood: !ok })) },
    h('span', { class: 'cbox', 'aria-hidden': 'true' }, icon('check', 16)), h('span', { text: '늦잠 위험을 이해했어요' }));
    return { title: isD ? '다른 멤버가 내 알람을 해제해도 될까요?' : '다른 멤버가 내 알람을 스누즈해도 될까요?', body: [
      h('div', { class: 'sh-art small' }, Art.together()),
      list(isD ? [
        ['users', '이렇게 돼요', '‘그룹 전체’로 해제한 멤버가 있으면, 지금 울리는 이 알람도 멈출 수 있어요.'],
        ['alert', '늦잠 위험', '내가 깨기 전에 다른 사람이 끌 수 있어요. 해제는 기상 증명이 아니에요.'],
        ['shield', '언제든 철회', '끄면 이 기기에서 바로 막아요. 다른 기기에 닿기 전 명령은 막지 못할 수 있어요.'],
      ] : [
        ['zz', '지금 울리는 알람만', '스누즈 중이거나 아직 울리지 않은 알람은 바뀌지 않아요.'],
        ['shield', '최대 2회 · 내 1회는 남겨 둬요', '한 회차 3회 중 내가 직접 쓸 1회는 늘 남아요. 같은 사람은 60초에 한 번만.'],
        ['alert', '늦잠 위험', '스누즈가 겹치면 예상보다 늦게 일어날 수 있어요.'],
      ]),
      chk,
      U.btn('허용하기', { cls: 'big', disabled: !ok, onclick: () => A().act.consentConfirm(p.kind) }),
      U.linkBtn('그만둘게요', () => A().closeSheet()),
    ] };
  }

  /* 응답 공개 켜기 */
  function share(p) {
    return { title: '내 해제·스누즈를 그룹에 보여 줄까요?', body: [
      iconHead('sun', 'honey'),
      list([
        ['users', '이 그룹 멤버에게만', '해제·스누즈 시각과 ‘그룹 해제 적용’ 여부가 보여요.'],
        ['moon', '수면 상태는 보이지 않아요', '순위·점수·미응답 표시도 없어요.'],
        ['lock', '끄면 지난 기록도 숨겨요', '내 기록과 기기 동기화는 그대로예요.'],
      ]),
      U.btn('공개하기', { cls: 'big', onclick: () => A().act.shareConfirm(p.id) }),
      U.linkBtn('지금은 안 할래요', () => A().closeSheet()),
    ] };
  }

  /* 멤버 목록 → 초대 */
  function members(p) {
    const S = A().S; const g = S.groups.find((x) => x.id === p.id);
    const ROLE = { owner: '소유자', admin: '관리자', member: '멤버' };
    return { title: g.name + ' 멤버', body: [
      h('ul', { class: 'card-list flat' },
        h('li', { class: 'row' }, U.avatar(S.me.name, S.me.color, 40), h('span', { class: 'row-txt' }, h('span', { class: 'row-l', text: S.me.name + ' (나)' }), h('span', { class: 'row-d', text: ROLE[g.role] }))),
        g.members.map((m) => h('li', { class: 'row' }, U.avatar(m.name, m.color, 40), h('span', { class: 'row-txt' }, h('span', { class: 'row-l', text: m.name }), h('span', { class: 'row-d', text: ROLE[m.role] }))))),
      g.role !== 'member' ? U.btn('초대 링크 만들기', { cls: 'big', icon: 'link', onclick: () => A().sheet('inviteLink', p) }) : U.note('초대는 소유자·관리자가 할 수 있어요.', 'plain'),
    ] };
  }
  function inviteLink(p) {
    const S = A().S; const g = S.groups.find((x) => x.id === p.id);
    const url = 'letsalarm.app/i/' + (g.id === 'g1' ? 'm0rn1ng' : 'h0me42');
    return { title: '함께 일어날 사람을 불러요', body: [
      h('div', { class: 'sh-art' }, Art.together({ rise: true })),
      h('div', { class: 'link-pill' }, icon('link', 20), h('span', { class: 'lp-url', text: url }),
        U.btn('복사', { kind: 'pill', icon: 'copy', onclick: () => A().act.copy(url) })),
      list([
        ['history', '7일 뒤 만료돼요', '언제든 링크를 회수할 수 있어요.'],
        ['shield', '링크만으로는 가입되지 않아요', '받은 사람이 미리보기를 보고 직접 가입해요. 알람도 모두 꺼진 채 시작해요.'],
      ]),
      U.btn('미리보기 보기(받는 사람 화면)', { kind: 'soft', onclick: () => { A().closeSheet(); A().go('invite', { id: 'inv1' }); } }),
    ] };
  }

  /* 울림 화면 안내 */
  function ringInfo(p) {
    const SC = window.Ring.SCOPE;
    return { title: '이 울림에 대해', body: [
      list([
        ['check', '해제 범위 · ' + SC[p.dScope], p.dScope === 'group' ? '같은 동의를 켠 참여 멤버에게만 보내요. 늦게 닿거나 닿지 않을 수 있어요.' : '내 알람 기기들만 멈춰요.'],
        ['zz', '스누즈 범위 · ' + SC[p.sScope], '범위는 울림 화면에서 바뀌지 않아요. 알람 편집에서만 바꿀 수 있어요.'],
        ['users', '원격 정지 미확인', p.group ? '다른 멤버의 명령이 이 기기에 닿았는지 아직 확인되지 않을 수 있어요.' : '개인 알람은 그룹 명령을 받지 않아요.'],
        ['sun', '해제는 기상 증명이 아니에요', '그룹에는 응답 공개를 켠 경우에만 보여요.'],
        ['moon', '10분 뒤 자동으로 멈춰요', '응답이 없으면 ‘자동 종료’로 기록돼요.'],
      ]),
      U.btn('닫기', { kind: 'soft', cls: 'big', onclick: () => A().closeSheet() }),
    ] };
  }

  /* 시험 울림 확인 */
  function heard() {
    return { title: '실제로 들렸나요?', body: [
      h('div', { class: 'sh-art small' }, Art.bell()),
      h('p', { class: 'lede center', text: '예약이 잡힌 것과 실제로 울린 것은 달라요. 직접 들은 대로 알려 주세요.' }),
      h('div', { class: 'stack-btns' },
        U.btn('네, 잘 들렸어요', { kind: 'outline', cls: 'big', onclick: () => A().act.heard(true) }),
        U.btn('안 들렸어요', { kind: 'outline', cls: 'big', onclick: () => A().act.heard(false) })),
    ] };
  }

  /* Android 알림 권한 시스템 대화상자(모사) */
  function sysNotif() {
    return { title: 'Let’s alarm에서 알림을 보내도록 허용하시겠습니까?', variant: 'android', body: [
      h('div', { class: 'android-btns' },
        h('button', { type: 'button', class: 'and-btn', onclick: () => A().act.notif(true), text: '허용' }),
        h('button', { type: 'button', class: 'and-btn', onclick: () => A().act.notif(false), text: '허용 안함' })),
    ] };
  }

  function fix(p) {
    return { title: p.t + ' 켜기', body: [
      h('div', { class: 'sh-art small' }, Art.windowScene()),
      h('p', { class: 'lede center', text: p.d + '. 설정 앱의 Let’s alarm 항목에서 켤 수 있어요.' }),
      U.btn('설정으로 이동(모사)', { cls: 'big', onclick: () => { A().act.fixReady(p.key); A().closeSheet(); } }),
      U.linkBtn('나중에', () => A().closeSheet()),
    ] };
  }

  function leave(p) {
    const g = A().S.groups.find((x) => x.id === p.id);
    return { title: '‘' + g.name + '’에서 나갈까요?', body: [
      h('p', { class: 'lede', text: '이 그룹 알람은 이 기기에서 바로 취소돼요. 그룹 일정은 다른 멤버에게 그대로 남아요.' }),
      U.btn('나가기', { kind: 'danger', cls: 'big', onclick: () => A().act.leave(p.id) }),
      U.linkBtn('머물게요', () => A().closeSheet()),
    ] };
  }
  function deleteAlarm(p) {
    const a = A().S.alarms.find((x) => x.id === p.id);
    return { title: '이 알람을 지울까요?', body: [
      h('p', { class: 'lede', text: (a ? St.fmt(a.h, a.m) + ' ' + (a.name || '알람') : '알람') + '을(를) 지우면 앞으로의 울림이 모두 없어져요. 이미 울리고 있는 알람은 직접 꺼 주세요.' }),
      U.btn('지우기', { kind: 'danger', cls: 'big', onclick: () => A().act.deleteAlarm(p.id) }),
      U.linkBtn('그대로 둘게요', () => A().closeSheet()),
    ] };
  }

  window.Sheets = { age, google, consent, share, members, inviteLink, ringInfo, heard, sysNotif, fix, leave, deleteAlarm };
})();
