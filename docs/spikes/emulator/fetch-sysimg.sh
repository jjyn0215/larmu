#!/bin/sh
# Host: fetch one google_apis x86_64 system image into ~/letsalarm-emu/sysimg/android-<api>.
# The zip stays in a RAM tmpfs (no extra disk); SHA1 from Google's sys-img2-3.xml.
# usage: fetch-sysimg.sh <api> <zip> <sha1>
set -eu
api=$1; zip=$2; sha1=$3; out=$HOME/letsalarm-emu/sysimg
mkdir -p "$out"
# DL_TMPFS: tmpfs size for the zip (default 2g; API37 x86_64-37.0_r08.zip is 2.0GiB, use 2300m). The tmpfs counts
# against the container memory, so the limit is above it.
tmp=${DL_TMPFS:-2g}
docker run --rm --user "$(id -u):$(id -g)" --memory 3500m --tmpfs /dl:rw,size=$tmp,mode=1777 -v "$out:/out" \
  --entrypoint sh letsalarm-emu:api35-google_apis-r09 -c "set -eu; cd /dl; \
  curl -fsSLo s.zip https://dl.google.com/android/repository/sys-img/google_apis/$zip; \
  echo '$sha1  s.zip' | sha1sum -c -; mkdir -p /out/android-$api/google_apis; \
  unzip -q s.zip -d /out/android-$api/google_apis; rm s.zip; test -f /out/android-$api/google_apis/x86_64/system.img"
# Unzipped images keep zero blocks (API33 system.img: 8.1G -> 2.9G real); punch holes, content unchanged.
for img in "$out/android-$api/google_apis/x86_64/"*.img; do fallocate --dig-holes "$img"; done
du -sh "$out/android-$api"
