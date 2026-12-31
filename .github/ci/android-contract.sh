#!/usr/bin/env bash
# The new Android app's account contract (ADR 0043 decision 6) against the real Go server: the deploy compose stack (PostgreSQL,
# the migrate service, the Go server of compose.server-go.yaml) with the server's port on 127.0.0.1:18080
# (android-contract.compose.yaml), AUTH_VERIFIER=dev-insecure (`dev:<subject>` ID tokens: never production, where the server
# refuses it), PUSH_SENDER=log, a master key made here; the rest from deploy/.env.example's placeholders. Then the app's
# contract tests (android/core/data, app.larmu.core.data.contract) with the app's own Retrofit client, decoding strictly.
# Fails unless every one of them ran: none skipped, at least one. The images are built before (ci.yaml `android-contract`).
# R3-2's sync contract raises an account's event floor (the 410 of an old cursor) and expires a remote snooze (read after it
# expired) through an SQL hook written here: an executable that runs its stdin with psql in the stack's PostgreSQL container
# (-PlarmuContractSql). Both sync tests need it.
# The compose state and logs (only values the test made up) go to $RUNNER_TEMP/android-contract; the stack is removed with its
# volumes whatever happens.
set -euo pipefail
cd "$(dirname "$0")/../.."
url=http://127.0.0.1:18080
export APP_MASTER_KEY
APP_MASTER_KEY=$(openssl rand -base64 32)
export AUTH_VERIFIER=dev-insecure PUSH_SENDER=log POSTGRES_IMAGE=lets-alarm-postgres:local
compose=(docker compose -p larmu-android-contract --env-file deploy/.env.example
  -f deploy/compose.yaml -f deploy/compose.server-go.yaml -f .github/ci/android-contract.compose.yaml)
logs=${RUNNER_TEMP:-/tmp}/android-contract
mkdir -p "$logs"
cleanup() {
  local code=$?
  "${compose[@]}" ps -a > "$logs/ps.txt" 2>&1 || true
  "${compose[@]}" logs --no-color --timestamps > "$logs/compose.log" 2>&1 || true
  if [ "$code" -ne 0 ]; then
    echo "::group::compose state and logs"
    cat "$logs/ps.txt"
    tail -n 200 "$logs/compose.log"
    echo "::endgroup::"
  fi
  "${compose[@]}" down -v --remove-orphans > /dev/null 2>&1 || true
  exit "$code"
}
trap cleanup EXIT

# The server waits for its migrate service, that for PostgreSQL (compose depends_on).
"${compose[@]}" up -d --no-build server
ready=""
for _ in $(seq 1 60); do
  if curl -fsS "$url/api/health/ready" > /dev/null 2>&1; then ready=yes; break; fi
  sleep 3
done
[ -n "$ready" ] || { echo "::error::the Go server did not answer $url/api/health/ready"; exit 1; }
"${compose[@]}" ps

sql=$logs/sql.sh
postgres=$("${compose[@]}" ps -q postgres)
[ -n "$postgres" ] || { echo "::error::no PostgreSQL container in the stack"; exit 1; }
printf '#!/usr/bin/env bash\nexec docker exec -i %q psql -X -v ON_ERROR_STOP=1 -qAt -U alarm -d alarm\n' "$postgres" > "$sql"
chmod +x "$sql"

results=android/core/data/build/test-results/testDebugUnitTest
rm -rf "$results"
# --rerun: never a result from the build cache (the base URL is a test input too).
android/gradlew -p android :core:data:testDebugUnitTest --tests 'app.larmu.core.data.contract.*' \
  "-PlarmuContractBaseUrl=$url/api/v1" "-PlarmuContractSql=$sql" --rerun

python3 -I - "$results" <<'PY'
import glob, re, sys
tests = skipped = failed = 0
for path in glob.glob(sys.argv[1] + "/TEST-app.larmu.core.data.contract.*.xml"):
    head = re.search(r'tests="(\d+)" skipped="(\d+)" failures="(\d+)" errors="(\d+)"', open(path, encoding="utf-8").read())
    tests += int(head[1]); skipped += int(head[2]); failed += int(head[3]) + int(head[4])
print(f"android contract (go): {tests} tests, {skipped} skipped, {failed} failed")
if tests == 0 or skipped or failed:
    print("::error::the contract tests did not all run against the server")
    sys.exit(1)
PY
