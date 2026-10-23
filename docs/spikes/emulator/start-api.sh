#!/bin/sh
# Host: start the emulator for <api> (4GiB/2 CPU, adb relay on LAN-only 10.0.11.3:5557) plus the guard.
set -eu
api=$1; name=letsalarm-emu-api$api; dir=$HOME/letsalarm-emu
mount=""
[ "$api" = 35 ] || mount="-v $dir/sysimg/android-$api:/opt/android-sdk/system-images/android-$api:ro"
docker run -d --name "$name" --device /dev/kvm --memory 4g --memory-swap 4g --cpus 2 $mount -e EMU_RAM_MB="${EMU_RAM_MB:-2560}" -e EMU_GPU="${EMU_GPU:-swiftshader_indirect}" \
  -v "$dir/run-api.sh:/usr/local/bin/run-api:ro" -p 10.0.11.3:5557:5557 \
  --entrypoint /bin/sh letsalarm-emu:api35-google_apis-r09 /usr/local/bin/run-api "$api" >/dev/null
nohup "$dir/guard.sh" "$name" > "$dir/guard-api$api.log" 2>&1 &
date -u +%FT%T.%3NZ
