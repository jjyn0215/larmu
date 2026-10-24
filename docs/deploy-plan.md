# 운영 배포·HTTPS 계획 (oracle-test3, 작성 2026-10-24)

상태: **승인 대기 — 계획 문서만 있고 아무것도 실행하지 않았다**(SSH·배포·DNS·Cloudflare·Firebase 콘솔 작업 없음).
대상: `ubuntu@100.89.229.73`(oracle-test3, 기존 서비스와 공용 VM)의 `~/letsalarm`, Compose 프로젝트 **`letsalarm`만**.
운영 기준점: [deploy/README](../deploy/README.md) 기록상 release `20261018T223644Z`, Flyway **V1·V2**, Firebase 모드(`auth=FIREBASE, push=FCM`).
배포 전에 VM에서 이 값이 맞는지 다시 확인한다(3.2).

## 0. 요약과 승인 받을 것

| # | 결정 | 권장 | 비고 |
|---|---|---|---|
| 1 | 1절 묶음을 한 번에 배포 | 승인 | Flyway V3·V4·V5가 서버 기동 때 **자동 적용**된다. 초대 영수증 봉인은 **운영 DB 행을 바꾸고 롤백 비호환**이다(4.3) |
| 2 | 사전 조건(2절)의 사용자 작업 | `APP_MASTER_KEY` VM 외부 보관 확인 | 키를 잃으면 봉인 영수증·세션·초대·푸시 토큰 암호문을 모두 못 연다 |
| 3 | 배포 전 로컬 리허설(2.4) | 승인 | 운영 release 코드와 가장 가까운 코드로 V2 → V5 → 롤백 → 재상향을 한 번 돌려 본다 |
| 4 | HTTPS 방식(5절) | **(a) Cloudflare Tunnel + `larmu.app`**, 베타 전까지 Cloudflare Access로 제한 | 사용자 작업: 터널 토큰, Access 정책, Firebase 승인 도메인 |
| 5 | HTTPS 전 임시 확인 경로 | SSH 로컬 포워드로 `http://localhost:<port>` | 브라우저가 secure context로 보므로 웹 로그인·보조 울림을 HTTPS 없이 수동 확인할 수 있다(5.4) |

예상 중단: 서버 컨테이너 교체와 V3~V5 적용 동안 API가 약 1~2분 응답하지 않는다(대상 테이블이 작아 마이그레이션은 수 초).
기존 서비스 컨테이너·포트·방화벽·호스트 패키지는 바꾸지 않고, Docker 전역 prune을 하지 않는다.

## 1. 배포 대상 묶음

운영 release 이후 서버·웹·deploy에 들어간 모든 것이다. 서버 이미지와 `web/dist`·`deploy/`가 **한 release로** 함께 간다.

| 항목 | 내용 | 스키마·데이터 | 근거 |
|---|---|---|---|
| Larmu rename | 서버 패키지 `app.larmu.server`, 메인 클래스가 바뀌어 **새 server 배포본·새 이미지 필수**(구 이미지에 새 파일을 섞지 않음) | 없음 | deploy/README 머리말 |
| S1-a + **V3** | G1 적용 상태(기기 세션별 증거), 409 본문, 소유권 승계(D1) 등 | 새 테이블 `device_alarm_acks`. 기존 테이블 변경 없음. 배포 직후 기존 기기는 다음 ACK 전까지 G1 `UNKNOWN` | [s1-verification](s1-verification.md) 11.5 표 V3 행 |
| S1-b + **V4** | 기기 이름(G3)·그룹 색(D2)·소유권 변경 원인(G9b)·마지막 수정자(D5), `/plan`, resync, 기록 보낸 사람 | NULL 허용 열 6개·CHECK 4개, `alarms.updated_by` backfill(확실한 것만). 짧은 ACCESS EXCLUSIVE | 11.1·11.5 |
| S1-c | `/ring-plan`, 웹 SELF 행동(CSRF·Origin), `/plan` 2,000·`/ring-plan` 200 상한 | **Flyway 없음** | 12.1·12.2 |
| 초대 영수증 봉인 | 응답에 `…token`이 있는 멱등 영수증을 `sealed:v1:`(AES-256-GCM, `APP_MASTER_KEY` 파생 키)로 저장. **기존 평문 행은 Housekeeping이 기동 60초 뒤부터 봉인**. 롤백 전용 `server unseal-receipts` | Flyway 없음, **운영 행을 바꿈**, **롤백 비호환**(4.3). 열 수 없는 영수증은 410 `IDEMPOTENCY_RECEIPT_UNREADABLE` | 13.2~13.4 |
| S1-d + **V5** | 플랜 한도(FREE: 알람 기기 3, 웹 세션 1, 웹 울림 브라우저 1), `PUT /devices/{id}/ringer`, `/ring-plan`은 등록된 브라우저만(403 `RINGER_NOT_ENABLED`), 웹 세션 상한(가장 오래된 것부터 철회, 401 `SESSION_REVOKED`+사유) | `users.plan`(모두 FREE), `devices.ringer_enabled_at`+CHECK, `sessions.revoked_reason`+CHECK. 기존 행 의미 그대로, 3대를 넘는 계정도 그대로 받음(새 활성화만 422) | 14.1·14.2·14.6 |
| S1-d2 | 웹 로그인 응답 `replaced[]`(교체된 내 브라우저 이름·마지막 접속·울리던지) | 없음 | 14.8 |
| S1-d3 | 웹 로그인 `deviceName`(“Chrome · Windows”), G3 이름 규칙 강화 | 없음. **이전 서버는 모르는 키에 400** → 서버 먼저(2.5) | 14.9 |
| 웹 전체 | W1~W13(로그인·가입·일정·그룹·초대·기기·계정·내보내기·삭제·보조 울림·다중 탭·놓친 알람·세션 탭 공유·반응형) + HTTP 출처 쓰기 수정(`62d38e9`) | 없음(정적 파일) | [m4-m5-plan](m4-m5-plan.md) W 상태, README |
| deploy | `compose.oracle.yaml`: `LARMU_FIREBASE_AUTH_DOMAIN` **필수값**. `Caddyfile`: CSP·`Referrer-Policy`·`nosniff`, `/assets/*` 1년·`/fonts/*` 30일·페이지 `no-cache`, 없는 정적 파일 404 | `.env`에 새 값 1개 | deploy/README, W13 |

배포 직후 사용자에게 보이는 변화:
- 무료 계정은 **웹 세션 1개**다. 두 번째 브라우저로 로그인하면 첫 브라우저가 로그아웃된다.
- 알람 받는 기기 한도는 3대다. 기존 초과 계정은 그대로 두고, 새로 켜는 것만 막는다.
- HTTP 주소(`http://100.89.229.73`)에서는 **웹 보조 울림을 켤 수 없다**. secure context가 아니라 브라우저가 Web Locks와 알림을 막는다. 화면은 그 이유를 안내한다. 관리 화면의 읽기·쓰기는 된다(README “HTTP 출처에서 되는 것·안 되는 것”).
- 웹 Google 로그인이 HTTP·IP 주소에서 되는지는 확인되지 않았다(위험 R3). 확인은 5.4 경로나 HTTPS 뒤에 한다.

## 2. 사전 조건

| # | 조건 | 담당 | 확인 방법 |
|---|---|---|---|
| 2.1 | **운영 DB 백업과 복원 확인**: 배포 직전 수동 백업 1개, checksum, 임시 DB 복원 리허설 | 에이전트(배포 승인 뒤) | 3.3 명령. 복원 DB에서 `flyway_schema_history` 1·2를 확인하고 행 수가 0이 아닌지 본 뒤 임시 DB 삭제 |
| 2.2 | **`APP_MASTER_KEY` VM 외부 보관** | **사용자** | VM `.env`에만 있는 키를 오프라인 등 VM 밖에 보관했는지 사용자가 확인한다(M3 체크리스트 1). 에이전트는 값을 출력·복사하지 않는다 |
| 2.3 | `.env` 새 필수값 `LARMU_FIREBASE_AUTH_DOMAIN` | 에이전트(값은 공개값) | `letsalarm-dev` 웹 앱의 auth 도메인이며, 웹 빌드의 `VITE_FIREBASE_AUTH_DOMAIN`과 같은 값이다. 없으면 `compose config`가 `LARMU_FIREBASE_AUTH_DOMAIN required`로 멈춘다. `WEB_ORIGINS`에 실제로 쓰는 웹 출처(예: `http://100.89.229.73`, 5.4를 쓰면 `http://localhost:<port>`)가 있는지도 확인한다. 이 두 줄만 보고 `.env` 전체는 출력하지 않는다 |
| 2.4 | **로컬 리허설**(배포 전) | 에이전트 | 별도 Compose 프로젝트(로컬 LXC, `pitr-rehearsal.sh`처럼 임시 비밀). ① 첫 커밋 `6099b94`의 서버(V1·V2, 운영 release와 가장 가까운 코드)로 DB를 만들고 합성 데이터를 넣는다. ② HEAD 이미지로 올려 V3~V5를 적용하고 스모크한다. 초대를 만들어 봉인을 확인하고 웹 울림을 등록한다. ③ 4.2 롤백(unseal → ringer 정리 → 옛 이미지)과 옛 코드 스모크. ④ 4.4 재상향. 운영 데이터는 쓰지 않는다. 운영 release 바이너리 자체로 하는 확인은 VM에서만 가능하다. 공용 VM에 두 번째 프로젝트를 띄우지 않으므로 이 부분은 남는 위험으로 둔다 |
| 2.5 | **배포 순서: 서버 먼저, 웹은 그 뒤** | 에이전트 | 새 웹은 로그인에 `deviceName`을 보내는데 이전 서버는 이를 400으로 거부한다(14.9). 3.5에서 서버만 먼저 바꿔 확인한 뒤 Caddy(새 `web/dist`)를 올린다. 한 번에 `up`해도 caddy가 `server: service_healthy`에 의존하므로 순서는 지켜지지만, 서버만 먼저 확인하는 쪽이 판단이 쉽다. 되돌릴 때는 **웹도 함께** 옛 release로 돌린다 |
| 2.6 | 자원 여유 | 에이전트 | `free -h`(MemAvailable 2GB 이상), `df -h /`(80% 미만), 기존 서비스 지연·OOM 없음. 하나라도 어긋나면 보류(deploy/README) |
| 2.7 | 로컬 검증 통과 | 에이전트 | 배포 커밋을 **깨끗한 worktree**로 빌드한다(다른 작업의 미커밋 변경 제외). `:shared:jvmTest :server:test`, `:shared:storage:jvmTest`, `pnpm -C web test`·`build`·`test:e2e`(Caddy 포함)·`test:contract`, `compose config` |

## 3. 단계별 명령

L = 로컬 LXC, V = VM(`ubuntu@100.89.229.73`). 무거운 명령은 `larmu-heavy`로 하나씩 실행한다. `<ID>`는 새 release의 UTC ID이고, `<직전 ID>`는 3.2에서 확인한 현재 release다(기록상 `20261018T223644Z`).
`.env`, `firebase.env`, `compose config` 전체 출력은 비밀을 담으므로 출력하지 않는다. 기존 컨테이너에는 어떤 명령도 실행하지 않는다.

### 3.1 빌드·전송 (L)

```bash
c=<승인된 커밋>; ID=$(date -u +%Y%m%dT%H%M%SZ); w=$HOME/larmu-release-$ID
git worktree add --detach "$w" "$c"
# 웹 빌드 env: web/.env.local(600, letsalarm-dev 웹 설정)을 worktree에 복사만 한다(커밋·출력 금지). VITE_API_BASE_URL=/api/v1
install -m 600 web/.env.local "$w/web/.env.local"
cd "$w"
larmu-heavy ./gradlew -PenableAndroid=false -PenableIos=false :shared:jvmTest :server:test :server:installDist --no-daemon
larmu-heavy pnpm -C web install --frozen-lockfile && larmu-heavy pnpm -C web build && larmu-heavy pnpm -C web test
s=$(mktemp -d); mkdir -p "$s/deploy" "$s/web"
cp -a server/build/install/server "$s/server"; cp -a web/dist "$s/web/dist"
cp -a deploy/compose.oracle.yaml deploy/Caddyfile deploy/server-runtime.Dockerfile deploy/backup "$s/deploy/"
tar -C "$s" -czf "$HOME/letsalarm-$ID.tgz" . && sha256sum "$HOME/letsalarm-$ID.tgz"
scp "$HOME/letsalarm-$ID.tgz" ubuntu@100.89.229.73:letsalarm/releases/
```

V: `mkdir ~/letsalarm/releases/<ID> && tar -C ~/letsalarm/releases/<ID> -xzf ~/letsalarm/releases/letsalarm-<ID>.tgz`. 이어서 `sha256sum`이 L의 값과 같은지 본다.

### 3.2 사전 기록·확인 (V)

```bash
base="$HOME/letsalarm"; old="$(readlink -f "$base/current")"; release="$base/releases/<ID>"
echo "$old"                                    # 기록상 releases/20261018T223644Z
free -h; df -h /; ss -lnt; docker stats --no-stream
docker ps --format '{{.Names}} {{.ID}} {{.Status}}' > "$base/records/<ID>-before.txt"   # 기존 서비스 ID·상태 전후 비교용
# 기존 서비스 22/111/3552/6052/6055 TCP 응답도 기록한다(deploy/README).
grep -c '^LARMU_FIREBASE_AUTH_DOMAIN=' "$base/.env"   # 0이면 2.3대로 추가
grep '^WEB_ORIGINS=' "$base/.env"                      # 비밀이 아닌 이 줄만 본다
fb=(--env-file "$base/firebase.env")
dcold() { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$old/deploy/compose.oracle.yaml" "$@"; }
dcold exec -T postgres psql -U alarm -d alarm -Atc "
  SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;                       -- 1·2 기대
  SELECT 'plain_token_receipts', count(*) FROM action_receipts WHERE response_body ~ '\"[A-Za-z0-9_]*[tT]oken\":\"';
  SELECT 'users_multi_web', count(*) FROM (SELECT user_id FROM sessions WHERE kind='WEB' AND revoked_at IS NULL AND expires_at > now() GROUP BY user_id HAVING count(*) > 1) t;
  SELECT 'users_over_3_devices', count(*) FROM (SELECT user_id FROM devices WHERE alarm_enabled AND revoked_at IS NULL GROUP BY user_id HAVING count(*) > 3) t;"
# 이전·새 jar의 마이그레이션 목록(VM에 unzip 없음): 새 쪽에 V3·V4·V5만 더해졌는지
for d in "$old" "$release"; do python3 -c 'import sys,zipfile;print(sorted(n for n in zipfile.ZipFile(sys.argv[1]).namelist() if n.startswith("db/migration/V")))' "$d/server/lib/server.jar"; done
```

모두 개수만 본다. 영수증·세션 내용은 출력하지 않는다.

### 3.3 백업·복원 확인 (V)

```bash
dcold exec -T backup /bin/sh /scripts/backup-once.sh </dev/null
cd "$base/backups" && ls -t alarm-*.dump | head -1      # 방금 만든 파일
sha256sum -c 'alarm-<UTC>-<PID>.dump.sha256'
restore_db="alarm_restore_$(date -u +%Y%m%d%H%M%S)"
dcold exec -T postgres createdb -U alarm "$restore_db"
dcold exec -T postgres pg_restore -U alarm -d "$restore_db" --no-owner --no-acl --exit-on-error < "$base/backups/alarm-<UTC>-<PID>.dump"
dcold exec -T postgres psql -U alarm -d "$restore_db" -Atc 'SELECT version, success FROM flyway_schema_history; SELECT count(*) FROM users;'
dcold exec -T postgres dropdb -U alarm "$restore_db"
```

이 dump는 **4.5 전체 복원의 기준점**이자 봉인 전 평문 영수증이 남는 마지막 백업이다(13.4). 검증이 끝날 때까지 지우지 않는다.

### 3.4 이미지·설정 (V)

```bash
cp -p "$base/.env" "$base/.env.bak-<ID>"                          # 600 유지
# 2.3: LARMU_FIREBASE_AUTH_DOMAIN 줄이 없으면 추가한다(값은 letsalarm-dev auth 도메인, 비밀 아님).
docker build -f "$release/deploy/server-runtime.Dockerfile" -t "letsalarm-server:<ID>" "$release"
docker image inspect --format '{{.Id}} {{.Architecture}}' "letsalarm-server:<ID>"     # arm64
sed -i 's|^SERVER_IMAGE=.*|SERVER_IMAGE=letsalarm-server:<ID>|' "$base/.env"
dc() { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$release/deploy/compose.oracle.yaml" "$@"; }
dc config --quiet
dc up -d --no-build --dry-run 2>&1 | grep -iE 'recreate|create|start'   # server·caddy·backup만 재생성, postgres는 그대로여야 한다
```

### 3.5 서버 먼저 (V)

```bash
dc up -d --no-build --no-deps --wait --wait-timeout 300 server        # 기동 때 Flyway V3·V4·V5 자동 적용
docker logs --since 10m letsalarm-server-1 2>&1 | grep -E 'Migrating|Successfully applied|now at version|auth=|firebase admin initialized|ERROR'
dc exec -T postgres psql -U alarm -d alarm -Atc 'SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;'   # 1~5 모두 t
```

이 시점에는 옛 Caddy(옛 웹)가 새 서버에 붙어 있다. 옛 웹은 새 필드를 보내지 않으므로 호환된다.
health가 5분 안에 ready가 아니거나 마이그레이션이 실패하면 4.2로 간다. PostgreSQL DDL은 트랜잭션이라 실패한 마이그레이션은 반쯤 남지 않는다.

### 3.6 웹·Caddy·backup (V)

```bash
dc up -d --no-build --wait --wait-timeout 180     # caddy(새 web/dist·Caddyfile), backup 재생성
ln -sfn "$release" "$base/current"
```

### 3.7 스모크 (L 또는 사용자 PC, tailnet)

| 확인 | 명령·방법 | 기대 |
|---|---|---|
| 프로세스 | `curl -fsS http://100.89.229.73/api/health` | 200 |
| 준비 | `curl -fsS http://100.89.229.73/api/health/ready` | ready(DB+LISTEN) |
| 웹 | `curl -sS -D - -o /dev/null http://100.89.229.73/` | 200, `Content-Security-Policy`에 `frame-src https://<auth 도메인>`, `Cache-Control: no-cache`, `Referrer-Policy: no-referrer` |
| 정적 파일 | `/assets/<실제 파일>`·`/fonts/pretendard/PretendardVariable.subset.0.woff2`·`/assets/missing-0000.js` | immutable 1년 / 30일 / **404** |
| 인증 경계 | `curl -s -o /dev/null -w '%{http_code}' http://100.89.229.73/api/v1/ring-plan` | 401 |
| Firebase 모드 | 가짜 토큰 `POST /api/v1/sessions/web`(`{"idToken":"invalid"}`, `Origin`은 `WEB_ORIGINS` 값) | 503이 아니라 401 `INVALID_ID_TOKEN` |
| 봉인 | 기동 2분 뒤 3.2의 `plain_token_receipts` 쿼리 | 0 |
| 백업 | `dc ps` | backup healthy. 다음 날 03:15 KST에 새 dump |
| 기존 서비스 | `docker ps` 전후 비교, 22/111/3552/6052/6055 | ID·StartedAt·RestartCount 그대로, 응답 그대로 |
| 자원 | `docker stats --no-stream` | 예산 안(server 2GiB, postgres 3GiB, caddy 150MiB, backup 500MiB) |
| 로그 | server·caddy 로그에 토큰·키·`.env` 값 흔적 없음 | 없음 |

결과는 `~/letsalarm/records/<ID>-*.txt`에 개수·상태만 남긴다. 이전 release·이미지와 3.3 백업은 검증이 끝날 때까지 지우지 않는다.

## 4. 롤백

### 4.1 판단

| 증상 | 대응 |
|---|---|
| 서버가 ready가 되지 않음, 마이그레이션 실패, 기존 서비스 영향 | **즉시 4.2**(코드만) |
| 기능 결함이지만 데이터는 정상 | 고친 release로 다시 올리기(롤포워드)를 먼저 검토하고, 급하면 4.2 |
| 스키마 자체가 문제(드문 경우) | 4.2 뒤 4.5(스키마까지). 데이터 손실이 있으므로 사용자 승인이 필요하다 |

### 4.2 코드만 되돌리기 (스키마 V5 유지) — 기본 롤백

옛 release(`<직전 ID>`)의 서버·웹·Caddyfile로 함께 돌린다. V3·V4·V5는 추가만 한 변경이라 옛 코드가 그대로 쓸 수 있다. 다만 봉인과 V5 CHECK 때문에 **다음 순서를 지킨다**.

```bash
dc stop server                                                     # ① 새 서버 중지(새 봉인·Housekeeping 재봉인 방지)
dc run --rm --no-deps server unseal-receipts                       # ② 봉인 해제(새 이미지·같은 APP_MASTER_KEY). 로그: opened=<n> unreadable=<m>
dc exec -T postgres psql -U alarm -d alarm -c \
  'UPDATE devices SET ringer_enabled_at = NULL WHERE ringer_enabled_at IS NOT NULL;'   # ③ V5 울림 등록 정리
cp -p "$base/.env.bak-<ID>" "$base/.env"                            # ④ 옛 SERVER_IMAGE
docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" \
  -f "$base/releases/<직전 ID>/deploy/compose.oracle.yaml" up -d --no-build --wait   # ⑤ 옛 release(옛 웹 포함)
ln -sfn "$base/releases/<직전 ID>" "$base/current"
```

| 단계 | 왜 | 위험·데이터 손실 |
|---|---|---|
| ② 봉인 해제 | 옛 이미지는 `sealed:v1:` 본문을 몰라 재전송에 그 문자열을 그대로 돌려준다. 클라이언트는 해석에 실패하고 그 초대 링크를 다시 받을 수 없다(13.3) | 손실 없음. 풀린 영수증은 다시 평문 토큰이 된다(배포 전과 같은 상태). 열 수 없는 행(`unreadable`)은 옛 이미지에서도 재생할 수 없다. 서버가 켜진 채 실수로 실행했으면 서버를 다시 띄워 재봉인한 뒤 ①부터 다시 한다 |
| ③ `ringer_enabled_at` 정리 | 옛 코드는 로그아웃·웹 로그인 정리 때 `revoked_at`만 바꾸므로, 등록이 남은 웹 행을 퇴역시키면 CHECK `devices_ringer_live_web`에 걸려 실패한다(14.6) | 웹 울림 등록이 모두 풀린다. 다시 올린 뒤 사용자가 “이 브라우저에서 울리기”를 다시 켜야 한다. 다른 데이터 손실은 없다 |
| ⑤ 옛 release | 새 웹은 `deviceName`을 보내서 옛 서버가 400을 준다. 그래서 웹도 함께 옛 것으로 돌린다(14.9). 옛 compose는 `LARMU_FIREBASE_AUTH_DOMAIN`을 요구하지 않는다 | 옛 코드가 도는 동안: 한도는 예전 값(기기 5, 웹 세션 무제한)이다. 옛 코드는 새 열(기기 이름·그룹 색·소유권 원인·수정자·적용 증거)을 읽지도 쓰지도 않는다. 새 Android 빌드는 아직 배포되지 않아 옛 서버로 오는 새 필드는 없다 |

확인: health·웹 200, `flyway_schema_history`는 1~5 그대로다(옛 Flyway는 “스키마가 더 새것”이라는 경고만 내고 기동한다. 근거는 11.5 로컬 확인이며, 운영 release 바이너리로는 2.4 한계).

### 4.3 봉인 해제만 따로 볼 때

봉인은 스키마가 아니라 행 내용이다. 롤백하지 않는 한 풀지 않는다.
봉인 전 평문 토큰은 배포 전 백업(3.3 dump 포함, 7일 보관)·WAL·vacuum 전 행 버전에 남는다. 아직 유효한 초대 링크는 최대 7일 뒤 모두 만료된다(13.4).
즉시 줄이려면 배포 뒤 해당 초대를 회수한다.

### 4.4 다시 올릴 때(4.2 뒤 재상향)

서버를 멈춘 상태에서, 새 이미지를 띄우기 **직전에** [s1-verification](s1-verification.md) 11.5의 “다시 V4 코드로 올릴 때 정리” SQL을 실행한다. `:rollback_at`은 새 이미지를 멈춘 시각이다.
옛 코드가 바꾼 수정자·소유권 원인을 정리해 틀린 이름이 보이지 않게 한다. 봉인은 Housekeeping이 다시 하고, 웹 울림은 사용자가 다시 켠다.
옛 코드가 돌던 동안 늘어난 기기는 유지되고(새 활성화만 막힘), 웹 세션은 다음 로그인 때 1개로 줄어든다.

### 4.5 스키마까지 되돌리기 (V2로) — 사용자 승인 필요

4.2를 마친 뒤(옛 이미지가 돌거나 서버가 멈춘 상태)에만 실행한다. 새 코드가 도는 중에 열을 지우면 그 코드의 쿼리가 실패한다.
순서는 V5 → V4 → V3이고, SQL은 근거 문서의 것을 그대로 쓴다: 14.6의 2번(V5), 11.5의 2번(V4, V3 줄 포함).

| 되돌리는 것 | 사라지는 데이터 |
|---|---|
| V5 | `users.plan`(모두 FREE라 실질 없음), 웹 울림 등록(4.2에서 이미 지움), 세션 철회 사유(사유 안내 대신 일반 만료처럼 보임) |
| V4 | 기기 이름, 그룹 색, 소유권 변경 원인·이전 Owner, 알람 마지막 수정자 |
| V3 | 기기별 적용 증거(G1 화면은 다음 ACK 전까지 `UNKNOWN`) |

대안: **3.3 dump 전체 복원**(새 DB/볼륨에 복원 → 검증 → 전환, deploy/README “일일 백업·복원”).
이 경우 배포 뒤의 모든 쓰기(알람·그룹·초대·가입)를 잃는다. 그 사이의 철회는 외부 철회 원장으로 `reapply-revocations`를 다시 적용해야 한다(M3 복구 런북 5).
**파괴적이므로 사용자 승인 후에만** 한다. 대부분은 4.2로 충분하고, 4.5는 스키마 자체가 원인일 때만 쓴다.

## 5. HTTPS(I4) 선택지

### 5.1 왜 필요한가

웹 보조 울림(Web Locks·알림 권한), Secure 쿠키(`__Host-`), `crypto.subtle` 등은 secure context에서만 동작한다. Firebase Google 로그인은 승인 도메인이 필요하다.
Play 개인정보처리방침 URL, 초대 App Links(`https://larmu.app/invite`, `/.well-known/assetlinks.json`)에는 공개 HTTPS 도메인이 필요하다.

### 5.2 비교

| | (a) Cloudflare Tunnel + `larmu.app` | (b) Tailscale ts.net 인증서 |
|---|---|---|
| 누가 쓸 수 있나 | 인터넷 누구나. 베타 전에는 Access로 허용 계정만 | **tailnet 기기만**(베타 테스터·Play·App Links 불가) |
| 주소 | `https://larmu.app` (제품 주소 그대로) | `https://<호스트>.<tailnet>.ts.net` (나중에 다시 바꿔야 함) |
| VM 변경 | Compose 프로젝트 `letsalarm` 안에 `cloudflared` 컨테이너 1개(아웃바운드 연결만, 호스트 포트·방화벽 무변경) | 호스트에서 `tailscale cert` 실행(호스트 명령, sudo/operator 필요할 수 있음), 인증서·키 파일 마운트, **새 포트 443 publish**(100.89.229.73, 비어 있는지 확인), 90일마다 갱신(수동 또는 호스트 타이머 = 호스트 변경) |
| TLS 종료 | Cloudflare 엣지. Cloudflare가 요청 내용(쿠키·알람 제목)을 처리하므로 개인정보처리방침에 처리자로 적는다 | VM의 Caddy(제3자 없음) |
| 사용자 작업 | Cloudflare Zero Trust에서 터널 생성 → **토큰**(VM `~/letsalarm/cloudflared.env` 600, stdin 파이프로 전송). Public Hostname `larmu.app` → `http://caddy:80`(DNS CNAME 자동). **Access** 애플리케이션과 허용 이메일 정책. **Firebase 승인 도메인에 `larmu.app` 추가** | Tailscale 관리 콘솔에서 MagicDNS·HTTPS Certificates 켜기, 호스트 명령 승인, **Firebase 승인 도메인에 ts.net 이름 추가**. 인증서 투명성 로그에 tailnet 이름이 공개된다 |
| 장점 | 제품 목표(D3·I4)와 같음, 방화벽 무변경, 엣지 TLS·DDoS 완화, Access로 베타 전 차단 | 공개 노출 없음, 제3자 TLS 종료 없음, HTTPS 전용 기능의 내부 시험만이라면 빠름 |
| 단점 | Cloudflare 의존, 컨테이너 1개 추가(메모리 약 64MiB 예산 필요), 클라이언트 IP 처리 변경 필요, Access가 App Links·앱 API를 막지 않게 경로 예외 필요 | 실사용자 불가, 호스트 수준 작업과 갱신 부담, `larmu.app` 작업은 결국 다시 해야 함. Funnel로 공개해도 ts.net 주소·대역폭 제한이라 비권장 |

### 5.3 권장: (a) Cloudflare Tunnel, 베타 전까지 Access 제한 (m4-m5-plan D3 권장안과 같음)

연쇄 변경(승인 뒤 에이전트가 deploy 파일·서버 설정으로 구현, 배포는 별도 승인):

| 항목 | 변경 | 영향 |
|---|---|---|
| `cloudflared` | `compose.oracle.yaml`에 서비스 추가: 이미지 digest 고정(arm64 포함), `tunnel --no-autoupdate run`, 토큰은 env 파일로만, `mem_limit`·`cpus`, 포트 없음, 네트워크 안 **고정 IP** | 자원 예산 갱신(deploy/README) |
| 클라이언트 IP | Caddy가 **cloudflared 고정 IP에서 온 요청만** `CF-Connecting-IP`를 믿고, 그 값을 `X-Forwarded-For`로 서버에 한 번만 넘긴다. Tailscale로 들어온 요청(호스트 게이트웨이)은 믿지 않는다 | 이걸 안 하면 모든 사용자가 cloudflared IP 하나로 보여 레이트리밋을 함께 소모한다 |
| Secure 쿠키 | `WEB_COOKIE_SECURE=true` → 쿠키 이름 `__Host-la_session` | 기존 웹 세션은 한 번 끝나고 모두 다시 로그인한다. 이후 Tailscale HTTP로는 웹 로그인이 안 된다(health·운영 점검용으로만 남음). Android 세션(bearer)은 영향 없음 |
| Origin | `WEB_ORIGINS=https://larmu.app`(HTTP 출처 제거) | CSRF·Origin 검사 기준 |
| HSTS | `.app`은 이미 브라우저에 HSTS 프리로드된 TLD다. 그래도 응답에 `Strict-Transport-Security: max-age=31536000`을 넣는다. Caddy에서 cloudflared IP로 온 요청에만 붙이거나 Cloudflare 엣지 설정으로 한다(둘 중 하나) | HTTP 응답의 HSTS는 무시되므로 Tailscale HTTP 경로에는 붙이지 않는다 |
| Firebase | 승인 도메인에 `larmu.app` 추가(사용자). 웹 API 키를 HTTP referrer(`larmu.app/*`, `localhost`)로 제한하는 것은 권장 강화 항목 | CSP `frame-src`는 지금 auth 도메인 그대로. Safari의 제3자 저장소 차단으로 팝업 로그인이 막히면, auth 도메인을 `larmu.app`으로 두는 방식(`/__/auth` 프록시)을 그때 검토한다 |
| Access 예외 | `/.well-known/assetlinks.json`(App Links 검증기), `/api/*`(Android 앱. 자체 인증이 있음)는 Access 우회 또는 서비스 토큰. 웹 화면은 Access 쿠키가 같은 호스트의 `/api`에도 적용된다 | 정책을 잘못 두면 앱 로그인과 App Links 검증이 실패한다 |
| 공개 노출 | 위협 모델이 Tailscale 내부에서 인터넷으로 바뀐다. 레이트리밋 점검, 감사 로그, 업타임 감시(PRD M7 항목)를 앞당긴다 | Access 해제(베타 공개) 전에 완료 |
| 정적 문서 | `/privacy`·`/terms`·`/support`(ko/en), 운영자·문의 이메일은 D7 | Play 제출 전 필요, I4 자체에는 필수 아님 |

### 5.4 HTTPS 전 임시 수동 확인 경로 (변경 없음)

사용자 PC에서 `ssh -N -L 18080:100.89.229.73:80 ubuntu@100.89.229.73`로 포워드한 뒤 `http://localhost:18080`을 연다.
`localhost`는 secure context이고 Firebase 기본 승인 도메인이라, 웹 Google 로그인·보조 울림(T 표)을 HTTPS 없이 확인할 수 있다.
필요한 것은 `WEB_ORIGINS`에 `http://localhost:18080`을 더하는 것뿐이다(Secure 쿠키는 끈 채). 제품 경로가 아니라 확인용이며, (a) 적용 뒤 이 Origin은 뺀다.

## 6. 배포 뒤 수동 확인표

| # | 항목 | 방법 | 기대 | 선행 |
|---|---|---|---|---|
| M1 | 웹 Google 로그인 | 5.4 또는 HTTPS에서 로그인 → 기기 화면 | 팝업이 CSP 아래에서 열림(콘솔 CSP 위반 0), 웹 행 이름이 “Chrome · Windows” 형식 | 2.3 auth 도메인, (HTTPS면) 승인 도메인 |
| M2 | 웹 쓰기·세션 | 알람 만들기·수정, 초대 링크 만들기·복사, 다른 탭 로그아웃 따라가기, 두 번째 브라우저 로그인 | 쓰기 성공. 첫 브라우저에 “다른 브라우저에서 로그인해서 로그아웃됐어요”, 새 브라우저에 “이전 브라우저(이름)에서 로그아웃됐어요” | M1 |
| M3 | 보조 울림 T1·T11·T12·T12b·T17 | [web-ringing-plan](web-ringing-plan.md) 6.1 표(알림 `tag`·`requireInteraction`·클릭 포커스, 탭 3개·리더 닫기, freeze·절전·5분 숨김·bfcache, 로그아웃) | 한 번만 울림, 중복 없음, 이어 울림, 로그아웃 시 정지 | secure context(5.4 또는 HTTPS) |
| M4 | Safari·Firefox | 같은 화면을 최신 Safari·Firefox(가능하면 ESR)에서 | 레이아웃·모션 대체·글꼴 조각 로드, Safari 팝업 로그인, 알림 권한 흐름. 지원 하한은 README(Chrome·Edge 111, Safari 15.4, Firefox 121) | M1 |
| M5 | 휴대폰·태블릿 브라우저 | 실제 휴대폰·태블릿·2-in-1에서 | 휴대폰·태블릿 배너, 울림 설정 숨김(O2), 관리 화면 동작 | — |
| M6 | Android 실기기 연결 | I1(Credential Manager → Firebase → `POST /account/enroll`·`/devices`) 이후. 운영 서버 주소는 HTTPS 결정에 따름 | 로그인·기기 등록 200, 기기 3대 한도(4번째 켜기 422), G1 적용 상태, 웹 행 울림 끄기 | I1(필요하면 I2 FCM) |
| M7 | 운영 하루 뒤 | backup 새 dump·checksum, 봉인 평문 0 유지, `docker stats`, 서버 로그 오류·비밀 흔적 | 정상 | — |

결과는 날짜·브라우저·관측 시각과 함께 m4-m5-plan I4 행(또는 별도 검증 기록)에 남긴다. 알림이 뜬 것과 소리가 들린 것은 구분해 적는다.

## 7. 이 문서에서 정하지 않은 것·남는 위험

- 운영 release 바이너리(V1·V2) 자체가 V5 DB에서 기동하는지는 VM에서만 확인할 수 있다. 2.4는 가장 가까운 코드(`6099b94`)로 확인한다.
- HTTP 출처의 웹 Google 로그인 가능 여부(R3)는 확인하지 않았다. 5.4 경로로 우회한다.
- PITR은 여전히 oracle 구성에 없다. 같은 VM의 일일 `pg_dump`뿐이라 VM 소실 보호와 RPO 5분은 아니다(deploy/README).
- Actions 커밋 SHA 고정(O15), 문구 계약 크기(O19)는 배포와 무관한 이관 항목이다.
