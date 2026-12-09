#!/bin/bash
# up-web.sh <ID>: caddy and backup only (service-scoped, no deps), then current. Run on the VM after prepare-web.sh.
# The checks after `up` never stop the script: `current` is switched right after a successful `up`, then each container is
# read. (2026-12-09 (16): `{{.State.Health}}` failed on caddy, which has no healthcheck — `docker inspect` templates are
# missingkey=error — and the script stopped before `current`. `index` returns nothing for a missing key instead.)
set -euo pipefail
ID=$1
base="$HOME/letsalarm"
rel="$base/releases/$ID"
[ -d "$rel" ] || { echo "$rel missing"; exit 1; }
dcn() { docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$rel/deploy/compose.oracle.yaml" "$@"; }
date -u +%FT%TZ
start=$(date +%s)
dcn up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup 2>&1
echo "up done in $(($(date +%s)-start))s"
ln -sfn "$rel" "$base/current.new" && mv -T "$base/current.new" "$base/current"
echo "current -> $(readlink "$base/current")"
set +e
for c in letsalarm-caddy-1 letsalarm-backup-1; do
  docker inspect --format '{{.Name}} {{.Id}} {{.State.StartedAt}} {{.State.Status}} restarts={{.RestartCount}} health={{with index .State "Health"}}{{index . "Status"}}{{else}}none{{end}}' "$c" || echo "inspect $c failed"
  docker inspect --format '{{range .Mounts}}{{.Type}} {{.Source}} -> {{.Destination}} rw={{.RW}}{{println}}{{end}}' "$c" || echo "inspect mounts $c failed"
  docker inspect --format 'mem={{.HostConfig.Memory}} cpus={{.HostConfig.NanoCpus}} restart={{.HostConfig.RestartPolicy.Name}} ports={{json .HostConfig.PortBindings}}' "$c" || echo "inspect config $c failed"
done
echo "up-web.sh finished"
