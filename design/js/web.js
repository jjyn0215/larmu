/* 웹 관리(React 웹의 시안). 조회·관리 전용: 해제/스누즈/울림 UI 없음(FR-029). */
(function () {
  const S = () => store.s;
  const U = () => store.ui;
  const M = () => window.Mobile;
  /* innerHTML용: 보간 결과를 항상 이스케이프 */
  const te = (k, v) => M().esc(t(k, v));

  function sw(on, act, id, label) {
    return '<button class="switch" role="switch" aria-checked="' + (on ? 'true' : 'false') + '" data-act="' + act + '" data-id="' + id + '" aria-label="' + M().esc(label) + '"><span class="track"><span class="thumb"></span></span></button>';
  }
  function nav() {
    const p = S().webRoute.page;
    const items = [['schedules', 'calendar', 'web.nav.schedules'], ['groups', 'users', 'web.nav.groups'], ['devices', 'phone', 'web.nav.devices'], ['account', 'user', 'web.nav.account']];
    return '<nav class="web-nav" aria-label="' + t('web.navLabel') + '">' + items.map(([k, ic, lb]) =>
      '<button data-act="web-page" data-v="' + k + '"' + (p === k || (p === 'group' && k === 'groups') ? ' aria-current="page"' : '') + '>' + icon(ic) + '<span>' + t(lb) + '</span></button>').join('') + '</nav>';
  }
  function banner() {
    return '<div class="web-banner" role="note">' + icon('monitor') + '<div><strong>' + t('web.banner') + '</strong><span>' + t('web.bannerSub') + '</span></div></div>';
  }
  function schedules() {
    const s = S(), m = M();
    const f = U().webFilter || 'all';
    const list = s.alarms.filter((a) => f === 'all' || a.kind === f);
    let h = '<header class="web-head"><div><h1>' + t('web.nav.schedules') + '</h1><p>' + t('web.schedDesc') + '</p></div>' +
      '<button class="btn btn-primary" data-act="web-new">' + icon('plus') + t('web.newAlarm') + '</button></header>';
    h += '<div class="chips" role="radiogroup" aria-label="' + t('today.filter') + '" style="margin-bottom:16px">' +
      [['all', 'filter.all'], ['personal', 'filter.personal'], ['group', 'filter.group']].map(([v, k]) => '<button class="chip" role="radio" aria-checked="' + (f === v) + '" data-act="web-filter" data-v="' + v + '">' + t(k) + '</button>').join('') + '</div>';
    h += '<div class="web-card"><table class="web-table"><caption class="sr-only">' + t('web.nav.schedules') + '</caption><thead><tr>' +
      ['web.col.time', 'web.col.name', 'web.col.repeat', 'web.col.kind', 'web.col.next', 'web.col.applied', 'web.col.edit'].map((k) => '<th scope="col">' + t(k) + '</th>').join('') + '</tr></thead><tbody>' +
      list.map((a) => {
        const n = store.armed(a) ? store.nextOcc(a) : null;
        const applied = a.sync === 'pending' ? '<span class="badge sun">' + icon('sync') + t('web.applyPending') + '</span>' : '<span class="badge brand">' + icon('check') + t('web.applied') + '</span>';
        return '<tr' + (store.armed(a) ? '' : ' class="muted"') + '><td class="t">' + m.timeText(a.hour, a.minute) + (a.tz !== s.settings.tz ? '<div class="meta">' + m.esc(m.tzShort(a.tz)) + '</div>' : '') + '</td>' +
          '<td><strong>' + m.esc(m.aName(a)) + '</strong></td><td>' + m.esc(m.fmtDays(a.days)) + '</td>' +
          '<td><div class="badges">' + m.kindBadge(a) + (a.kind === 'group' && !a.participating ? '<span class="badge">' + t('badge.notJoined') + '</span>' : '') + (!a.enabled ? '<span class="badge">' + t('badge.off') + '</span>' : '') + '</div></td>' +
          '<td>' + (n ? m.esc(m.fmtDate(n)) + ' ' + m.timeText(n.hour, n.minute) + '<div class="meta">' + t('web.serverCalc') + '</div>' : '<span class="meta">—</span>') + '</td>' +
          '<td>' + applied + '<div class="meta">' + t('web.saved') + '</div></td>' +
          '<td><button class="btn btn-text btn-sm" data-act="web-edit" data-id="' + a.id + '" aria-label="' + m.esc(t('a11y.editAlarmShort', { name: m.aName(a) })) + '">' + icon('edit') + t('common.edit') + '</button></td></tr>';
      }).join('') + '</tbody></table></div>';
    h += '<p class="help" style="margin-top:12px">' + t('web.schedNote') + '</p>';
    return h;
  }
  function groups() {
    const s = S(), m = M();
    let h = '<header class="web-head"><div><h1>' + t('web.nav.groups') + '</h1><p>' + t('web.groupsDesc') + '</p></div></header><div class="web-grid">';
    h += s.groups.map((g) => {
      const al = s.alarms.filter((a) => a.groupId === g.id);
      return '<button class="gcard" data-act="web-group" data-id="' + g.id + '"><span class="gcard-photo" style="display:block"><img src="' + g.photo + '" alt=""><span class="badges"><span class="badge photo">' + t('role.' + g.role) + '</span></span></span>' +
        '<span class="gcard-body"><span class="gcard-title">' + m.esc(m.L(g.name)) + '</span><span class="meta">' + te('group.meta', { n: g.members.length, joined: al.filter((a) => a.participating).length, total: al.length }) + '</span></span></button>';
    }).join('');
    return h + '</div>';
  }
  function group() {
    const s = S(), m = M();
    const g = store.group(s.webRoute.groupId); if (!g) return groups();
    const al = s.alarms.filter((a) => a.groupId === g.id);
    const occ = (s.groupOcc || {})[g.id];
    const oa = occ && store.alarm(occ.alarmId);
    let h = '<header class="web-head"><div><button class="btn btn-text btn-sm" data-act="web-page" data-v="groups">' + icon('chevL', 'flip-rtl') + t('web.nav.groups') + '</button><h1>' + m.esc(m.L(g.name)) + '</h1><p>' + t('role.' + g.role) + ' · ' + te('group.members', { n: g.members.length }) + '</p></div></header>';
    h += '<div class="web-cols"><div class="web-card pad"><h2>' + t('group.alarms') + '</h2><table class="web-table"><thead><tr><th scope="col">' + t('web.col.time') + '</th><th scope="col">' + t('web.col.name') + '</th><th scope="col">' + t('web.col.repeat') + '</th><th scope="col">' + t('web.col.join') + '</th></tr></thead><tbody>' +
      al.map((a) => '<tr><td class="t">' + m.timeText(a.hour, a.minute) + '</td><td><strong>' + m.esc(m.aName(a)) + '</strong></td><td>' + m.esc(m.fmtDays(a.days)) + '</td><td>' + sw(a.participating, 'toggle-join', a.id, t('a11y.joinAlarm', { name: m.aName(a) })) + '</td></tr>').join('') +
      '</tbody></table><p class="help">' + t('web.joinNote') + '</p></div>';
    h += '<div class="web-card pad"><h2>' + t('group.currentKicker') + '</h2>';
    if (oa) {
      const shown = g.members.filter((x) => (x.id === 'me' ? g.shareResponse : x.share));
      const r = occ.responses;
      h += '<p class="meta">' + m.esc(m.aName(oa)) + ' · ' + te('web.updated', { at: m.fmtClock(occ.updated) }) + '</p><ul class="web-resp">' +
        shown.map((x) => { const v = r[x.id]; let st = t('resp.none');
          if (v && v.kind === 'dismiss') st = te('resp.dismiss', { at: v.at }); else if (v && v.kind === 'snooze') st = te('resp.snooze', { n: v.n, at: v.at }); else if (v && v.kind === 'applied') st = te('resp.applied', { who: m.L(v.by), at: v.at }); else if (v && v.kind === 'ringing') st = te('resp.ringing', { at: v.at });
          return '<li><span class="avatar sm ghost">' + m.esc(m.L(x.ini)) + '</span><span><strong>' + m.esc(m.L(x.name)) + '</strong><br><span class="meta">' + st + '</span></span></li>'; }).join('') +
        (g.members.length - shown.length > 0 ? '<li><span class="avatar sm ghost">' + icon('eyeOff') + '</span><span><strong>' + te('resp.privateN', { n: g.members.length - shown.length }) + '</strong><br><span class="meta">' + t('resp.privateDesc') + '</span></span></li>' : '') + '</ul>';
    }
    h += '<div class="note">' + icon('info') + '<div class="note-body">' + t('web.noActions') + '</div></div>' +
      '<div class="web-row"><div><strong>' + t('share.toggle') + '</strong><div class="meta">' + t('share.descShort') + '</div></div>' + sw(g.shareResponse, 'share', g.id, t('share.toggle')) + '</div></div></div>';
    h += '<div class="web-card pad" style="margin-top:20px"><h2>' + t('group.memberList') + '</h2><table class="web-table"><thead><tr><th scope="col">' + t('web.col.member') + '</th><th scope="col">' + t('web.col.role') + '</th><th scope="col">' + t('web.col.share') + '</th></tr></thead><tbody>' +
      g.members.map((x) => '<tr><td><strong>' + m.esc(m.L(x.name)) + '</strong></td><td>' + t('role.' + x.role) + '</td><td>' + (x.share ? t('badge.sharing') : t('badge.private')) + '</td></tr>').join('') + '</tbody></table></div>';
    return h;
  }
  function devices() {
    const s = S(), m = M();
    const active = s.devices.filter((d) => !d.web && d.receive).length;
    let h = '<header class="web-head"><div><h1>' + t('web.nav.devices') + '</h1><p>' + te('dev.limit', { n: active }) + '</p></div></header>';
    h += '<div class="web-card"><table class="web-table"><thead><tr><th scope="col">' + t('web.col.device') + '</th><th scope="col">' + t('web.col.os') + '</th><th scope="col">' + t('web.col.rev') + '</th><th scope="col">' + t('web.col.seen') + '</th><th scope="col">' + t('dev.receive') + '</th><th scope="col">' + t('web.col.manage') + '</th></tr></thead><tbody>' +
      s.devices.map((d) => '<tr><td><strong>' + m.esc(d.name) + '</strong>' + (d.web ? '<div class="meta">' + t('web.thisBrowser') + '</div>' : '') + '</td><td>' + (m.esc(d.os) || '—') + '</td>' +
        '<td>' + (d.web ? '—' : (d.applied ? '<span class="badge brand">' + te('dev.revApplied', { rev: d.rev }) + '</span>' : '<span class="badge sun">' + te('dev.revPending', { rev: d.rev }) + '</span>')) + '</td>' +
        '<td>' + m.seen(d.seen) + '</td><td>' + (d.web ? '<span class="badge">' + t('dev.noRing') + '</span>' : sw(d.receive, 'device-receive', d.id, t('dev.receive') + ' · ' + d.name)) + '</td>' +
        '<td>' + (d.web ? '' : '<button class="btn btn-text btn-sm" data-act="web-revoke" data-id="' + d.id + '">' + t('web.revoke') + '</button>') + '</td></tr>').join('') +
      '</tbody></table></div><p class="help" style="margin-top:12px">' + t('dev.receiveHelp') + '</p>';
    return h;
  }
  function account() {
    const s = S(), m = M();
    let h = '<header class="web-head"><div><h1>' + t('web.nav.account') + '</h1><p>' + m.esc(s.user.email) + ' · ' + t('set.google') + '</p></div></header><div class="web-cols">';
    h += '<div class="web-card pad"><h2>' + t('set.privacy') + '</h2>' + s.groups.map((g) => '<div class="web-row"><div><strong>' + m.esc(t('set.shareIn', { group: m.L(g.name) })) + '</strong><div class="meta">' + t('share.descShort') + '</div></div>' + sw(g.shareResponse, 'share', g.id, t('set.shareIn', { group: m.L(g.name) })) + '</div>').join('') +
      '<div class="note" style="margin-top:12px">' + icon('info') + '<div class="note-body">' + t('web.consentNote') + '</div></div></div>';
    h += '<div class="web-card pad"><h2>' + t('set.data') + '</h2><p class="meta">' + t('data.retention') + '</p><div class="btn-row" style="margin-top:12px"><button class="btn btn-primary" data-act="export">' + icon('download') + t('data.export') + '</button>' +
      '<button class="btn btn-danger" data-act="web-delete">' + icon('trash') + t('data.deleteAccount') + '</button></div>' +
      (U().deleteStatus ? '<div class="note sun" style="margin-top:12px">' + icon('pending') + '<div class="note-body">' + t('web.deleteRequested') + '</div></div>' : '') +
      '<h2 style="margin-top:24px">' + t('set.support') + '</h2><p class="meta">' + t('set.operator') + ': ' + t('set.operatorVal') + '<br>' + t('set.contact') + ': ' + t('set.contactVal') + '</p></div></div>';
    return h;
  }
  function login() {
    const ok = U().webAge;
    return '<div class="web-login"><div class="web-login-photo"><img src="' + store.PHOTO('sunrise-field') + '" alt=""></div><div class="web-login-body">' + logo() +
      '<h1>' + t('web.loginTitle') + '</h1><p>' + t('web.loginBody') + '</p>' +
      '<label class="check-row"><input type="checkbox" data-bind="web-age"' + (ok ? ' checked' : '') + '><span>' + t('web.loginAge') + '</span></label>' +
      '<button class="btn btn-primary btn-block" data-act="web-login"' + (ok ? '' : ' disabled aria-disabled="true"') + '>' + icon('google') + t('web.loginGoogle') + '</button>' +
      '<p class="help">' + t('web.loginNote') + '</p></div></div>';
  }
  function drawer() {
    const d = U().webDrawer; if (!d) return '';
    const m = M(), s = S();
    const g = d.kind === 'group' ? store.group(d.groupId) : null;
    const locked = g && g.role === 'member' && !d._new;
    const dis = locked ? ' disabled' : '';
    return '<div class="web-drawer-layer"><button class="scrim" data-act="web-drawer-close" aria-label="' + t('a11y.closeSheet') + '" tabindex="-1"></button>' +
      '<aside class="web-drawer" role="dialog" aria-modal="true" aria-labelledby="wd-title"><div class="web-drawer-head"><h2 id="wd-title">' + (d._new ? t('edit.newTitle') : t('edit.title')) + '</h2><button class="icon-btn" data-act="web-drawer-close" aria-label="' + t('a11y.close') + '">' + icon('close') + '</button></div>' +
      (locked ? '<div class="note">' + icon('lock') + '<div class="note-body">' + t('edit.locked') + '</div></div>' : '') +
      '<div class="field"><label for="w-time">' + t('edit.time') + '</label><input id="w-time" type="time" class="input" data-bind="w-time" value="' + String(d.hour).padStart(2, '0') + ':' + String(d.minute).padStart(2, '0') + '"' + dis + '></div>' +
      '<div class="field"><span class="label">' + t('edit.days') + '</span><div class="day-chips">' + [0, 1, 2, 3, 4, 5, 6].map((i) => '<button class="day-chip' + (i === 0 || i === 6 ? ' weekend' : '') + '" aria-pressed="' + (d.days.indexOf(i) >= 0) + '" data-act="w-day" data-v="' + i + '" aria-label="' + t(['day.sun', 'day.mon', 'day.tue', 'day.wed', 'day.thu', 'day.fri', 'day.sat'][i] + 'Long') + '"' + dis + '>' + t(['day.sun', 'day.mon', 'day.tue', 'day.wed', 'day.thu', 'day.fri', 'day.sat'][i]) + '</button>').join('') + '</div></div>' +
      '<div class="field"><label for="w-name">' + t('edit.name') + '</label><input id="w-name" class="input" data-bind="w-name" value="' + m.esc(store.ui.lang === 'en' && d.nameEn ? d.nameEn : d.name) + '"' + dis + '><span class="help">' + t('edit.nameHelp') + '</span></div>' +
      '<div class="field"><label for="w-tz">' + t('edit.tz') + '</label><select id="w-tz" class="input" data-bind="w-tz"' + dis + '>' + store.ZONES.map((z) => '<option value="' + z + '"' + (z === d.tz ? ' selected' : '') + '>' + m.esc(m.tzLabel(z)) + '</option>').join('') + '</select></div>' +
      (d.kind === 'personal' ? '<div class="web-row"><div><strong>' + t('web.enabled') + '</strong></div>' + sw(d.enabled, 'w-enabled', d.id, t('web.enabled')) + '</div>' : '') +
      '<div class="note brand">' + icon('info') + '<div class="note-body">' + t('web.drawerNote') + '</div></div>' +
      '<div class="btn-row" style="margin-top:auto"><button class="btn btn-outline" data-act="web-drawer-close">' + t('common.cancel') + '</button><button class="btn btn-primary" data-act="web-save">' + t('common.save') + '</button></div>' +
      '</aside></div>';
  }
  function render() {
    const s = S();
    if (!s.loggedIn) return '<div class="web">' + login() + '<div class="toast-layer web-toasts" aria-live="polite"></div></div>';
    const p = s.webRoute.page;
    const page = { schedules, groups, group, devices, account }[p] || schedules;
    return '<div class="web"><aside class="web-side">' + logo() + nav() +
      '<div class="web-user"><span class="avatar sm">' + M().esc(M().L([s.user.initial, s.user.initialEn])) + '</span><div><strong>' + M().esc(M().L([s.user.name, s.user.nameEn])) + '</strong><div class="meta">' + M().esc(s.user.email) + '</div></div></div></aside>' +
      '<main class="web-main">' + banner() + '<div class="web-content" data-scroll>' + page() + '</div></main>' + drawer() +
      '<div class="toast-layer web-toasts" aria-live="polite"></div></div>';
  }
  window.Web = { render };
})();
