/* Android 앱 화면 렌더러. 모든 문자열은 t()/L()로 외부화(ko/en). */
(function () {
  const S = () => store.s;
  const U = () => store.ui;
  const esc = (x) => String(x == null ? '' : x).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const L = (v) => (Array.isArray(v) ? v[U().lang === 'en' ? 1 : 0] : v);
  /* innerHTML용: 보간 결과(이름 등 데이터)를 항상 이스케이프. 속성 라벨은 sw()/esc()가 따로 처리. */
  const te = (k, v) => esc(t(k, v));
  const pad = (n) => String(n).padStart(2, '0');
  const P = store.PHOTO;

  /* ---------- 형식 ---------- */
  function aName(a) { return (U().lang === 'en' && a.nameEn) ? a.nameEn : (a.name || t('alarm.untitled')); }
  function timeParts(h, m) {
    if (S().settings.hourCycle === '24') return { t: pad(h) + ':' + pad(m), ap: '' };
    const ap = h < 12 ? t('time.am') : t('time.pm');
    return { t: ((h % 12) || 12) + ':' + pad(m), ap };
  }
  function timeHTML(h, m) {
    const p = timeParts(h, m);
    if (!p.ap) return '<span>' + p.t + '</span>';
    return U().lang === 'ko' ? '<small>' + p.ap + '</small><span>' + p.t + '</span>' : '<span>' + p.t + '</span><small>' + p.ap + '</small>';
  }
  function timeText(h, m) { const p = timeParts(h, m); return p.ap ? (U().lang === 'ko' ? p.ap + ' ' + p.t : p.t + ' ' + p.ap) : p.t; }
  const DAY_KEYS = ['day.sun', 'day.mon', 'day.tue', 'day.wed', 'day.thu', 'day.fri', 'day.sat'];
  function fmtDays(days) {
    const d = days.slice().sort();
    if (d.length === 7) return t('days.every');
    if (d.length === 0) return t('days.once');
    if (d.join() === '1,2,3,4,5') return t('days.weekdays');
    if (d.join() === '0,6') return t('days.weekend');
    return d.map((x) => t(DAY_KEYS[x])).join(U().lang === 'ko' ? ' ' : ', ');
  }
  function locale() { return U().lang === 'en' ? 'en-US' : 'ko-KR'; }
  function fmtDate(o) {
    return new Intl.DateTimeFormat(locale(), { month: 'short', day: 'numeric', weekday: 'short', timeZone: 'UTC' }).format(Date.UTC(o.y, o.m - 1, o.d));
  }
  function dayWord(o, tz) {
    const n = store.zonedNow(tz);
    const diff = Math.round((Date.UTC(o.y, o.m - 1, o.d) - Date.UTC(n.y, n.m - 1, n.d)) / 86400000);
    if (diff === 0) return t('rel.today');
    if (diff === 1) return t('rel.tomorrow');
    if (diff === -1) return t('rel.yesterday');
    return fmtDate(o);
  }
  function fmtIn(min) {
    if (min < 1) return t('in.now');
    const d = Math.floor(min / 1440), h = Math.floor((min % 1440) / 60), m = min % 60;
    if (d > 0) return te('in.dh', { d, h });
    if (h > 0) return te('in.hm', { h, m });
    return te('in.m', { m });
  }
  const CITY = { 'Asia/Seoul': ['서울', 'Seoul'], 'America/Los_Angeles': ['로스앤젤레스', 'Los Angeles'], 'Asia/Kolkata': ['콜카타', 'Kolkata'], 'Europe/London': ['런던', 'London'], 'America/New_York': ['뉴욕', 'New York'], 'Australia/Sydney': ['시드니', 'Sydney'] };
  function tzOffset(tz) {
    try { return new Intl.DateTimeFormat('en-US', { timeZone: tz, timeZoneName: 'shortOffset' }).formatToParts(new Date()).find((p) => p.type === 'timeZoneName').value; } catch (e) { return ''; }
  }
  function tzLabel(tz) { return L(CITY[tz] || [tz, tz]) + ' (' + tzOffset(tz) + ')'; }
  function tzShort(tz) { return L(CITY[tz] || [tz, tz]); }
  function fmtClock(ts) { const d = new Date(ts); return timeText(d.getHours(), d.getMinutes()); }

  /* ---------- 공통 조각 ---------- */
  function sw(on, act, id, label, extra) {
    return '<button class="switch" role="switch" aria-checked="' + (on ? 'true' : 'false') + '" data-act="' + act + '" data-id="' + esc(id || '') + '" aria-label="' + esc(label) + '"' + (extra || '') + '><span class="track"><span class="thumb"></span></span></button>';
  }
  function seg(name, value, options, opts) {
    opts = opts || {};
    return '<div class="seg" role="radiogroup" aria-label="' + esc(opts.label || '') + '">' + options.map((o) =>
      '<button role="radio" aria-checked="' + (o.v === value) + '" data-act="' + (opts.act || 'draft') + '" data-k="' + name + '" data-v="' + o.v + '"' + (o.disabled ? ' disabled aria-disabled="true"' : '') + '>' + o.label + '</button>'
    ).join('') + '</div>';
  }
  function subbar(title, opts) {
    opts = opts || {};
    return '<div class="subbar">' +
      '<button class="icon-btn" data-act="' + (opts.closeAct || 'back') + '" aria-label="' + t(opts.close ? 'a11y.close' : 'a11y.back') + '">' + icon(opts.close ? 'close' : 'chevL', 'flip-rtl') + '</button>' +
      '<h1>' + title + '</h1>' + (opts.right || '') + '</div>';
  }
  function tabbar(active) {
    const tabs = [['today', 'sunrise', 'tab.today'], ['together', 'users', 'tab.together'], ['history', 'history', 'tab.history']];
    return '<nav class="tabbar" aria-label="' + t('a11y.tabs') + '">' + tabs.map(([k, ic, lb]) =>
      '<button class="tab" data-act="tab" data-v="' + k + '"' + (active === k ? ' aria-current="page"' : '') + '><span class="ind">' + icon(ic) + '</span><span>' + t(lb) + '</span></button>'
    ).join('') + '</nav>';
  }
  function topActions() {
    const issues = store.readyIssues().length;
    const u = S().user;
    return '<div class="topbar-actions">' +
      '<button class="icon-btn" data-act="go" data-v="devices" aria-label="' + esc(issues ? t('a11y.readinessIssues', { n: issues }) : t('a11y.readinessOk')) + '">' + icon('shield') + (issues ? '<span class="dot"></span>' : '') + '</button>' +
      '<button class="icon-btn" data-act="go" data-v="settings" aria-label="' + t('a11y.account') + '">' +
      (u ? '<span class="avatar sm">' + esc(L([u.initial, u.initialEn])) + '</span>' : icon('user')) + '</button></div>';
  }
  function kindBadge(a) {
    if (a.kind === 'group') { const g = store.group(a.groupId); return '<span class="badge brand">' + icon('users') + esc(t('badge.group')) + (g ? ' · ' + esc(L(g.name)) : '') + '</span>'; }
    return '<span class="badge">' + icon('user') + t('badge.personal') + '</span>';
  }
  function statusBadges(a) {
    let b = '';
    if (a.kind === 'group' && !a.participating) b += '<span class="badge">' + t('badge.notJoined') + '</span>';
    else if (!a.enabled) b += '<span class="badge">' + t('badge.off') + '</span>';
    if (a.occ.state === 'snoozed') { const n = store.nextOcc(a); b += '<span class="badge sun">' + icon('snooze') + te('badge.snoozed', { time: timeText(n.hour, n.minute) }) + '</span>'; }
    if (a.sync === 'pending') b += '<span class="badge sun">' + icon('sync') + t('badge.pending') + '</span>';
    if (a.remoteUnconfirmed) b += '<span class="badge danger">' + icon('alert') + t('badge.remoteUnconfirmed') + '</span>';
    if (a.tz !== S().settings.tz) b += '<span class="badge">' + icon('globe') + esc(tzShort(a.tz)) + '</span>';
    return b;
  }
  function deviceNames() {
    const ds = S().devices.filter((d) => !d.web && d.receive);
    if (!S().loggedIn || !ds.length) return t('dev.thisPhoneOnly');
    return ds.map((d) => (d.current ? t('dev.thisPhone') : d.name) + (d.applied === false ? ' ' + t('dev.afterSync') : '')).join(' · ');
  }

  /* ---------- 첫 시작 ---------- */
  function welcome() {
    return '<div class="welcome">' +
      '<div class="welcome-photo on-photo"><img src="' + P('sunrise-field') + '" alt="' + t('alt.sunriseField') + '"><div class="welcome-logo">' + logo() + '</div></div>' +
      '<div class="welcome-body">' +
      '<h1 class="h-display">' + t('welcome.title') + '</h1>' +
      '<p class="lede">' + t('welcome.lede') + '</p>' +
      '<div class="stack" style="margin-top:8px">' +
      '<button class="btn btn-primary btn-block" data-act="start-local">' + icon('plus') + t('welcome.start') + '</button>' +
      '<button class="btn btn-outline btn-block" data-act="start-account">' + t('welcome.account') + '</button>' +
      '<button class="btn btn-text" data-act="open-invite">' + icon('link') + t('welcome.invite') + '</button>' +
      '</div>' +
      '<p class="meta">' + t('welcome.foot') + '</p>' +
      '</div></div>';
  }

  /* ---------- 오늘 ---------- */
  function today() {
    const s = S();
    const armed = s.alarms.filter(store.armed);
    let next = null;
    armed.forEach((a) => { const n = store.nextOcc(a); if (n && (!next || n.minutes < next.n.minutes)) next = { a, n }; });
    const filter = U().todayFilter || 'all';
    const list = s.alarms.filter((a) => filter === 'all' || a.kind === filter);
    let h = '<div class="topbar"><h1 class="h-display">' + t('today.title') + '</h1>' + topActions() + '</div>';

    if (!s.alarms.length) {
      h += '<div class="empty" style="margin-top:12px"><div class="hero"><img src="' + P('alarm-clock') + '" alt=""><div class="hero-body">' +
        '<div class="h-title">' + t('today.emptyTitle') + '</div><div class="hero-sub">' + t('today.emptyBody') + '</div>' +
        '<div><button class="btn btn-light" data-act="new-alarm">' + icon('plus') + t('today.add') + '</button></div></div></div></div>';
    } else {
      h += '<div class="pad" style="margin-top:8px">';
      if (next) {
        const a = next.a, n = next.n;
        h += '<div class="hero on-photo"><img src="' + P('sunrise-lake') + '" alt="">' +
          '<div class="hero-top"><div class="badges">' + kindBadge(a).replace('class="badge', 'class="badge photo') + '</div>' +
          (a.sync === 'pending' ? '<span class="badge photo">' + icon('sync') + t('badge.pending') + '</span>' : '') + '</div>' +
          '<div class="hero-body">' +
          '<div class="label" style="color:#fff;opacity:.9">' + (n.snoozed ? t('today.snoozedNext') : t('today.next')) + '</div>' +
          '<div class="hero-time">' + timeText(n.hour, n.minute) + '</div>' +
          '<div class="hero-sub">' + esc(dayWord(n, a.tz)) + ' · <span data-tick="in" data-id="' + a.id + '">' + fmtIn(n.minutes) + '</span>' + (a.tz !== s.settings.tz ? ' · ' + esc(tzShort(a.tz)) : '') + '</div>' +
          '<div style="font-weight:750;font-size:var(--fs-title-s)">' + esc(aName(a)) + '</div>' +
          '<div class="hero-sub" style="font-size:var(--fs-body-s)">' + icon('phone', '').replace('<svg', '<svg style="width:16px;height:16px;vertical-align:-3px"') + ' ' + esc(deviceNames()) + '</div>' +
          (n.snoozed ? '<div style="margin-top:6px"><button class="btn btn-light btn-sm" data-act="ring" data-id="' + a.id + '">' + t('today.ringNow') + '</button></div>' : '') +
          '</div></div>';
      } else {
        h += '<div class="card pad-card"><div class="h-sub">' + t('today.noneArmed') + '</div><p class="meta" style="margin:4px 0 0">' + t('today.noneArmedBody') + '</p></div>';
      }
      h += '</div>';
    }

    // 준비 상태 카드
    const issues = store.readyIssues();
    h += '<div class="pad" style="margin-top:16px"><div class="card">' +
      '<div style="display:flex;align-items:center;gap:8px;padding:14px 16px 4px"><span class="h-sub" style="flex:1">' + t('today.readyTitle') + '</span>' +
      '<span class="badge ' + (issues.length ? 'sun' : 'brand') + '">' + (issues.length ? te('ready.issues', { n: issues.length }) : t('ready.allOk')) + '</span></div>' +
      '<div class="tiles">';
    if (issues.length) {
      issues.slice(0, 2).forEach((k) => {
        h += '<button class="tile" data-act="go" data-v="devices">' + '<span class="tile-icon ' + (k === 'notif' || k === 'exact' ? 'bad' : 'warn') + '">' + icon(READY[k].icon) + '</span>' +
          '<span class="tile-body"><span class="tile-title">' + t('ready.' + k + '.title') + '</span><span class="tile-desc">' + t('ready.' + k + '.' + s.readiness[k]) + '</span></span>' + icon('chevR', 'chev') + '</button>';
      });
    } else {
      h += '<button class="tile" data-act="go" data-v="devices"><span class="tile-icon">' + icon('checkCircle') + '</span><span class="tile-body"><span class="tile-title">' + t('ready.allOkTitle') + '</span><span class="tile-desc">' + t('ready.allOkBody') + '</span></span>' + icon('chevR', 'chev') + '</button>';
    }
    h += '</div></div></div>';

    h += '<button class="band" data-act="go" data-v="devices">' + icon('alarm') + '<span>' + t('today.band') + '</span>' + icon('chevR', 'flip-rtl') + '</button>';

    if (s.alarms.length) {
      h += '<div class="section"><div class="section-head"><div><div class="kicker">' + icon('alarm') + t('today.kicker') + '</div><h2>' + t('today.listTitle') + '</h2></div></div>';
      if (s.loggedIn) {
        h += '<div class="chips scroll-x" role="radiogroup" aria-label="' + t('today.filter') + '" style="margin-bottom:10px">' +
          [['all', 'filter.all'], ['personal', 'filter.personal'], ['group', 'filter.group']].map(([v, k]) => '<button class="chip" role="radio" aria-checked="' + (filter === v) + '" data-act="today-filter" data-v="' + v + '">' + t(k) + '</button>').join('') + '</div>';
      }
      h += '<div class="alarm-list">' + list.map(alarmRow).join('') + '</div></div>';
    }

    if (s.loggedIn && s.groups.length) {
      h += '<div class="section"><div class="section-head"><div><div class="kicker">' + icon('users') + t('today.groupsKicker') + '</div><h2>' + t('today.groupsTitle') + '</h2></div>' +
        '<button class="btn btn-text" data-act="tab" data-v="together">' + t('common.all') + '</button></div><div class="carousel">' +
        s.groups.map((g) => {
          const ga = s.alarms.filter((a) => a.groupId === g.id && store.armed(a));
          let nx = null; ga.forEach((a) => { const n = store.nextOcc(a); if (n && (!nx || n.minutes < nx.n.minutes)) nx = { a, n }; });
          return '<button class="pcard" data-act="group" data-id="' + g.id + '"><span class="pcard-photo"><img src="' + g.photo + '" alt="">' +
            (nx ? '<span class="badge photo">' + esc(dayWord(nx.n, nx.a.tz)) + ' ' + timeText(nx.n.hour, nx.n.minute) + '</span>' : '') + '</span>' +
            '<span class="pcard-title">' + esc(L(g.name)) + '</span><span class="meta">' + te('group.metaShort', { n: g.members.length, joined: s.alarms.filter((a) => a.groupId === g.id && a.participating).length, total: s.alarms.filter((a) => a.groupId === g.id).length }) + '</span></button>';
        }).join('') + '</div></div>';
    }
    h += '<div class="spacer-nav"></div>';
    return screen(h, { nav: 'today', fab: true });
  }
  function alarmRow(a) {
    const on = a.kind === 'group' ? a.participating : a.enabled;
    const off = !store.armed(a);
    const swLabel = a.kind === 'group' ? t('a11y.joinAlarm', { name: aName(a) }) : t('a11y.enableAlarm', { name: aName(a) });
    return '<div class="alarm' + (off ? ' off' : '') + '">' +
      '<button class="alarm-main" data-act="edit" data-id="' + a.id + '" aria-label="' + esc(t('a11y.editAlarm', { name: aName(a), time: timeText(a.hour, a.minute), days: fmtDays(a.days) })) + '">' +
      '<span class="alarm-time">' + timeHTML(a.hour, a.minute) + '</span>' +
      '<span class="alarm-name">' + esc(aName(a)) + '</span>' +
      '<span class="alarm-days">' + esc(fmtDays(a.days)) + '</span>' +
      '<span class="badges">' + kindBadge(a) + statusBadges(a) + '</span></button>' +
      sw(on, a.kind === 'group' ? 'toggle-join' : 'toggle-alarm', a.id, swLabel) + '</div>';
  }

  /* ---------- 알람 편집 ---------- */
  function editor() {
    const d = U().editDraft; if (!d) return today();
    const s = S();
    const g = d.kind === 'group' ? store.group(d.groupId) : null;
    const locked = d.kind === 'group' && g && g.role === 'member' && !d._new;
    const isNew = !!d._new;
    let h = subbar(isNew ? t('edit.newTitle') : t('edit.title'), { close: true, closeAct: 'edit-cancel' });
    if (locked) h += '<div class="pad"><div class="note">' + icon('lock') + '<div class="note-body">' + t('edit.locked') + '</div></div></div>';

    // 시간
    const tp = timeParts(d.hour, d.minute);
    const h12 = s.settings.hourCycle === '12';
    const hh = h12 ? String((d.hour % 12) || 12) : pad(d.hour);
    const dis = locked ? ' disabled' : '';
    h += '<div class="time-pick" role="group" aria-label="' + t('edit.time') + '">' +
      '<div class="tp-col"><button class="icon-btn" data-act="tp" data-k="h" data-v="1" aria-label="' + t('a11y.hourUp') + '"' + dis + '>' + icon('arrowUp') + '</button>' +
      '<input class="tp-input" type="number" inputmode="numeric" step="1" min="' + (h12 ? 1 : 0) + '" max="' + (h12 ? 12 : 23) + '" value="' + hh + '" data-bind="hour" aria-label="' + t('edit.hour') + '"' + dis + '>' +
      '<button class="icon-btn" data-act="tp" data-k="h" data-v="-1" aria-label="' + t('a11y.hourDown') + '"' + dis + '>' + icon('arrowDown') + '</button></div>' +
      '<div class="tp-colon" aria-hidden="true">:</div>' +
      '<div class="tp-col"><button class="icon-btn" data-act="tp" data-k="m" data-v="5" aria-label="' + t('a11y.minUp') + '"' + dis + '>' + icon('arrowUp') + '</button>' +
      '<input class="tp-input" type="number" inputmode="numeric" step="1" min="0" max="59" value="' + pad(d.minute) + '" data-bind="minute" aria-label="' + t('edit.minute') + '"' + dis + '>' +
      '<button class="icon-btn" data-act="tp" data-k="m" data-v="-5" aria-label="' + t('a11y.minDown') + '"' + dis + '>' + icon('arrowDown') + '</button></div>' +
      (tp.ap ? '<div class="tp-ampm" role="radiogroup" aria-label="' + t('edit.ampm') + '">' +
        '<button class="chip" role="radio" aria-checked="' + (d.hour < 12) + '" data-act="ampm" data-v="am"' + dis + '>' + t('time.am') + '</button>' +
        '<button class="chip" role="radio" aria-checked="' + (d.hour >= 12) + '" data-act="ampm" data-v="pm"' + dis + '>' + t('time.pm') + '</button></div>' : '') +
      '</div>';

    // 반복
    h += '<section class="form-section"><h2>' + t('edit.repeat') + '</h2>' +
      '<div class="chips">' + [['every', 'days.every'], ['weekdays', 'days.weekdays'], ['weekend', 'days.weekend'], ['once', 'days.once']].map(([v, k]) =>
        '<button class="chip" aria-pressed="' + (presetOf(d.days) === v) + '" data-act="days-preset" data-v="' + v + '"' + dis + '>' + t(k) + '</button>').join('') + '</div>' +
      '<div class="day-chips" role="group" aria-label="' + t('edit.days') + '">' + [0, 1, 2, 3, 4, 5, 6].map((i) =>
        '<button class="day-chip' + (i === 0 || i === 6 ? ' weekend' : '') + '" aria-pressed="' + (d.days.indexOf(i) >= 0) + '" data-act="day" data-v="' + i + '" aria-label="' + t(DAY_KEYS[i] + 'Long') + '"' + dis + '>' + t(DAY_KEYS[i]) + '</button>').join('') + '</div>' +
      (d.days.length === 0 ? '<p class="help">' + t('edit.onceHelp') + '</p>' : '') + '</section>';

    // 이름
    h += '<section class="form-section"><div class="field"><label for="f-name">' + t('edit.name') + '</label>' +
      '<input id="f-name" class="input" data-bind="name" maxlength="40" value="' + esc(U().lang === 'en' && d.nameEn ? d.nameEn : d.name) + '" placeholder="' + t('edit.namePh') + '"' + dis + '>' +
      '<span class="help">' + t('edit.nameHelp') + '</span></div></section>';

    // 시간대
    h += '<section class="form-section"><h2>' + t('edit.tz') + '</h2><div class="list">' +
      '<button class="row" data-act="sheet" data-v="tz"' + dis + '>' + icon('globe', 'row-icon') + '<span class="row-body"><span class="row-title">' + esc(tzLabel(d.tz)) + '</span><span class="row-desc">' + t('edit.tzHelp') + '</span></span>' + icon('chevR', 'chev') + '</button></div></section>';

    // 종류
    h += '<section class="form-section"><h2>' + t('edit.kind') + '</h2>' +
      seg('kind', d.kind, [{ v: 'personal', label: t('badge.personal') }, { v: 'group', label: t('badge.group') }], { label: t('edit.kind'), act: isNew ? 'draft-kind' : 'noop' }) +
      (!isNew ? '<p class="help">' + t('edit.kindFixed') + '</p>' : '');
    if (d.kind === 'group') {
      if (isNew) {
        const mine = s.groups.filter((x) => x.role !== 'member');
        h += '<div class="chips" role="radiogroup" aria-label="' + t('edit.pickGroup') + '">' + mine.map((x) =>
          '<button class="chip" role="radio" aria-checked="' + (d.groupId === x.id) + '" data-act="draft" data-k="groupId" data-v="' + x.id + '">' + esc(L(x.name)) + '</button>').join('') + '</div>' +
          '<p class="help">' + t('edit.groupAdminOnly') + '</p>';
      }
      h += '<div class="note brand">' + icon('info') + '<div class="note-body">' + t('edit.groupNote') + '</div></div>';
    }
    h += '</section>';

    // 다음 울림 미리보기
    const pv = Object.assign({}, d, { occ: { state: 'idle' } });
    const ns = store.nextOcc(pv, 3) || [];
    const willRing = d.enabled && (d.kind === 'personal' || d.participating);
    h += '<section class="form-section"><h2>' + t('edit.preview') + '</h2><div class="preview-card" aria-live="polite">';
    if (ns.length) {
      h += '<span class="label">' + t('today.next') + '</span><span class="big">' + esc(fmtDate(ns[0])) + ' ' + timeText(ns[0].hour, ns[0].minute) + ' · ' + fmtIn(ns[0].minutes) + '</span>';
      if (ns.length > 1) h += '<ul>' + ns.slice(1).map((n) => '<li>' + esc(fmtDate(n)) + ' ' + timeText(n.hour, n.minute) + '</li>').join('') + '</ul>';
    }
    if (d.tz !== s.settings.tz && ns.length) {
      const inst = new Date(Date.now() + ns[0].minutes * 60000);
      const z = store.zonedNow(s.settings.tz, inst);
      h += '<span class="meta">' + te('edit.localEquiv', { zone: tzShort(s.settings.tz), time: timeText(z.h, z.mi) }) + '</span>';
    }
    h += '<span class="meta">' + icon('phone').replace('<svg', '<svg style="width:16px;height:16px;vertical-align:-3px"') + ' ' + (willRing ? esc(t('edit.appliesTo', { devices: deviceNames() })) : t('edit.notRinging')) + '</span>';
    if (!s.loggedIn) h += '<span class="meta">' + t('edit.localOnly') + '</span>';
    h += '</div></section>';

    // 이 기기 울림 방식
    h += '<section class="form-section"><h2>' + t('edit.howTitle') + '</h2>' +
      seg('sound', d.sound, [{ v: 'both', label: t('edit.soundBoth') }, { v: 'vibrate', label: t('edit.vibrateOnly') }], { label: t('edit.howTitle') }) +
      '<span class="label">' + t('edit.snoozeLen') + '</span>' +
      '<div class="chips" role="radiogroup" aria-label="' + t('edit.snoozeLen') + '">' + [5, 10, 15].map((m) =>
        '<button class="chip" role="radio" aria-checked="' + (d.snoozeMin === m) + '" data-act="draft" data-k="snoozeMin" data-v="' + m + '">' + te('edit.min', { m }) + '</button>').join('') + '</div>' +
      '<p class="help">' + t('edit.snoozeHelp') + '</p></section>';

    if (d.kind === 'group') {
      h += '<section class="form-section"><h2>' + t('edit.joinTitle') + '</h2><div class="list">' +
        '<div class="row"><span class="row-body"><span class="row-title">' + t('edit.join') + '</span><span class="row-desc">' + t('edit.joinDesc') + '</span></span>' +
        sw(d.participating, 'draft-toggle', 'participating', t('edit.join')) + '</div></div></section>';

      h += '<section class="form-section"><h2>' + t('edit.scopeTitle') + '</h2><p class="help" style="margin:0">' + t('edit.scopeHelp') + '</p>' +
        '<span class="label">' + t('edit.dismissScope') + '</span>' +
        seg('dismissScope', d.dismissScope, [{ v: 'self', label: t('scope.self') }, { v: 'group', label: t('scope.group'), disabled: !d.allowRemoteDismiss }], { label: t('edit.dismissScope') }) +
        (!d.allowRemoteDismiss ? '<p class="help">' + t('edit.scopeNeedsDismiss') + '</p>' : '') +
        '<span class="label">' + t('edit.snoozeScope') + '</span>' +
        seg('snoozeScope', d.snoozeScope, [{ v: 'self', label: t('scope.self') }, { v: 'group', label: t('scope.group'), disabled: !d.allowRemoteSnooze }], { label: t('edit.snoozeScope') }) +
        (!d.allowRemoteSnooze ? '<p class="help">' + t('edit.scopeNeedsSnooze') + '</p>' : '') + '</section>';

      h += '<section class="form-section"><h2>' + t('edit.receiveTitle') + '</h2><div class="list">' +
        '<div class="row"><span class="row-body"><span class="row-title">' + t('consent.dismiss') + '</span><span class="row-desc">' + t('consent.dismissDesc') + '</span></span>' +
        sw(d.allowRemoteDismiss, 'consent', 'dismiss', t('consent.dismiss')) + '</div>' +
        '<div class="row"><span class="row-body"><span class="row-title">' + t('consent.snooze') + '</span><span class="row-desc">' + t('consent.snoozeDesc') + '</span></span>' +
        sw(d.allowRemoteSnooze, 'consent', 'snooze', t('consent.snooze')) + '</div></div>' +
        '<div class="note">' + icon('info') + '<div class="note-body">' + t('consent.revokeNote') + '</div></div></section>';
    }

    if (!isNew && (d.kind === 'personal' || (g && g.role !== 'member'))) {
      h += '<section class="form-section"><button class="btn btn-danger btn-block" data-act="sheet" data-v="delete-alarm">' + icon('trash') + t('edit.delete') + '</button></section>';
    }
    h += '<div style="height:96px"></div>';
    const bar = '<div class="save-bar"><button class="btn btn-outline" data-act="edit-cancel">' + t('common.cancel') + '</button><button class="btn btn-primary" data-act="edit-save">' + icon('check') + t('common.save') + '</button></div>';
    return screen(h, { noNav: true, after: bar });
  }
  function presetOf(days) {
    const d = days.slice().sort().join();
    if (d === '0,1,2,3,4,5,6') return 'every';
    if (d === '1,2,3,4,5') return 'weekdays';
    if (d === '0,6') return 'weekend';
    if (d === '') return 'once';
    return '';
  }

  /* ---------- 울림 화면 ---------- */
  function ring() {
    const r = U().route.params || {};
    const a = r.test ? { id: 'test', name: t('ring.testName'), hour: r.hour, minute: r.minute, kind: 'personal', snoozeMin: 5, dismissScope: 'self', snoozeScope: 'self', occ: { snoozeCount: 0 }, tz: S().settings.tz }
      : store.alarm(r.id);
    if (!a) return today();
    const locked = U().ringLocked;
    const g = a.kind === 'group' ? store.group(a.groupId) : null;
    const used = a.occ.snoozeCount || 0;
    const left = 3 - used;
    const n = store.zonedNow(a.tz);
    const dateTxt = fmtDate({ y: n.y, m: n.m, d: n.d });
    const scopeTxt = (sc) => sc === 'group' ? t('scope.groupLong') : t('scope.self');
    let h = '<div class="ring on-photo" role="alertdialog" aria-modal="true" aria-labelledby="ring-title" aria-describedby="ring-desc">' +
      '<div class="ring-bg"><img src="' + P('sunrise-lake') + '" alt=""></div>' +
      '<div class="ring-top">' +
      '<div class="ring-pills">' + (locked ? '<span class="ring-pill">' + icon('lock') + t('ring.locked') + '</span>'
        : (g ? '<span class="ring-pill">' + icon('users') + esc(t('ring.groupPill', { group: L(g.name) })) + '</span>' : '<span class="ring-pill">' + icon(r.test ? 'sparkle' : 'user') + (r.test ? t('ring.testPill') : t('badge.personal')) + '</span>')) + '</div>' +
      '<div class="ring-time" id="ring-title">' + timeText(a.hour, a.minute) + '</div>' +
      '<div class="ring-meta">' + esc(dateTxt) + '</div>' +
      '<div class="ring-name" id="ring-desc">' + (locked ? t('ring.genericName') : esc(r.test ? t('ring.testName') : aName(a))) + '</div>' +
      (locked ? '<div class="ring-meta">' + t('ring.unlockForDetails') + '</div>' : '') +
      '<div class="ring-pills" style="margin-top:6px"><span class="ring-pill"><span class="snooze-dots" aria-hidden="true">' + [0, 1, 2].map((i) => '<i class="' + (i < used ? 'used' : '') + '"></i>').join('') + '</span>' + te('ring.snoozeLeft', { n: left }) + '</span>' +
      '<span class="ring-pill">' + icon('pending') + '<span data-tick="autoend">' + te('ring.autoEnd', { m: 10 }) + '</span></span></div>' +
      '</div>';

    h += '<div class="ring-actions">';
    if (!S().online && (a.dismissScope === 'group' || a.snoozeScope === 'group')) {
      h += '<div class="ring-status">' + icon('wifiOff') + '<span>' + t('ring.offline') + '</span></div>';
    } else if (a.remoteUnconfirmed) {
      h += '<div class="ring-status">' + icon('alert') + '<span>' + t('ring.unconfirmed') + '</span></div>';
    }
    h += '<button class="ring-btn ring-snooze" data-act="ring-snooze"' + (left <= 0 ? ' disabled aria-disabled="true" style="opacity:.5"' : '') + '>' +
      '<span class="t">' + icon('snooze') + (left > 0 ? te('ring.snooze', { m: a.snoozeMin }) : t('ring.snoozeUsedUp')) + '</span>' +
      '<span class="s">' + t('ring.scope') + ' · ' + scopeTxt(a.snoozeScope) + '</span></button>' +
      '<div class="ring-gap" aria-hidden="true"></div>' +
      '<button class="ring-btn ring-dismiss" data-act="ring-dismiss">' +
      '<span class="t">' + icon('stop') + t('ring.dismiss') + '</span>' +
      '<span class="s">' + t('ring.scope') + ' · ' + scopeTxt(a.dismissScope) + '</span></button>' +
      '<button class="ring-escape" data-act="ring-dismiss-device">' + t('ring.thisDeviceOnly') + '</button>' +
      (U().ringMulti ? '<button class="ring-escape" data-act="ring-dismiss-all">' + t('ring.dismissAllMine') + '</button>' : '') +
      '</div></div>';
    return h;
  }

  /* ---------- 함께 ---------- */
  function together() {
    const s = S();
    let h = '<div class="topbar"><h1 class="h-display">' + t('together.title') + '</h1>' + topActions() + '</div>';
    if (!s.loggedIn) {
      h += '<div class="pad" style="margin-top:8px"><div class="hero on-photo"><img src="' + P('hiker-sunrise') + '" alt="' + t('alt.hiker') + '"><div class="hero-body" style="min-height:300px">' +
        '<div class="h-title">' + t('together.outTitle') + '</div><div class="hero-sub">' + t('together.outBody') + '</div>' +
        '<div class="btn-row" style="margin-top:8px"><button class="btn btn-light" data-act="start-account">' + t('together.login') + '</button></div></div></div>' +
        '<div class="stack" style="margin-top:14px"><button class="btn btn-outline btn-block" data-act="open-invite">' + icon('link') + t('welcome.invite') + '</button></div>' +
        '<ul class="bullets" style="margin-top:20px">' +
        '<li>' + icon('check') + t('together.p1') + '</li><li>' + icon('check') + t('together.p2') + '</li><li>' + icon('check') + t('together.p3') + '</li></ul></div>';
      return screen(h, { nav: 'together' });
    }
    s.invites.forEach((iv) => {
      h += '<div class="pad" style="margin-top:8px"><button class="card sun tile" data-act="open-invite" data-id="' + iv.id + '" style="border-radius:var(--r-m)">' +
        '<span class="tile-icon warn">' + icon('mail') + '</span><span class="tile-body"><span class="tile-title">' + esc(t('together.inviteCard', { who: L(iv.inviter), group: L(iv.group.name) })) + '</span><span class="tile-desc">' + t('together.inviteCardSub') + '</span></span>' + icon('chevR', 'chev') + '</button></div>';
    });
    h += '<div class="section" style="margin-top:20px"><div class="section-head"><div><div class="kicker">' + icon('users') + t('together.kicker') + '</div><h2>' + t('together.myGroups') + '</h2></div>' +
      '<button class="btn btn-tonal btn-sm" data-act="sheet" data-v="new-group">' + icon('plus') + t('together.create') + '</button></div>';
    h += '<div class="pad stack" style="gap:16px">' + s.groups.map((g) => {
      const al = s.alarms.filter((a) => a.groupId === g.id);
      const joined = al.filter((a) => a.participating).length;
      let nx = null; al.filter(store.armed).forEach((a) => { const n = store.nextOcc(a); if (n && (!nx || n.minutes < nx.n.minutes)) nx = { a, n }; });
      return '<button class="gcard" data-act="group" data-id="' + g.id + '"><span class="gcard-photo" style="display:block"><img src="' + g.photo + '" alt="">' +
        '<span class="badges"><span class="badge photo">' + t('role.' + g.role) + '</span>' + (g.shareResponse ? '<span class="badge photo">' + icon('eye') + t('badge.sharing') + '</span>' : '') + '</span></span>' +
        '<span class="gcard-body"><span class="gcard-title">' + esc(L(g.name)) + '</span>' +
        '<span class="meta">' + te('group.meta', { n: g.members.length, joined, total: al.length }) + '</span>' +
        (nx ? '<span class="row-desc">' + icon('alarm').replace('<svg', '<svg style="width:16px;height:16px;vertical-align:-3px"') + ' ' + esc(t('group.nextLine', { when: dayWord(nx.n, nx.a.tz), time: timeText(nx.n.hour, nx.n.minute), name: aName(nx.a) })) + '</span>' : '<span class="row-desc">' + t('group.noneJoined') + '</span>') +
        '</span></button>';
    }).join('') + '</div></div>';
    return screen(h, { nav: 'together' });
  }

  function respLine(g, m, occ) {
    const r = occ && occ.responses[m.id];
    if (!m.share && m.id !== 'me') return null;
    if (m.id === 'me' && !g.shareResponse) return null;
    let st;
    if (!r || r.kind === 'none') st = t('resp.none');
    else if (r.kind === 'dismiss') st = te('resp.dismiss', { at: r.at });
    else if (r.kind === 'snooze') st = te('resp.snooze', { n: r.n, at: r.at });
    else if (r.kind === 'applied') st = te('resp.applied', { who: L(r.by), at: r.at });
    else if (r.kind === 'ringing') st = te('resp.ringing', { at: r.at });
    return '<div class="resp"><span class="avatar sm' + (m.id === 'me' ? '' : ' ghost') + '">' + esc(L(m.ini)) + '</span><span class="resp-body"><span class="resp-name">' + esc(L(m.name)) + '</span><br><span class="resp-state">' + st + '</span></span></div>';
  }

  function groupDetail() {
    const s = S();
    const g = store.group(U().route.params.id); if (!g) return together();
    const al = s.alarms.filter((a) => a.groupId === g.id);
    const occ = (s.groupOcc || {})[g.id];
    const oa = occ && store.alarm(occ.alarmId);
    const canEdit = g.role !== 'member';
    let h = '<div class="ghero on-photo"><img src="' + g.photo + '" alt="">' +
      '<div class="ghero-nav"><button class="icon-btn" data-act="back" aria-label="' + t('a11y.back') + '">' + icon('chevL', 'flip-rtl') + '</button>' +
      '<button class="icon-btn" data-act="sheet" data-v="invite-link" aria-label="' + t('group.inviteLink') + '">' + icon('link') + '</button></div>' +
      '<div class="badges" style="margin-bottom:8px"><span class="badge photo">' + t('role.' + g.role) + '</span><span class="badge photo">' + te('group.members', { n: g.members.length }) + '</span></div>' +
      '<h1>' + esc(L(g.name)) + '</h1></div>';

    // 현재 회차 응답
    if (oa) {
      const po = store.prevOcc(oa);
      const shown = g.members.map((m) => respLine(g, m, occ)).filter(Boolean);
      const hidden = g.members.length - shown.length;
      h += '<div class="section" style="margin-top:22px"><div class="section-head"><div><div class="kicker">' + icon('pending') + t('group.currentKicker') + '</div><h2>' + esc(aName(oa)) + '</h2></div></div>' +
        '<div class="pad"><div class="card pad-card" style="padding-top:8px;padding-bottom:8px">' +
        '<p class="meta" style="margin:8px 0 4px">' + esc(t('group.occLine', { when: po ? dayWord(po, oa.tz) : '', time: timeText(oa.hour, oa.minute), upd: fmtClock(occ.updated) })) + '</p>' +
        shown.join('') +
        (hidden > 0 ? '<div class="resp"><span class="avatar sm ghost">' + icon('eyeOff').replace('<svg', '<svg style="width:16px;height:16px"') + '</span><span class="resp-body"><span class="resp-name">' + te('resp.privateN', { n: hidden }) + '</span><br><span class="resp-state">' + t('resp.privateDesc') + '</span></span></div>' : '') +
        '</div><p class="help" style="margin-top:8px">' + t('group.respNote') + '</p></div></div>';
    }

    // 그룹 알람
    h += '<div class="section"><div class="section-head"><div><div class="kicker">' + icon('alarm') + t('group.alarmsKicker') + '</div><h2>' + t('group.alarms') + '</h2></div>' +
      (canEdit ? '<button class="btn btn-tonal btn-sm" data-act="new-group-alarm" data-id="' + g.id + '">' + icon('plus') + t('common.add') + '</button>' : '') + '</div>' +
      '<div class="alarm-list">' + al.map(alarmRow).join('') + '</div>' +
      '<p class="help pad" style="margin-top:10px">' + t('group.joinHelp') + '</p></div>';

    // 내 설정
    h += '<div class="section"><div class="section-head"><div><h2>' + t('group.mySettings') + '</h2></div></div><div class="pad"><div class="list">' +
      '<div class="row">' + icon('eye', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('share.toggle') + '</span><span class="row-desc">' + t('share.desc') + '</span></span>' +
      sw(g.shareResponse, 'share', g.id, t('share.toggle')) + '</div>' +
      '<button class="row" data-act="sheet" data-v="leave-group">' + icon('logout', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('group.leave') + '</span><span class="row-desc">' + t('group.leaveDesc') + '</span></span>' + icon('chevR', 'chev') + '</button>' +
      '</div></div></div>';

    // 멤버
    h += '<div class="section"><div class="section-head"><div><h2>' + t('group.memberList') + '</h2></div></div><div class="pad"><div class="list">' +
      g.members.map((m) => '<div class="row"><span class="avatar sm' + (m.id === 'me' ? '' : ' ghost') + '">' + esc(L(m.ini)) + '</span><span class="row-body"><span class="row-title">' + esc(L(m.name)) + '</span><span class="row-desc">' + t('role.' + m.role) + (m.share ? ' · ' + t('badge.sharing') : ' · ' + t('badge.private')) + '</span></span></div>').join('') +
      '</div><p class="help" style="margin-top:10px">' + t('group.noRanking') + '</p></div></div>';
    return screen(h, { nav: 'together', edge: true });
  }

  /* ---------- 초대 ---------- */
  function invite() {
    const s = S();
    const iv = (s.invites && s.invites[0]) || store.seedDemo().invites[0];
    let h = '<div class="ghero on-photo" style="height:320px"><img src="' + iv.group.photo + '" alt="' + t('alt.tent') + '">' +
      '<div class="ghero-nav"><button class="icon-btn" data-act="back" aria-label="' + t('a11y.back') + '">' + icon('chevL', 'flip-rtl') + '</button></div>' +
      '<div class="badges" style="margin-bottom:8px"><span class="badge photo">' + icon('mail') + t('invite.kicker') + '</span></div>' +
      '<h1>' + esc(L(iv.group.name)) + '</h1>' +
      '<div class="hero-sub" style="margin-top:6px">' + esc(t('invite.sub', { who: L(iv.inviter), n: iv.group.memberCount })) + '</div></div>';
    h += '<div class="pad" style="margin-top:20px;display:grid;gap:16px">' +
      '<div class="card pad-card"><div class="h-sub" style="margin-bottom:10px">' + t('invite.sharedTitle') + '</div><ul class="bullets">' +
      '<li>' + icon('user') + '<span>' + t('invite.s1') + '</span></li>' +
      '<li>' + icon('calendar') + '<span>' + t('invite.s2') + '</span></li>' +
      '<li>' + icon('eyeOff') + '<span>' + t('invite.s3') + '</span></li>' +
      '<li>' + icon('bellOff') + '<span>' + t('invite.s4') + '</span></li></ul></div>' +
      '<div class="field"><label for="f-dname">' + t('invite.displayName') + '</label><input id="f-dname" class="input" value="' + esc(s.user ? L([s.user.name, s.user.nameEn]) : '') + '" placeholder="' + t('invite.displayNamePh') + '"><span class="help">' + t('invite.displayNameHelp') + '</span></div>' +
      '<div><div class="h-sub" style="margin-bottom:8px">' + t('invite.alarmsTitle') + '</div><div class="list">' +
      iv.alarms.map((a) => '<div class="row">' + icon('alarm', 'row-icon') + '<span class="row-body"><span class="row-title">' + timeText(a.hour, a.minute) + ' · ' + esc(L(a.name)) + '</span><span class="row-desc">' + esc(fmtDays(a.days)) + '</span></span></div>').join('') +
      '</div></div>' +
      '<p class="meta">' + te('invite.expires', { d: iv.expires }) + '</p>' +
      '<div class="stack"><button class="btn btn-primary btn-block" data-act="join-group">' + t('invite.join') + '</button><button class="btn btn-outline btn-block" data-act="decline-invite">' + t('invite.later') + '</button></div>' +
      '</div>';
    return screen(h, { noNav: true, edge: true });
  }
  function joinSelect() {
    const s = S();
    const g = store.group(U().route.params.id); if (!g) return together();
    const al = s.alarms.filter((a) => a.groupId === g.id);
    const n = al.filter((a) => a.participating).length;
    let h = subbar(t('join.title'));
    h += '<div class="pad" style="display:grid;gap:16px"><div class="note brand">' + icon('bellOff') + '<div class="note-body">' + te('join.note', { group: L(g.name) }) + '</div></div>' +
      '<div class="alarm-list" style="padding:0">' + al.map(alarmRow).join('') + '</div>' +
      '<p class="help">' + t('join.help') + '</p></div><div style="height:96px"></div>';
    const bar = '<div class="save-bar"><button class="btn btn-primary" data-act="join-done" data-id="' + g.id + '">' + (n ? te('join.doneN', { n }) : t('join.doneNone')) + '</button></div>';
    return screen(h, { noNav: true, after: bar });
  }

  /* ---------- 기기·준비 상태 ---------- */
  const READY = {
    exact: { icon: 'alarm' }, notif: { icon: 'bell' }, fullscreen: { icon: 'fullscreen' }, volume: { icon: 'volume' }, battery: { icon: 'battery' }, dnd: { icon: 'moon' }
  };
  function devices() {
    const s = S();
    const issues = store.readyIssues();
    let h = subbar(t('dev.title'));
    h += '<div class="pad" style="display:grid;gap:16px">' +
      '<div class="card"><div class="ready-sum"><span class="ready-ring ' + (issues.length ? 'warn' : 'ok') + '">' + icon(issues.length ? 'alert' : 'shield') + '</span>' +
      '<div><div class="h-sub">' + (issues.length ? te('ready.sumIssues', { n: issues.length }) : t('ready.sumOk')) + '</div><div class="meta">' + t('ready.sumDesc') + '</div></div></div></div>';

    h += '<div class="card">' + Object.keys(READY).map((k) => {
      const st = s.readiness[k];
      const cls = st === 'ok' ? '' : (k === 'notif' || k === 'exact' ? 'bad' : 'warn');
      return '<div class="check-item"><span class="tile-icon ' + cls + '">' + icon(st === 'ok' ? 'check' : READY[k].icon) + '</span>' +
        '<div><div class="ci-head"><span class="tile-title">' + t('ready.' + k + '.title') + '</span><span class="badge ' + (st === 'ok' ? 'brand' : cls === 'bad' ? 'danger' : 'sun') + '">' + t('rstate.' + st) + '</span></div>' +
        '<div class="tile-desc">' + t('ready.' + k + '.' + st) + '</div></div>' +
        (st !== 'ok' ? '<div class="ci-actions"><button class="btn btn-tonal btn-sm" data-act="fix" data-v="' + k + '">' + t('fix.' + k) + '</button>' +
          '<button class="btn btn-text btn-sm" data-act="sheet" data-v="why" data-id="' + k + '">' + t('common.why') + '</button></div>' : '') +
        '</div>';
    }).join('') + '</div>';

    // 시험 울림
    const cd = U().testCountdown;
    h += '<div class="hero on-photo"><img src="' + P('alarm-clock') + '" alt=""><div class="hero-body" style="min-height:210px">' +
      '<div class="h-title">' + t('test.title') + '</div><div class="hero-sub">' + t('test.body') + '</div>' +
      (cd != null ? '<div class="countdown" aria-live="polite"><span data-tick="test">' + cd + '</span>' + t('test.sec') + '</div><div><button class="btn btn-light btn-sm" data-act="test-cancel">' + t('common.cancel') + '</button></div>'
        : '<div><button class="btn btn-light" data-act="test-start">' + icon('alarm') + t('test.start') + '</button></div><div class="hero-sub" style="font-size:var(--fs-label);opacity:.85">' + t('test.protoNote') + '</div>') +
      '</div></div>';

    // 기기
    h += '<div><div class="section-head" style="padding:0;margin-top:8px"><div><div class="kicker">' + icon('phone') + t('dev.kicker') + '</div><h2>' + t('dev.listTitle') + '</h2></div></div>';
    if (!s.loggedIn) {
      h += '<div class="note">' + icon('info') + '<div class="note-body">' + t('dev.loggedOut') + '</div></div>';
    } else {
      const active = s.devices.filter((d) => !d.web && d.receive).length;
      h += '<p class="meta" style="margin:0 0 8px">' + te('dev.limit', { n: active }) + '</p><div class="card">' + s.devices.map((d) =>
        '<div class="device-row">' + icon(d.kind === 'web' ? 'monitor' : d.kind, 'row-icon') +
        '<div class="row-body"><span class="row-title">' + esc(d.name) + (d.current ? ' · ' + t('dev.thisPhone') : '') + '</span>' +
        '<span class="row-desc">' + (d.web ? t('dev.webOnly') : esc(d.os) + ' · ' + (d.applied ? te('dev.revApplied', { rev: d.rev }) : te('dev.revPending', { rev: d.rev })) + ' · ' + seen(d.seen)) + '</span></div>' +
        (d.web ? '<span class="badge">' + t('dev.noRing') + '</span>' : sw(d.receive, 'device-receive', d.id, t('dev.receive') + ' · ' + d.name)) + '</div>').join('') + '</div>' +
        '<p class="help" style="margin-top:8px">' + t('dev.receiveHelp') + '</p>';
    }
    h += '</div></div>';
    return screen(h, { noNav: true });
  }
  function seen(min) { return min < 1 ? t('dev.seenNow') : min < 60 ? te('dev.seenMin', { m: min }) : min < 1440 ? te('dev.seenHour', { h: Math.round(min / 60) }) : te('dev.seenDay', { d: Math.round(min / 1440) }); }

  /* ---------- 기록 ---------- */
  function history() {
    const s = S();
    const f = U().histFilter || 'all';
    const items = s.history.filter((x) => f === 'all' || (f === 'dismiss' && x.kind === 'dismiss') || (f === 'snooze' && x.kind === 'snooze') || (f === 'other' && ['timeout', 'unknown', 'applied', 'test', 'limited'].indexOf(x.kind) >= 0))
      .sort((a, b) => b.at - a.at);
    let h = '<div class="topbar"><h1 class="h-display">' + t('hist.title') + '</h1>' + topActions() + '</div>';
    h += '<div class="chips scroll-x" role="radiogroup" aria-label="' + t('hist.filter') + '" style="margin-top:8px">' +
      [['all', 'filter.all'], ['dismiss', 'hist.fDismiss'], ['snooze', 'hist.fSnooze'], ['other', 'hist.fOther']].map(([v, k]) => '<button class="chip" role="radio" aria-checked="' + (f === v) + '" data-act="hist-filter" data-v="' + v + '">' + t(k) + '</button>').join('') + '</div>';
    if (!items.length) {
      h += '<div class="pad" style="margin-top:24px"><div class="card pad-card"><div class="h-sub">' + t('hist.empty') + '</div><p class="meta" style="margin:4px 0 0">' + t('hist.emptyBody') + '</p></div></div>';
    }
    const byDay = {};
    items.forEach((x) => { const d = new Date(x.at); const k = d.getFullYear() + '-' + d.getMonth() + '-' + d.getDate(); (byDay[k] = byDay[k] || []).push(x); });
    Object.keys(byDay).forEach((k) => {
      const d = new Date(byDay[k][0].at);
      const o = { y: d.getFullYear(), m: d.getMonth() + 1, d: d.getDate() };
      const today0 = new Date(); today0.setHours(0, 0, 0, 0);
      const diff = Math.round((new Date(o.y, o.m - 1, o.d) - today0) / 86400000);
      const title = diff === 0 ? t('rel.today') : diff === -1 ? t('rel.yesterday') : fmtDate(o);
      h += '<div class="hist-day"><h2>' + esc(title) + '</h2><div class="card">' + byDay[k].map(histItem).join('') + '</div></div>';
    });
    h += '<div class="pad" style="margin-top:18px"><div class="note">' + icon('info') + '<div class="note-body">' + t('hist.note') + '</div></div></div>';
    return screen(h, { nav: 'history' });
  }
  function histItem(x) {
    const a = x.alarmId && store.alarm(x.alarmId);
    const nm = a ? aName(a) : t('ring.testName');
    const map = {
      dismiss: ['stop', 'brand', t('hist.dismiss'), te('hist.scopeLine', { scope: x.scope === 'group' ? t('scope.groupLong') : x.scope === 'device' ? t('scope.device') : t('scope.self') })],
      snooze: ['snooze', 'sun', te('hist.snooze', { m: x.mins || 5 }), te('hist.snoozeLine', { n: x.snoozeN || 1 })],
      timeout: ['pending', '', t('hist.timeout'), t('hist.timeoutLine')],
      unknown: ['question', 'danger', t('hist.unknown'), te('hist.unknownLine', { device: x.device || '' })],
      applied: ['users', '', t('hist.applied'), esc(t('hist.appliedLine', { who: L(x.by), action: x.action === 'snooze' ? t('hist.actSnooze') : t('hist.actDismiss') }))],
      test: ['sparkle', x.ok ? 'brand' : 'danger', x.ok ? t('hist.testOk') : t('hist.testNo'), x.ok ? t('hist.testOkLine') : t('hist.testNoLine')],
      limited: ['alert', 'danger', t('hist.limited'), t('hist.limitedLine')]
    }[x.kind];
    return '<div class="hist"><span class="hist-icon ' + map[1] + '">' + icon(map[0]) + '</span><div class="hist-body">' +
      '<span class="hist-title">' + map[2] + '</span>' +
      '<span class="hist-desc">' + fmtClock(x.at) + ' · ' + esc(nm) + '</span>' +
      '<span class="hist-desc">' + map[3] + '</span>' +
      '<span class="badges"><span class="badge">' + (x.source === 'local' ? t('hist.srcLocal') : t('hist.srcAccount')) + '</span></span></div></div>';
  }

  /* ---------- 계정·설정 ---------- */
  function settings() {
    const s = S();
    let h = subbar(t('set.title'));
    h += '<div class="pad" style="display:grid;gap:22px">';
    if (s.loggedIn) {
      h += '<div class="card pad-card" style="display:flex;gap:14px;align-items:center"><span class="avatar lg">' + esc(L([s.user.initial, s.user.initialEn])) + '</span>' +
        '<div style="flex:1;min-width:0"><div class="h-sub">' + esc(L([s.user.name, s.user.nameEn])) + '</div><div class="meta">' + esc(s.user.email) + ' · ' + t('set.google') + '</div><div class="meta">' + t('set.age16') + '</div></div></div>';
    } else {
      h += '<div class="card pad-card" style="display:grid;gap:10px"><div style="display:flex;gap:14px;align-items:center"><span class="avatar lg ghost">' + icon('user').replace('<svg', '<svg style="width:28px;height:28px"') + '</span>' +
        '<div><div class="h-sub">' + t('set.localTitle') + '</div><div class="meta">' + t('set.localBody') + '</div></div></div>' +
        '<button class="btn btn-primary btn-block" data-act="start-account">' + t('set.login') + '</button></div>';
    }
    // 일반
    h += '<section style="display:grid;gap:10px"><h2 class="h-sub">' + t('set.general') + '</h2>' +
      '<span class="label">' + t('set.language') + '</span>' + seg('lang', U().lang, [{ v: 'ko', label: '한국어' }, { v: 'en', label: 'English' }], { act: 'set-lang', label: t('set.language') }) +
      '<span class="label">' + t('set.hourCycle') + '</span>' + seg('hourCycle', s.settings.hourCycle, [{ v: '12', label: t('set.h12') }, { v: '24', label: t('set.h24') }], { act: 'set-hc', label: t('set.hourCycle') }) +
      '<div class="list">' +
      '<button class="row" data-act="sheet" data-v="tz-default">' + icon('globe', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('set.tz') + '</span><span class="row-desc">' + esc(tzLabel(s.settings.tz)) + '</span></span>' + icon('chevR', 'chev') + '</button>' +
      '<div class="row">' + icon('calendar', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('set.region') + '</span><span class="row-desc">' + t('set.regionVal') + '</span></span></div>' +
      '</div><p class="help">' + t('set.langNote') + '</p></section>';

    // 개인정보와 공유
    if (s.loggedIn) {
      const remoteOn = s.alarms.filter((a) => a.allowRemoteDismiss || a.allowRemoteSnooze);
      h += '<section style="display:grid;gap:10px"><h2 class="h-sub">' + t('set.privacy') + '</h2><div class="list">' +
        s.groups.map((g) => '<div class="row">' + icon('eye', 'row-icon') + '<span class="row-body"><span class="row-title">' + esc(t('set.shareIn', { group: L(g.name) })) + '</span><span class="row-desc">' + t('share.descShort') + '</span></span>' + sw(g.shareResponse, 'share', g.id, t('set.shareIn', { group: L(g.name) })) + '</div>').join('') +
        '</div><div class="list">' +
        (remoteOn.length ? remoteOn.map((a) => '<button class="row" data-act="edit" data-id="' + a.id + '">' + icon('hand', 'row-icon') + '<span class="row-body"><span class="row-title">' + esc(aName(a)) + '</span><span class="row-desc">' +
          [a.allowRemoteDismiss ? t('consent.dismissShort') : '', a.allowRemoteSnooze ? t('consent.snoozeShort') : ''].filter(Boolean).join(' · ') + '</span></span>' + icon('chevR', 'chev') + '</button>').join('')
          : '<div class="row">' + icon('hand', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('set.remoteNone') + '</span><span class="row-desc">' + t('set.remoteNoneDesc') + '</span></span></div>') +
        '</div><div class="note">' + icon('info') + '<div class="note-body">' + t('consent.revokeNote') + '</div></div></section>';
    }

    // 기기
    h += '<section style="display:grid;gap:10px"><h2 class="h-sub">' + t('set.devices') + '</h2><div class="list">' +
      '<button class="row" data-act="go" data-v="devices">' + icon('shield', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('dev.title') + '</span><span class="row-desc">' + (store.readyIssues().length ? te('ready.issues', { n: store.readyIssues().length }) : t('ready.allOk')) + '</span></span>' + icon('chevR', 'chev') + '</button></div></section>';

    // 데이터
    h += '<section style="display:grid;gap:10px"><h2 class="h-sub">' + t('set.data') + '</h2><div class="list">' +
      '<button class="row" data-act="go" data-v="data">' + icon('data', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('data.view') + '</span><span class="row-desc">' + t('data.viewDesc') + '</span></span>' + icon('chevR', 'chev') + '</button>' +
      '<button class="row" data-act="export">' + icon('download', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('data.export') + '</span><span class="row-desc">' + t('data.exportDesc') + '</span></span></button>' +
      (s.loggedIn ? '<button class="row" data-act="sheet" data-v="delete-account">' + icon('trash', 'row-icon') + '<span class="row-body"><span class="row-title" style="color:var(--c-danger)">' + t('data.deleteAccount') + '</span><span class="row-desc">' + t('data.deleteAccountDesc') + '</span></span>' + icon('chevR', 'chev') + '</button>'
        : '<button class="row" data-act="sheet" data-v="delete-local">' + icon('trash', 'row-icon') + '<span class="row-body"><span class="row-title" style="color:var(--c-danger)">' + t('data.deleteLocal') + '</span><span class="row-desc">' + t('data.deleteLocalDesc') + '</span></span>' + icon('chevR', 'chev') + '</button>') +
      '</div></section>';

    // 지원
    h += '<section style="display:grid;gap:10px"><h2 class="h-sub">' + t('set.support') + '</h2><div class="list">' +
      '<div class="row">' + icon('user', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('set.operator') + '</span><span class="row-desc">' + t('set.operatorVal') + '</span></span></div>' +
      '<div class="row">' + icon('mail', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('set.contact') + '</span><span class="row-desc">' + t('set.contactVal') + '</span></span></div>' +
      '<div class="row">' + icon('external', 'row-icon') + '<span class="row-body"><span class="row-title">' + t('set.policy') + '</span><span class="row-desc">' + t('set.policyVal') + '</span></span></div>' +
      '</div></section>';
    if (s.loggedIn) h += '<button class="btn btn-outline btn-block" data-act="sheet" data-v="logout">' + icon('logout') + t('set.logout') + '</button>';
    h += '<p class="meta" style="text-align:center">Let’s alarm 0.1 (design) · ' + t('set.versionNote') + '</p></div>';
    return screen(h, { noNav: true });
  }

  function dataScreen() {
    const s = S();
    const del = U().deleteStatus;
    let h = subbar(t('data.view'));
    h += '<div class="pad" style="display:grid;gap:16px">';
    if (del) {
      h += '<div class="card pad-card" style="display:grid;gap:10px"><div class="h-sub">' + t('del.statusTitle') + '</div>' +
        [['del.s1', true], ['del.s2', true], ['del.s3', false], ['del.s4', false]].map(([k, done]) => '<div style="display:flex;gap:10px;align-items:flex-start"><span class="tile-icon ' + (done ? '' : 'warn') + '" style="width:32px;height:32px">' + icon(done ? 'check' : 'pending') + '</span><span>' + t(k) + '</span></div>').join('') + '</div>';
    }
    h += '<div class="card pad-card" style="display:grid;gap:8px"><div class="h-sub">' + icon('phone').replace('<svg', '<svg style="width:18px;height:18px;vertical-align:-3px"') + ' ' + t('data.localTitle') + '</div>' +
      '<div class="meta">' + te('data.localBody', { a: s.alarms.filter((a) => a.owner === 'local').length, h: s.history.filter((x) => x.source === 'local').length }) + '</div></div>';
    if (s.loggedIn) {
      h += '<div class="card pad-card" style="display:grid;gap:8px"><div class="h-sub">' + icon('cloud').replace('<svg', '<svg style="width:18px;height:18px;vertical-align:-3px"') + ' ' + t('data.serverTitle') + '</div>' +
        '<div class="meta">' + te('data.serverBody', { a: s.alarms.filter((a) => a.owner !== 'local').length, g: s.groups.length, d: s.devices.length }) + '</div>' +
        '<ul class="bullets"><li>' + icon('check') + '<span>' + t('data.inc1') + '</span></li><li>' + icon('check') + '<span>' + t('data.inc2') + '</span></li><li class="risk">' + icon('close') + '<span>' + t('data.exc1') + '</span></li></ul></div>';
    }
    h += '<button class="btn btn-primary btn-block" data-act="export">' + icon('download') + t('data.export') + '</button>' +
      '<p class="help">' + t('data.retention') + '</p></div>';
    return screen(h, { noNav: true });
  }

  /* ---------- 로그인 후 이전 ---------- */
  function migrate() {
    const s = S();
    const locals = s.alarms.filter((a) => a.owner === 'local');
    const sel = U().migrateSel || {};
    let h = subbar(t('mig.title'), { close: true, closeAct: 'migrate-skip' });
    h += '<div class="pad" style="display:grid;gap:14px"><p class="lede" style="margin:0">' + te('mig.body', { n: locals.length }) + '</p>' +
      '<div class="list">' + locals.map((a) => '<label class="row" style="cursor:pointer"><input type="checkbox" data-bind="mig" data-id="' + a.id + '"' + (sel[a.id] !== false ? ' checked' : '') + ' style="width:22px;height:22px;accent-color:var(--c-brand)">' +
        '<span class="row-body"><span class="row-title">' + timeText(a.hour, a.minute) + ' · ' + esc(aName(a)) + '</span><span class="row-desc">' + esc(fmtDays(a.days)) + '</span></span></label>').join('') + '</div>' +
      '<div class="note">' + icon('info') + '<div class="note-body">' + t('mig.note') + '</div></div></div><div style="height:96px"></div>';
    const n = locals.filter((a) => sel[a.id] !== false).length;
    const bar = '<div class="save-bar"><button class="btn btn-outline" data-act="migrate-skip">' + t('mig.skip') + '</button><button class="btn btn-primary" data-act="migrate-do">' + te('mig.do', { n }) + '</button></div>';
    return screen(h, { noNav: true, after: bar });
  }

  /* ---------- 시트 ---------- */
  function sheet() {
    const sh = U().sheet; if (!sh) return '';
    const s = S();
    let body = '';
    const close = '<button class="btn btn-outline btn-block" data-act="sheet-close">' + t('common.cancel') + '</button>';
    switch (sh.type) {
      case 'age':
        body = '<h2 id="sheet-title">' + t('age.title') + '</h2><p>' + t('age.body') + '</p>' +
          '<ul class="bullets"><li>' + icon('check') + '<span>' + t('age.b1') + '</span></li><li>' + icon('check') + '<span>' + t('age.b2') + '</span></li><li>' + icon('check') + '<span>' + t('age.b3') + '</span></li></ul>' +
          '<div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="age-yes">' + t('age.yes') + '</button><button class="btn btn-outline btn-block" data-act="age-no">' + t('age.no') + '</button></div>';
        break;
      case 'age-no':
        body = '<h2 id="sheet-title">' + t('ageNo.title') + '</h2><p>' + t('ageNo.body') + '</p><div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="sheet-close">' + t('common.ok') + '</button></div>';
        break;
      case 'google':
        body = '<h2 id="sheet-title">' + t('google.title') + '</h2><p>' + t('google.body') + '</p>' +
          '<div class="list" style="margin:8px 0"><button class="row" data-act="google-pick">' + '<span class="avatar">J</span><span class="row-body"><span class="row-title">Jiyun Kim</span><span class="row-desc">ji•••@gmail.com</span></span>' + icon('chevR', 'chev') + '</button></div>' +
          '<p class="help">' + t('google.note') + '</p><div class="sheet-actions">' + close + '</div>';
        break;
      case 'ready-first':
        body = '<div class="sheet-photo"><img src="' + P('coffee-window') + '" alt=""></div><h2 id="sheet-title">' + t('rf.title') + '</h2><p>' + t('rf.body') + '</p>' +
          '<ul class="bullets"><li>' + icon('bell') + '<span>' + t('rf.b1') + '</span></li><li>' + icon('alarm') + '<span>' + t('rf.b2') + '</span></li><li>' + icon('battery') + '<span>' + t('rf.b3') + '</span></li></ul>' +
          '<div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="go" data-v="devices">' + t('rf.check') + '</button><button class="btn btn-outline btn-block" data-act="sheet-close">' + t('rf.later') + '</button></div>';
        break;
      case 'risk': {
        const k = sh.kind;
        body = '<h2 id="sheet-title">' + t('risk.' + k + '.title') + '</h2><p>' + t('risk.' + k + '.body') + '</p>' +
          '<ul class="bullets"><li class="risk">' + icon('alert') + '<span>' + t('risk.' + k + '.r1') + '</span></li><li class="risk">' + icon('alert') + '<span>' + t('risk.r2') + '</span></li><li>' + icon('check') + '<span>' + t('risk.' + k + '.g1') + '</span></li><li>' + icon('check') + '<span>' + t('risk.g2') + '</span></li></ul>' +
          '<label class="check-row"><input type="checkbox" data-bind="risk-ack"' + (sh.ack ? ' checked' : '') + '><span>' + t('risk.ack') + '</span></label>' +
          '<div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="risk-allow"' + (sh.ack ? '' : ' disabled aria-disabled="true"') + '>' + t('risk.allow') + '</button>' + close + '</div>';
        break;
      }
      case 'share': {
        const g = store.group(sh.id);
        body = '<h2 id="sheet-title">' + esc(t('shareSheet.title', { group: L(g.name) })) + '</h2><p>' + t('shareSheet.body') + '</p>' +
          '<ul class="bullets"><li>' + icon('eye') + '<span>' + t('shareSheet.b1') + '</span></li><li>' + icon('eye') + '<span>' + t('shareSheet.b2') + '</span></li><li>' + icon('eyeOff') + '<span>' + t('shareSheet.b3') + '</span></li><li>' + icon('info') + '<span>' + t('shareSheet.b4') + '</span></li></ul>' +
          '<div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="share-allow">' + t('shareSheet.allow') + '</button>' + close + '</div>';
        break;
      }
      case 'tz': case 'tz-default': {
        const cur = sh.type === 'tz' ? U().editDraft.tz : s.settings.tz;
        body = '<h2 id="sheet-title">' + t(sh.type === 'tz' ? 'edit.tz' : 'set.tz') + '</h2><p>' + t(sh.type === 'tz' ? 'tz.alarmHelp' : 'tz.defaultHelp') + '</p><div class="list" role="radiogroup" aria-label="' + t('edit.tz') + '">' +
          store.ZONES.map((z) => '<button class="row" role="radio" aria-checked="' + (z === cur) + '" data-act="pick-tz" data-v="' + z + '">' + icon(z === cur ? 'checkCircle' : 'globe', 'row-icon') + '<span class="row-body"><span class="row-title">' + esc(tzLabel(z)) + '</span><span class="row-desc">' + z + '</span></span></button>').join('') +
          '</div><div class="sheet-actions">' + close + '</div>';
        break;
      }
      case 'why': {
        const k = sh.id;
        body = '<h2 id="sheet-title">' + t('ready.' + k + '.title') + '</h2><p>' + t('why.' + k) + '</p><div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="fix" data-v="' + k + '">' + t('fix.' + k) + '</button>' + close + '</div>';
        break;
      }
      case 'test-confirm':
        body = '<h2 id="sheet-title">' + t('tc.title') + '</h2><p>' + t('tc.body') + '</p><div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="test-result" data-v="yes">' + t('tc.yes') + '</button><button class="btn btn-outline btn-block" data-act="test-result" data-v="no">' + t('tc.no') + '</button></div>';
        break;
      case 'test-no':
        body = '<h2 id="sheet-title">' + t('tn.title') + '</h2><ul class="bullets"><li>' + icon('volume') + '<span>' + t('tn.b1') + '</span></li><li>' + icon('moon') + '<span>' + t('tn.b2') + '</span></li><li>' + icon('bell') + '<span>' + t('tn.b3') + '</span></li></ul><div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="sheet-close">' + t('common.ok') + '</button></div>';
        break;
      case 'delete-alarm':
        body = '<h2 id="sheet-title">' + t('da.title') + '</h2><p>' + t(U().editDraft && U().editDraft.kind === 'group' ? 'da.bodyGroup' : 'da.body') + '</p><div class="sheet-actions"><button class="btn btn-danger btn-block" data-act="delete-alarm">' + icon('trash') + t('da.confirm') + '</button>' + close + '</div>';
        break;
      case 'leave-group':
        body = '<h2 id="sheet-title">' + t('lg.title') + '</h2><p>' + t('lg.body') + '</p><div class="sheet-actions"><button class="btn btn-danger btn-block" data-act="leave-group">' + t('lg.confirm') + '</button>' + close + '</div>';
        break;
      case 'logout':
        body = '<h2 id="sheet-title">' + t('lo.title') + '</h2><p>' + t('lo.body') + '</p><div class="sheet-actions"><button class="btn btn-danger btn-block" data-act="logout">' + t('set.logout') + '</button>' + close + '</div>';
        break;
      case 'delete-account':
        body = '<h2 id="sheet-title">' + t('dacc.title') + '</h2><p>' + t('dacc.body') + '</p><ul class="bullets"><li>' + icon('check') + '<span>' + t('dacc.b1') + '</span></li><li>' + icon('check') + '<span>' + t('dacc.b2') + '</span></li><li class="risk">' + icon('alert') + '<span>' + t('dacc.b3') + '</span></li><li>' + icon('info') + '<span>' + t('dacc.b4') + '</span></li></ul>' +
          '<div class="sheet-actions"><button class="btn btn-danger btn-block" data-act="delete-account">' + t('dacc.reauth') + '</button>' + close + '</div>';
        break;
      case 'delete-local':
        body = '<h2 id="sheet-title">' + t('dl.title') + '</h2><p>' + t('dl.body') + '</p><div class="sheet-actions"><button class="btn btn-danger btn-block" data-act="delete-local">' + t('dl.confirm') + '</button>' + close + '</div>';
        break;
      case 'invite-link':
        body = '<h2 id="sheet-title">' + t('il.title') + '</h2><p>' + t('il.body') + '</p><div class="input" style="display:flex;align-items:center;color:var(--c-ink-2);overflow:hidden;text-overflow:ellipsis;white-space:nowrap">https://app.letsalarm.example/i/7Kq2-xR9p</div>' +
          '<div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="copy-link">' + icon('link') + t('il.copy') + '</button>' + close + '</div>';
        break;
      case 'new-group':
        body = '<h2 id="sheet-title">' + t('ng.title') + '</h2><div class="field"><label for="f-gname">' + t('ng.name') + '</label><input id="f-gname" class="input" placeholder="' + t('ng.ph') + '"><span class="help">' + t('ng.help') + '</span></div>' +
          '<div class="sheet-actions"><button class="btn btn-primary btn-block" data-act="create-group">' + t('ng.create') + '</button>' + close + '</div>';
        break;
      default: return '';
    }
    return '<div class="sheet-layer"><button class="scrim" data-act="sheet-close" aria-label="' + t('a11y.closeSheet') + '" tabindex="-1"></button>' +
      '<div class="sheet" role="dialog" aria-modal="true" aria-labelledby="sheet-title"><div class="handle" aria-hidden="true"></div>' + body + '</div></div>';
  }

  function sysdialog() {
    const d = U().sysdialog; if (!d) return '';
    return '<div class="sysdialog-layer"><div class="scrim" aria-hidden="true"></div><div class="sysdialog" role="dialog" aria-modal="true" aria-labelledby="sys-title">' + icon('bell', 'big') +
      '<h2 id="sys-title">' + t('sys.notifTitle') + '</h2>' +
      '<button class="btn btn-primary" data-act="sys-allow">' + t('sys.allow') + '</button><button class="btn btn-text" style="width:100%" data-act="sys-deny">' + t('sys.deny') + '</button>' +
      '<div class="sys-tag">' + t('sys.tag') + '</div></div></div>';
  }

  /* ---------- 화면 래퍼 ---------- */
  function screen(inner, o) {
    o = o || {};
    return '<div class="screen"><div class="scroll' + (o.noNav ? ' no-nav' : '') + (o.edge ? ' edge' : '') + '" data-scroll>' + inner + '</div>' +
      (o.after || '') +
      (o.fab ? '<button class="fab" data-act="new-alarm" aria-label="' + t('today.add') + '">' + icon('plus') + '<span class="fab-label" aria-hidden="true">' + t('today.add') + '</span></button>' : '') +
      (o.nav ? tabbar(o.nav) : '') + '</div>';
  }

  function render() {
    const r = U().route;
    const map = { welcome, today, together, history, edit: editor, ring, group: groupDetail, invite, join: joinSelect, devices, settings, data: dataScreen, migrate };
    const fn = map[r.name] || today;
    return fn();
  }
  function lightStatus() {
    const r = U().route.name;
    return r === 'ring' || r === 'welcome' || r === 'group' || r === 'invite';
  }

  window.Mobile = { render, sheet, sysdialog, lightStatus, aName, timeText, fmtDays, fmtDate, fmtIn, tzLabel, tzShort, L, esc, dayWord, seen, fmtClock, kindBadge, statusBadges, deviceNames };
})();
