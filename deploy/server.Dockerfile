# Base images provide linux/amd64 + linux/arm64 manifests; CI builds both.
FROM eclipse-temurin:17-jdk-jammy@sha256:43f4431cc895d37ceb115e2e1f160545ec45caee9c1cb4246fc6bb879d58aeda AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY shared ./shared
COPY server ./server
# Shared dev LXC: cap Gradle workers, keep the Kotlin compiler in the Gradle JVM (no extra Kotlin daemon) and run at low priority.
ARG GRADLE_MAX_WORKERS=2
RUN nice -n 10 ./gradlew -PenableAndroid=false -PenableIos=false :server:installDist --no-daemon \
    --max-workers=${GRADLE_MAX_WORKERS} -Pkotlin.compiler.execution.strategy=in-process
FROM eclipse-temurin:17-jre-jammy@sha256:8993f1aed8b25fcea7a7047a7949c1866fa558fc6830d938c22c4f13b26be9d7
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* && useradd --uid 10001 --create-home alarm && install -d -o alarm -g alarm -m 0750 /var/lib/letsalarm/revocations
WORKDIR /app
COPY --from=build --chown=alarm:alarm /src/server/build/install/server ./
USER alarm
EXPOSE 8080
ENTRYPOINT ["/app/bin/server"]
