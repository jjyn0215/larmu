#!/bin/sh
set -eu
umask 077
stamp=$(date -u +%Y%m%dT%H%M%S)-$$
file="/backups/alarm-$stamp.dump"
trap 'rm -f "$file.partial"' EXIT HUP INT TERM
# Refuse a pre-migration/empty bootstrap snapshot, including after daemon restart.
schema_ready=$(psql -XAt -v ON_ERROR_STOP=1 -c "SELECT EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success) AND to_regclass('public.users') IS NOT NULL")
if [ "$schema_ready" != t ]; then echo 'ERROR: application schema is not ready' >&2; exit 1; fi
pg_dump --format=custom --no-owner --no-acl --file="$file.partial"
pg_restore --list "$file.partial" >/dev/null
mv "$file.partial" "$file"
(cd /backups && sha256sum "$(basename "$file")" > "$(basename "$file").sha256")
# Delete only this application's completed dumps/checksums aged at least seven days.
find /backups -maxdepth 1 -type f -name 'alarm-*.dump*' ! -name '*.partial' -mtime +6 -delete
printf 'Backup complete: %s\n' "$(basename "$file")"
