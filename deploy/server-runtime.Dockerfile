# Build server/installDist locally; use only the prepared server/ distribution as input.
# This manifest includes linux/arm64 and linux/amd64.
FROM eclipse-temurin:17-jre-jammy@sha256:8993f1aed8b25fcea7a7047a7949c1866fa558fc6830d938c22c4f13b26be9d7
RUN command -v curl && useradd --uid 10001 --create-home alarm && install -d -o alarm -g alarm -m 0750 /var/lib/letsalarm/revocations
WORKDIR /app
COPY --chown=alarm:alarm server/ ./
USER alarm
EXPOSE 8080
ENTRYPOINT ["/app/bin/server"]
