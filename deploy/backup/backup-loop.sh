#!/bin/sh
set -eu
# First backup after startup, then daily 18:15 UTC = 03:15 Asia/Seoul.
while :; do
    if /bin/sh /scripts/backup-once.sh; then
        :
    else
        echo 'ERROR: letsalarm backup failed; retrying in 300 seconds' >&2
        sleep 300
        continue
    fi
    now=$(date -u +%s)
    next=$(date -u -d 'today 18:15' +%s)
    if [ "$next" -le "$now" ]; then next=$(date -u -d 'tomorrow 18:15' +%s); fi
    sleep "$((next - now))"
done
