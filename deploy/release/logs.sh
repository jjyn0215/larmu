#!/bin/bash
# logs.sh <since>: error/warn counts after the deploy (no message bodies with values), caddy's WARN kinds, backup's last lines.
set -u
since=$1
for c in letsalarm-server-1 letsalarm-backup-1 letsalarm-postgres-1 letsalarm-cloudflared-1 letsalarm-caddy-1; do
  n=$(docker logs --since "$since" "$c" 2>&1 | grep -ciE 'error|warn')
  echo "$c error|warn lines: $n"
done
docker logs --since "$since" letsalarm-caddy-1 2>&1 | grep -E '"level":"(warn|error)"' | python3 -c '
import json,sys,collections
c=collections.Counter()
for l in sys.stdin:
    try: d=json.loads(l); c[(d.get("level"), d.get("msg"))]+=1
    except Exception: pass
for (lv,m),n in c.items(): print(n, lv, m)'
docker logs --since "$since" letsalarm-backup-1 2>&1 | tail -5 | cut -c1-160
ls -la "$HOME/letsalarm/backups" | tail -3
