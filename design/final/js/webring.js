/* 알람 앱 최종 시안 — 웹 보조 울림(PRD 개정 7 FR-030, docs/web-ringing-plan.md, 사용자 결정 W-D1~W-D10 2026-10-22).
   웹은 **탭이 열려 있을 때만(백그라운드 탭 포함) 울리는 보조 알람**이다. 브라우저 알림 + 소리 + 웹 울림 대화상자, 서비스워커 푸시·서버 정시 푸시 없음.
   - 기본 꺼짐, 켜면 참여 중인 모든 알람, 알람별로 끈다(W-D6). **켜기·끄기는 서버 등록**(PUT /devices/{id}/ringer, 개정 8 — 플랜당 울리는 브라우저 수, 무료 1개)이고
     알람별 끄기만 브라우저 로컬(IndexedDB, 사용자별)이다. 등록이 없으면 /ring-plan은 403 RINGER_NOT_ENABLED → 울림·목록 요청을 멈춘다. 끄기는 본인의 어느 기기에서든 된다.
   - 해제·스누즈 기본 범위는 ‘이 브라우저만’(W-D4, 서버 기록 없음·같은 브라우저 탭 모두 멈춤), 보조 ‘내 기기 모두’(SELF, 온라인 전용, W-D2), 그룹 전체 없음(W-D3).
   - 휴대폰과 동시에 울린다(W-D5). 휴대폰 SELF 행동·서버가 유효하다고 본 그룹 명령이면 탭도 멈춘다(W-D1, 웹은 적용 ACK 없음).
   - 알람 기기 한도(무료 3대)·적용 상태(G1) 대상이 아니고 별도 한도(울리는 브라우저, 무료 1개)를 따른다. 기기 목록에는 “보조 알람 · 탭이 열려 있을 때만”(W-D7). 모바일 브라우저는 울림 설정을 숨긴다(W-D9).
   회차 시각·지연(lateRingUntil = +10분)·만료(expiresAt = +60분)는 제품에서 서버 `GET /ring-plan`이 준다. 시안의 시각 계산은 시연용이다. */
(function () {
  'use strict';
  const { h, icon, t, fmt, ui: UI } = LA;
  const W = LA.web;
  const M = LA.mobile;
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();
  const toast = (m) => M.toast(m);
  const MAX_SNZ = 3;

  /* 이 브라우저·이 계정의 설정과 회차 원장. on은 서버 울림 등록(DeviceDto.ringerEnabled)을 비춘 값, off{}·ledger는 브라우저 로컬.
     다른 계정으로 로그인하면 새로 시작(제품: /ring-plan 응답의 userId가 다르면 버리고 모든 탭에 알림) */
  W.ringState = function () {
    const st = S();
    const id = st.user ? st.user.id : null;
    if (!st.webRing || st.webRing.accountId !== id) st.webRing = { accountId: id, on: false, perm: 'default', sound: 'locked', off: {}, ledger: {} };
    return st.webRing;
  };
  W.ringOn = () => S().loggedIn && !U().webMobile && W.ringState().on && W.ringState().perm === 'granted';
  /* 이 브라우저에서 울릴 알람: 계정 알람 중 참여 중(개인은 켜짐, 그룹은 opt-in)이고 알람별로 끄지 않은 것 */
  W.ringable = (a) => !!a && a.owner !== 'local' && LA.armed(a) && !W.ringState().off[a.id];
  const occMsOf = (a) => { const z = LA.zoned(LA.TZ, LA.nowMs()); return LA.wallToUtc(LA.TZ, z.y, z.m, z.d, a.hour, a.minute).ms; };
  /* 이 알람이 적용된 Android 기기가 있으면 “휴대폰은 따로 울려요”, 없으면 단정하지 않는다 */
  W.hasPhone = (a) => S().devices.some((d) => !d.web && d.receive && LA.applyOf(a, d) === 'applied');

  /* ---------- 회차 원장(제품: IndexedDB, 사용자별) ----------
     키 = {occurrenceId, cycle(스누즈 차수, 0부터)}, 값 = ringing{startedAt} · dismissed · snoozed{until, by} · stopped{by, kind, until?} · missed.
     - 같은 (회차, 차수)는 한 번만 울린다(리더 교대·새로고침 포함).
     - 리더를 넘겨받은 탭: 그 차수가 ringing이고 startedAt+10분 이내면 남은 시간만큼 소리를 이어 낸다(자동 종료 기준은 처음 시작 시각). 지나면 missed(미응답).
     - 스누즈(이 브라우저·내 기기 모두·휴대폰·그룹 명령)는 until에 다음 차수로 다시 울린다.
       그룹 명령이 나중에 철회돼도 해제·멈춤은 되돌리지 않고, 이미 받은 스누즈 until은 유지해 그 시각에 다시 울린다(Android 적용 결과 유지와 같음).
     - 서버 상태 대사(reconcile): 모든 차수는 시작 직전에 최신 서버 상태(/ring-plan 항목의 ownState·snoozeUntil·remoteStopped)를 원장에 맞춘 뒤 정한다.
       해제 > 더 늦게 받은 서버 스누즈의 until > 로컬 스누즈. 서버 스누즈는 until로 중복을 거른다(같은 until은 새 차수를 만들지 않음).
       놓침(missed)은 기기별 미응답이라 끝 상태가 아니다 — 놓친 뒤 받은 서버 스누즈(until > now)는 until에 다음 차수를 울린다(shared latestPhase와 같음).
     - 리더 생존: 전용 Worker가 LEADER_BEAT_MS마다 원장에 beatAt을 쓰고 BroadcastChannel로 알린다. 다른 탭은 LEADER_STALE_MS 넘게 갱신이 없으면(탭 freeze·절전 탭)
       Web Locks `steal`로 리더를 이어받는다(Chrome은 5분 넘게 숨긴 탭의 타이머를 1분 단위로 묶으므로 그보다 길게). 실제 동작은 M5 실측 항목.
     - 펜싱: 원장의 leaderEpoch는 리더 잠금을 얻을 때마다(처음 얻기·풀린 잠금 이어받기·steal 모두) +1. 울림 시작·이어 울림은 readwrite 트랜잭션 안에서
       epoch가 내 것과 같고 상태가 기대값일 때만 쓴다(CAS). 이전 리더는 잠금 request()의 AbortError, Page Lifecycle resume·visibilitychange(원장 epoch가 더 크면),
       BroadcastChannel의 더 큰 epoch를 받으면 소리·알림을 즉시 멈추고 따르는 탭이 된다. freeze 때 AudioContext.suspend(), resume 뒤에는 epoch를 확인한 다음에만
       소리를 다시 내고, pageshow(persisted)(bfcache 복원)면 따르는 탭으로 시작해 잠금을 다시 요청한다. 시안은 탭 하나라 ‘이 탭’(ui.tabLeader)과 원장 epoch로 시연한다. */
  const LEADER_BEAT_MS = 15000, LEADER_STALE_MS = 90000; // 제안값 — M5 실측으로 확정
  W.LEADER = { beatMs: LEADER_BEAT_MS, staleMs: LEADER_STALE_MS };
  const RING_MS = 10 * 60000;
  const occId = (a) => a.id + '@' + Math.round(occMsOf(a) / 60000);
  const lkey = (oid, c) => oid + '#' + c;
  function cur(oid) { const r = W.ringState(); let c = 0; while (r.ledger[lkey(oid, c + 1)]) c++; return { cycle: c, e: r.ledger[lkey(oid, c)] || null }; }
  /* 서버 상태(제품: /ring-plan 항목, 시안: s.ringPlan[occurrenceId] = {dismiss?: by, snooze?: {until, by}}) → 원장. 쓰는 것만 하고 울리지는 않는다 */
  const srvOf = (oid) => (S().ringPlan || {})[oid] || null;
  const ended = (e) => !!e && (e.state === 'dismissed' || (e.state === 'stopped' && e.kind === 'dismiss')); // 놓침은 끝이 아님(이후 서버 스누즈면 다시 울림)
  function reconcile(oid) {
    const r = W.ringState(), srv = srvOf(oid), now = LA.nowMs(), { cycle, e } = cur(oid);
    if (!srv || ended(e)) return; // 이 브라우저 해제·스누즈 끝내기·해제로 멈춘 차수는 끝(해제가 우선)
    if (srv.dismiss) { r.ledger[lkey(oid, cycle)] = { state: 'stopped', by: srv.dismiss, kind: 'dismiss', here: !!(e && e.here) }; return; }
    const sn = srv.snooze, seen = r.srvSeen || (r.srvSeen = {}), list = seen[oid] || (seen[oid] = []);
    if (!sn || list.indexOf(sn.until) >= 0) return; // 같은 until은 한 번만(목록을 다시 받아도 새 차수 없음)
    list.push(sn.until);
    if (sn.until <= now) return; // 이미 지난 until을 늦게 알면 그 스누즈로 차수를 만들지 않는다(지금 차수는 원래 규칙대로)
    const waiting = !!e && (e.state === 'snoozed' || (e.state === 'stopped' && e.kind === 'snooze')) && e.until > now;
    const c = !e || e.state === 'ringing' || e.state === 'missed' || waiting ? cycle : cycle + 1; // 울리는 중·놓침·대기 중이면 그 차수를, 끝난 스누즈 뒤면 다음 차수를 울리지 않고 닫는다
    r.ledger[lkey(oid, c)] = { state: 'stopped', by: sn.by, kind: 'snooze', until: sn.until, here: c === cycle && !!(e && e.here), missed: c === cycle && !!e && e.state === 'missed' };
  }
  /* 지금 울릴 차수: 새 회차(0) · 이어 울림(같은 차수) · 스누즈 만료(다음 차수) · 없음. 먼저 서버 상태와 맞춘다 */
  function due(oid) {
    reconcile(oid);
    const now = LA.nowMs(), { cycle, e } = cur(oid);
    if (!e) return { cycle: 0, resume: false };
    if (e.state === 'ringing') { if (now < e.startedAt + RING_MS) return { cycle, resume: true, startedAt: e.startedAt }; e.state = 'missed'; return null; }
    if ((e.state === 'snoozed' || (e.state === 'stopped' && e.kind === 'snooze')) && e.until && now >= e.until) return { cycle: cycle + 1, resume: false };
    return null;
  }
  const localSnz = (oid) => { const r = W.ringState(); let n = 0; for (let c = 0; r.ledger[lkey(oid, c)]; c++) { if (r.ledger[lkey(oid, c)].here) n++; } return n; }; // 서버 상태가 덮어써도 쓴 횟수는 남음
  W.ledgerOf = (alarmId) => { const a = LA.alarm(alarmId); return a ? cur(occId(a)) : null; };
  W.localSnoozeLeft = (alarmId) => { const a = LA.alarm(alarmId); return a ? MAX_SNZ - localSnz(occId(a)) : 0; };
  const setCur = (alarmId, val) => { const a = LA.alarm(alarmId); const oid = occId(a); W.ringState().ledger[lkey(oid, cur(oid).cycle)] = val; };

  /* ---------- 리더 펜싱 ---------- */
  /* 리더 잠금을 얻을 때마다(처음 얻기·풀린 잠금 이어받기·steal 모두) epoch +1 — 잠금이 저절로 풀려 넘어간 뒤 bfcache에서 돌아온 이전 탭도 epoch가 달라 CAS에 막힌다 */
  function acquire() { const r = W.ringState(); r.leaderEpoch = (r.leaderEpoch || 0) + 1; U().tabLeader = { epoch: r.leaderEpoch, leader: true }; save(); return r.leaderEpoch; }
  const tab = () => U().tabLeader || (acquire(), U().tabLeader);
  /* 울림 시작·이어 울림: epoch가 원장과 같고 그 (회차, 차수)가 기대 상태일 때만(제품: IndexedDB readwrite 트랜잭션 하나) */
  function casRing(oid, c, expect, val) {
    const r = W.ringState(), me = tab();
    if (!me.leader || me.epoch !== (r.leaderEpoch || 0)) return false;
    if (!expect(r.ledger[lkey(oid, c)] || null)) return false;
    r.ledger[lkey(oid, c)] = Object.assign({ epoch: me.epoch }, val);
    return true;
  }
  /* 끊긴 리더를 빼앗음(Web Locks steal) = 잠금 얻기: epoch +1, 이 탭이 새 리더 */
  W.steal = () => acquire();
  /* 다시 요청한 잠금을 얻음(시연: bfcache 복원 뒤 차례가 옴) */
  W.lockGranted = () => acquire();
  /* 이전 리더가 따르는 탭이 되는 신호: 'abort'(잠금 request()의 AbortError) · 'resume'/'visible'(Page Lifecycle, 원장 epoch를 다시 읽어 더 크면) · 'epoch'(BroadcastChannel의 더 큰 epoch) */
  W.leaderSignal = function (kind, epoch) {
    const me = tab(), now = W.ringState().leaderEpoch || 0;
    const lost = kind === 'abort' || (kind === 'epoch' ? epoch > me.epoch : now > me.epoch);
    if (lost && me.leader) { me.leader = false; if (U().webRinging) U().webRinging.silent = true; } // 소리·알림 즉시 정지(울림 화면은 따르는 탭에도 보임)
    return me.leader;
  };
  /* Page Lifecycle: freeze → AudioContext.suspend() · resume → epoch를 확인한 다음에만 소리 재개 · pageshow(persisted) → 따르는 탭으로 시작해 잠금 다시 요청 */
  W.lifecycle = function (kind) {
    const me = tab(), R = U().webRinging;
    if (kind === 'freeze') { if (R) R.suspended = true; return me.leader; }
    if (kind === 'resume') { const lead = W.leaderSignal('resume'); if (R && lead) R.suspended = false; return lead; }
    if (kind === 'pageshow') { me.leader = false; me.waiting = true; if (R) R.silent = true; return false; }
    return me.leader;
  };

  /* ---------- 상단 배너(기존 “울리지 않아요” 문구 교체) ---------- */
  W.banner = function () {
    const st = S(), ui = U();
    const row = (ic, b, s, act) => h('div', { class: 'web-banner', role: 'note', 'data-k': 'web-banner' }, icon(ic, 22), h('div', { class: 'grow' }, h('b', null, t(b)), h('span', null, t(s))), act || null);
    if (ui.webMobile) return row('bellOff', 'web.bannerMobileB', 'web.bannerMobile');
    if (!st.loggedIn) return row('bell', 'web.bannerB', 'web.bannerOut');
    const r = W.ringState();
    const go = (k, label) => h('button', { class: 'btn btn-glass btn-sm', style: { flex: 'none' }, 'data-k': k, onclick: () => { ui.webPage = 'devices'; ui.webPeek = null; ui.webMenu = null; rerender(); } }, label);
    if (r.on && r.perm === 'denied') return row('alert', 'web.bannerDeniedB', 'web.bannerDenied', go('wb-fix', t('wr.howFix')));
    if (W.ringOn()) return row('bell', 'web.bannerB', 'web.banner');
    return row('bellOff', 'web.bannerOffB', 'web.bannerOff', go('wb-ring-on', t('web.ringTurnOn')));
  };

  /* ---------- 울림 시작(제품: 전용 Worker 타이머 + 15초 확인, Web Locks로 브라우저당 울리는 탭 1개, BroadcastChannel로 탭 공유) ---------- */
  W.startRing = function (alarmId, opts) {
    const o = opts || {}, ui = U(), r = W.ringState();
    const a = LA.alarm(alarmId);
    if (!W.ringOn() || !W.ringable(a)) return false;
    const oid = occId(a), plan = due(oid), now = LA.nowMs();
    if (!plan) { // 이미 끝났거나(해제·멈춤·놓침) 스누즈 대기 중인 차수. 서버 스누즈를 먼저 받았으면 울리지 않고 띠만
      const c = cur(oid).e;
      if (c && c.state === 'stopped' && c.kind === 'snooze' && c.until > now && !ui.webRinging) { ui.webSnoozed = { alarmId: a.id, occMs: occMsOf(a), until: c.until, by: c.by }; save(); rerender(); }
      return false;
    }
    const fresh = (e) => e === null;
    if (!casRing(oid, plan.cycle, plan.resume ? (e) => !!e && e.state === 'ringing' && e.startedAt === plan.startedAt : fresh, { state: 'ringing', startedAt: plan.resume ? plan.startedAt : now })) return false; // 펜싱·기대 상태 아님 → 울리지 않음
    const others = (o.others || []).map((id) => LA.alarm(id)).filter((b) => { if (!W.ringable(b)) return false; const p = due(occId(b)); return p && !p.resume && casRing(occId(b), p.cycle, fresh, { state: 'ringing', startedAt: now }); }).map((b) => b.id);
    ui.webRinging = { alarmId: a.id, occMs: occMsOf(a), cycle: plan.cycle, resumed: !!plan.resume, startedAt: plan.resume ? plan.startedAt : now, late: o.late || 0, others, silent: false };
    ui.webSnoozed = null;
    ui.webNotif = { kind: 'ring', alarmId: a.id, occMs: occMsOf(a) }; // 알림: requireInteraction·tag=회차#차수, 본문은 알람 이름만
    save(); rerender();
    return true;
  };
  function next(R) {
    const ui = U();
    if (R.others.length) {
      const [n, ...rest] = R.others; const b = LA.alarm(n); const c = cur(occId(b));
      ui.webRinging = Object.assign({}, R, { alarmId: n, cycle: c.cycle, resumed: false, startedAt: c.e ? c.e.startedAt : LA.nowMs(), others: rest });
      ui.webNotif = { kind: 'ring', alarmId: n, occMs: R.occMs };
    } else { ui.webRinging = null; ui.webNotif = null; }
  }
  /* ‘이 브라우저만’ 해제: 서버 호출 없음(기록·그룹 현황에 남지 않음). all = 같이 울리는 것 모두 */
  W.ringDismiss = function (all) {
    const ui = U(), R = ui.webRinging;
    if (!R) return;
    const a = LA.alarm(R.alarmId);
    [R.alarmId].concat(all ? R.others : []).forEach((id) => setCur(id, { state: 'dismissed', by: 'here' }));
    if (all) { ui.webRinging = null; ui.webNotif = null; } else next(R);
    save(); rerender(); toast(all ? t('wr.dismissedAll', { n: 1 + R.others.length }) : t(W.hasPhone(a) ? 'wr.dismissedHere' : 'wr.dismissedHereMaybe'));
  };
  /* ‘이 브라우저만’ 스누즈: 브라우저 로컬 횟수(총 3번, 서버 스누즈 횟수와 따로 셈), 간격은 내 참여 설정. until에 다음 차수로 다시 울림 */
  W.ringSnooze = function () {
    const ui = U(), R = ui.webRinging;
    if (!R || W.localSnoozeLeft(R.alarmId) <= 0) return;
    const a = LA.alarm(R.alarmId);
    const until = LA.nowMs() + a.snoozeMin * 60000;
    setCur(a.id, { state: 'snoozed', by: 'here', until, here: true });
    next(R);
    ui.webSnoozed = { alarmId: a.id, occMs: R.occMs, until, by: 'here' };
    save(); rerender(); toast(t('wr.snoozedHere', { min: a.snoozeMin }));
  };
  /* ‘내 기기 모두’(SELF): 서버 접수 → 내 Android에도 기존 경로로 정지/스누즈(서버 스누즈 횟수 사용). 웹은 오프라인 큐가 없어 온라인 전용. 그룹 전체는 웹에 없음(W-D3).
     actionId는 (회차, 차수, 행동)마다 한 번 만들어 BroadcastChannel로 탭에 공유한다 — 다른 탭에서 다시 눌러도 같은 actionId라 서버가 한 번만 접수 */
  W.ringAllDevices = function (kind) {
    const ui = U(), R = ui.webRinging, st = S();
    if (!R || !W.requireOnline('wr.needOnline')) return;
    const a = LA.alarm(R.alarmId);
    a.occ = a.occ || { state: 'idle', count: 0, until: 0 };
    if (kind === 'snooze' && (a.occ.count || 0) >= MAX_SNZ) return;
    if (kind === 'snooze') a.occ.count = (a.occ.count || 0) + 1;
    st.history.unshift({ id: LA.uid('h'), at: LA.nowMs(), alarmId: a.id, name: a.name, kind, n: kind === 'snooze' ? a.occ.count : undefined, mins: kind === 'snooze' ? a.snoozeMin : undefined, scope: 'self', source: 'web', store: 'account' });
    const until = LA.nowMs() + a.snoozeMin * 60000;
    W.serverSays(a.id, 'all', kind, until); // 서버 접수 → 목록 다시 받기 → 대사(원장이 서버 상태를 따름)
    next(R);
    if (kind === 'snooze') ui.webSnoozed = { alarmId: a.id, occMs: R.occMs, until, by: 'all' };
    save(); rerender(); toast(t(kind === 'snooze' ? 'wr.snoozedAll' : 'wr.dismissedAllDevices', { min: a.snoozeMin }));
  };
  /* 서버 상태 바꾸기(시연: 휴대폰 SELF·내 기기 모두·그룹 명령이 서버에 접수됨). 해제는 남고, 스누즈는 더 늦게 받은 것이 앞의 것을 바꾼다 */
  W.serverSays = function (alarmId, by, kind, untilMs) {
    const a = LA.alarm(alarmId), st = S(), oid = occId(a);
    const p = (st.ringPlan || (st.ringPlan = {}))[oid] || (st.ringPlan[oid] = {});
    if (kind === 'snooze') p.snooze = { until: untilMs || LA.nowMs() + a.snoozeMin * 60000, by }; else p.dismiss = by;
    reconcile(oid);
    const ui = U(), sz = ui.webSnoozed, e = cur(oid).e; // 스누즈 띠도 원장을 따른다(서버 until로 바뀌거나 해제로 사라짐)
    if (sz && sz.alarmId === alarmId && e) { if (e.state === 'stopped' && e.kind === 'snooze') ui.webSnoozed = Object.assign({}, sz, { until: e.until, by: e.by }); else if (ended(e)) ui.webSnoozed = null; }
    save();
    return p;
  };
  /* 그룹 effect 철회(시연): 목록에서 remoteStopped가 빠진다. 해제·멈춤은 되돌리지 않고, 이미 받은 스누즈 until은 원장에 남아 그 시각에 다시 울린다 */
  W.revokeGroup = function (alarmId) {
    const a = LA.alarm(alarmId), p = (S().ringPlan || {})[occId(a)];
    if (!p) return;
    if (p.dismiss === 'group') delete p.dismiss;
    if (p.snooze && p.snooze.by === 'group') delete p.snooze;
    save();
  };
  /* 휴대폰 SELF 해제·스누즈, 서버가 유효하다고 본 그룹 명령(W-D1, RingPlanItem.remoteStopped{type, until?}): 서버 상태가 바뀌어(SSE → 목록 다시 받기) 탭도 멈춘다.
     비공개 발신자는 이름 없음 */
  W.remoteStop = function (by, kind, untilMs) {
    const ui = U(), R = ui.webRinging;
    if (!R) return;
    const a = LA.alarm(R.alarmId);
    const p = W.serverSays(a.id, by, kind === 'snooze' ? 'snooze' : 'dismiss', untilMs);
    const until = kind === 'snooze' ? p.snooze.until : null;
    next(R);
    if (kind === 'snooze') ui.webSnoozed = { alarmId: a.id, occMs: R.occMs, until, by };
    save(); rerender();
    toast(t(by === 'phone' ? (kind === 'snooze' ? 'wr.snoozedPhone' : 'wr.stoppedPhone') : (kind === 'snooze' ? 'wr.snoozedGroup' : 'wr.stoppedGroup')));
  };
  /* 스누즈 대기 끝내기(띠): 다음 차수로 울리지 않게 해제로 닫는다(이 브라우저만) */
  W.endSnooze = function () {
    const ui = U(), sz = ui.webSnoozed;
    if (!sz) return;
    const a = LA.alarm(sz.alarmId);
    const e = W.ledgerOf(sz.alarmId).e;
    setCur(sz.alarmId, { state: 'dismissed', by: 'here', until: sz.until, here: !!(e && e.here) }); // 같은 until을 다시 받아도 로컬 해제 유지
    ui.webSnoozed = null; save(); rerender();
    toast(t(a && W.hasPhone(a) ? 'wr.dismissedHere' : 'wr.dismissedHereMaybe'));
  };
  /* 탭 복귀·새로고침·절전 복귀: lateRingUntil(+10분) 이내면 한 번 지연 울림, expiresAt(+60분) 이내면 놓친 알람(소리 없는 알림 + 띠), 그 뒤는 목록만 */
  W.wakeUp = function (alarmId, lateMin) {
    const ui = U(), a = LA.alarm(alarmId);
    if (!W.ringOn() || !W.ringable(a)) return null;
    if (lateMin <= 10) return W.startRing(alarmId, { late: lateMin }) ? 'late' : null;
    if (lateMin <= 60) {
      const p = due(occId(a));
      if (!p) return null;
      W.ringState().ledger[lkey(occId(a), p.cycle)] = { state: 'missed' };
      ui.webMissed = (ui.webMissed || []).concat([{ alarmId: a.id, occMs: occMsOf(a) }]);
      ui.webNotif = { kind: 'missed', alarmId: a.id, occMs: occMsOf(a) };
      save(); rerender(); return 'missed';
    }
    return null;
  };
  /* 시연용: 울리던 리더 탭이 닫혀 이 탭이 이어받음(elapsedMin분 울린 뒤), 스누즈 시각이 지나 다음 차수로 다시 울림 */
  W.demoTakeover = function (alarmId, elapsedMin) {
    const ui = U(), a = LA.alarm(alarmId);
    if (!W.startRing(alarmId)) return false;
    cur(occId(a)).e.startedAt -= elapsedMin * 60000;
    ui.webRinging = null; ui.webNotif = null; // 리더 탭이 사라짐(이 탭에는 울림이 없던 상태)
    W.steal(); // 끊긴 리더를 빼앗음(epoch +1)
    return W.startRing(alarmId);
  };
  /* 시연용: 얼었던 이전 리더(epoch가 하나 작음)가 깨어나 같은 차수를 울리려 함 → CAS 거부, resume 신호로 따르는 탭이 됨 */
  W.demoStaleLeader = function (alarmId) {
    const ui = U(), me = tab(), R = ui.webRinging;
    ui.tabLeader = { epoch: me.epoch - 1, leader: true };
    ui.webRinging = null;
    const rang = W.startRing(alarmId);
    ui.webRinging = R;
    const leader = W.leaderSignal('resume');
    return { rang, leader, silent: !!(ui.webRinging && ui.webRinging.silent) };
  };
  W.demoSnoozeDue = function (alarmId) {
    const a = LA.alarm(alarmId), c = cur(occId(a));
    if (c.e && c.e.until) c.e.until = LA.nowMs() - 1000;
    U().webSnoozed = null;
    return W.startRing(alarmId);
  };

  /* ---------- 웹 울림 대화상자(앱 울림 화면 원칙: 큰 해제·스누즈 분리, 범위 표시, 기본값을 몰래 바꾸지 않음) ---------- */
  W.ringDialog = function () {
    const ui = U(), st = S(), R = ui.webRinging, r = W.ringState();
    const a = R && LA.alarm(R.alarmId);
    if (!a) { ui.webRinging = null; return null; }
    const g = a.kind === 'group' ? LA.group(a.groupId) : null;
    const left = W.localSnoozeLeft(a.id); // ‘이 브라우저만’ 스누즈 남은 횟수(서버 횟수와 따로)
    const remainMin = Math.max(1, Math.ceil((R.startedAt + RING_MS - LA.nowMs()) / 60000));
    const serverLeft = MAX_SNZ - ((a.occ && a.occ.count) || 0);
    const top = h('div', { class: 'badges' }, UI.badge(t('ring.ringing'), 'warn'), g ? UI.badge(t('badge.groupOf', { name: LA.loc(g.name) }), 'group') : UI.badge(t('badge.personal'), null), UI.badge(t('wr.assist'), 'off'));
    const dlg = h('div', { class: 'wdialog wring glass', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'wr-t', 'aria-describedby': 'wr-d', 'data-k': 'wring' },
      R.late ? h('p', { class: 'wr-late', 'data-k': 'wr-late' }, icon('clock', 18), t('wr.late', { n: R.late })) : null,
      R.resumed ? h('p', { class: 'wr-late', 'data-k': 'wr-resumed' }, icon('sync', 18), t('wr.resumed')) : null,
      R.cycle > 0 ? h('p', { class: 'wr-late', 'data-k': 'wr-again' }, icon('snooze', 18), t('wr.again', { n: R.cycle })) : null,
      top,
      h('div', { class: 'wr-main' }, g ? UI.orb(g.orb, 56, '', g.id) : h('span', { class: 'wr-ic', 'aria-hidden': 'true' }, icon('alarm', 28)),
        h('div', { class: 'grow' }, h('div', { class: 'wr-time thin num' }, fmt.time(a.hour, a.minute)), h('h2', { id: 'wr-t', tabindex: '-1' }, M.alarmName(a)),
          h('p', { id: 'wr-d', class: 'muted small' }, fmt.days(a.days) + ' · ' + t('wr.snzLeftHere', { n: left })))),
      r.sound !== 'ok' ? h('button', { class: 'wr-sound', 'data-k': 'wr-sound', onclick: () => { r.sound = 'ok'; save(); rerender(); } }, icon('volume', 18), h('span', null, h('b', null, t('wr.soundLockedB')), t('wr.soundLocked'))) : null,
      R.others.length ? h('div', { class: 'wr-others' }, h('div', { class: 'small muted' }, t('ring.alsoRinging', { n: R.others.length })),
        R.others.map((id) => { const o = LA.alarm(id); return o ? h('div', { class: 'ro-row' }, h('span', { class: 'thin num' }, fmt.time(o.hour, o.minute)), h('span', null, M.alarmName(o))) : null; })) : null,
      h('div', { class: 'wr-acts' },
        h('button', { class: 'rbtn rbtn-snooze', 'data-k': 'wr-snooze', disabled: left <= 0, onclick: () => W.ringSnooze(), 'aria-label': left > 0 ? t('wr.snoozeA11y', { min: a.snoozeMin, n: left }) : t('ring.snoozeSpent') },
          h('span', { class: 'l1' }, left > 0 ? t('ring.snooze', { min: a.snoozeMin }) : t('ring.snoozeSpentShort')), h('span', { class: 'l2' }, t('wr.scopeHere') + ' · ' + t('wr.leftHere', { n: left }))),
        h('button', { class: 'rbtn rbtn-dismiss', 'data-k': 'wr-dismiss', onclick: () => W.ringDismiss(false), 'aria-label': t('ring.dismiss') + ', ' + t('wr.scopeHere') },
          h('span', { class: 'l1' }, t('ring.dismiss')), h('span', { class: 'l2' }, t('wr.scopeHere')))),
      h('p', { class: 'wr-note', 'data-k': 'wr-phone' }, icon('phone', 16), t(W.hasPhone(a) ? 'wr.phoneStill' : 'wr.phoneMaybe')),
      h('div', { class: 'wr-more' },
        R.others.length ? h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wr-all-here', onclick: () => W.ringDismiss(true) }, t('wr.dismissAllHere', { n: 1 + R.others.length })) : null,
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wr-snooze-all', disabled: serverLeft <= 0, onclick: () => W.ringAllDevices('snooze') }, t('wr.snoozeAll', { min: a.snoozeMin })),
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wr-dismiss-all', onclick: () => W.ringAllDevices('dismiss') }, t('wr.dismissAll'))),
      h('p', { class: 'muted small' }, (st.online ? t('wr.allNote') : t('wr.allOffline')) + ' ' + t('wr.autoStopIn', { n: remainMin })));
    return dlg;
  };

  /* ---------- 운영체제 알림 모사(시스템 UI라 유리 대신 단색). 본문은 알람 이름만 — 그룹 이름·멤버 정보 없음 ---------- */
  W.notif = function () {
    const ui = U(), n = ui.webNotif;
    const a = n && LA.alarm(n.alarmId);
    if (!a) return null;
    const missed = n.kind === 'missed';
    return h('button', { class: 'wnotif', 'data-k': 'wnotif', 'aria-label': t(missed ? 'wn.missedA11y' : 'wn.ringA11y', { time: fmt.time(a.hour, a.minute), name: M.alarmName(a) }),
      onclick: () => { ui.webNotif = null; rerender(); } },
    h('span', { class: 'wn-app' }, LA.logo(18), t('appName'), h('span', { class: 'wn-src' }, 'larmu.app')),
    h('span', { class: 'wn-t' }, fmt.time(a.hour, a.minute) + ' · ' + M.alarmName(a)),
    h('span', { class: 'wn-b' }, t(missed ? 'wn.missedBody' : 'wn.ringBody')));
  };

  /* ---------- 일정 화면 위 띠: 소리 잠김 · 스누즈 카운트다운 · 놓친 알람 ---------- */
  W.bands = function () {
    const ui = U(), r = S().loggedIn ? W.ringState() : null;
    const out = [];
    if (r && W.ringOn() && r.sound !== 'ok' && !ui.webRinging) {
      out.push(h('div', { class: 'note glass wband', role: 'status', 'data-k': 'wband-sound' }, icon('volume', 20),
        h('div', { class: 'grow' }, h('b', null, t('wr.soundLockedB')), t('wr.soundBand')),
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wband-sound-on', onclick: () => { r.sound = 'ok'; save(); rerender(); } }, t('wr.soundOn'))));
    }
    if (ui.webSnoozed) {
      const sz = ui.webSnoozed, a = LA.alarm(sz.alarmId);
      if (a) out.push(h('div', { class: 'note glass wband', role: 'status', 'data-k': 'wband-snooze' }, icon('snooze', 20),
        h('div', { class: 'grow' }, h('b', null, t('wr.snzBandB', { name: M.alarmName(a), time: fmt.msTime(sz.until) })), t(sz.by === 'phone' ? 'wr.snzByPhone' : sz.by === 'group' ? 'wr.snzByGroup' : sz.by === 'all' ? 'wr.snzByAll' : 'wr.snzByHere')),
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wband-snooze-end', onclick: () => W.endSnooze() }, t('wr.endSnooze'))));
    }
    (ui.webMissed || []).forEach((m, i) => {
      const a = LA.alarm(m.alarmId);
      if (!a) return;
      out.push(h('div', { class: 'note glass wband warn', role: 'status', 'data-k': 'wband-missed-' + i }, icon('alert', 20),
        h('div', { class: 'grow' }, h('b', null, t('wr.missedB', { time: fmt.msTime(m.occMs), name: M.alarmName(a) })), t('wr.missed')),
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wband-missed-ok-' + i, onclick: () => { ui.webMissed = ui.webMissed.filter((x) => x !== m); if (ui.webNotif && ui.webNotif.kind === 'missed') ui.webNotif = null; rerender(); } }, t('common.ok'))));
    });
    return out;
  };

  /* ---------- 기기 화면: 이 브라우저에서 울리기 ---------- */
  W.ringPanel = function () {
    const ui = U(), r = W.ringState();
    if (ui.webMobile) return h('section', { class: 'panel glass wring-panel', 'data-k': 'wrp-mobile' }, h('h2', null, t('wrp.title')), h('p', { class: 'muted small' }, t('wrp.mobile')));
    const on = r.on && r.perm !== 'denied';
    const n = S().alarms.filter((a) => W.ringable(a)).length;
    const panel = h('section', { class: 'panel glass wring-panel', 'data-k': 'wrp' },
      h('div', { class: 'opt' }, h('div', { class: 'grow' }, h('h2', null, t('wrp.title')), h('p', { class: 'muted small' }, t('wrp.sub'))),
        UI.sw(on, t('wrp.title'), (v) => {
          if (v) { ui.webDialog = { kind: 'ringSetup', step: r.perm === 'denied' ? 'denied' : 'limits' }; rerender(); return; }
          r.on = false; ui.webRinging = null; ui.webNotif = null; ui.webSnoozed = null; save(); rerender(); toast(t('wrp.offToast'));
        }, { k: 'wrp-sw' })));
    if (r.on && r.perm === 'denied') {
      panel.append(h('div', { class: 'note callout', role: 'status', 'data-k': 'wrp-denied' }, icon('alert', 20), h('div', null, h('b', null, t('wrs.deniedB')), t('wrs.denied')),
        h('button', { class: 'btn btn-glass btn-sm', style: { flex: 'none' }, 'data-k': 'wrp-fix', onclick: () => { ui.webDialog = { kind: 'ringSetup', step: 'denied' }; rerender(); } }, t('wr.howFix'))));
    } else if (on) {
      const line = (ok, label, k) => h('div', { class: 'lg-row', 'data-k': k }, UI.statusIcon(ok ? 'applied' : 'queued', { label: false }), h('b', null, label));
      panel.append(h('div', { class: 'wrp-state' },
        line(true, t('wrp.permOk'), 'wrp-perm'),
        line(r.sound === 'ok', t(r.sound === 'ok' ? 'wrp.soundOk' : 'wrp.soundLocked'), 'wrp-sound'),
        h('div', { class: 'lg-row' }, icon('alarm', 18), h('b', null, t('wrp.count', { n })), h('span', { class: 'muted small' }, t('wrp.perAlarm'))),
        h('div', { class: 'lg-row', 'data-k': 'wrl-count' }, icon('globe', 18), h('span', null, t('wrl.count', { n: 1, max: LA.plan().webRingers })))),
      h('p', { class: 'muted small' }, t('wrs.sleepTip')));
    } else panel.append(h('ul', { class: 'rules' }, ['1', '2', '3'].map((k) => h('li', null, t('wrs.limit' + k)))));
    return panel;
  };
  /* 기기 목록의 웹 행: 보조 알람 · 탭이 열려 있을 때만(알람 기기 한도·적용 상태 없음). 울림 등록은 서버에 있어 다른 기기도 보고 끌 수 있다 */
  W.webRowSub = (d) => t('dev.webAssist') + (!d.web ? '' : d.other ? (d.ringer ? ' · ' + t('dev.ringerOn') : '') : ' · ' + t(W.ringOn() ? 'wrp.hereOn' : 'wrp.hereOff'));

  /* ---------- 사이드 피크: 알람별 이 브라우저에서 울리기(브라우저 로컬) ---------- */
  W.peekRingRow = function (a, prop) {
    const ui = U(), r = W.ringState();
    if (ui.webMobile || a.owner === 'local') return null;
    let val;
    if (!r.on || r.perm !== 'granted') val = h('span', { class: 'pv-row' }, h('span', null, t('wrp.peekOff')), h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'pk-ring-setup', onclick: () => { ui.webPage = 'devices'; ui.webPeek = null; rerender(); } }, t('web.ringTurnOn')));
    else if (!LA.armed(a)) val = h('span', null, t('wrp.peekNotArmed'));
    else val = UI.sw(!r.off[a.id], M.alarmName(a) + ' ' + t('wrp.peekLabel'), (v) => { if (v) delete r.off[a.id]; else r.off[a.id] = true; save(); rerender(); toast(t(v ? 'wrp.alarmOn' : 'wrp.alarmOff')); }, { k: 'pk-ring' });
    return prop('bell', t('wrp.peekLabel'), val);
  };

  /* ---------- 켜기 온보딩: ① 보조 알람 한계 ② 알림 권한(사용자 클릭 안에서 요청) ③ 소리 시험 ---------- */
  W.setupDialog = function (d) {
    const ui = U(), r = W.ringState();
    const close = () => { ui.webDialog = null; ui.webPermPrompt = false; rerender(); };
    const wrap = (stepLabel, title, body, acts) => h('div', { class: 'wdialog wsetup glass', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-t', 'data-k': 'wsetup-' + d.step },
      stepLabel ? h('p', { class: 'sheet-step' }, stepLabel) : null, h('h2', { id: 'wd-t' }, title), body, h('div', { class: 'dl-acts' }, acts));
    const btn = (cls, k, label, fn, extra) => h('button', Object.assign({ class: 'btn ' + cls, 'data-k': k, onclick: fn }, extra || {}), label);
    if (d.step === 'limits') {
      return wrap('1/3', t('wrs.limitsT'), [h('ul', { class: 'rules' }, ['1', '2', '3', '4'].map((k) => h('li', null, t('wrs.limit' + k)))), h('p', { class: 'muted small' }, t('wrs.sleepTip'))],
        [btn('btn-glass', 'wrs-cancel', t('common.cancel'), close), btn('btn-primary', 'wrs-next', t('cs.next'), () => { d.step = 'perm'; rerender(); })]);
    }
    if (d.step === 'perm') {
      const prompt = ui.webPermPrompt ? h('div', { class: 'wperm', role: 'dialog', 'aria-label': t('wrs.promptA11y'), 'data-k': 'wperm' },
        h('p', null, t('wrs.prompt')),
        h('div', { class: 'dl-acts' },
          btn('btn-glass btn-sm', 'wperm-block', t('wrs.block'), () => { r.perm = 'denied'; r.on = true; ui.webPermPrompt = false; d.step = 'denied'; save(); rerender(); }),
          btn('btn-primary btn-sm', 'wperm-allow', t('wrs.allow'), () => { r.perm = 'granted'; ui.webPermPrompt = false; d.step = 'sound'; save(); rerender(); }))) : null;
      return h('div', null, wrap('2/3', t('wrs.permT'), [h('p', null, t('wrs.perm')), h('p', { class: 'muted small' }, t('wrs.permNote'))],
        [btn('btn-glass', 'wrs-cancel', t('common.cancel'), close), btn('btn-primary', 'wrs-ask', t('wrs.ask'), () => { if (r.perm === 'granted') { d.step = 'sound'; rerender(); return; } ui.webPermPrompt = true; rerender(); })]), prompt);
    }
    if (d.step === 'denied') {
      return wrap(null, t('wrs.deniedT'), [h('p', null, t('wrs.denied')), h('ul', { class: 'rules' }, ['1', '2', '3'].map((k) => h('li', null, t('wrs.fix' + k))))],
        [btn('btn-glass', 'wrs-cancel', t('common.close'), close),
          btn('btn-primary', 'wrs-recheck', t('wrs.recheck'), () => { if (ui.webPermFixed) { r.perm = 'granted'; d.step = 'sound'; } else toast(t('wrs.stillDenied')); save(); rerender(); })]);
    }
    /* 울리는 브라우저 한도(개정 8): 서버가 422 RINGER_LIMIT_EXCEEDED와 지금 울리는 브라우저(activeRingers: 이름·마지막 접속)를 준다.
       그 브라우저를 끄고(PUT ringer false) 다시 켠다. **웹 로그인 한도가 울림 한도보다 큰 플랜에서만 나온다(현재 플랜 표에는 없음 — 무료 1/1, 유료 자리표시 3/3)**.
       같은 한도면 다른 브라우저는 이 브라우저가 로그인할 때 이미 로그아웃되고 울림 등록도 풀린다 */
    if (d.step === 'limit') {
      const o = S().otherRinger;
      return wrap(null, t('wrl.title', { n: LA.plan().webRingers }), [h('p', null, t('wrl.body')),
        o ? h('div', { class: 'lg-row', 'data-k': 'wrl-row' }, icon('globe', 18), h('span', null, t('wrl.row', { name: o.name, when: fmt.ago(o.seenMin) }))) : null,
        h('p', { class: 'code-chip' }, '422 RINGER_LIMIT_EXCEEDED')],
      [btn('btn-glass', 'wrs-cancel', t('common.cancel'), close),
        btn('btn-primary', 'wrl-switch', t('wrl.switch'), () => {
          if (!W.requireOnline()) return;
          const name = o ? o.name : '';
          S().otherRinger = null; S().devices.forEach((x) => { if (x.other && x.ringer) x.ringer = false; }); r.on = true; save(); ui.webDialog = null; rerender(); toast(t('wrl.switched', { name }));
        })]);
    }
    // 소리 시험: 클릭으로 오디오 허용(AudioContext.resume) + 2초 재생 → 들렸나요
    return wrap('3/3', t('wrs.soundT'), [h('p', null, t('wrs.sound')), d.played ? h('p', { class: 'wr-heard', role: 'status', 'data-k': 'wrs-heard-q' }, icon('volume', 18), t('wrs.heardQ')) : null,
      d.notHeard ? h('p', { class: 'muted small', role: 'status' }, t('wrs.notHeard')) : null],
    d.played ? [btn('btn-glass', 'wrs-no', t('wrs.no'), () => { d.notHeard = true; rerender(); }),
      btn('btn-primary', 'wrs-yes', t('wrs.yes'), () => {
        if (!W.requireOnline()) return;
        r.sound = 'ok';
        if (S().otherRinger) { d.step = 'limit'; save(); rerender(); return; } // PUT ringer → 422 RINGER_LIMIT_EXCEEDED + activeRingers
        r.on = true; save(); ui.webDialog = null;
        rerender(); toast(t('wrs.onToast', { n: S().alarms.filter((a) => W.ringable(a)).length }));
      })]
      : [btn('btn-glass', 'wrs-cancel', t('common.cancel'), close), btn('btn-primary', 'wrs-play', t('wrs.play'), () => { d.played = true; r.sound = 'ok'; save(); rerender(); })]);
  };

  /* 로그아웃·세션 만료: 회차 캐시·원장 삭제, 울림 중지(설정 켜짐 여부는 이 브라우저에 남지만 로그인 전에는 울리지 않음) */
  W.clearRing = function () {
    const ui = U(), st = S();
    if (st.webRing) { st.webRing.ledger = {}; st.webRing.srvSeen = {}; }
    ['webRinging', 'webSnoozed', 'webMissed', 'webNotif', 'webPermPrompt', 'tabLeader'].forEach((k) => { ui[k] = null; });
  };
})();
