#!/usr/bin/env bash
# Local upgrade/rollback rehearsal of docs/deploy-plan.md (2.4). NEVER run against oracle-test3.
#   old server (Flyway V1·V2, the code closest to production) → new server (V3·V4·V5, receipts sealed)
#   → the plan's code-only rollback (stop, unseal-receipts, ringer cleanup, old server) → re-upgrade (cleanup SQL, new server)
#   → with --schema: the schema rollback to V2 (and the new server once more on top of it).
# Synthetic data only (driver.py, AUTH_VERIFIER=dev-insecure) and a fresh master key; its own PostgreSQL container
# `larmu-rehearsal-pg` (the production image digest) on 127.0.0.1:$PG_PORT, removed at the end with its anonymous volume.
# Servers are installDist JVMs on 127.0.0.1:$PORT. Run through larmu-heavy.
#   upgrade-rollback.sh <old installDist dir> <new installDist dir> [--schema]
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
old="$(cd "$1" && pwd)"; new="$(cd "$2" && pwd)"; schema="${3:-}"
pg=larmu-rehearsal-pg; pg_port="${PG_PORT:-25432}"; port="${PORT:-28080}"
pg_image='postgres:17.5-bookworm@sha256:fbcea1bd13b6a882cd6caa6b58db3ae5c102efe50ec625b3e2a5cbc50db5bfe4'
work="$(mktemp -d "$HOME/larmu-rehearsal-run.XXXXXX")"; chmod 700 "$work"
state="$work/state.json"; pid=""; t_start=$(date +%s)
log() { printf '%s [rehearsal %4ss] %s\n' "$(date -u +%H:%M:%S)" "$(( $(date +%s) - t_start ))" "$*"; }
die() { log "FAIL: $*"; exit 1; }

stop_server() {
    if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then kill -TERM "$pid"; wait "$pid" 2>/dev/null || true; fi
    pid=""
}
cleanup() {
    stop_server
    docker stop "$pg" >/dev/null 2>&1 || true          # started with --rm: the container and its anonymous volume go
    if [ "${KEEP:-0}" = 1 ]; then log "kept $work (synthetic data and test key only)"; else rm -rf "$work"; fi
}
trap cleanup EXIT

if docker ps -a --format '{{.Names}}' | grep -qx "$pg"; then die "a container named $pg already exists"; fi
for p in "$pg_port" "$port"; do if ss -lnt | awk '{print $4}' | grep -qE "[:.]$p\$"; then die "port $p is in use"; fi; done

umask 077
pw="$(python3 -I -c 'import secrets; print(secrets.token_urlsafe(24))')"
cat > "$work/env" <<ENV
SERVER_HOST=127.0.0.1
SERVER_PORT=$port
JDBC_URL=jdbc:postgresql://127.0.0.1:$pg_port/alarm
DB_USER=alarm
DB_PASSWORD=$pw
DEPLOY_ENV=dev
APP_MASTER_KEY=$(python3 -I -c 'import base64,secrets; print(base64.b64encode(secrets.token_bytes(32)).decode())')
AUTH_VERIFIER=dev-insecure
PUSH_SENDER=log
WEB_ORIGINS=http://127.0.0.1:$port
WEB_COOKIE_SECURE=false
REVOCATION_JOURNAL_DIR=$work/revocations
WORKER_POLL_SECONDS=5
JAVA_OPTS=-Xmx512m
ENV
mkdir -p "$work/revocations"
export REHEARSAL_BASE="http://127.0.0.1:$port"

psql_q() { docker exec -i "$pg" psql -U alarm -d alarm -XAt -v ON_ERROR_STOP=1 "$@"; }
sql() { psql_q -c "$1"; }
run_server() { # <installDist dir> [args…] in the foreground with the rehearsal env
    local dir="$1"; shift
    ( set -a; . "$work/env"; set +a; exec "$dir/bin/server" "$@" )
}
start_server() { # <installDist dir> <name>
    local t0; t0=$(date +%s)
    ( set -a; . "$work/env"; set +a; exec "$1/bin/server" ) > "$work/$2.log" 2>&1 &
    pid=$!
    for _ in $(seq 1 240); do
        if curl -fsS -o /dev/null "$REHEARSAL_BASE/api/health/ready" 2>/dev/null; then
            log "$2 ready in $(( $(date +%s) - t0 ))s"; return 0
        fi
        kill -0 "$pid" 2>/dev/null || { tail -30 "$work/$2.log" >&2; die "$2 exited before ready"; }
        sleep 0.5
    done
    tail -30 "$work/$2.log" >&2; die "$2 not ready in 120s"
}
driver() { if ! python3 -I "$here/driver.py" "$1" "$state" | sed 's/^/    /'; then die "driver phase $1"; fi; }
flyway() { sql "SELECT string_agg(version || CASE WHEN success THEN '' ELSE '!' END, ',' ORDER BY installed_rank) FROM flyway_schema_history"; }
PLAIN="response_body ~ '\"[A-Za-z0-9_]*[tT]oken\":\"'"
receipts() { sql "SELECT 'plain_token=' || count(*) FILTER (WHERE $PLAIN) || ' sealed=' || count(*) FILTER (WHERE response_body LIKE 'sealed:v1:%') || ' all=' || count(*) FROM action_receipts"; }
counts() { # one line of row counts: the data-loss check between phases
    sql "SELECT 'users=' || (SELECT count(*) FROM users) || ' active_users=' || (SELECT count(*) FROM users WHERE deletion_status = 'ACTIVE')
      || ' deleted_users=' || (SELECT count(*) FROM users WHERE deletion_status = 'DELETED')
      || ' receipts_of_deleted=' || (SELECT count(*) FROM action_receipts r JOIN users u ON u.id = r.user_id WHERE u.deletion_status <> 'ACTIVE')
      || ' devices=' || (SELECT count(*) FROM devices) || ' sessions=' || (SELECT count(*) FROM sessions)
      || ' groups=' || (SELECT count(*) FROM groups) || ' memberships=' || (SELECT count(*) FROM memberships)
      || ' alarms=' || (SELECT count(*) FROM alarms) || ' participations=' || (SELECT count(*) FROM participations)
      || ' invites=' || (SELECT count(*) FROM invites) || ' receipts=' || (SELECT count(*) FROM action_receipts)
      || ' audit=' || (SELECT count(*) FROM audit_events)"
}
wait_sealed() { # the new server's Housekeeping seals plain receipts from 60 s after it started
    local t0; t0=$(date +%s)
    for _ in $(seq 1 180); do
        [ "$(sql "SELECT count(*) FROM action_receipts WHERE $PLAIN")" = 0 ] && { log "receipts sealed $(( $(date +%s) - t0 ))s after ready: $(receipts)"; return 0; }
        sleep 1
    done
    die "plain token receipts left after 180s: $(receipts)"
}
want() { # <label> <sql> <expected>
    local got; got="$(sql "$2")"
    [ "$got" = "$3" ] && log "check $1: $got" || die "check $1: got '$got', expected '$3'"
}

log "work dir $work, old=$old, new=$new"
docker run -d --rm --name "$pg" --label larmu.rehearsal=1 -e POSTGRES_DB=alarm -e POSTGRES_USER=alarm -e POSTGRES_PASSWORD="$pw" \
    -p "127.0.0.1:$pg_port:5432" "$pg_image" postgres -c shared_buffers=128MB -c max_connections=32 >/dev/null
for _ in $(seq 1 60); do docker exec "$pg" pg_isready -U alarm -d alarm >/dev/null 2>&1 && break; sleep 1; done
sleep 2; docker exec "$pg" pg_isready -U alarm -d alarm >/dev/null || die "postgres not ready"
log "postgres $pg on 127.0.0.1:$pg_port"

# ---------------------------------------------------------------- 1. old server, V2, synthetic data
log '1. old server on an empty database (Flyway V1·V2) + synthetic data'
start_server "$old" old-1
driver seed
log "flyway $(flyway) | $(receipts)"; log "rows: $(counts)"
[ "$(flyway)" = "1,2" ] || die "expected Flyway 1,2"
stop_server
log '1b. unseal-receipts of the new image on this V2 database (a start that failed before V3): runs, migrates nothing'
run_server "$new" unseal-receipts > "$work/unseal-1b.log" 2>&1 || { tail -20 "$work/unseal-1b.log" >&2; die 'unseal-receipts on V2'; }
log "unseal: $(grep -hoE 'unsealed receipts opened=[0-9]+ unreadable=[0-9]+' "$work/unseal-1b.log" | tail -1), flyway $(flyway)"
[ "$(flyway)" = "1,2" ] || die "unseal-receipts moved the schema"
grep -q 'firebase admin initialized' "$work/unseal-1b.log" && die 'unseal-receipts initialized Firebase'

# ---------------------------------------------------------------- 2. new server, V5
log '2. new server: V3·V4·V5 on start, receipts sealed by Housekeeping'
t_down=$(date +%s)
start_server "$new" new-2
log "API down for $(( $(date +%s) - t_down ))s between the old server's stop and the new one's ready"
log "rows at ready: $(counts)"
grep -hE 'Migrating schema|Successfully applied|now at version' "$work/new-2.log" | sed 's/^/    /' || true
want flyway "SELECT string_agg(version || CASE WHEN success THEN '' ELSE '!' END, ',' ORDER BY installed_rank) FROM flyway_schema_history" "1,2,3,4,5"
wait_sealed
driver upgraded
log "rows: $(counts)"
want 'V4 device name' "SELECT display_name FROM devices WHERE installation_id = 'reh-a-phone-1'" 'A 리허설 폰'
want 'V5 ringer on' "SELECT count(*) FROM devices WHERE ringer_enabled_at IS NOT NULL" 1
want 'V5 replaced sessions' "SELECT count(*) FROM sessions WHERE revoked_reason = 'REPLACED_BY_NEW_WEB_SESSION'" 2
sealed_before="$(sql "SELECT count(*) FROM action_receipts WHERE response_body LIKE 'sealed:v1:%'")"
stop_server
rollback_at="$(date -u +%Y-%m-%dT%H:%M:%SZ)"   # deploy-plan 4.2 ①: written to records/<ID>-rollback-at.txt
log "new server stopped at $rollback_at (rollback_at)"

# ---------------------------------------------------------------- 3a. control: old server without the plan's steps
log '3a. control: the old server on the new data WITHOUT unseal-receipts and the ringer cleanup'
start_server "$old" old-control
driver old-negative
grep -hoE 'devices_ringer_live_web[^"]{0,60}' "$work/old-control.log" | head -1 | sed 's/^/    server log: /' || true
stop_server

# ---------------------------------------------------------------- 3. the plan's code-only rollback (4.2)
log '3. rollback (deploy-plan 4.2): new server stopped → unseal-receipts → ringer cleanup → old server'
t0=$(date +%s)
run_server "$new" unseal-receipts > "$work/unseal.log" 2>&1 || { tail -20 "$work/unseal.log" >&2; die 'unseal-receipts'; }
log "unseal-receipts in $(( $(date +%s) - t0 ))s: $(grep -hoE 'unsealed receipts opened=[0-9]+ unreadable=[0-9]+' "$work/unseal.log" | tail -1)"
log "after unseal: $(receipts)"
[ "$(sql "SELECT count(*) FROM action_receipts WHERE response_body LIKE 'sealed:v1:%'")" = 0 ] || die 'sealed receipts left after unseal'
log "ringer cleanup: $(sql 'UPDATE devices SET ringer_enabled_at = NULL WHERE ringer_enabled_at IS NOT NULL' 2>&1)"
start_server "$old" old-3
log "flyway $(flyway) (the old server runs on V5)"
grep -hiE 'newer than the latest available|future' "$work/old-3.log" | head -2 | sed 's/^/    /' || true
driver rolled-back
log "rows: $(counts)"
stop_server

# ---------------------------------------------------------------- 4. re-upgrade (4.4)
log '4. re-upgrade (deploy-plan 4.4): cleanup SQL (s1-verification 11.5) → new server'
psql_q -v rollback_at="$rollback_at" <<'SQL' | sed 's/^/    /'
BEGIN;
UPDATE alarms SET updated_by = owner_user_id WHERE scope = 'PERSONAL';
UPDATE alarms SET updated_by = NULL WHERE scope = 'GROUP' AND updated_at > :'rollback_at'::timestamptz;
UPDATE alarms SET updated_by = created_by WHERE scope = 'GROUP' AND revision = 1 AND updated_by IS NULL;
UPDATE groups SET owner_changed_at = NULL, owner_change_reason = NULL, previous_owner_id = NULL WHERE updated_at > :'rollback_at'::timestamptz;
UPDATE alarms SET updated_by = NULL WHERE updated_by IN (SELECT id FROM users WHERE deletion_status = 'DELETED');
UPDATE groups SET previous_owner_id = NULL WHERE previous_owner_id IN (SELECT id FROM users WHERE deletion_status = 'DELETED');
COMMIT;
SQL
start_server "$new" new-4
wait_sealed
driver reupgraded
log "rows: $(counts)"
want 'device name kept through the rollback' "SELECT display_name FROM devices WHERE installation_id = 'reh-a-phone-1'" 'A 리허설 폰'
want 'G1 colour kept' "SELECT color FROM groups WHERE name = '리허설 크루'" 3
want 'G2 owner change cleared (renamed in the window)' "SELECT count(*) FROM groups WHERE name LIKE '토요 러닝%' AND owner_changed_at IS NULL AND previous_owner_id IS NULL" 1
want 'GA1 writer unknown (edited in the window)' "SELECT coalesce(updated_by::text, 'NULL') FROM alarms WHERE title LIKE '그룹 기상%'" NULL
want 'GA2 writer = its creator (revision 1)' "SELECT (updated_by = created_by)::text FROM alarms WHERE title = '롤백 중 그룹 알람'" true
want 'personal alarms written by their owner' "SELECT count(*) FROM alarms WHERE scope = 'PERSONAL' AND updated_by IS DISTINCT FROM owner_user_id" 0
want 'only the browser turned on again rings' "SELECT count(*) FROM devices WHERE ringer_enabled_at IS NOT NULL" 1
log "sessions replaced with a reason: $(sql "SELECT count(*) FROM sessions WHERE revoked_reason = 'REPLACED_BY_NEW_WEB_SESSION'")"
stop_server

if [ "$schema" = --schema ]; then
    # ------------------------------------------------------------ 5. schema rollback to V2 (4.5) and back up again
    log '5. schema rollback (deploy-plan 4.5): 4.2 first (unseal, ringer cleanup), then V5 → V4 → V3 dropped'
    run_server "$new" unseal-receipts > "$work/unseal-5.log" 2>&1 || die 'unseal-receipts (5)'
    log "unseal: $(grep -hoE 'unsealed receipts opened=[0-9]+ unreadable=[0-9]+' "$work/unseal-5.log" | tail -1)"
    sql 'UPDATE devices SET ringer_enabled_at = NULL WHERE ringer_enabled_at IS NOT NULL' >/dev/null
    t0=$(date +%s)
    psql_q <<'SQL' | sed 's/^/    /'
BEGIN;
ALTER TABLE sessions DROP CONSTRAINT sessions_reason_revoked, DROP COLUMN revoked_reason;
ALTER TABLE devices DROP CONSTRAINT devices_ringer_live_web, DROP COLUMN ringer_enabled_at;
ALTER TABLE users DROP COLUMN plan;
DELETE FROM flyway_schema_history WHERE version = '5';
ALTER TABLE alarms DROP COLUMN updated_by;
ALTER TABLE groups DROP CONSTRAINT groups_owner_change_complete,
  DROP COLUMN previous_owner_id, DROP COLUMN owner_change_reason, DROP COLUMN owner_changed_at, DROP COLUMN color;
ALTER TABLE devices DROP COLUMN display_name;
DELETE FROM flyway_schema_history WHERE version = '4';
DROP TABLE device_alarm_acks;
DELETE FROM flyway_schema_history WHERE version = '3';
COMMIT;
SQL
    log "schema SQL in $(( $(date +%s) - t0 ))s, flyway $(flyway)"
    start_server "$old" old-5
    driver schema-back
    log "rows: $(counts)"
    stop_server
    log '5b. the new server once more on the rolled-back schema: V3·V4·V5 again'
    start_server "$new" new-5b
    want flyway "SELECT string_agg(version || CASE WHEN success THEN '' ELSE '!' END, ',' ORDER BY installed_rank) FROM flyway_schema_history" "1,2,3,4,5"
    wait_sealed
    driver smoke
    log "rows: $(counts)"
    stop_server
fi

for f in "$work"/*.log; do
    n=$(grep -cE ' ERROR |Exception' "$f" || true)
    log "$(basename "$f"): ERROR/Exception lines: $n"
done
grep -hE ' ERROR ' "$work"/*.log | sed -E 's/[0-9a-f]{8}-[0-9a-f-]{27}/<id>/g' | sort | uniq -c | sort -rn | head -10 | sed 's/^/    /' || true
log "PASS in $(( $(date +%s) - t_start ))s"
