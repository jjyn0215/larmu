#!/usr/bin/env python3
"""
Synthetic API traffic for the upgrade/rollback rehearsal (docs/deploy-plan.md 2.4): `python3 -I driver.py <phase> <state.json>`.
Talks to one server (REHEARSAL_BASE, e.g. http://127.0.0.1:28080) with AUTH_VERIFIER=dev-insecure (`dev:<subject>` tokens).
Every phase prints `ok <what>` lines and exits non-zero at the first unexpected answer, naming it. Tokens, cookies and keys stay
in the state file of the run's private work directory; nothing secret is printed.
"""
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

BASE = os.environ['REHEARSAL_BASE']
API = BASE + '/api/v1'
ORIGIN = BASE
SCHEDULE = {'localTime': '07:00', 'weekdays': 127, 'zoneId': 'Asia/Seoul', 'startDate': '2026-10-20'}


class Fail(Exception):
    pass


def call(method, path, body=None, token=None, web=None, key=None, headers=None):
    """One request. [web] is a browser dict {cookie, csrf}; [key] an Idempotency-Key. Returns (status, json-or-text, headers)."""
    h = {'Accept': 'application/json'}
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        h['Content-Type'] = 'application/json'
    if token:
        h['Authorization'] = 'Bearer ' + token
    if web is not None:
        h['Origin'] = ORIGIN
        if web.get('cookie'):
            h['Cookie'] = web['cookie']
        if web.get('csrf') and method != 'GET':
            h['X-CSRF-Token'] = web['csrf']
    if key:
        h['Idempotency-Key'] = key
    h.update(headers or {})
    req = urllib.request.Request(API + path if path.startswith('/') else path, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            status, raw, rh = r.status, r.read().decode(), r.headers
    except urllib.error.HTTPError as e:
        status, raw, rh = e.code, e.read().decode(), e.headers
    try:
        parsed = json.loads(raw) if raw else None
    except ValueError:
        parsed = raw
    return status, parsed, rh


def expect(what, got, *codes):
    status = got[0]
    if status not in codes:
        raise Fail(f'{what}: HTTP {status}, expected {codes}: {str(got[1])[:300]}')
    print(f'ok {what} ({status})')
    return got[1]


def k():
    return str(uuid.uuid4())


def enroll(sub, name):
    body = {'idToken': f'dev:{sub}', 'age16Confirmed': True, 'agePolicyVersion': '2026-10', 'termsVersion': '1',
            'privacyVersion': '1', 'displayName': name, 'uiLanguage': 'ko', 'formatLocale': 'ko-KR', 'displayZoneId': 'Asia/Seoul'}
    return expect(f'enroll {sub}', call('POST', '/account/enroll', body), 200, 201)


def device(sub, install, push=None):
    body = {'idToken': f'dev:{sub}', 'installationId': install, 'platform': 'ANDROID', 'alarmEnabled': True,
            'planAlgorithmVersion': 1, 'schemaVersion': 1}
    if push:
        body['pushToken'] = push
    r = expect(f'device login {install}', call('POST', '/devices', body), 200, 201)
    return {'token': r['session']['sessionToken'], 'deviceId': r['device']['deviceId'], 'userId': r['session']['userId']}


def web_login(sub, name=None):
    body = {'idToken': f'dev:{sub}'}
    if name:
        body['deviceName'] = name
    status, r, rh = call('POST', '/sessions/web', body, web={})
    if status not in (200, 201):
        raise Fail(f'web login {sub}: HTTP {status}: {str(r)[:300]}')
    cookies = [c.split(';', 1)[0] for c in rh.get_all('Set-Cookie') or []]
    print(f'ok web login {sub} ({status}) replaced={r.get("replacedWebSessions", 0)}')
    return {'cookie': '; '.join(cookies), 'csrf': r['csrfToken'], 'deviceId': r['deviceId'], 'replaced': r.get('replacedWebSessions', 0)}


def alarm_create(tok, title, group=None):
    body = {'scope': 'GROUP' if group else 'PERSONAL', 'title': title, 'schedule': SCHEDULE}
    if group:
        body['groupId'] = group
    r = expect(f'alarm create {title}', call('POST', '/alarms', body, token=tok, key=k()), 200, 201)
    return r['definition']['alarmId']


def alarm_edit(tok, alarm, title):
    cur = expect(f'alarm read {alarm[:8]}', call('GET', f'/alarms/{alarm}', token=tok), 200)
    body = {'title': title, 'schedule': SCHEDULE, 'baseRevision': cur['definition']['revision']}
    expect(f'alarm edit → {title}', call('PATCH', f'/alarms/{alarm}', body, token=tok, key=k()), 200)


def group_get(tok, gid):
    """The group itself (GET /groups/{id} answers {group, members})."""
    return expect(f'group read {gid[:8]}', call('GET', f'/groups/{gid}', token=tok), 200)['group']


def smoke(s, label):
    """Reads every signed-in user can make; the same on both servers."""
    a = s['a']['token']
    expect(f'{label}: health/ready', call('GET', BASE + '/api/health/ready'), 200)
    groups = expect(f'{label}: A groups', call('GET', '/groups', token=a), 200)
    alarms = expect(f'{label}: A alarms', call('GET', '/alarms', token=a), 200)
    devices = expect(f'{label}: A devices', call('GET', '/devices', token=a), 200)
    expect(f'{label}: A sync snapshot', call('GET', '/sync/snapshot', token=a), 200)
    expect(f'{label}: B groups', call('GET', '/groups', token=s['b']['token']), 200)
    def n(x):
        if isinstance(x, list):
            return len(x)
        lists = [v for v in (x or {}).values() if isinstance(v, list)] if isinstance(x, dict) else []
        return len(lists[0]) if lists else '?'
    print(f'ok {label}: counts groups={n(groups)} alarms={n(alarms)} devices={n(devices)}')
    return devices


def replay_invite(s, label, sealed_body_expected=False):
    """The same invite request with the same Idempotency-Key: the receipt's answer, not a new invite."""
    st, body, rh = call('POST', f'/groups/{s["g1"]}/invites', s['i2_body'], token=s['a']['token'], key=s['i2_key'])
    if sealed_body_expected:
        # Old code that does not know sealing hands the stored text back as is (docs/deploy-plan.md 4.2, s1-verification 13.3).
        if not (isinstance(body, str) and body.startswith('sealed:v1:')):
            raise Fail(f'{label}: expected the raw sealed body from old code, got HTTP {st}: {str(body)[:80]}')
        print(f'ok {label}: old code replays the sealed text as the body (HTTP {st}) — why unseal-receipts is needed')
        return
    if st not in (200, 201) or not isinstance(body, dict) or body.get('token') != s['i2_token']:
        raise Fail(f'{label}: invite replay HTTP {st}, same token={isinstance(body, dict) and body.get("token") == s["i2_token"]}')
    print(f'ok {label}: invite replay gives the same token (HTTP {st}, Idempotency-Replayed={rh.get("Idempotency-Replayed")})')


def seed(s):
    """Phase 1 on the old server (Flyway V1·V2): users, groups, alarms, participation and consent, invites, a deletion request."""
    for sub, name in [('a', '지민'), ('b', '민아'), ('c', '태오'), ('d', '서윤'), ('e', '도윤')]:
        enroll(f'rehearsal-{sub}', name)
    s['a'] = device('rehearsal-a', 'reh-a-phone-1', push='reh-fcm-token-a-0123456789')
    s['a2'] = device('rehearsal-a', 'reh-a-phone-2')
    s['b'] = device('rehearsal-b', 'reh-b-phone-1', push='reh-fcm-token-b-0123456789')
    s['c'] = device('rehearsal-c', 'reh-c-phone-1')
    s['d'] = device('rehearsal-d', 'reh-d-phone-1')
    a, b, c = s['a']['token'], s['b']['token'], s['c']['token']
    s['p1'] = alarm_create(a, '출근')
    s['p2'] = alarm_create(a, '운동')
    s['g1'] = expect('group create G1', call('POST', '/groups', {'name': '리허설 크루'}, token=a, key=k()), 200, 201)['groupId']
    s['g2'] = expect('group create G2', call('POST', '/groups', {'name': '토요 러닝'}, token=a, key=k()), 200, 201)['groupId']
    s['ga1'] = alarm_create(a, '그룹 기상', group=s['g1'])
    inv1 = expect('invite I1 (secret in the receipt)', call('POST', f'/groups/{s["g1"]}/invites', {'ttlHours': 168, 'maxUses': 5}, token=a, key=k()), 200, 201)
    expect('B joins G1', call('POST', '/invites/accept', {'token': inv1['token']}, token=b, key=k()), 200)
    expect('C joins G1', call('POST', '/invites/accept', {'token': inv1['token']}, token=c, key=k()), 200)
    inv3 = expect('invite I3 on G2', call('POST', f'/groups/{s["g2"]}/invites', {'ttlHours': 168, 'maxUses': 2}, token=a, key=k()), 200, 201)
    expect('B joins G2', call('POST', '/invites/accept', {'token': inv3['token']}, token=b, key=k()), 200)
    # An unused invite whose receipt is replayed later (sealed by the new server, opened again, unsealed for the old one).
    s['i2_key'], s['i2_body'] = k(), {'ttlHours': 168, 'maxUses': 1}
    s['i2_token'] = expect('invite I2 (kept for replay)', call('POST', f'/groups/{s["g1"]}/invites', s['i2_body'], token=a, key=s['i2_key']), 200, 201)['token']
    part = {'optedIn': True, 'snoozeMinutes': 5, 'dismissScope': 'CONSENTED_GROUP', 'snoozeScope': 'SELF_DEVICES', 'allowRemoteDismiss': True,
            'allowRemoteSnooze': False, 'baseRevision': '0', 'consentConfirmed': True}
    expect('B opts in to GA1 with remote-dismiss consent', call('PUT', f'/alarms/{s["ga1"]}/participation', part, token=b, key=k()), 200)
    expect('A makes B an Admin of G1', call('PATCH', f'/groups/{s["g1"]}/members/{s["b"]["userId"]}', {'role': 'ADMIN'}, token=a, key=k()), 200)
    expect('C signs in again (recent sign-in)', call('POST', '/sessions/reauth', {'idToken': 'dev:rehearsal-c'}, token=c), 200)
    job = expect('C requests account deletion (status token in the receipt)', call('POST', '/account/deletion', {'confirm': True}, token=c, key=k()), 202)
    s['del_job'], s['del_token'] = job['jobId'], job['statusToken']
    s['e_web'] = [web_login('rehearsal-e'), web_login('rehearsal-e')]  # two browsers: no cap on this server
    smoke(s, 'seed')


def upgraded(s):
    """Phase 2 on the new server (V5): sealed receipts still replay, V4/V5 data the rollback has to live with."""
    smoke(s, 'new')
    replay_invite(s, 'new')
    expect('D joins G1 with the replayed token', call('POST', '/invites/accept', {'token': s['i2_token']}, token=s['d']['token'], key=k()), 200)
    st, body, _ = call('GET', f'/account/deletion/{s["del_job"]}', headers={'X-Deletion-Token': s['del_token']})
    expect('deletion status with the status token', (st, body, None), 200)
    a = s['a']['token']
    expect('A names its phone (V4 devices.display_name)', call('PATCH', f'/devices/{s["a"]["deviceId"]}', {'displayName': 'A 리허설 폰'}, token=a, key=k()), 200)
    g1 = group_get(a, s['g1'])
    expect('A colours G1 (V4 groups.color)', call('PATCH', f'/groups/{s["g1"]}', {'name': g1['name'], 'baseRevision': g1['revision'], 'color': 3}, token=a, key=k()), 200)
    expect('A hands G2 to B (V4 owner change)', call('PATCH', f'/groups/{s["g2"]}/members/{s["b"]["userId"]}', {'role': 'OWNER'}, token=a, key=k()), 200)
    alarm_edit(s['b']['token'], s['ga1'], '그룹 기상(B 수정)')  # V4 alarms.updated_by = B
    e3 = web_login('rehearsal-e', name='Chrome · Linux')
    if e3['replaced'] != 2:
        raise Fail(f'new web sign-in replaced {e3["replaced"]} sessions, expected 2 (FREE: one web session)')
    st, body, _ = call('GET', '/groups', web=s['e_web'][0])
    if st != 401 or (body or {}).get('code') != 'SESSION_REVOKED':
        raise Fail(f'replaced web session: HTTP {st} {body}')
    print('ok an older web session answers 401 SESSION_REVOKED')
    expect('E rings in this browser (V5 ringer)', call('PUT', f'/devices/{e3["deviceId"]}/ringer', {'enabled': True}, web=e3, key=k()), 200)
    expect('E reads its ring plan', call('GET', '/ring-plan', web=e3), 200)
    s['e_web3'] = e3
    devices = expect('A devices (limit)', call('GET', '/devices', token=a), 200)
    print(f'ok alarmDeviceLimit={devices.get("alarmDeviceLimit")} activeAlarmDevices={devices.get("activeAlarmDevices")}')


def old_negative(s):
    """Control, before the plan's rollback steps: the old server on the new data without unsealing or the ringer cleanup."""
    replay_invite(s, 'old, not unsealed', sealed_body_expected=True)
    st, body, _ = call('POST', '/sessions/revoke', {}, web=s['e_web3'], key=k())
    print(f'ok old, ringer not cleared: signing out the ringing browser → HTTP {st} {str(body)[:120]}')
    s['negative_logout_status'] = st


def rolled_back(s):
    """Phase 3 on the old server after the plan's steps (unseal-receipts, ringer cleanup): reads, a replay, writes in the window."""
    smoke(s, 'old')
    replay_invite(s, 'old')
    a, b = s['a']['token'], s['b']['token']
    alarm_edit(a, s['ga1'], '그룹 기상(롤백 중 A 수정)')   # updated_by still says B: stale
    alarm_edit(a, s['p1'], '출근(롤백 중)')
    s['ga2'] = alarm_create(a, '롤백 중 그룹 알람', group=s['g1'])  # revision 1, updated_by NULL under old code
    g2 = group_get(b, s['g2'])
    expect('B renames G2 (old code: only groups.updated_at)', call('PATCH', f'/groups/{s["g2"]}', {'name': '토요 러닝(롤백 중)', 'baseRevision': g2['revision']}, token=b, key=k()), 200)
    if s.get('negative_logout_status') == 204:
        print('ok (the control already signed the ringing browser out)')
    else:
        st, body, _ = call('POST', '/sessions/revoke', {}, web=s['e_web3'], key=k())
        expect('E signs the ringing browser out (ringer cleared beforehand)', (st, body, None), 204)
    s['e_web_old'] = [web_login('rehearsal-e'), web_login('rehearsal-e')]  # no cap on old code


def reupgraded(s):
    """Phase 4 on the new server again, after the re-upgrade cleanup SQL."""
    smoke(s, 'new again')
    replay_invite(s, 'new again')
    e = web_login('rehearsal-e', name='Chrome · Linux')
    print(f'ok first web sign-in after re-upgrade replaced {e["replaced"]} session(s)')
    st, body, _ = call('GET', '/ring-plan', web=e)
    if st != 403 or (body or {}).get('code') != 'RINGER_NOT_ENABLED':
        raise Fail(f'ring plan before turning ringing on again: HTTP {st} {body}')
    print('ok ring plan 403 RINGER_NOT_ENABLED until ringing is turned on again')
    expect('E turns ringing on again', call('PUT', f'/devices/{e["deviceId"]}/ringer', {'enabled': True}, web=e, key=k()), 200)
    expect('E reads its ring plan', call('GET', '/ring-plan', web=e), 200)


def schema_back(s):
    """Phase 5 on the old server after the schema rollback to V2."""
    smoke(s, 'old on V2')
    replay_invite(s, 'old on V2')


PHASES = {'seed': seed, 'upgraded': upgraded, 'old-negative': old_negative, 'rolled-back': rolled_back,
          'reupgraded': reupgraded, 'schema-back': schema_back, 'smoke': lambda s: smoke(s, 'smoke')}

if __name__ == '__main__':
    phase, path = sys.argv[1], sys.argv[2]
    state = json.load(open(path)) if os.path.exists(path) else {}
    try:
        PHASES[phase](state)
    except Fail as e:
        print(f'FAIL {phase}: {e}')
        sys.exit(1)
    finally:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, 'w') as f:
            json.dump(state, f)
