#!/bin/sh
# pgBackRest sidecar (same image, same PGDATA volume, shared socket): stanza bootstrap, then weekly full (Sunday) and
# daily differential at 18:30 UTC (03:30 KST, after the logical dump window), plus an archive check every hour.
# Expiry follows repo1-retention-* (21 days of PITR; nothing older than 30 days is kept).
# Health markers for pitr-health.sh: archive-ok after every successful `check`, backup-ok after every successful backup.
set -eu
export PGBACKREST_STANZA=alarm
health=/var/spool/pgbackrest/health
mkdir -p "$health"
log() { printf '%s pitr %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*"; }
check() { if pgbackrest check >/dev/null 2>&1; then touch "$health/archive-ok"; else log 'ERROR archive check failed (RPO at risk)'; return 1; fi; }
backup() { if pgbackrest backup --type="$1"; then touch "$health/backup-ok"; last_backup_day=$(date -u +%F); log "$1 backup complete"; else log "ERROR $1 backup failed"; fi; }
until pg_isready -h /var/run/postgresql -q; do sleep 2; done
pgbackrest stanza-create >/dev/null 2>&1 || pgbackrest stanza-upgrade >/dev/null 2>&1 || true
check || true
last_backup_day=''
if ! pgbackrest info --output=json | grep -q '"label"'; then
    log 'no backup yet: taking the first full backup'
    # Records today's date, so the 18:30 slot of the same day does not take a second (duplicate) backup (review M-7).
    backup full
fi
while :; do
    now_h=$(date -u +%H); now_m=$(date -u +%M); today=$(date -u +%F)
    if [ "$now_h" = 18 ] && [ "$now_m" -ge 30 ] && [ "$last_backup_day" != "$today" ]; then
        if [ "$(date -u +%u)" = 7 ]; then backup full; else backup diff; fi
        # A failed slot is retried on the next minute of the 18:xx hour only; the healthcheck turns unhealthy after 26h.
    fi
    if [ "$now_m" = 05 ]; then check || true; fi
    sleep 60
done
