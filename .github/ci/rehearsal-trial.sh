#!/usr/bin/env bash
# CI trial of deploy/rehearsal/data-rehearsal.sh (G8, docs/server-go-plan.md 4.2) on a stand-in for the A1 VM's layout, run
# by the image job after the Go smoke: .github/ci/rehearsal-trial.sh <go image> <kotlin image>
#   - a compose-labelled project `rtrial` with what the script reads on the VM: postgres (postgres:17.5-bookworm, as
#     compose.oracle.yaml), the Kotlin server as "production" (it migrates to V13, as there), and a backup container whose
#     /backups gets a daily dump from deploy/backup/backup-once.sh; a base dir with .env and firebase.env (a made-up
#     service account, no key)
#   - data made through the Kotlin API: four people, personal alarms, a group with a group alarm and its participations;
#     one person's display zone is SystemV/EST5, which Kotlin accepts and Go does not read (server-go/README 알려진 차이 17)
#   - then the script, as on the VM, and checks of what it printed: V13, the zone verdicts (SystemV/EST5 unknown), no
#     SNOOZED row without an end, the reads equal except that one person's rendered ones (plan, today, ring-plan, group
#     occurrences: kotlin 200 / go 400 INVALID_REQUEST, as Go's prefs refuses the zone), a
#     housekeeping run, the credential type, the cleanup and the "production" checks; and of what it left: no database,
#     container or work dir, and a log without the people's subjects or the database password.
#   - then the script twice more, interrupted as an operator would be: a Ctrl-C (SIGINT to its whole process group, as a
#     terminal sends it, and a second one during the cleanup) once both servers are up, and a dropped ssh (SIGHUP to the
#     group) during the housekeeping step; each must end 130 / 129 with its cleanup run to the end, in the output and in
#     its log, and leave nothing.
set -Eeuo pipefail

go_image=${1:?usage: rehearsal-trial.sh <go image> <kotlin image>}
kotlin_image=${2:?usage: rehearsal-trial.sh <go image> <kotlin image>}
project=rtrial
net=${project}_default
here=$(cd "$(dirname "$0")/../.." && pwd)
base=$(mktemp -d)
pw=$(python3 -I -c 'import secrets; print(secrets.token_hex(16))')
tag="letsalarm-server-go:$(printf '%s' "${GITHUB_SHA:-000000000000}" | cut -c1-12)"
# (REHEARSAL_TRIAL_SCRIPT: another copy of the script, with compare_reads.py next to it, e.g. an older one a check should fail)
script=${REHEARSAL_TRIAL_SCRIPT:-$here/deploy/rehearsal/data-rehearsal.sh}

fail() { echo "rehearsal trial: $*" >&2; exit 1; }
cleanup() {
  set +e
  docker rm -fv "$project-server-1" "$project-backup-1" "$project-postgres-1" >/dev/null 2>&1
  docker rm -f $(docker ps -aq --filter label=larmu.rehearsal=g8) >/dev/null 2>&1
  docker volume rm "${project}_backups" >/dev/null 2>&1
  docker network rm "$net" >/dev/null 2>&1
  rm -rf "$base"
}
trap cleanup EXIT

labels() { echo --label "com.docker.compose.project=$project" --label "com.docker.compose.service=$1"; }

docker network create "$net" >/dev/null
# shellcheck disable=SC2046
docker run -d --name "$project-postgres-1" --network "$net" --network-alias postgres $(labels postgres) \
  -e POSTGRES_DB=alarm -e POSTGRES_USER=alarm -e POSTGRES_PASSWORD="$pw" postgres:17.5-bookworm >/dev/null
for _ in $(seq 60); do docker exec "$project-postgres-1" pg_isready -U alarm -d alarm >/dev/null 2>&1 && break; sleep 1; done
# shellcheck disable=SC2046
docker run -d --name "$project-server-1" --network "$net" $(labels server) \
  -e JDBC_URL=jdbc:postgresql://postgres:5432/alarm -e DB_USER=alarm -e DB_PASSWORD="$pw" -e SERVER_HOST=0.0.0.0 \
  -e AUTH_VERIFIER=dev-insecure -e PUSH_SENDER=disabled -e WORKER_ENABLED=false "$kotlin_image" >/dev/null
kotlin="http://$(docker inspect -f "{{(index .NetworkSettings.Networks \"$net\").IPAddress}}" "$project-server-1"):8080"

# The people and their data, through the Kotlin API (the bodies of server-go/cmd/loadgen).
python3 -I - "$kotlin" <<'EOF'
import json, sys, time, urllib.error, urllib.request, uuid
base = sys.argv[1] + '/api/v1'
for _ in range(180):
    try:
        with urllib.request.urlopen(sys.argv[1] + '/api/health/ready', timeout=2) as r:
            if r.status == 200:
                break
    except Exception:
        pass
    time.sleep(1)
else:
    sys.exit('the Kotlin server did not become ready')

def call(method, path, body=None, token=None, n=0, want=(200, 201)):
    h = {'Content-Type': 'application/json', 'X-Forwarded-For': f'10.77.0.{n + 1}'}
    if token:
        h['Authorization'] = 'Bearer ' + token
    if method != 'GET' and not path.startswith('/account/enroll') and path != '/devices':
        h['Idempotency-Key'] = 'trial-' + uuid.uuid4().hex
    req = urllib.request.Request(base + path, data=json.dumps(body).encode() if body is not None else None, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            status, raw = r.status, r.read()
    except urllib.error.HTTPError as e:
        status, raw = e.code, e.read()
    if status not in want:
        sys.exit(f'{method} {path}: {status} {raw[:300]!r}')
    return status, json.loads(raw) if raw else None

start = time.strftime('%Y-%m-%d', time.gmtime(time.time() + 86400))
def schedule(minute, zone='Asia/Seoul'):
    return {'localTime': f'{6 + minute // 60 % 12:02d}:{minute % 60:02d}', 'weekdays': 127, 'zoneId': zone, 'startDate': start}

people = []
for n in range(4):
    sub = f'trial-user-{n}'
    zone = 'SystemV/EST5' if n == 3 else 'Asia/Seoul'
    call('POST', '/account/enroll', {'idToken': 'dev:' + sub, 'termsVersion': 'terms-2026-10', 'privacyVersion': 'privacy-2026-10',
         'displayName': f'Trial {n}', 'uiLanguage': 'ko', 'formatLocale': 'ko-KR', 'displayZoneId': zone}, n=n)
    _, a = call('POST', '/devices', {'idToken': 'dev:' + sub, 'installationId': f'trial-inst-{n}', 'platform': 'ANDROID',
                'planAlgorithmVersion': 1, 'schemaVersion': 1, 'alarmEnabled': True, 'pushToken': f'trial-push-token-{n:04d}'}, n=n)
    token = a['session']['sessionToken']
    people.append(token)
    for k in range(2):
        call('POST', '/alarms', {'scope': 'PERSONAL', 'title': f'Personal {k}', 'schedule': schedule(n * 2 + k)}, token, n)
owner = people[0]
_, g = call('POST', '/groups', {'name': 'Trial group'}, owner)
gid = g.get('groupId') or g['group']['groupId']
_, inv = call('POST', f'/groups/{gid}/invites', {'maxUses': 3}, owner)
for n in (1, 2, 3):
    call('POST', '/invites/accept', {'token': inv['token']}, people[n], n)
_, al = call('POST', '/alarms', {'scope': 'GROUP', 'groupId': gid, 'title': 'Group 0', 'schedule': schedule(30)}, owner)
aid = al['definition']['alarmId']
for n in (1, 2):
    body = {'optedIn': True, 'snoozeMinutes': 5, 'dismissScope': 'SELF_DEVICES', 'snoozeScope': 'SELF_DEVICES',
            'allowRemoteDismiss': False, 'allowRemoteSnooze': False, 'baseRevision': '0'}
    status, a = call('PUT', f'/alarms/{aid}/participation', body, people[n], n, want=(200, 409))
    if status == 409:
        body['baseRevision'] = a['currentRevision']
        call('PUT', f'/alarms/{aid}/participation', body, people[n], n)
print('rehearsal trial: 4 people, 8 personal alarms, a group of 4 with a group alarm and 2 participations')
EOF

# The daily dump, as the backup service makes it.
# shellcheck disable=SC2046
docker run -d --name "$project-backup-1" --network "$net" $(labels backup) -v "${project}_backups:/backups" \
  -v "$here/deploy/backup:/scripts:ro" -e PGHOST=postgres -e PGUSER=alarm -e PGDATABASE=alarm -e PGPASSWORD="$pw" \
  --entrypoint sleep postgres:17.5-bookworm infinity >/dev/null
docker exec "$project-backup-1" sh /scripts/backup-once.sh

# The VM's base dir.
mkdir -p "$base/letsalarm"
printf 'DB_NAME=alarm\nDB_USER=alarm\nDB_PASSWORD=%s\nSERVER_IMAGE=%s\n' "$pw" "$kotlin_image" > "$base/letsalarm/.env"
cred=$(python3 -I -c 'import base64, json; print(base64.b64encode(json.dumps({"type": "service_account", "project_id": "trial",
  "private_key": "-----BEGIN PRIVATE KEY-----\nnot a key\n-----END PRIVATE KEY-----\n", "client_email": "trial@example.invalid"}).encode()).decode())')
printf 'AUTH_VERIFIER=firebase\nPUSH_SENDER=fcm\nFIREBASE_PROJECT_ID=trial\nFIREBASE_CREDENTIALS_B64=%s\n' "$cred" > "$base/letsalarm/firebase.env"

docker tag "$go_image" "$tag"
id=$(docker image inspect -f '{{.Id}}' "$tag")
set +e
REHEARSAL_BASE="$base/letsalarm" REHEARSAL_PROJECT=$project REHEARSAL_HOUSEKEEPING_RUNS=1 \
  "$script" "$tag" "$id" > "$base/out.txt" 2>&1
rc=$?
set -e
cat "$base/out.txt"
[ "$rc" = 1 ] || fail "the script ended $rc; want 1 (the SystemV/EST5 person's rendered reads differ)"

out=$base/out.txt
expect() { grep -qE -- "$1" "$out" || fail "missing in the output: $1"; }
expect 'restored into alarm_rehearsal: Flyway V13'
expect '^  users ACTIVE 4$'
expect "^  user: 2 names, rows by verdict ok 3, unknown 1$"
expect "^    unknown: 'SystemV/EST5' x1$"
expect '^  live alarm: 1 names, rows by verdict ok 9$'
expect ' rows: 0$'
expect '"msg":"tzdb","source":"/app/zoneinfo.zip"'
expect '^users: 4 active, 4 compared$'
expect '^read plan: 8 reads, 6 same, 2 differ$'
expect '^  status kotlin 200 / go 400 INVALID_REQUEST: 2$'
expect '^read today: 8 reads, 6 same, 2 differ$'
expect '^read ring-plan: 8 reads, 6 same, 2 differ$'
expect '^read group occurrences: 8 reads, 6 same, 2 differ$'
expect '^read alarms: 8 reads, 8 same, 0 differ$'
expect '^read group: 8 reads, 8 same, 0 differ$'
expect 'read comparison exit 1 '
others=$(grep -E '^read ' "$out" | grep -vE '^read (plan|today|ring-plan|group occurrences):' | grep -vc ', 0 differ$' || true)
[ "$others" = 0 ] || fail "$others other reads differ"
grep -qE '^  differs ' "$out" && fail "a read differs in its body"
expect 'letsalarm-rehearsal-kotlin: now '
expect 'letsalarm-rehearsal-go: now '
expect '"msg":"housekeeping","changed"'
expect 'housekeeping runs [1-9][0-9]* \(want 1\), error lines 0 \(want 0\)'
expect '^  type=service_account; fields present: project_id, private_key, client_email$'
expect 'cleanup check: no rehearsal container, no database alarm_rehearsal, no work dir'
expect 'production check: containers \(ID, start, restarts\) and the alarm Flyway history unchanged'

# What it left.
left_behind() {  # <run>
  [ -z "$(docker ps -aq --filter label=larmu.rehearsal=g8)" ] || fail "$1: a rehearsal container is left"
  [ -z "$(docker exec "$project-postgres-1" psql -XAt -U alarm -d postgres -c "SELECT 1 FROM pg_database WHERE datname = 'alarm_rehearsal'")" ] \
    || fail "$1: alarm_rehearsal is left"
  [ -z "$(find "$base/letsalarm" -maxdepth 1 -name 'rehearsal-work.*')" ] || fail "$1: a work dir is left"
}
log_of() { sed -n 's/^[0-9:]* G8 data rehearsal; log //p;T;q' "$1"; }  # the run's log, from its first line
left_behind "the run"
log=$(log_of "$out")
[ -s "$log" ] || fail "no log"
grep -q 'trial-user-' "$log" && fail "the log has a subject"
grep -qF "$pw" "$log" && fail "the log has the database password"
grep -q 'not a key\|trial@example' "$log" && fail "the log has the credential"

# Interrupted: the script in its own process group (set -m), as a terminal's foreground job is (without job control bash
# would start it with SIGINT ignored), then the signal to the whole group, the tee of its log included.
interrupted() {  # <signal> <its exit status> <when: a function true once it is time> [env for the script...]
  local sig=$1 want=$2 when=$3 run=$base/$1.txt pid rc log line
  shift 3
  set -m
  env REHEARSAL_BASE="$base/letsalarm" REHEARSAL_PROJECT=$project "$@" "$script" "$tag" "$id" > "$run" 2>&1 < /dev/null &
  pid=$!
  set +m
  for _ in $(seq 600); do "$when" "$run" && break; kill -0 "$pid" 2>/dev/null || break; sleep 1; done
  "$when" "$run" || { cat "$run"; fail "$sig: the script ended before it was time to send it"; }
  kill -"$sig" -- "-$pid"
  if [ "$sig" = INT ]; then  # and a second Ctrl-C while it cleans up (it may be done already)
    for _ in $(seq 100); do grep -qE '^[0-9:]+ cleanup$' "$run" && break; sleep 0.1; done
    kill -INT -- "-$pid" 2>/dev/null || true
  fi
  set +e; wait "$pid"; rc=$?; set -e
  cat "$run"
  [ "$rc" = "$want" ] || fail "$sig: the script ended $rc; want $want (its cleanup cut short?)"
  log=$(log_of "$run")
  [ -s "$log" ] || fail "$sig: no log"
  for line in 'cleanup check: no rehearsal container, no database alarm_rehearsal, no work dir' \
    'production check: containers \(ID, start, restarts\) and the alarm Flyway history unchanged'; do
    grep -qE -- "$line" "$run" || fail "$sig: missing in the output: $line"
    grep -qE -- "$line" "$log" || fail "$sig: missing in its log: $line"
  done
  grep -qE 'done; cleanup follows' "$run" && fail "$sig: the script ran to its end; the signal came too late"
  left_behind "$sig"
}
servers_up() { grep -qE '^[0-9:]+ both servers ready ' "$1"; }  # the copy, both servers and the work dir all there
housekeeping_up() {
  [ "$(docker inspect -f '{{.State.Running}}' letsalarm-rehearsal-housekeeping 2>/dev/null)" = true ]
}
interrupted INT 130 servers_up
interrupted HUP 129 housekeeping_up REHEARSAL_HOUSEKEEPING_RUNS=99

# --cleanup with nothing left is a no-op that still checks.
# (Output kept whole before grep: no `| grep -q` under pipefail, which could cut the script off with SIGPIPE.)
again=$(REHEARSAL_BASE="$base/letsalarm" REHEARSAL_PROJECT=$project "$script" --cleanup 2>&1) \
  || fail "--cleanup ended non-zero: $again"
grep -q 'cleanup check: no rehearsal container' <<< "$again" || fail "--cleanup did not check: $again"
echo "rehearsal trial: ok"
