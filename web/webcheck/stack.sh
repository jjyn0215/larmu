#!/bin/sh
# stack.sh env|up|down|logs <run dir> — the web check stack (README). Heavy steps go through larmu-heavy.
#   env   writes <run dir>/stack.env (600) with fresh random secrets (never printed)
#   up    builds the runtime image from server/build/install and starts postgres, server and caddy
#   down  removes the project's containers and volumes (this project only; no global prune)
set -eu
cmd=${1:?env|up|down|logs}; run=${2:?run dir}
here=$(cd "$(dirname "$0")" && pwd); repo=$(cd "$here/../.." && pwd)
envf="$run/stack.env"
port=${CADDY_PORT:-18090}
compose() { docker compose -p larmu-webcheck --env-file "$envf" -f "$repo/deploy/compose.yaml" -f "$here/compose.webcheck.yaml" "$@"; }
case $cmd in
  env)
    umask 077
    cat > "$envf" <<ENV
CADDY_BIND_IP=127.0.0.1
CADDY_PORT=$port
SERVER_IMAGE=lets-alarm-server:webcheck
POSTGRES_IMAGE=lets-alarm-postgres:local
DB_PASSWORD=$(openssl rand -hex 24)
APP_MASTER_KEY=$(openssl rand -base64 32)
PGBACKREST_CIPHER_PASS=$(openssl rand -hex 24)
DEPLOY_ENV=dev
AUTH_VERIFIER=dev-insecure
PUSH_SENDER=log
WEB_ORIGINS=http://localhost:$port
WEB_COOKIE_SECURE=false
WORKER_POLL_SECONDS=5
LARMU_FIREBASE_AUTH_DOMAIN=larmu.app
LARMU_FIREBASE_AUTH_UPSTREAM=letsalarm-dev.firebaseapp.com
WEBCHECK_SITE=$run/site
ENV
    echo "wrote $envf";;
  up)
    /home/devuser/bin/larmu-heavy docker build -f "$repo/deploy/server-runtime.Dockerfile" -t lets-alarm-server:webcheck "${WEBCHECK_INSTALL:-$repo/server/build/install}"
    /home/devuser/bin/larmu-heavy sh -c "$(printf '%s' "docker compose -p larmu-webcheck --env-file '$envf' -f '$repo/deploy/compose.yaml' -f '$here/compose.webcheck.yaml' up -d --no-build --wait postgres server caddy")";;
  down) compose down -v --remove-orphans;;
  logs) compose logs --no-color --timestamps server caddy;;
esac
