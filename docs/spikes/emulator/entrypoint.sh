#!/bin/sh
# The emulator binds its adb transport (5555) to 127.0.0.1 inside the container only.
# socat re-exposes it on 5557 so the host can publish it to a LAN-only address.
set -eu
socat TCP-LISTEN:5557,fork,reuseaddr TCP:127.0.0.1:5555 &
exec emulator -avd api35 -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -accel on -memory "${EMU_RAM_MB:-1536}" -cores "${EMU_CORES:-2}" "$@"
