#!/bin/sh
# Healthy iff the newest backup in the repository finished within 26 hours and the last WAL archive check succeeded
# within 90 minutes (review M-7). Uses the repository itself for the backup age, not only a local marker.
set -eu
now=$(date +%s)
last=$(pgbackrest --stanza=alarm info --output=json 2>/dev/null | grep -o '"stop":[0-9]*' | cut -d: -f2 | sort -n | tail -1)
[ -n "${last:-}" ] || { echo 'no backup'; exit 1; }
[ $((now - last)) -lt 93600 ] || { echo "newest backup is $(((now - last) / 3600))h old"; exit 1; }
find /var/spool/pgbackrest/health/archive-ok -mmin -90 2>/dev/null | grep -q . || { echo 'archive check stale'; exit 1; }
echo ok
