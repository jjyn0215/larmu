#!/bin/sh
# M2: one official-emulator API run on 10.0.11.3 (procedure: docs/spikes/m0-emulator-container.md).
# Starts the API container (4GiB/2CPU, guard: MemAvailable 1.5GiB / disk 10GB), runs m2_probe.py over the LAN
# relay :5557, then removes the container and that API's system image (api35 lives in the image and is kept).
# redroid must already be stopped (standing approval for M2); this script never touches other containers/images.
# usage: m2_emulator_run.sh <api> <zip> <sha1> <out-dir> <apk-dir> <cases>      (zip/sha1 ignored for 35)
# PROBE=p2_probe.py selects the P2 probe (same arguments); DL_TMPFS sizes the download tmpfs (API37 zip is 2.0GiB).
# KEEP_SYSIMG=1 keeps the fetched image for the next batch on the same API (an existing image is not fetched again).
set -eu
api=$1; zip=$2; sha1=$3; out=$4; apks=$5; cases=$6
here=$(cd "$(dirname "$0")" && pwd)
vm=${VM:-/tmp/m2-ssh/vm.sh}
name=letsalarm-emu-api$api
mkdir -p "$out"
$vm "df -h / | tail -1; grep MemAvailable /proc/meminfo; docker ps --format '{{.Names}}'" > "$out/host-before.txt"
if [ "$api" != 35 ]; then
  $vm "test -f ~/letsalarm-emu/sysimg/android-$api/google_apis/x86_64/system.img || DL_TMPFS=${DL_TMPFS:-2g} ~/letsalarm-emu/fetch-sysimg.sh $api $zip $sha1" > "$out/fetch.txt" 2>&1
fi
started=$($vm "EMU_RAM_MB=${EMU_RAM_MB:-2048} EMU_GPU=${EMU_GPU:-swiftshader_indirect} ~/letsalarm-emu/start-api.sh $api")
echo "container $name started $started" | tee "$out/container.txt"
start_ms=$(date -d "$started" +%s%3N)
python3 -I "$here/${PROBE:-m2_probe.py}" "$out" "$apks" 10.0.11.3:5557 "$cases" --api "$api" --boot-started-ms "$start_ms" | tee "$out/run.log" || true
# Optional control run on the same emulator before teardown (P2: targetSdk 35 build of the same source):
# EXTRA_APKS=<apk-dir> EXTRA_CASES=<cases> [EXTRA_NAME=<subdir>].
if [ -n "${EXTRA_APKS:-}" ]; then
  python3 -I "$here/${PROBE:-m2_probe.py}" "$out/${EXTRA_NAME:-extra}" "$EXTRA_APKS" 10.0.11.3:5557 "$EXTRA_CASES" --api "$api" | tee "$out/${EXTRA_NAME:-extra}.log" || true
fi
$vm "cat ~/letsalarm-emu/guard-api$api.log | awk 'NR%12==1' ; docker inspect -f 'exit={{.State.ExitCode}} oom={{.State.OOMKilled}} running={{.State.Running}}' $name" > "$out/guard.txt" 2>&1 || true
$vm "docker stop -t 10 $name >/dev/null 2>&1; docker rm $name >/dev/null 2>&1; [ $api = 35 ] || [ ${KEEP_SYSIMG:-0} = 1 ] || rm -rf ~/letsalarm-emu/sysimg/android-$api; df -h / | tail -1; grep MemAvailable /proc/meminfo; docker ps --format '{{.Names}}'" > "$out/host-after.txt" 2>&1
cat "$out/host-after.txt"
