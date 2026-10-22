/* 시안 전용 상태 전이. M4에서는 shared/domain 계약 사용, M5에서는 서버 projection 사용.
   UI 저장·초안·재전송은 같은 스냅숏/비교/epoch 규칙을 거친다. 서버 명령 처리는 구현하지 않는다. */
(function () {
  'use strict';
  const D = LA.model = {};
  D.copy = (x) => JSON.parse(JSON.stringify(x));
  D.defPick = (x) => D.copy({ hour: x.hour, minute: x.minute, days: x.days, name: x.name, tz: x.tz });
  D.fields = ['time', 'days', 'name', 'tz'];
  const value = (x, k) => k === 'time' ? [x.hour, x.minute] : k === 'days' ? x.days.slice().sort() : k === 'name' ? LA.loc(x.name) : x[k];
  D.equalField = (a, b, k) => JSON.stringify(value(a, k)) === JSON.stringify(value(b, k));
  D.sameDef = (a, b) => D.fields.every((k) => D.equalField(a, b, k));
  D.pending = (baseDef, baseRev, draft) => ({ baseDef: D.defPick(baseDef), baseRev, draft: D.defPick(draft), at: LA.nowMs() });
  D.begin = (a) => a.draftDef ? D.copy(a.draftDef) : D.pending(a, a.revision, a);
  D.conflicts = (a, pending) => a.revision !== pending.baseRev;
  D.compare = (base, theirs, mine, pick) => D.fields.flatMap((k) => {
    const theyChanged = !D.equalField(theirs, base, k), iChanged = !D.equalField(mine, base, k);
    if (!theyChanged && !iChanged) return [];
    const both = theyChanged && iChanged && !D.equalField(theirs, mine, k);
    // 한쪽만 변경한 필드에는 과거 비교 화면의 선택을 적용하지 않는다.
    if (!both || !pick[k]) pick[k] = both ? 'theirs' : iChanged ? 'mine' : 'theirs';
    return [{ k, theyChanged, iChanged, both, choice: pick[k] }];
  });
  D.merge = (theirs, mine, pick) => {
    const out = D.defPick(theirs);
    D.fields.forEach((k) => {
      if (pick[k] !== 'mine') return;
      if (k === 'time') { out.hour = mine.hour; out.minute = mine.minute; }
      else out[k] = D.copy(mine[k]);
    });
    return out;
  };
  // 최신 revision을 확인한 경로만 확정 정의에 적용한다(재비교 중 변경도 덮어쓰지 않음).
  D.commitDef = (a, pending) => {
    if (D.conflicts(a, pending)) return false;
    const changed = !D.sameDef(a, pending.draft);
    Object.assign(a, D.defPick(pending.draft));
    if (changed) a.revision++;
    a.draftDef = null; a.draftOnly = false;
    return true;
  };
  D.consentKeys = { dismiss: ['allowRemoteDismiss', 'dismissScope'], snooze: ['allowRemoteSnooze', 'snoozeScope'] };
  D.consent = (a, type, on, source) => {
    const [key, scope] = D.consentKeys[type];
    a.consentEpoch = Object.assign({ dismiss: 1, snooze: 1 }, a.consentEpoch);
    a.consentSource = Object.assign({ dismiss: 'snapshot', snooze: 'snapshot' }, a.consentSource);
    if (!!a[key] !== on) { a.consentEpoch[type]++; a.consentSource[type] = source; }
    a[key] = on;
    if (!on) { a[scope] = 'self'; if (a.consentPending) delete a.consentPending[type]; }
    if (on && a.revoke) delete a.revoke[type];
  };
  // 철회 한 건: OFF·SELF·epoch 증가, 나를 대상으로 대기 중인 원격 명령 무효, 오프라인이면 철회 outbox. 화면 갱신은 호출한 쪽에서
  D.revoke = (a, type) => {
    const st = LA.store.s;
    D.consent(a, type, false, 'local-revoke');
    let n = 0;
    (st.remoteEffects || []).forEach((e) => { if (e.alarmId === a.id && e.type === type && e.status === 'pending') { e.status = 'revoked'; n++; } });
    a.revoke = a.revoke || {};
    a.revoke[type] = { at: LA.nowMs(), voided: n, server: st.online ? 'saved' : 'queued' };
    if (!st.online) D.queueRevoke(a, type);
    return n;
  };
  D.applyMember = (target, draft) => {
    const rejected = [];
    ['participating', 'sound', 'snoozeMin'].forEach((k) => { if (k in draft) target[k] = D.copy(draft[k]); });
    // 그룹 알람 참여를 끄면 그 알람의 원격 해제·스누즈 수신 동의도 철회한다(서버 S1 결정). 다시 참여해도 되살아나지 않는다
    const optedOut = target.kind === 'group' && target.participating === false;
    Object.keys(D.consentKeys).forEach((type) => {
      const [key, scope] = D.consentKeys[type];
      if (optedOut) { if (target[key]) D.revoke(target, type); target[scope] = 'self'; return; }
      // 더 최근 철회가 있으면 오래된 편집본의 ON은 허용하지 않는다.
      const fresh = !target.consentEpoch || (draft.consentEpoch && draft.consentEpoch[type] === target.consentEpoch[type]);
      const grant = !!draft[key] && !target[key];
      if (!draft[key] || fresh) {
        D.consent(target, type, !!draft[key], draft[key] ? 'explicit' : 'local-revoke');
        if (grant && !LA.store.s.online) {
          target.consentPending = target.consentPending || {};
          target.consentPending[type] = { epoch: target.consentEpoch[type] };
        }
      } else if (grant) rejected.push(type);
      target[scope] = target[key] ? draft[scope] : 'self';
    });
    target.consentRejected = rejected;
    return rejected;
  };
  // 계정 캐시와 독립인 최소 철회 outbox. 토큰·일정·멤버 정보는 보관하지 않는다.
  // 항목: 원격 수신 동의 철회 {alarmId, type, epoch} · 기기 수신 끄기 {deviceId, type: 'receive'} · 응답 공개 끄기 {groupId, type: 'share'}
  D.accountId = () => LA.store.s.loggedIn && LA.store.s.user ? (LA.store.s.user.id || 'demo-account') : null;
  const enqueue = (entry, same) => {
    const st = LA.store.s, accountId = D.accountId();
    if (!accountId) return;
    st.revokeOutbox = (st.revokeOutbox || []).filter((x) => !(x.accountId === accountId && same(x)));
    st.revokeOutbox.push(Object.assign({ accountId }, entry));
  };
  D.queueRevoke = (a, type) => {
    if (a.owner === 'local') return;
    enqueue({ alarmId: a.id, type, epoch: a.consentEpoch[type] }, (x) => x.alarmId === a.id && x.type === type);
  };
  D.queueDeviceOff = (d) => enqueue({ deviceId: d.id, type: 'receive' }, (x) => x.deviceId === d.id);
  D.queueShareOff = (g) => enqueue({ groupId: g.id, type: 'share' }, (x) => x.groupId === g.id && x.type === 'share');
  D.pendingOff = (key, id) => { const accountId = D.accountId(); return (LA.store.s.revokeOutbox || []).some((x) => x.accountId === accountId && x[key] === id); };
  // 서버 CAS 거절: 서버가 돌려준 최신 snapshot(값·epoch)을 그대로 채택하고 출처는 snapshot. 시안은 서버 값 OFF(다른 경로 철회)만 재현한다
  D.adoptSnapshot = (a, type, server) => {
    const [key, scope] = D.consentKeys[type];
    a[key] = !!server.on;
    if (!server.on) a[scope] = 'self';
    a.consentEpoch = Object.assign({ dismiss: 1, snooze: 1 }, a.consentEpoch, { [type]: server.epoch });
    a.consentSource = Object.assign({ dismiss: 'snapshot', snooze: 'snapshot' }, a.consentSource, { [type]: 'snapshot' });
    if (a.consentPending) delete a.consentPending[type];
  };
  D.captureRevokes = () => {
    LA.store.s.alarms.forEach((a) => Object.keys(a.revoke || {}).forEach((type) => {
      if (a.revoke[type].server === 'queued') D.queueRevoke(a, type);
    }));
  };
  D.flushRevokes = () => {
    const st = LA.store.s, accountId = D.accountId();
    D.captureRevokes();
    if (!st.online || !accountId) return false;
    // 온라인 접수 결과만 시연. 실제 인증·멱등 전송·ACK는 구현 단계 검증 대상.
    st.revokeOutbox = (st.revokeOutbox || []).filter((x) => {
      if (x.accountId !== accountId) return true;
      const a = x.alarmId && LA.alarm(x.alarmId);
      if (a && a.revoke && a.revoke[x.type]) a.revoke[x.type].server = 'applied';
      return false; // 기기 수신 끄기·응답 공개 끄기는 이미 로컬에 반영돼 있어 접수만 하면 된다
    });
    return true;
  };
})();
