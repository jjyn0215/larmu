#!/bin/bash
# Phase-1 smoke on the emulator host: KVM accel, boot time, adb, lock PIN set/clear, FBE.
# Stops the container at once if MemAvailable < 1.5GiB or root disk free < 10GB.
set -u
IMAGE=${IMAGE:-letsalarm-emu:api35-google_apis-r09}
NAME=${NAME:-letsalarm-emu-api35}
BIND=${BIND:-10.0.11.3}            # LAN-only publish of the adb relay
MIN_MEM_KB=$((1536 * 1024)); MIN_DISK_KB=$((10 * 1000 * 1000))
mem() { awk '/MemAvailable/{print $2}' /proc/meminfo; }
disk() { df -k --output=avail / | tail -1 | tr -d ' '; }
guard() {
  if [ "$(mem)" -lt $MIN_MEM_KB ] || [ "$(disk)" -lt $MIN_DISK_KB ]; then
    echo "ABORT guard mem=$(mem)kB disk=$(disk)kB"; docker stop -t 5 "$NAME" >/dev/null; docker rm "$NAME" >/dev/null; exit 3
  fi
}
in_emu() { docker exec "$NAME" adb -s emulator-5554 "$@"; }

echo "## before mem=$(mem)kB disk=$(disk)kB"
echo "## accel-check"; docker run --rm --device /dev/kvm --entrypoint emulator "$IMAGE" -accel-check 2>&1 | tail -4
t0=$(date +%s)
# 2560m was OOM-killed during boot with a 1536MB guest (exit 137); 3g is the allowed ceiling.
docker run -d --name "$NAME" --device /dev/kvm --memory "${MEM_LIMIT:-3g}" --memory-swap "${MEM_LIMIT:-3g}" --cpus 2 \
  -e EMU_RAM_MB="${EMU_RAM_MB:-1536}" -p "$BIND:5557:5557" "$IMAGE" -partition-size 2048 >/dev/null || exit 2
booted=""; peak=0
while [ $(( $(date +%s) - t0 )) -lt 600 ]; do
  guard
  used=$(docker stats --no-stream --format '{{.MemUsage}}' "$NAME" 2>/dev/null | awk '{print $1}')
  stat=$(docker exec "$NAME" sh -c "grep -E '^(anon|file|shmem|file_dirty|file_writeback) ' /sys/fs/cgroup/memory.stat" 2>/dev/null | awk '{printf "%s=%dM ", $1, $2/1048576}')
  top=$(docker exec "$NAME" sh -c "ps -eo rss=,comm= --sort=-rss | head -3" 2>/dev/null | awk '{printf "%s:%dM ", $2, $1/1024}')
  echo "t=$(( $(date +%s) - t0 ))s mem=$(mem)kB disk=$(disk)kB container=$used $stat| $top"
  [ "$(docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null)" = true ] || { docker inspect -f "container exited: exit={{.State.ExitCode}} oom={{.State.OOMKilled}}" "$NAME"; docker logs --tail 10 "$NAME"; break; }
  if [ "$(in_emu shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then booted=$(( $(date +%s) - t0 )); break; fi
  sleep 5
done
echo "## boot_completed after ${booted:-TIMEOUT}s"
docker logs "$NAME" 2>&1 | grep -iE "kvm|accel|hypervisor|cpu acceleration" | head -5
[ -n "$booted" ] || exit 4
echo "## props"; for p in ro.build.version.sdk ro.build.version.release ro.product.cpu.abi ro.crypto.type ro.crypto.state ro.boot.qemu; do echo "$p=$(in_emu shell getprop $p | tr -d '\r')"; done
echo "## user state"; in_emu shell dumpsys user | grep -E "State:|RUNNING" | head -3
echo "## lock"; in_emu shell locksettings set-pin 1234; echo "verify-pin: $(in_emu shell locksettings verify --old 1234 2>&1 | tr -d '\r')"
echo "secure: $(in_emu shell dumpsys trust 2>/dev/null | grep -m1 -iE 'secure|deviceLocked' | tr -d '\r')"
in_emu shell locksettings clear --old 1234; echo "verify-none: $(in_emu shell locksettings verify 2>&1 | tr -d '\r')"
echo "## after-boot mem=$(mem)kB disk=$(disk)kB"; docker stats --no-stream --format 'container {{.MemUsage}} {{.CPUPerc}}' "$NAME"
docker exec "$NAME" du -sh /root/.android/avd/api35.avd 2>/dev/null
guard
echo "## running (stop with: docker stop $NAME && docker rm $NAME)"
