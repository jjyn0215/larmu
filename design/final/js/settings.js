/* 알람 앱 최종 시안 — 계정·설정, 내 데이터(열람·JSON 내보내기·삭제), 계정 삭제 진행 상태, 기기(플랜별 한도 — 무료 3대, 개정 8·적용 상태). */
(function () {
  'use strict';
  const { h, icon, t, fmt, ui: UI } = LA;
  const M = LA.mobile;
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();
  const MAX_DEV = LA.PLAN.alarmDevices; // 플랜 값(무료 3), 제품은 GET /devices의 alarmDeviceLimit

  LA.SCREENS.settings = function () {
    const st = S(), set = st.settings;
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(t('set.title'), UI.backBtn('set-back')));
    if (st.loggedIn) {
      root.append(h('section', { class: 'acct-card glass' }, h('span', { class: 'avatar lg', 'aria-hidden': 'true' }, LA.loc(st.user.initial)),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, LA.loc(st.user.name)), h('div', { class: 't2' }, st.user.email))));
    } else {
      root.append(h('section', { class: 'card glass' }, h('p', { class: 'desc' }, t('set.outBody')),
        h('button', { class: 'btn btn-primary btn-block', style: { 'margin-top': '12px' }, 'data-k': 'set-login', onclick: () => M.sheet('google', {}) }, t('common.startAccount'))));
    }
    const disp = h('div', { class: 'list glass' },
      UI.rowBtn('globe', t('set.lang'), t('lang.' + set.lang), () => M.sheet('lang'), 'set-lang'),
      UI.rowBtn('sparkle', t('set.region'), t('region.' + set.region) + ' · ' + fmt.numDate(LA.nowMs()) + ' · ' + fmt.dateLong(LA.nowMs()), () => M.sheet('region'), 'set-region'),
      UI.rowBtn('calendar', t('set.week'), set.weekStart === 'auto' ? t('week.auto', { day: fmt.dowFull(fmt.weekOrder()[0]) }) : fmt.dowFull(+set.weekStart), () => M.sheet('week'), 'set-week'),
      h('div', { class: 'row' }, icon('clock', 22), h('div', { class: 'grow' }, h('div', { class: 't1' }, t('set.timeFmt')), h('div', { class: 't2' }, fmt.time(7, 30) + ' · ' + fmt.time(19, 30))),
        UI.seg(t('set.timeFmt'), [{ v: false, label: t('set.h24') }, { v: true, label: t('set.h12') }], set.h12, (v) => { set.h12 = v; save(); rerender(); }, 'set-h12')),
      UI.rowBtn('tz', t('set.tz'), fmt.zoneLong(set.tz), () => M.sheet('tz', { target: 'default' }), 'set-tz'),
      h('div', { class: 'row' }, icon('moon', 22), h('div', { class: 'grow' }, h('div', { class: 't1' }, t('set.theme')), h('div', { class: 't2' }, t(set.theme === 'dark' ? 'set.themeDarkSub' : 'set.themeSkySub'))),
        UI.seg(t('set.theme'), [{ v: 'sky', label: t('set.themeSky') }, { v: 'dark', label: t('set.themeDark') }], set.theme, (v) => { set.theme = v; save(); LA.motion.clearTokens(); LA.app.render(true); }, 'set-theme')));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('set.display'))), disp,
      h('p', { class: 'muted small hint' }, t('set.langNote'))));
    const devs = st.devices.filter((d) => !d.web && d.receive).length;
    const issues = LA.readyIssues();
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('set.devRing'))), h('div', { class: 'list glass' },
      st.loggedIn ? UI.rowBtn('phone', t('set.devices'), t('dev.count', { n: devs, max: MAX_DEV }), () => M.go('devices'), 'set-devices') : null,
      UI.rowBtn('shield', t('set.ready'), issues.length ? t('ready.stripIssue', { n: issues.length }) : t('ready.stripOk'), () => M.sheet('readiness'), 'set-ready'))));
    if (st.loggedIn && st.groups.length) {
      const gl = h('div', { class: 'list glass' });
      st.groups.forEach((g) => gl.append(h('div', { class: 'row' }, UI.orb(g.orb, 32), h('div', { class: 'grow' }, h('div', { class: 't1' }, LA.loc(g.name)), h('div', { class: 't2' }, t(g.shareResponse ? 'tg.sharing' : 'tg.notSharing'))),
        UI.sw(g.shareResponse, t('set.shareIn', { name: LA.loc(g.name) }), (v) => M.setShare(g, v), { k: 'set-share-' + g.id }))));
      root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('set.share')), h('span', { class: 'muted' }, t('set.defaultOff'))), gl));
      const allowed = st.alarms.filter((a) => a.allowRemoteDismiss || a.allowRemoteSnooze);
      const rl = h('div', { class: 'list glass' });
      allowed.forEach((a) => rl.append(UI.rowBtn('users', M.alarmName(a), [a.allowRemoteDismiss ? t('act.dismiss') : null, a.allowRemoteSnooze ? t('act.snooze') : null].filter(Boolean).join(' · ') + ' · ' + t('set.remoteFrom'),
        () => M.go('edit', { id: a.id }), 'set-remote-' + a.id)));
      if (!allowed.length) rl.append(UI.listRow('shield', t('set.remoteNone'), t('set.remoteNoneSub')));
      root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('set.remote')), h('span', { class: 'muted' }, t('set.defaultOff'))), rl,
        h('p', { class: 'muted small hint' }, t('set.revokeNote'))));
    }
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('set.data'))), h('div', { class: 'list glass' },
      UI.rowBtn('eye', t('data.title'), t('data.rowSub'), () => M.go('data'), 'set-data'))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('set.support'))), h('div', { class: 'list glass' },
      UI.listRow('user', t('set.operator'), t('set.operatorVal')), UI.listRow('send', t('set.contact'), t('set.tbd')), UI.listRow('link', t('set.policy'), t('set.tbd')))));
    if (st.loggedIn) {
      root.append(h('div', { class: 'section center' }, h('button', { class: 'btn btn-glass', 'data-k': 'set-logout', onclick: () => M.requestLogout() }, icon('logout', 20), t('set.logout'))));
    }
    root.append(h('p', { class: 'muted small center foot-note' }, t('appName') + ' · ' + t('set.version')));
    return root;
  };

  M.requestLogout = function () {
    const st = S(), D = LA.model;
    D.flushRevokes(); // 세션을 버리기 전에 철회를 먼저 전송 시도
    const revokes = (st.revokeOutbox || []).filter((x) => x.accountId === D.accountId()).length;
    const drafts = st.alarms.filter((a) => a.owner !== 'local' && (a.draftOnly || a.draftDef)).length;
    save();
    if (revokes || drafts) { M.dialog('logoutPending', { revokes, drafts }); return; }
    M.finishLogout();
  };
  M.finishLogout = function () {
    M.clearAccountCache();
    save(); U().route = { name: 'today' }; rerender(); M.toast(t('set.loggedOut'));
  };
  /* 철회 outbox는 캐시가 아니다. 로그아웃 후에도 계정별로 남겨 같은 계정 재로그인 때 먼저 보낸다. */
  M.clearAccountCache = function () {
    const st = S();
    LA.model.captureRevokes();
    st.loggedIn = false; st.user = null;
    st.alarms = st.alarms.filter((a) => a.owner === 'local');
    st.history = st.history.filter((e) => e.store === 'local');
    st.groups = []; st.invites = []; st.groupOcc = {}; st.remoteEffects = [];
    st.devices = []; st.lagShown = {};
    const ui = U();
    ['exportJob', 'webExport', 'draft', 'webPeek', 'webDialog', 'webMenu', 'webDel', 'delStep', 'delSucc', 'sheet', 'dialog', 'newGroup', 'toast'].forEach((k) => { ui[k] = null; });
    ui.stack = []; ui.webGroup = null;
    if (LA.web && LA.web.clearRing) LA.web.clearRing(); // 웹 보조 울림: 회차 캐시·원장 삭제, 울림 중지
    if (ui.ring && !st.alarms.some((a) => a.id === ui.ring.alarmId)) ui.ring = null;
  };
  /* 내 데이터: 이 기기(로컬)와 계정(서버)을 나눠 보이고, JSON 내보내기는 본인 데이터만(타인 응답·토큰 제외) */
  LA.SCREENS.data = function () {
    const st = S();
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(t('data.title'), UI.backBtn('data-back')));
    const locals = st.alarms.filter((a) => a.owner === 'local').length;
    const localHist = st.history.filter((e) => e.store === 'local').length;
    const acctHist = st.history.filter((e) => e.store === 'account').length;
    root.append(h('section', { class: 'section sm' }, h('div', { class: 'card glass data-card' }, h('div', { class: 'dc-h' }, icon('phone', 22), h('h3', null, t('data.local'))),
      h('p', { class: 'desc' }, t('data.localBody', { a: locals, h: localHist })))));
    if (st.loggedIn) {
      root.append(h('section', { class: 'section sm' }, h('div', { class: 'card glass data-card' }, h('div', { class: 'dc-h' }, icon('globe', 22), h('h3', null, t('data.server'))),
        h('p', { class: 'desc' }, t('data.serverBody', { a: st.alarms.length - locals, g: st.groups.length, d: st.devices.filter((d) => !d.web).length, h: acctHist })))));
    }
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('data.export'))),
      h('div', { class: 'card glass' }, h('ul', { class: 'rules' }, h('li', null, t('data.inc1')), h('li', null, t('data.inc2')), h('li', null, t('data.exc1'))),
        exportStatus(U().exportJob, 'data-export'),
        h('button', { class: 'btn btn-primary btn-block', style: { 'margin-top': '14px' }, 'data-k': 'data-export', onclick: () => (st.loggedIn ? M.sheet('reauth', { purpose: 'export' }) : M.runExport('app', true)) },
          icon('download', 20), t(st.loggedIn ? 'data.exportBtn' : 'data.exportLocalBtn')))));
    root.append(h('p', { class: 'muted small hint' }, t('data.retention')));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('data.delete'))), h('div', { class: 'list glass' },
      UI.rowBtn('trash', t('data.deleteLocal'), t('data.deleteLocalSub'), () => M.dialog('deleteLocal'), 'data-del-local'),
      st.loggedIn ? UI.rowBtn('alert', t('data.deleteAccount'), t('data.deleteAccountSub'), () => { U().delStep = 'intro'; M.go('delete'); }, 'data-del-acct') : null)));
    return root;
  };
  /* 본인 데이터만(PRD 7.2 GET /account/data · POST /account/export): 로그인 전이면 이 기기 기록만, 타인 응답·토큰 제외 */
  M.exportData = function () {
    const st = S();
    const hist = st.history.filter((e) => st.loggedIn || e.store === 'local');
    return {
      exportedAt: new Date(LA.nowMs()).toISOString(),
      scope: st.loggedIn ? 'self-only (device + account)' : 'this device only',
      account: st.loggedIn ? { displayName: LA.loc(st.user.name), email: st.user.email } : null,
      settings: st.settings,
      alarms: st.alarms.filter((a) => st.loggedIn || a.owner === 'local').map((a) => ({ id: a.id, name: LA.loc(a.name), time: LA.hm(a.hour, a.minute), days: a.days, tz: a.tz, kind: a.kind, enabled: a.enabled,
        mySettings: { participating: a.participating, sound: a.sound, snoozeMin: a.snoozeMin, dismissScope: a.dismissScope, snoozeScope: a.snoozeScope,
          allowRemoteDismiss: a.allowRemoteDismiss, allowRemoteSnooze: a.allowRemoteSnooze } })),
      groups: st.loggedIn ? st.groups.map((g) => ({ name: LA.loc(g.name), myRole: g.role, myShareResponse: g.shareResponse })) : [],
      myHistory: hist.map((e) => ({ at: new Date(e.at).toISOString(), kind: e.kind, alarm: LA.loc(e.name), store: e.store })),
      excluded: ['otherMembersResponses', 'pushTokens']
    };
  };
  M.downloadExport = function () {
    try {
      const blob = new Blob([JSON.stringify(M.exportData(), null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url; a.download = 'my-alarm-data.json';
      if (!LA.store.ui.noDownload) a.click();
      setTimeout(() => URL.revokeObjectURL(url), 2000);
      return true;
    } catch (e) { return false; }
  };
  /* 내보내기 작업: 처리 중 → 완료(파일 + 15분 유효) / 실패(오프라인 등, 다시 시도). where = app | web. 로컬만이면 서버 없이 바로 */
  M.runExport = function (where, localOnly) {
    const ui = U(), st = S();
    const key = where === 'web' ? 'webExport' : 'exportJob';
    if (where === 'web' && !LA.web.requireOnline()) { ui[key] = { state: 'failed' }; rerender(); return; }
    if (localOnly) { M.downloadExport(); ui[key] = { state: 'ready', at: LA.nowMs(), local: true }; LA.app.render(); M.toast(t('data.exportedLocal')); return; }
    const job = ui[key] = { state: 'preparing', at: LA.nowMs() };
    LA.app.render();
    setTimeout(() => {
      if (ui[key] !== job || S() !== st) return; // 로그아웃/삭제/새 작업 후 이전 완료 콜백 무시
      if (!st.online || !st.loggedIn) { ui[key] = { state: 'failed', at: LA.nowMs() }; LA.app.render(); return; }
      const okd = M.downloadExport();
      ui[key] = { state: okd ? 'ready' : 'failed', at: LA.nowMs(), expiresAt: LA.nowMs() + 15 * 60000 };
      LA.app.render();
      if (okd && where === 'app') M.toast(t('data.exported'));
    }, 1200);
  };
  function exportStatus(job, k, onRetry) {
    if (!job) return null;
    const reauth = onRetry || (() => M.sheet('reauth', { purpose: 'export' }));
    const expired = () => !job.local && (!job.expiresAt || LA.nowMs() >= job.expiresAt);
    const state = job.state === 'ready' && expired() ? 'expired' : job.state;
    const map = { preparing: ['saved', 'exp.preparing'], ready: ['applied', job.local ? 'exp.readyLocal' : 'exp.ready'], failed: ['failed', 'exp.failed'], expired: ['queued', 'exp.expired'] };
    const [st, key] = map[state];
    return h('div', { class: 'export-state', role: 'status' }, UI.statusIcon(st, { label: false, key: k + '-st' }), h('span', null, t(key)),
      state === 'ready' && !job.local ? h('button', { class: 'btn btn-text btn-inline', 'data-k': k + '-again', onclick: () => {
        const current = U()[k === 'wa-export' ? 'webExport' : 'exportJob'];
        if (current !== job || !S().loggedIn) return;
        if (expired()) { reauth(); return; }
        if (!(k === 'wa-export' ? LA.web.requireOnline() : S().online)) { job.state = 'failed'; rerender(); return; }
        if (!M.downloadExport()) { job.state = 'failed'; rerender(); }
      } }, t('exp.again')) : null,
      state === 'failed' || state === 'expired' ? h('button', { class: 'btn btn-text btn-inline', 'data-k': k + '-retry', onclick: reauth }, t(state === 'expired' ? 'exp.reauth' : 'exp.retry')) : null);
  }
  M.exportStatus = exportStatus;

  // 온라인 성공은 접수 UI 시연이다. 실제 재인증/API 202·접근 철회는 구현 단계에서 검증한다.
  M.requestDeletion = function (where) {
    const st = S(), ui = U();
    if (!(where === 'web' ? LA.web.requireOnline() : st.online) || !st.loggedIn) {
      if (where === 'web') ui.webDel = { state: 'failed' };
      else ui.delStep = 'failed';
      rerender(); return false;
    }
    M.clearAccountCache();
    if (where === 'web') ui.webDel = { state: 'status', at: LA.nowMs() };
    else ui.delStep = 'status';
    save(); rerender(); return true;
  };

  /* 계정 삭제: 소유 그룹 승계자 확인(고르지 않으면 자동 승계, D1) → 재인증 → 접수 → 접근 철회 → 서버 삭제(7일 이내) / 오프라인 기기 정리(연결되면). 승계자 없어도 막지 않음 */
  M.ownedHandover = function (g) {
    const pick = U().delSucc && U().delSucc[g.id];
    const picked = pick && g.members.find((m) => m.id === pick && !m.deleting);
    return { to: picked || LA.autoSuccessor(g), picked: !!picked, cands: LA.ownerCandidates(g).length };
  };
  LA.SCREENS.delete = function () {
    const st = S(), ui = U();
    const root = h('div', { class: 'scr' });
    if (ui.delStep === 'status') {
      root.append(UI.subbar(t('del.statusTitle'), null));
      const steps = [['applied', 'del.s1'], ['applied', 'del.s2'], ['saved', 'del.s3'], ['queued', 'del.s4']];
      root.append(h('section', { class: 'section sm' }, h('div', { class: 'list glass' }, steps.map(([state, k], i) =>
        UI.listRow(UI.statusIcon(state, { key: 'del-' + i, label: t('st.' + state) }), t(k), t(k + 'Sub'))))));
      root.append(h('div', { class: 'note glass section' }, icon('info', 20), h('span', null, h('b', null, t('del.splitB')), t('del.split'))));
      root.append(h('p', { class: 'muted small hint' }, t('del.webToo')));
      root.append(h('div', { class: 'section' }, h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'del-done', onclick: () => {
        save(); ui.delStep = null; ui.stack = []; ui.route = { name: st.alarms.length ? 'today' : 'welcome' }; rerender(); M.toast(t('del.doneToast'));
      } }, t('common.ok'))));
      return root;
    }
    root.append(UI.subbar(t('del.title'), UI.backBtn('del-back')));
    if (ui.delStep === 'failed') root.append(h('div', { class: 'note glass', role: 'status' }, icon('wifiOff', 20), h('span', null, t('del.failed') + ' · ' + t('del.failedBody'))));
    root.append(h('section', { class: 'ghero' }, h('span', { class: 'big-ic danger' }, icon('trash', 32)), h('h2', null, t('del.heroTitle')), h('p', null, t('del.heroSub'))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('ul', { class: 'rules' }, ['1', '2', '3', '4'].map((k) => h('li', null, t('del.what' + k)))))));
    const owned = st.groups.filter((g) => g.role === 'owner');
    if (owned.length) {
      const gl = h('div', { class: 'list glass' });
      owned.forEach((g) => {
        const ho = M.ownedHandover(g);
        const sub = ho.to ? t(ho.picked ? 'del.toPicked' : 'del.toSuccessor', { name: LA.loc(ho.to.name) }) : t(ho.cands ? 'del.archiveCanPick' : 'del.archive');
        gl.append(UI.listRow(UI.orb(g.orb, 32), LA.loc(g.name), sub,
          ho.cands ? h('button', { class: 'btn btn-glass btn-sm', style: { flex: 'none' }, 'data-k': 'del-pick-' + g.id, 'aria-label': t('del.pickA11y', { name: LA.loc(g.name) }), onclick: () => M.sheet('transfer', { id: g.id, purpose: 'delete' }) }, t(ho.picked ? 'del.change' : 'del.pick')) : null,
          { 'data-k': 'del-own-' + g.id }));
      });
      root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('del.ownedGroups'))), gl,
        h('p', { class: 'muted small hint' }, t('del.noBlock'))));
    }
    root.append(h('div', { class: 'section stack-acts' },
      h('button', { class: 'btn btn-glass btn-lg btn-block', 'data-k': 'del-export', onclick: () => M.go('data', {}, { replace: true }) }, icon('download', 20), t('del.exportFirst')),
      h('button', { class: 'btn btn-danger-solid btn-lg btn-block', 'data-k': 'del-go', onclick: () => M.sheet('reauth') }, t('del.reauthGo'))));
    return root;
  };

  /* 기기: 알람 받을 기기 n/한도(무료 3), 한도에 닿은 뒤 새로 켜면 422 → 다른 기기를 직접 끄게(자동 축출 없음).
     이미 한도를 넘는 기존 계정(예: 5/3)은 그대로 받고 새 활성화만 막는다. 웹 행은 알람 기기가 아니지만 보조 울림 등록을 여기서 끌 수 있다. 기기별 적용 상태 */
  M.deviceWorst = function (d) {
    const st = S();
    let worst = null, failed = 0;
    const R = { failed: 5, queued: 4, saved: 3, delivered: 2, applied: 1 };
    st.alarms.forEach((a) => {
      if (!LA.armed(a) || a.owner === 'local') return;
      const v = (a.apply && a.apply[d.id]) || 'applied';
      if (v === 'failed') failed++;
      if (!worst || (R[v] || 0) > (R[worst] || 0)) worst = v;
    });
    return { state: d.receive ? worst || 'applied' : 'off', failed };
  };
  LA.SCREENS.devices = function () {
    const st = S();
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(t('set.devices'), UI.backBtn('dev-back')));
    if (!st.loggedIn) {
      const local = st.installation;
      root.append(h('section', { class: 'list glass section' }, UI.listRow(local.kind, local.name + ' · ' + t('dev.this'), local.os)),
        h('p', { class: 'muted small hint' }, t('dev.localOnly')));
      return root;
    }
    const on = st.devices.filter((d) => !d.web && d.receive);
    const cur = st.devices.find((d) => d.current);
    root.append(h('div', { class: 'dev-count' }, h('span', { class: 'thin big-n' }, String(on.length)), h('span', { class: 'muted' }, '/ ' + MAX_DEV), h('span', { class: 'dc-l' }, t('dev.countLabel'))),
      LA.plan().name === 'free' ? h('p', { class: 'muted small hint', 'data-k': 'dev-plan' }, t('plan.freeLine', { devices: MAX_DEV, ringers: LA.plan().webRingers, sessions: LA.plan().webSessions })) : null);
    if (cur && !cur.receive && on.length >= MAX_DEV) {
      root.append(h('section', { class: 'card glass limit-card' }, h('div', { class: 'dc-h' }, icon('alert', 22), h('h3', null, t('dev.limitTitle'))),
        on.length > MAX_DEV ? h('p', { class: 'desc', 'data-k': 'dev-over' }, t('dev.overBody', { n: on.length, max: MAX_DEV })) // 이미 넘는 기존 계정: 그대로 두고 새 활성화만 막음
          : h('p', { class: 'desc' }, t('dev.limitBody', { n: MAX_DEV })),
        h('p', { class: 'code-chip' }, '422 DEVICE_LIMIT_EXCEEDED'),
        h('button', { class: 'btn btn-primary btn-block', disabled: true, 'aria-disabled': 'true', 'data-k': 'dev-this-on' }, t('dev.useThis'))));
    } else if (cur && !cur.receive) {
      root.append(h('section', { class: 'card glass' }, h('p', { class: 'desc' }, t('dev.readyThis')),
        h('button', { class: 'btn btn-primary btn-block', style: { 'margin-top': '12px' }, 'data-k': 'dev-this-on', onclick: () => { if (!M.requireOnline()) return; cur.receive = true; save(); rerender(); M.toast(t('dev.thisOn', { name: cur.name })); } }, t('dev.useThis'))));
    }
    const list = h('div', { class: 'list glass section' });
    st.devices.slice().sort((a, b) => (b.current - a.current) || (a.web - b.web)).forEach((d) => {
      const w = M.deviceWorst(d);
      const ringer = d.web && (d.other ? !!d.ringer : LA.web.ringOn()); // 보조 울림 등록(서버, PUT /devices/{id}/ringer) — 끄기는 본인의 어느 기기에서든
      const sub = d.web ? t('dev.webNever') + ' · ' + fmt.ago(d.seenMin) + (ringer ? ' · ' + t('dev.ringerOn') : '')
        : d.os + ' · ' + fmt.ago(d.seenMin) + (d.rev ? ' · rev ' + d.rev : '');
      const end = d.web ? (ringer ? h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'dv-ringer-' + d.id, 'aria-label': t('dev.ringerOffA11y', { name: d.name }),
        onclick: () => { if (!M.requireOnline()) return; if (d.other) { d.ringer = false; S().otherRinger = null; } else LA.web.ringState().on = false; save(); M.toast(t('dev.ringerOffToast', { name: d.name })); } }, t('dev.ringerOff'))
        : h('span', { class: 'role-tag' }, t('dev.notAlarm', { n: MAX_DEV })))
        : UI.sw(d.receive, t('dev.receiveA11y', { name: d.name }), (v) => {
          // 켜기는 서버가 플랜 한도를 확인해야 해서 온라인 전용. 끄기는 철회처럼 바로 반영하고, 오프라인이면 철회 outbox로 연결 후 먼저 보낸다
          if (v && !M.requireOnline()) return;
          if (v && st.devices.filter((x) => !x.web && x.receive).length >= MAX_DEV) { M.dialog('limit', { kind: 'devices' }); return; }
          d.receive = v;
          if (!v && !st.online) { LA.model.queueDeviceOff(d); save(); M.toast(t(d.current ? 'dev.offQueuedThis' : 'dev.offQueuedOther', { name: d.name })); return; }
          save(); M.toast(t(v ? 'dev.onToast' : 'dev.offToast', { name: d.name }));
        }, { k: 'dv-' + d.id });
      list.append(h('div', { class: 'row dev-row' }, icon(d.kind === 'web' ? 'globe' : d.kind, 22),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, d.name + (d.current ? ' · ' + t('dev.this') : '')), h('div', { class: 't2' }, sub),
          d.web ? null : h('div', { class: 't2 st-sub' }, UI.statusLine(w.state, LA.model.pendingOff('deviceId', d.id) ? t('dev.offPending') : w.failed ? t('dev.failedN', { n: w.failed }) : null, 'dev-' + d.id))),
        end));
    });
    root.append(list);
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass legend' }, h('h3', null, t('st.legend')),
      ['queued', 'saved', 'delivered', 'applied', 'failed', 'off'].map((k) => h('div', { class: 'lg-row' }, UI.statusIcon(k, { label: false }), h('span', null, h('b', null, t('st.' + k))), h('span', { class: 'muted small' }, t('st.d.' + k)))),
      h('p', { class: 'desc', style: { 'margin-top': '10px' } }, t('st.notRingLong')))));
    root.append(h('p', { class: 'muted small hint' }, t('dev.inactive90')));
    return root;
  };
  M.deviceLimitScenario = function () {
    const st = S();
    if (!st.loggedIn) LA.store.reset('demo');
    const s2 = S();
    s2.devices = [
      { id: 'd-a40', kind: 'phone', name: 'Galaxy A40', os: 'Android 11', receive: false, rev: null, current: true, seenMin: 0 },
      { id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 42, seenMin: 2 },
      { id: 'd-tab', kind: 'tablet', name: 'Galaxy Tab S9', os: 'Android 14', receive: true, rev: 41, seenMin: 180 },
      { id: 'd-s24', kind: 'phone', name: 'Galaxy S24+', os: 'Android 16', receive: true, rev: 42, seenMin: 30 },
      { id: 'd-k11', kind: 'tablet', name: 'IMUZ K11', os: 'Android 15', receive: true, rev: 40, seenMin: 4320 },
      { id: 'd-old', kind: 'phone', name: 'Pixel 6a', os: 'Android 14', receive: true, rev: 36, seenMin: 86400 },
      { id: 'd-web', kind: 'web', name: 'Chrome · Windows', os: '', receive: false, rev: null, web: true, seenMin: 1500 }
    ];
    s2.installation = { id: 'd-a40', kind: 'phone', name: 'Galaxy A40', os: 'Android 11', receive: true, current: true };
    save();
  };
})();
