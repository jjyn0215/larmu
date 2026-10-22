/* 울림(Android 전용 전체 화면) — 시뮬레이션. 해제/스누즈가 상태·오늘·기록·그룹 현황에 반영된다.
 * 모션: 원형 reveal로 등장 → Expressive 물결 도형이 회전·호흡 → 해제 시 도형이 원으로 morph하며 화면을 채우고 사라짐,
 * 스누즈 시 아래로 내려가며 사라짐. 모션 줄이기면 짧은 페이드만. */
'use strict';

let ringTimer = null;
const RING_LIMIT = 10 * 60 * 1000; // 10분 자동 종료(Android)

function ringAlarm() {
  const r = S().ring; if (!r) return null;
  if (r.test) return { id: 'test', kind: 'personal', label: '시험 울림', h: r.h, m: r.m, snoozeMin: 5 };
  return Store.alarm(r.alarmId);
}

function startRing(id, { test = false, fromSnooze = false } = {}) {
  const s = S();
  if (s.ring) { const old = $('#ringView'); if (old) old.remove(); }
  const now = new Date();
  const a = test ? { id: 'test', kind: 'personal', label: '시험 울림', h: now.getHours(), m: now.getMinutes(), snoozeMin: 5 } : Store.alarm(id);
  if (!a) return;
  if (ui.view !== 'app') setView('app');
  closeOverlays();
  delete s.snooze[a.id];
  s.roundSnooze = s.roundSnooze || {};
  if (!fromSnooze) s.roundSnooze[a.id] = 0;
  s.ring = { alarmId: a.id, test, startedAt: Date.now(), h: a.h, m: a.m };
  if (a.kind === 'group' && !fromSnooze) {
    const g = Store.group(a.groupId);
    if (g) {
      const states = {};
      g.members.forEach((m, i) => { states[m.id] = m.me ? { s: 'ringing' } : (i % 3 === 2 ? { s: 'dismissed', at: Date.now() - 60000 } : { s: 'ringing' }); });
      g.round = { alarmId: a.id, when: Date.now(), updated: Date.now(), states };
    }
  } else if (a.kind === 'group') {
    const g = Store.group(a.groupId); if (g && g.round) { g.round.states.me = { s: 'ringing' }; g.round.updated = Date.now(); }
  }
  Store.save();
  showRing(a);
  renderNotes();
}

function ringBlobPath(amp) { return blobPath(160, 160, 132, 9, amp); }

function RingView(a) {
  const s = S();
  const g = a.kind === 'group' ? Store.group(a.groupId) : null;
  const used = (s.roundSnooze || {})[a.id] || 0;
  const left = Math.max(0, 3 - used);
  const dScope = g ? a.dismissScope : 'SELF';
  const sScope = g ? a.snoozeScope : 'SELF';
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 320 320'); svg.setAttribute('class', 'ring-blob'); svg.setAttribute('aria-hidden', 'true');
  const p2 = document.createElementNS('http://www.w3.org/2000/svg', 'path'); p2.setAttribute('class', 'ring-blob-2'); p2.setAttribute('d', blobPath(160, 160, 146, 9, 0.05, 0.17));
  const p1 = document.createElementNS('http://www.w3.org/2000/svg', 'path'); p1.setAttribute('class', 'ring-blob-1'); p1.setAttribute('d', ringBlobPath(0.08));
  svg.append(p2, p1);

  const snoozeBtn = h('button', { type: 'button', class: 'ring-snooze', disabled: left <= 0, onclick: () => doSnooze(sScope) },
    icon('snooze'), h('span', { text: left > 0 ? `${a.snoozeMin}분 스누즈` : '스누즈 3회 모두 사용' }));
  const dismissBtn = h('button', { type: 'button', class: 'ring-dismiss', onclick: () => doDismiss(dScope) }, icon('alarm-off'), h('span', { text: '해제' }));
  const dots = h('span', { class: 'snz-dots', 'aria-label': `남은 스누즈 ${left}회` }, ...[0, 1, 2].map((i) => h('span', { class: 'snz-dot' + (i < left ? ' is-on' : '') })));

  return h('div', { class: 'ring', id: 'ringView', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ringTime', 'aria-describedby': 'ringLabel' },
    h('div', { class: 'ring-top' },
      Badge(g ? `그룹 알람 · ${g.name}` : (a.id === 'test' ? '시험 울림' : '개인 알람'), 'ring', g ? 'group' : 'alarm'),
      !s.online ? Badge('오프라인', 'ring', 'offline') : null),
    h('div', { class: 'ring-stage' },
      h('div', { class: 'ring-blob-wrap', id: 'ringBlobWrap' }, svg),
      h('div', { class: 'ring-center', id: 'ringCenter' },
        h('p', { class: 'ring-period', text: fmt.period(a.h) }),
        h('p', { class: 'ring-time', id: 'ringTime', text: fmt.clock(a.h, a.m) }),
        h('p', { class: 'ring-label', id: 'ringLabel', text: a.label }))),
    h('p', { class: 'ring-timeout', id: 'ringTimeout', 'aria-live': 'off' }),
    h('div', { class: 'ring-actions', id: 'ringActions' },
      h('div', { class: 'ring-act' }, snoozeBtn,
        h('p', { class: 'ring-scope' }, h('span', { text: `스누즈 범위: ${SCOPE_TEXT[sScope]}` }), dots)),
      h('div', { class: 'ring-act' }, dismissBtn,
        h('p', { class: 'ring-scope' }, h('span', { text: `해제 범위: ${SCOPE_TEXT[dScope]}` }))),
      h('button', { type: 'button', class: 'btn btn-text ring-escape', onclick: () => doDismiss('DEVICE') }, h('span', { text: '이 기기만 해제' }))),
    g ? h('p', { class: 'ring-foot', text: !s.online && (dScope === 'GROUP' || sScope === 'GROUP')
      ? '오프라인이에요. 내 기기는 바로 멈추고, 그룹 전달은 연결되면 시도해요(미확인으로 표시).'
      : '다른 멤버의 원격 스누즈는 회차당 최대 2회예요. 내가 직접 누를 1회는 항상 남겨 둬요.' }) : null);
}

function showRing(a) {
  const overlay = $('#overlay');
  const el = RingView(a);
  overlay.append(el);
  const phone = $('#phone');
  const sc = phoneScale();
  const pr = phone.getBoundingClientRect();
  const hero = $('#screenHost .hero');
  let cx = 206, cy = 420;
  if (hero && !Motion.reduced()) { const r = hero.getBoundingClientRect(); cx = (r.left + r.width / 2 - pr.left) / sc; cy = (r.top + r.height / 2 - pr.top) / sc; }
  Motion.animate(el, [{ clipPath: `circle(0px at ${cx}px ${cy}px)` }, { clipPath: `circle(1100px at ${cx}px ${cy}px)` }], { duration: 600, easing: Motion.EASE['emphasized-decel'] });
  Motion.animate($('#ringBlobWrap'), [{ transform: 'scale(.35) rotate(-60deg)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'fast-spatial', delay: 120, fill: 'backwards' });
  Motion.animate($('#ringCenter'), [{ opacity: 0, transform: 'translateY(28px)' }, { opacity: 1, transform: 'none' }], { spring: 'default-spatial', delay: 200, fill: 'backwards' });
  Motion.animate($('#ringActions'), [{ opacity: 0, transform: 'translateY(40px)' }, { opacity: 1, transform: 'none' }], { spring: 'default-spatial', delay: 280, fill: 'backwards' });
  el.addEventListener('keydown', (e) => trapFocus(e, el));
  setTimeout(() => { const d = el.querySelector('.ring-dismiss'); if (d) d.focus(); }, 60);
  updateRingTimeout();
  clearInterval(ringTimer);
  ringTimer = setInterval(updateRingTimeout, 1000);
}

function updateRingTimeout() {
  const s = S(); const el = $('#ringTimeout');
  if (!s.ring || !el) { clearInterval(ringTimer); return; }
  const left = RING_LIMIT - (Date.now() - s.ring.startedAt);
  if (left <= 0) { doTimeout(); return; }
  const m = Math.floor(left / 60000), sec = Math.floor((left % 60000) / 1000);
  el.textContent = `${m}:${pad(sec)} 뒤 자동으로 멈춰요 · 응답 없음으로 기록`;
}

function addHistory(e) { const s = S(); const item = { id: Store.uid('h'), at: Date.now(), ...e }; s.history.push(item); return item; }

async function closeRingView(kind) {
  clearInterval(ringTimer);
  const el = $('#ringView'); if (!el) return;
  el.style.pointerEvents = 'none';
  if (kind === 'dismiss' && !Motion.reduced()) {
    const path = el.querySelector('.ring-blob-1');
    const wrap = $('#ringBlobWrap');
    el.classList.add('is-closing');
    Motion.spring(0.08, 0, 'default-spatial', (amp) => path.setAttribute('d', ringBlobPath(amp)));
    Motion.animate($('#ringCenter'), [{ opacity: 1 }, { opacity: 0, transform: 'scale(.9)' }], { duration: 150, easing: 'linear', fill: 'forwards' });
    Motion.animate($('#ringActions'), [{ opacity: 1 }, { opacity: 0, transform: 'translateY(24px)' }], { duration: 150, easing: Motion.EASE['emphasized-accel'], fill: 'forwards' });
    await Motion.animate(wrap, [{ transform: 'scale(1)' }, { transform: 'scale(4.2)' }], { spring: 'default-spatial', fill: 'forwards' });
    await Motion.animate(el, [{ opacity: 1 }, { opacity: 0 }], { duration: 200, easing: Motion.EASE['emphasized-accel'], fill: 'forwards' });
  } else if (kind === 'snooze') {
    await Motion.animate(el, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(100%)', opacity: 1 }], { duration: 320, easing: Motion.EASE['emphasized-accel'], fill: 'forwards' });
  } else {
    await Motion.animate(el, [{ opacity: 1 }, { opacity: 0 }], { duration: 200, easing: 'linear', fill: 'forwards' });
  }
  el.remove();
}

async function doDismiss(scope) {
  const s = S(); const a = ringAlarm(); if (!a) return;
  const g = a.kind === 'group' ? Store.group(a.groupId) : null;
  const test = s.ring.test;
  s.ring = null;
  delete s.snooze[a.id];
  if (s.roundSnooze) s.roundSnooze[a.id] = 0;
  let msg;
  if (test) {
    Store.save();
    await closeRingView('dismiss');
    renderNotes();
    openDialog({ icon: 'music', title: '실제로 들렸나요?', build: (b) => b.append(h('p', { text: '예약만 된 것과 실제로 울린 것은 달라요. 들리지 않았다면 울림 준비 상태를 확인하세요.' })),
      actions: [['text', '안 들렸어요', () => { addHistory({ alarmId: 'test', label: '시험 울림', type: 'test', scope: 'DEVICE', source: '이 기기', heard: false }); Store.save(); softRefresh(0); setTimeout(openReadiness, 200); }],
        ['filled', '들렸어요', () => { addHistory({ alarmId: 'test', label: '시험 울림', type: 'test', scope: 'DEVICE', source: '이 기기', heard: true }); Store.save(); softRefresh(0); toast('시험 울림을 기록했어요'); }]] });
    return;
  }
  const entry = addHistory({ alarmId: a.id, label: a.label, type: 'dismiss', scope, source: '이 기기' });
  if (g && g.round) { g.round.states.me = { s: 'dismissed', at: Date.now() }; g.round.updated = Date.now(); }
  if (g && scope === 'GROUP') {
    if (!s.online) {
      entry.pending = true; entry.offline = true;
      s.pendingRemote[a.id] = { type: 'dismiss', entry: entry.id };
      msg = '해제했어요 · 내 기기는 멈췄고, 그룹 전달은 연결되면 시도해요(미확인)';
    } else {
      entry.pending = true;
      msg = '해제했어요 · 그룹 전체(동의한 멤버)에 전달 중…';
      setTimeout(() => deliverRemote(a.id, 'dismiss', entry.id), 1600);
    }
  } else {
    msg = scope === 'DEVICE' ? '이 기기만 해제했어요 · 다른 내 기기는 그대로예요' : '해제했어요 · 내 기기만';
  }
  Store.save();
  await closeRingView('dismiss');
  renderScreen(true); renderNotes();
  toast(msg, { action: '기록 보기', onAction: () => goTab('history') });
}

async function doSnooze(scope) {
  const s = S(); const a = ringAlarm(); if (!a) return;
  const g = a.kind === 'group' ? Store.group(a.groupId) : null;
  s.roundSnooze = s.roundSnooze || {};
  const used = (s.roundSnooze[a.id] || 0) + 1;
  if (used > 3) return;
  s.roundSnooze[a.id] = used;
  const test = s.ring.test;
  s.ring = null;
  if (!test) s.snooze[a.id] = { until: Date.now() + a.snoozeMin * 60000 };
  let msg = test ? '시험 울림을 스누즈했어요(시안에서는 다시 울리지 않아요)' : `${a.snoozeMin}분 뒤 다시 울려요 · 남은 스누즈 ${3 - used}회`;
  if (!test) {
    const entry = addHistory({ alarmId: a.id, label: a.label, type: 'snooze', scope, source: '이 기기', n: used });
    if (g && g.round) { g.round.states.me = { s: 'snoozed', n: used, at: Date.now() }; g.round.updated = Date.now(); }
    if (g && scope === 'GROUP') {
      if (!s.online) { entry.pending = true; entry.offline = true; s.pendingRemote[a.id] = { type: 'snooze', entry: entry.id }; msg += ' · 그룹 전달 미확인(오프라인)'; }
      else { entry.pending = true; msg += ' · 지금 울리는 동의 멤버에게 전달 중'; setTimeout(() => deliverRemote(a.id, 'snooze', entry.id), 1600); }
    }
  }
  Store.save();
  await closeRingView('snooze');
  renderScreen(true); renderNotes();
  toast(msg);
}

function doTimeout() {
  const s = S(); const a = ringAlarm();
  if (!a) return;
  const g = a.kind === 'group' ? Store.group(a.groupId) : null;
  s.ring = null;
  if (!a.id || a.id !== 'test') addHistory({ alarmId: a.id, label: a.label, type: 'timeout', scope: 'SELF', source: '이 기기' });
  if (g && g.round) { g.round.states.me = { s: 'timeout' }; g.round.updated = Date.now(); }
  Store.save();
  closeRingView('timeout').then(() => { renderScreen(true); renderNotes(); toast('응답이 없어 10분 뒤 자동으로 멈췄어요'); });
}

/* 그룹 전파(시연): 동의한 멤버만, 해제=현재 회차(울림·스누즈 중), 스누즈=지금 울리는 멤버만·원격 최대 2회 */
function deliverRemote(alarmId, type, entryId) {
  const s = S(); const a = Store.alarm(alarmId); if (!a) return;
  const g = Store.group(a.groupId); if (!g || !g.round) return;
  let applied = 0;
  g.members.forEach((m) => {
    if (m.me) return;
    const st = g.round.states[m.id] || { s: 'none' };
    if (type === 'dismiss' && m.allowD && (st.s === 'ringing' || st.s === 'snoozed')) { g.round.states[m.id] = { s: 'group', by: s.me.name, at: Date.now() }; applied++; }
    if (type === 'snooze' && m.allowS && st.s === 'ringing' && (st.remoteN || 0) < 2) { g.round.states[m.id] = { s: 'snoozed', n: (st.n || 0) + 1, remote: true, remoteN: (st.remoteN || 0) + 1, at: Date.now() }; applied++; }
  });
  g.round.updated = Date.now();
  const e = s.history.find((x) => x.id === entryId);
  if (e) { e.pending = false; e.offline = false; e.delivered = '동의한 멤버만'; }
  delete s.pendingRemote[alarmId];
  Store.save(); softRefresh(0);
  toast(`그룹 전달을 마쳤어요 · 동의한 멤버에게만 적용(공개 멤버만 현황 표시)`, { action: '현황 보기', onAction: () => go({ name: 'group', id: g.id }) });
  return applied;
}

function flushPendingRemote() {
  const s = S();
  Object.entries(s.pendingRemote).forEach(([id, p]) => {
    const e = s.history.find((x) => x.id === p.entry); if (e) e.offline = false;
    setTimeout(() => deliverRemote(id, p.type, p.entry), 1200);
  });
}

let testTimer = null;
function startTest() {
  clearTimeout(testTimer);
  toast('5초 뒤 시험 울림이 울려요 (실제 1분 → 시안 5초)');
  testTimer = setTimeout(() => startRing('test', { test: true }), 5000);
}
