#!/bin/sh
# Runs inside letsalarm-emu:api35-google_apis-r09. usage: run-api.sh <api>
# Other API system images are bind-mounted read-only at system-images/android-<api>; the AVD
# lives in the container layer so `docker rm` removes all emulator state.
set -eu
api=$1; avd=/root/.android/avd
mkdir -p "$avd/api$api.avd"
printf 'avd.ini.encoding=UTF-8\npath=%s/api%s.avd\npath.rel=avd/api%s.avd\ntarget=android-%s\n' "$avd" "$api" "$api" "$api" > "$avd/api$api.ini"
# Template from the image's api35 AVD; never read and write the same file (api 35).
sed -e "s/^AvdId=.*/AvdId=api$api/" -e "s/^avd.ini.displayname=.*/avd.ini.displayname=api$api/" \
    -e "s#android-35#android-$api#" "$avd/api35.avd/config.ini" > /tmp/config.ini
mv /tmp/config.ini "$avd/api$api.avd/config.ini"
grep -q '^abi.type=x86_64' "$avd/api$api.avd/config.ini"
socat TCP-LISTEN:5557,fork,reuseaddr TCP:127.0.0.1:5555 &
# The emulator raises API35 google_apis to 2560MB anyway; use it for every API. EMU_GPU=guest moves rendering into
# the guest (less host memory than swiftshader_indirect; P2 2026-10-23, the VM memory guard tripped on reboot).
exec emulator -avd "api$api" -no-window -no-audio -no-boot-anim -no-snapshot -gpu "${EMU_GPU:-swiftshader_indirect}" \
    -accel on -memory "${EMU_RAM_MB:-2560}" -cores 2 -partition-size 2048
