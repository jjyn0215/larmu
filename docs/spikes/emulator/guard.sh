#!/bin/sh
# Host guard: stop <container> if MemAvailable < 1.5GiB or root disk free < 10GB. Exits with the container.
n=$1
while [ "$(docker inspect -f '{{.State.Running}}' "$n" 2>/dev/null)" = true ]; do
  m=$(awk '/MemAvailable/{print $2}' /proc/meminfo); d=$(df -k --output=avail / | tail -1 | tr -d ' ')
  if [ "$m" -lt 1572864 ] || [ "$d" -lt 10000000 ]; then
    echo "$(date -u +%T) ABORT mem=${m}kB disk=${d}kB"; docker stop -t 5 "$n" >/dev/null; exit 3
  fi
  echo "$(date -u +%T) mem=${m}kB disk=${d}kB"; sleep 5
done
