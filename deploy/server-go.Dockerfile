# Go server image (docs/server-go-plan.md 2, G1): a static binary on distroless, linux/amd64 + linux/arm64 (CI builds each on
# its own runner; with buildx --platform the build stage cross-compiles). Built from the repository root like server.Dockerfile:
#   docker build -f deploy/server-go.Dockerfile -t lets-alarm-server-go:local .
# Not deployed yet: the switch is G8. The schema is migrated by the Flyway CLI service (deploy/compose.server-go.yaml), never here.
FROM --platform=$BUILDPLATFORM golang:1.27.5-trixie@sha256:9e90ede802d84ae4c908cea5ebd9751386bd5c925d94e51c45b38844341e4e50 AS build
ARG TARGETOS
ARG TARGETARCH
WORKDIR /src
COPY server-go/go.mod server-go/go.sum ./
RUN go mod download && go mod verify
COPY server-go/ ./
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH go build -trimpath -ldflags='-s -w' -o /out/app/server ./cmd/server \
 && install -d -m 0750 /out/state/revocations
# The tzdb (ADR 0042): this Go's own lib/time/zoneinfo.zip, the release the zone list was generated from
# (internal/domain/zonenames.go zoneNamesTzdb); a Go whose tzdb is another release stops the build here.
RUN data="$(sed -n 's/^DATA=//p' "$(go env GOROOT)/lib/time/update.bash")" \
 && grep -q "^const zoneNamesTzdb = \"$data\"\$" internal/domain/zonenames.go \
 || { echo "Go's tzdb is '$data', internal/domain/zonenames.go was generated from another release: go generate ./internal/domain" >&2; exit 1; } \
 && install -m 0644 "$(go env GOROOT)/lib/time/zoneinfo.zip" /out/app/zoneinfo.zip

# distroless static: CA certificates and tzdata (not used: ZONEINFO below), no shell (the Compose healthcheck runs
# `/app/server healthcheck`).
FROM gcr.io/distroless/static-debian13:nonroot@sha256:8ce6dd87e9823c5b48dcfb2c8604714ccb351ce59607327bcc4957448da279b5
# The Kotlin image's user (uid/gid 10001): the existing `revocations` volume belongs to it, and REVOCATION_JOURNAL_DIR points there.
COPY --from=build --chown=10001:10001 /out/state/ /var/lib/letsalarm/
COPY --from=build /out/app/server /out/app/zoneinfo.zip /app/
# time.LoadLocation reads $ZONEINFO first; the server checks at start that it serves every zone name (cmd/server tzdb.go),
# so the image's system tzdata (distroless) is never used for one. Production refuses to start without it.
ENV ZONEINFO=/app/zoneinfo.zip
USER 10001:10001
WORKDIR /app
EXPOSE 8080
ENTRYPOINT ["/app/server"]
