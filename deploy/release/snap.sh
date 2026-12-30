#!/bin/bash
# snap.sh <label>: other services' containers, ports and our stack, for before/after comparison (no Env, no secrets).
set -u
echo "## $1 $(date -u +%FT%TZ)"
free -h | head -2; df -h / | tail -1; cut -d' ' -f1-3 /proc/loadavg
echo "## containers (name id started restarts)"
docker ps -a --format '{{.Names}}' | sort | while read -r n; do docker inspect --format '{{.Name}} {{.Id}} {{.State.StartedAt}} {{.RestartCount}} {{.State.Status}}' "$n" | cut -c1-200; done
echo "## tcp"
# 3 s each: a connect to an address that drops packets would otherwise wait for the kernel's SYN retries (about two minutes).
for p in 22 111 3552 6052 6055; do timeout 3 bash -c "exec 3<>/dev/tcp/127.0.0.1/$p" 2>/dev/null && echo "$p open" || echo "$p closed"; done
timeout 3 bash -c 'exec 3<>/dev/tcp/100.89.229.73/80' 2>/dev/null && echo "100.89.229.73:80 open" || echo "100.89.229.73:80 closed"
echo "## listen"
ss -lntH | awk '{print $4}' | sort -u
echo "## networks"
docker network ls --format '{{.Name}} {{.ID}} {{.Driver}}' | sort
echo "## stats"
docker stats --no-stream --format '{{.Name}} {{.MemUsage}} {{.CPUPerc}}' | sort
