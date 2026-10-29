#!/usr/bin/env bash
# Local-only smoke + PITR restore rehearsal (PRD 6.7 리허설, 9.1 OCI 복구). NEVER run against oracle-test3.
# Uses its own Compose project (letsalarm-pitr) and port; touches no other container/volume. Secrets are generated into a
# private temp dir and never printed. Prerequisites: images lets-alarm-server:local and lets-alarm-postgres:local, web/dist.
#
# Phases: up → API smoke (dev-insecure auth) → first full backup → writes before T → T → writes/revocation after T →
# WAL switch + archive check → stop app → restore T into a NEW volume → verify → re-apply revocation journal → verify → cleanup.
set -euo pipefail
deploy="$(cd "$(dirname "$0")/.." && pwd)"
project="${PITR_PROJECT:-letsalarm-pitr}"
port="${PITR_PORT:-18088}"
work="$(mktemp -d)"; chmod 700 "$work"
restored="${project}-restored"
restore_volume="${project}_restore_$(date -u +%Y%m%d%H%M%S)"
log() { printf '%s [pitr] %s\n' "$(date -u +%H:%M:%S)" "$*"; }
rand() { python3 -I -c 'import secrets,sys; print(secrets.token_urlsafe(int(sys.argv[1])))' "$1"; }
cleanup() {
    if [ "${KEEP:-0}" != 1 ]; then
        docker rm -f "$restored" >/dev/null 2>&1 || true
        docker volume rm "$restore_volume" >/dev/null 2>&1 || true
        docker compose -p "$project" --env-file "$work/env" -f "$deploy/compose.yaml" down -v --remove-orphans >/dev/null 2>&1 || true
    fi
    rm -rf "$work"
}
trap cleanup EXIT

umask 077
cat > "$work/env" <<ENV
DB_NAME=alarm
DB_USER=alarm
DB_PASSWORD=$(rand 24)
APP_MASTER_KEY=$(python3 -I -c 'import base64,secrets; print(base64.b64encode(secrets.token_bytes(32)).decode())')
PGBACKREST_CIPHER_PASS=$(rand 32)
AUTH_VERIFIER=dev-insecure
PUSH_SENDER=log
CADDY_BIND_IP=127.0.0.1
CADDY_PORT=$port
WEB_ORIGINS=http://localhost:$port
LARMU_FIREBASE_AUTH_DOMAIN=rehearsal.invalid
WORKER_POLL_SECONDS=5
SERVER_IMAGE=lets-alarm-server:local
POSTGRES_IMAGE=lets-alarm-postgres:local
ENV
grep '^PGBACKREST_CIPHER_PASS=' "$work/env" | sed 's/^PGBACKREST_CIPHER_PASS=/PGBACKREST_REPO1_CIPHER_PASS=/' > "$work/pgbr.env"
echo 'PGBACKREST_PG1_USER=alarm' >> "$work/pgbr.env"
dc() { docker compose -p "$project" --env-file "$work/env" -f "$deploy/compose.yaml" "$@"; }
base="http://127.0.0.1:$port/api/v1"
json() { python3 -I -c 'import json,sys; d=json.load(sys.stdin);
for k in sys.argv[1].split("."): d=d[int(k)] if k.isdigit() else d[k]
print(d)' "$1"; }
req() { # method path [token] [body]
    curl -fsS -X "$1" "$base$2" -H 'Content-Type: application/json' -H "Idempotency-Key: k-$(rand 12)" \
        ${3:+-H "Authorization: Bearer $3"} ${4:+--data "$4"}
}
psql_app() { dc exec -T postgres psql -U alarm -d alarm -XAt -c "$1"; }

t0=$(date +%s)
log "compose up ($project, 127.0.0.1:$port)"
dc up -d --no-build --wait --wait-timeout 240 >/dev/null
log "health: $(curl -fsS "http://127.0.0.1:$port/api/health") / ready: $(curl -fsS "http://127.0.0.1:$port/api/health/ready")"
curl -fsS -o /dev/null "http://127.0.0.1:$port/" && log 'web root via Caddy: 200'

log 'API smoke: enroll → device login → personal+group alarm → participation → sync/snapshot'
enroll='{"idToken":"dev:pitr-owner","age16Confirmed":true,"agePolicyVersion":"2026-10","termsVersion":"1","privacyVersion":"1","displayName":"Owner","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}'
curl -fsS -X POST "$base/account/enroll" -H 'Content-Type: application/json' --data "$enroll" >/dev/null
noage="${enroll/\"age16Confirmed\":true,/}"
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$base/account/enroll" -H 'Content-Type: application/json' --data "${noage/pitr-owner/pitr-minor}")
log "enroll without 16+ confirmation → HTTP $code"
login=$(curl -fsS -X POST "$base/devices" -H 'Content-Type: application/json' \
    --data '{"idToken":"dev:pitr-owner","installationId":"pitr-phone-0001","platform":"ANDROID","alarmEnabled":true,"planAlgorithmVersion":1,"schemaVersion":1,"pushToken":"pitr-fcm-token-0123456789"}')
token=$(printf '%s' "$login" | json session.sessionToken)
schedule='{"localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-10-20"}'
req POST /alarms "$token" "{\"scope\":\"PERSONAL\",\"title\":\"before-target\",\"schedule\":$schedule}" >/dev/null
group=$(req POST /groups "$token" '{"name":"Rehearsal"}' | json groupId)
galarm=$(req POST /alarms "$token" "{\"scope\":\"GROUP\",\"groupId\":\"$group\",\"title\":\"group-before\",\"schedule\":$schedule}" | json definition.alarmId)
req PUT "/alarms/$galarm/participation" "$token" '{"optedIn":true,"snoozeMinutes":5,"dismissScope":"CONSENTED_GROUP","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":true,"allowRemoteSnooze":false,"baseRevision":"0","consentConfirmed":true}' >/dev/null
events=$(curl -fsS "$base/sync?cursor=0" -H "Authorization: Bearer $token" | python3 -I -c 'import json,sys; print(len(json.load(sys.stdin)["events"]))')
cursor=$(curl -fsS "$base/sync/snapshot" -H "Authorization: Bearer $token" | json cursor)
web=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$base/sessions/web" -H 'Content-Type: application/json' -H "Origin: http://localhost:$port" --data '{"idToken":"dev:pitr-owner"}')
log "sync events=$events snapshot cursor=$cursor web session HTTP $web"
dc stats --no-stream --format '{{.Name}} mem={{.MemUsage}} cpu={{.CPUPerc}}' 2>/dev/null | sed 's/^/    /' || docker stats --no-stream --format '{{.Name}} mem={{.MemUsage}}' $(dc ps -q) | sed 's/^/    /'

log 'waiting for stanza + first full backup'
for _ in $(seq 1 90); do
    if dc exec -T pgbackrest pgbackrest --stanza=alarm info --output=json 2>/dev/null | grep -q '"label"'; then break; fi
    sleep 2
done
dc exec -T pgbackrest pgbackrest --stanza=alarm info | sed -n '1,12p' | sed 's/^/    /'
log "pgbackrest sidecar health: $(docker inspect -f '{{.State.Health.Status}}' "$(dc ps -q pgbackrest)") ($(dc exec -T pgbackrest /bin/sh /scripts/pitr-health.sh))"

sleep 2
target=$(psql_app "SELECT to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US') || '+00'")
before=$(psql_app "SELECT count(*) FROM alarms")
log "target time T=$target (alarms at T: $before)"
sleep 2
req POST /alarms "$token" "{\"scope\":\"PERSONAL\",\"title\":\"after-target\",\"schedule\":$schedule}" >/dev/null
req POST "/alarms/$galarm/consents/revoke" "$token" '{"type":"BOTH"}' >/dev/null
log 'after T: one more alarm + consent revocation (journal entry)'
for _ in $(seq 1 45); do
    if dc exec -T server sh -c 'cat /var/lib/letsalarm/revocations/*.jsonl 2>/dev/null' | grep -q CONSENT_REVOKED; then break; fi
    sleep 2
done
log "revocation journal exported to the sink: $(dc exec -T server sh -c 'cat /var/lib/letsalarm/revocations/*.jsonl' | grep -c CONSENT_REVOKED) entry(ies)"
psql_app "SELECT pg_switch_wal()" >/dev/null
dc exec -T pgbackrest pgbackrest --stanza=alarm check >/dev/null && log 'WAL switched and archived (pgbackrest check ok)'

t_incident=$(date +%s)
log 'incident: stopping caddy/server/pgbackrest/postgres (volumes kept)'
dc stop caddy server pgbackrest postgres >/dev/null

log "restore T into a NEW volume $restore_volume"
docker volume create "$restore_volume" >/dev/null
docker run --rm --user postgres --env-file "$work/pgbr.env" \
    -v "$restore_volume:/var/lib/postgresql/data" -v "${project}_pgbackrest_repo:/var/lib/pgbackrest" -v "${project}_pgbackrest_spool:/var/spool/pgbackrest" \
    lets-alarm-postgres:local pgbackrest --stanza=alarm --type=time "--target=$target" --target-action=promote --log-level-console=warn restore
docker run -d --name "$restored" --network "${project}_default" --user postgres --env-file "$work/pgbr.env" \
    -v "$restore_volume:/var/lib/postgresql/data" -v "${project}_pgbackrest_repo:/var/lib/pgbackrest" -v "${project}_pgbackrest_spool:/var/spool/pgbackrest" \
    lets-alarm-postgres:local postgres -c archive_mode=off -c max_connections=32 >/dev/null
for _ in $(seq 1 90); do
    if [ "$(docker exec "$restored" psql -U alarm -d alarm -XAt -c 'SELECT NOT pg_is_in_recovery()' 2>/dev/null || true)" = t ]; then break; fi
    if [ "$(docker inspect -f '{{.State.Running}}' "$restored")" != true ]; then docker logs --tail 20 "$restored" >&2; exit 1; fi
    sleep 2
done
t_restored=$(date +%s)
rq() { docker exec "$restored" psql -U alarm -d alarm -XAt -c "$1"; }
log "restored: alarms=$(rq 'SELECT count(*) FROM alarms') before-target=$(rq "SELECT count(*) FROM alarms WHERE title='before-target'") after-target=$(rq "SELECT count(*) FROM alarms WHERE title='after-target'")"
log "restored consent before re-apply: allow_remote_dismiss=$(rq "SELECT allow_remote_dismiss FROM participations WHERE alarm_id='$galarm'")"

log 're-applying the external revocation journal (server reapply-revocations)'
docker run --rm --network "${project}_default" --env-file "$work/env" \
    -e JDBC_URL="jdbc:postgresql://$restored:5432/alarm" -e AUTH_VERIFIER=disabled -e PUSH_SENDER=disabled \
    -v "${project}_revocations:/var/lib/letsalarm/revocations:ro" \
    lets-alarm-server:local reapply-revocations /var/lib/letsalarm/revocations 2>&1 | { grep -E 'reapplied|ERROR' || true; } | sed 's/^/    /'
log "after re-apply: allow_remote_dismiss=$(rq "SELECT allow_remote_dismiss FROM participations WHERE alarm_id='$galarm'") dismiss_consent_epoch=$(rq "SELECT dismiss_consent_epoch FROM participations WHERE alarm_id='$galarm'")"

log 'starting a new sync generation (server start-sync-generation --after-restore, once right after the restore; S1-d7)'
# The output is kept whole: a refusal (usage, missing --after-restore) or a failure is shown as the command said it, not filtered
# away (s1d7 review, low).
if ! generation_out=$(docker run --rm --network "${project}_default" --env-file "$work/env" \
    -e JDBC_URL="jdbc:postgresql://$restored:5432/alarm" -e AUTH_VERIFIER=disabled -e PUSH_SENDER=disabled \
    -v "${project}_revocations:/var/lib/letsalarm/revocations" \
    lets-alarm-server:local start-sync-generation /var/lib/letsalarm/revocations --after-restore 2>&1); then
    log 'start-sync-generation refused or failed:'
    printf '%s\n' "$generation_out" | grep -vE '^[[:space:]]+at |^[[:space:]]*\.\.\. [0-9]+ more' | sed 's/^/    /' >&2
    exit 1
fi
# A success that printed neither line (another log level, a reworded message) warns instead of ending silently through pipefail.
if ! printf '%s\n' "$generation_out" | grep -E 'start-sync-generation:|sync generation started' | sed 's/^/    /'; then
    log 'WARN: start-sync-generation exited 0 but printed no "sync generation started" line'
fi
log "after the new generation: min(event_seq >> 40)=$(rq 'SELECT COALESCE(min(event_seq >> 40), 0) FROM users')"
log "timings: up→incident $((t_incident - t0))s, incident→restored+promoted $((t_restored - t_incident))s"
log 'PASS criteria: before-target=1, after-target=0, allow_remote_dismiss f after re-apply, min(event_seq >> 40) >= 1 after the new generation'
