# Official Android Emulator (stable channel) + API35 google_apis x86_64 for Direct Boot/lock spikes.
# Packages are fetched from dl.google.com and verified against the SHA1 in Google's repository XML
# (repository2-3.xml / sys-img/google_apis/sys-img2-3.xml, 2026-10-15). All use android-sdk-license.
FROM debian:bookworm-slim@sha256:7c7b2c966bc9ee8cedfeef67e0e279108992c77681fa595db4a9d65c06ccc587

ARG EMULATOR_ZIP=emulator-linux_x64-16428233.zip
ARG EMULATOR_SHA1=cd7362ea55dfb86a418958138dc396e74165dd01
ARG PLATFORM_TOOLS_ZIP=platform-tools_r37.0.1-linux.zip
ARG PLATFORM_TOOLS_SHA1=477254aa5f903c15cf51001717bdf347fb6b53e0
ARG SYSIMG_ZIP=x86_64-35_r09.zip
ARG SYSIMG_SHA1=0103e6dab21290c4b9d16550a3ce99476f884eef

ENV ANDROID_SDK_ROOT=/opt/android-sdk ANDROID_AVD_HOME=/root/.android/avd
ENV PATH=/opt/android-sdk/emulator:/opt/android-sdk/platform-tools:$PATH

RUN apt-get update && apt-get install -y --no-install-recommends \
        ca-certificates curl unzip socat \
        libc6 libdbus-1-3 libfontconfig1 libgcc-s1 libpulse0 libtinfo6 libx11-6 libxcb1 libxdamage1 \
        libnss3 libxcomposite1 libxcursor1 libxi6 libxext6 libxfixes3 libxkbcommon0 libxrandr2 libxtst6 \
        libasound2 libgl1 zlib1g \
    && rm -rf /var/lib/apt/lists/*

# One layer per package so a zip never survives into the image.
RUN set -eux; base=https://dl.google.com/android/repository; mkdir -p "$ANDROID_SDK_ROOT/platforms"; cd /tmp; \
    curl -fsSLo e.zip "$base/$EMULATOR_ZIP"; echo "$EMULATOR_SHA1  e.zip" | sha1sum -c -; \
    unzip -q e.zip -d "$ANDROID_SDK_ROOT"; rm e.zip
RUN set -eux; base=https://dl.google.com/android/repository; cd /tmp; \
    curl -fsSLo p.zip "$base/$PLATFORM_TOOLS_ZIP"; echo "$PLATFORM_TOOLS_SHA1  p.zip" | sha1sum -c -; \
    unzip -q p.zip -d "$ANDROID_SDK_ROOT"; rm p.zip
RUN set -eux; base=https://dl.google.com/android/repository/sys-img/google_apis; dir="$ANDROID_SDK_ROOT/system-images/android-35/google_apis"; \
    mkdir -p "$dir"; cd /tmp; curl -fsSLo s.zip "$base/$SYSIMG_ZIP"; echo "$SYSIMG_SHA1  s.zip" | sha1sum -c -; \
    unzip -q s.zip -d "$dir"; rm s.zip; test -f "$dir/x86_64/system.img"

COPY api35.ini /root/.android/avd/api35.ini
COPY config.ini /root/.android/avd/api35.avd/config.ini
COPY entrypoint.sh /usr/local/bin/emu-entrypoint
RUN chmod 755 /usr/local/bin/emu-entrypoint

EXPOSE 5557
ENTRYPOINT ["/usr/local/bin/emu-entrypoint"]
