# PostgreSQL 17.5 + pgBackRest (PRD 6.7 PITR). Same digest-pinned base as the plain DB image (amd64+arm64 manifest);
# pgBackRest comes from the PGDG apt repository already configured in the official image, version pinned.
FROM postgres:17.5-bookworm@sha256:fbcea1bd13b6a882cd6caa6b58db3ae5c102efe50ec625b3e2a5cbc50db5bfe4
RUN apt-get update \
 && apt-get install -y --no-install-recommends pgbackrest=2.59.3-1.pgdg12+1 \
 && rm -rf /var/lib/apt/lists/* \
 && install -d -o postgres -g postgres -m 0750 /var/lib/pgbackrest /var/spool/pgbackrest /var/log/pgbackrest \
 && install -d -m 0755 /etc/pgbackrest
COPY --chmod=0644 deploy/backup/pgbackrest.conf /etc/pgbackrest/pgbackrest.conf
