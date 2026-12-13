# 운영 배포·HTTPS 계획 (oracle-test3, 작성 2026-10-24)

상태: **1~3절 배포 완료**(2026-10-25 첫 배포, 2026-10-28 현재 release `20261028T112947Z`), **3.8 HTTPS 켬(2026-10-29, ①·② 완료)** — 결과는 [deploy/README](../deploy/README.md) 운영 기록 (1)~(4). 6절 수동 확인(Access 통과 뒤 웹 로그인·보조 울림 등)은 남았다. 리뷰(Gemini) 조건부 승인 반영, 로컬 리허설 통과(8절).
대상: `ubuntu@100.89.229.73`(oracle-test3, 기존 서비스와 공용 VM)의 `~/letsalarm`, Compose 프로젝트 **`letsalarm`만**.
운영 기준점: [deploy/README](../deploy/README.md) 기록상 release `20261018T223644Z`, Flyway **V1·V2**, Firebase 모드(`auth=FIREBASE, push=FCM`).
배포 전에 VM에서 이 값이 맞는지 다시 확인한다(3.2).

## 0. 요약과 승인 받을 것

| # | 결정 | 권장 | 비고 |
|---|---|---|---|
| 1 | 1절 묶음을 한 번에 배포 | 승인 | Flyway V3·V4·V5가 서버 기동 때 **자동 적용**된다. 초대 영수증 봉인은 **운영 DB 행을 바꾸고 롤백 비호환**이다(4.3) |
| 2 | 사전 조건(2절)의 사용자 작업 | `APP_MASTER_KEY` VM 외부 보관 — **사용자 확인 완료(2026-10-24)** | 키를 잃으면 봉인 영수증·세션·초대·푸시 토큰 암호문을 모두 못 연다 |
| 3 | 배포 전 로컬 리허설(2.4) | **완료**(8절) | `6099b94` ↔ `9e814b0`로 V2 → V5 → 코드 되돌리기 → 재상향 → 스키마 되돌리기 → 재상향 모두 통과. 리허설 중 서버 수정 1건(`unseal-receipts`, 리뷰 대상) |
| 4 | HTTPS 방식(5절) | **(a) Cloudflare Tunnel + `larmu.app`**, 베타 전까지 Cloudflare Access로 제한 — **사용자 승인 2026-10-25**(5.3.1 A). 구현은 브랜치 `i4`, 절차는 3.8·4.6 | 사용자 작업: 3.8.1(터널·토큰·경로·Access·Firebase 승인 도메인). 배포는 별도 승인 |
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
| 웹 전체 | W1~W13(로그인·가입·일정·그룹·초대·기기·계정·내보내기·삭제·보조 울림·다중 탭·놓친 알람·세션 탭 공유·반응형) + HTTP 출처 쓰기 수정(`62d38e9`) | 없음(정적 파일) | [m4-m5-plan](m4-m5-plan.md) W 상태, worklog.md |
| deploy | `compose.oracle.yaml`: `LARMU_FIREBASE_AUTH_DOMAIN` **필수값**. `Caddyfile`: CSP·`Referrer-Policy`·`nosniff`, `/assets/*` 1년·`/fonts/*` 30일·페이지 `no-cache`, 없는 정적 파일 404 | `.env`에 새 값 1개 | deploy/README, W13 |

배포 직후 사용자에게 보이는 변화:
- 무료 계정은 **웹 세션 1개**다. 두 번째 브라우저로 로그인하면 첫 브라우저가 로그아웃된다.
- 알람 받는 기기 한도는 3대다. 기존 초과 계정은 그대로 두고, 새로 켜는 것만 막는다.
- HTTP 주소(`http://100.89.229.73`)에서는 **웹 보조 울림을 켤 수 없다**. secure context가 아니라 브라우저가 Web Locks와 알림을 막는다. 화면은 그 이유를 안내한다. 관리 화면의 읽기·쓰기는 된다(worklog.md “HTTP 출처에서 되는 것·안 되는 것”).
- 웹 Google 로그인이 HTTP·IP 주소에서 되는지는 확인되지 않았다(위험 R3). 확인은 5.4 경로나 HTTPS 뒤에 한다.

## 2. 사전 조건

| # | 조건 | 담당 | 확인 방법 |
|---|---|---|---|
| 2.1 | **운영 DB 백업과 복원 확인**: 배포 직전 수동 백업 1개, checksum, 임시 DB 복원 리허설 | 에이전트(배포 승인 뒤) | 3.3 명령. 복원 DB에서 `flyway_schema_history` 1·2를 확인하고 행 수가 0이 아닌지 본 뒤 임시 DB 삭제 |
| 2.2 | **`APP_MASTER_KEY` VM 외부 보관** — **완료(사용자 확인 2026-10-24)** | **사용자** | VM `.env`에만 있는 키를 오프라인 등 VM 밖에 보관했는지 사용자가 확인한다(M3 체크리스트 1). 에이전트는 값을 출력·복사하지 않는다 |
| 2.3 | `.env` 새 필수값 `LARMU_FIREBASE_AUTH_DOMAIN` | 에이전트(값은 공개값) | `letsalarm-dev` 웹 앱의 auth 도메인이며, 웹 빌드의 `VITE_FIREBASE_AUTH_DOMAIN`과 같은 값이다. 없으면 `compose config`가 `LARMU_FIREBASE_AUTH_DOMAIN required`로 멈춘다. `WEB_ORIGINS`에 실제로 쓰는 웹 출처(예: `http://100.89.229.73`, 5.4를 쓰면 `http://localhost:<port>`)가 있는지도 확인한다. 이 두 줄만 보고 `.env` 전체는 출력하지 않는다 |
| 2.4 | **로컬 리허설**(배포 전) — **완료 2026-10-24, 8절** | 에이전트 | 별도 Compose 프로젝트(로컬 LXC, `pitr-rehearsal.sh`처럼 임시 비밀). ① 첫 커밋 `6099b94`의 서버(V1·V2, 운영 release와 가장 가까운 코드)로 DB를 만들고 합성 데이터를 넣는다. ② HEAD 이미지로 올려 V3~V5를 적용하고 스모크한다. 초대를 만들어 봉인을 확인하고 웹 울림을 등록한다. ③ 4.2 롤백(unseal → ringer 정리 → 옛 이미지)과 옛 코드 스모크. ④ 4.4 재상향. 운영 데이터는 쓰지 않는다. 운영 release 바이너리 자체로 하는 확인은 VM에서만 가능하다. 공용 VM에 두 번째 프로젝트를 띄우지 않으므로 이 부분은 남는 위험으로 둔다 |
| 2.5 | **배포 순서: 서버 먼저, 웹은 그 뒤** | 에이전트 | 새 웹은 로그인에 `deviceName`을 보내는데 이전 서버는 이를 400으로 거부한다(14.9). 3.5에서 서버만 먼저 바꿔 확인한 뒤 Caddy(새 `web/dist`)를 올린다. 한 번에 `up`해도 caddy가 `server: service_healthy`에 의존하므로 순서는 지켜지지만, 서버만 먼저 확인하는 쪽이 판단이 쉽다. 되돌릴 때는 **웹도 함께** 옛 release로 돌린다 |
| 2.6 | 자원 여유 | 에이전트 | `free -h`(MemAvailable 2GB 이상), `df -h /`(80% 미만), 기존 서비스 지연·OOM 없음. 하나라도 어긋나면 보류(deploy/README) |
| 2.7 | 로컬 검증 통과 | 에이전트 | 배포 커밋을 **깨끗한 worktree**로 빌드한다(다른 작업의 미커밋 변경 제외). `:shared:jvmTest :server:test`, `:shared:storage:jvmTest`, `pnpm -C web test`·`build:release`(자리표시자·미완성 번역이 남으면 실패)·`test:e2e`(Caddy 포함)·`test:contract`, `compose config` |

## 3. 단계별 명령

L = 로컬 LXC, V = VM(`ubuntu@100.89.229.73`). 무거운 명령은 `/home/devuser/bin/larmu-heavy`로 하나씩 실행한다(비로그인 셸의 `PATH`에는 없다). `<ID>`는 새 release의 UTC ID이고, `<직전 ID>`는 3.2에서 확인한 현재 release다(기록상 `20261018T223644Z`).
`.env`, `firebase.env`, `compose config` 전체 출력은 비밀을 담으므로 출력하지 않는다. 기존 컨테이너에는 어떤 명령도 실행하지 않는다.

### 3.1 빌드·전송 (L)

```bash
c=<승인된 커밋>; ID=$(date -u +%Y%m%dT%H%M%SZ); w=$HOME/larmu-release-$ID
git worktree add --detach "$w" "$c"
# 웹 빌드 env: web/.env.local(600, letsalarm-dev 웹 설정)을 worktree에 복사만 한다(커밋·출력 금지). VITE_API_BASE_URL=/api/v1
install -m 600 web/.env.local "$w/web/.env.local"
cd "$w"; H=/home/devuser/bin/larmu-heavy
$H ./gradlew -PenableAndroid=false -PenableIos=false :shared:jvmTest :server:test :server:installDist --no-daemon
$H pnpm -C web install --frozen-lockfile && $H pnpm -C web test:contract   # :server:test 바로 뒤(골든이 소스보다 새것)
$H ./gradlew :shared:storage:jvmTest --no-daemon
# 배포 빌드는 build:release(LARMU_RELEASE=1): 약관과 방침의 자리표시자(시행일 docs/legal/effective.json 등), 미완성 번역이 남으면 실패한다.
$H pnpm -C web build:release && $H pnpm -C web test && LARMU_CADDY=<caddy 2.10.0> $H pnpm -C web test:e2e
s=$(mktemp -d); mkdir -p "$s/deploy" "$s/web"
cp -a server/build/install/server "$s/server"; cp -a web/dist "$s/web/dist"
cp -a deploy/compose.oracle.yaml deploy/Caddyfile deploy/server-runtime.Dockerfile deploy/backup "$s/deploy/"   # cloudflared.token은 release에 넣지 않는다(3.8.1 B)
tar -C "$s" -czf "$HOME/letsalarm-$ID.tgz" . && sha256sum "$HOME/letsalarm-$ID.tgz"
scp "$HOME/letsalarm-$ID.tgz" ubuntu@100.89.229.73:letsalarm/releases/
cd - && git worktree remove --force "$w" && rm -rf "$s"   # worktree 안에 복사한 web/.env.local도 함께 지운다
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
ls "$old"/server/lib/flyway-*.jar "$release"/server/lib/flyway-*.jar   # 옛 release가 V5 DB에서 뜨는 근거는 Flyway의 future 허용(4.2): 버전을 기록한다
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
# 2.3을 먼저: LARMU_FIREBASE_AUTH_DOMAIN(값은 letsalarm-dev auth 도메인, 비밀 아님)과 WEB_ORIGINS(실제로 쓰는 웹 출처).
# 그다음 백업한다 — 롤백(4.2 ④)이 이 백업으로 돌아가도 새 필수값이 남아, 재상향(4.4)에서 빠지지 않는다.
cp -p "$base/.env" "$base/.env.bak-<ID>"                          # 600 유지, 옛 SERVER_IMAGE
docker build -f "$release/deploy/server-runtime.Dockerfile" -t "letsalarm-server:<ID>" "$release"
docker image inspect --format '{{.Id}} {{.Architecture}}' "letsalarm-server:<ID>"     # arm64
sed -i 's|^SERVER_IMAGE=.*|SERVER_IMAGE=letsalarm-server:<ID>|' "$base/.env"
dc() { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$release/deploy/compose.oracle.yaml" "$@"; }
dc config --quiet
dc up -d --no-build --no-deps --dry-run server 2>&1 | grep -iE 'recreate|create|start'        # server만
dc up -d --no-build --no-deps --dry-run caddy backup 2>&1 | grep -iE 'recreate|create|start'  # caddy·backup만(+ 처음이면 network letsalarm_tunnel). postgres가 나오면 멈춘다
```

**알려진 제약 — 서비스를 지정하지 않은 `up` 금지(2026-10-28)**: VM의 Docker Compose가 **v5.6.1**로 바뀐 뒤(컨테이너는 v5.3.1로 만들어졌다. 10-27 VM 재시작 무렵 호스트 갱신으로 보이며 우리 작업이 아니다)부터, 서비스를 지정하지 않은 `up`은 설정 해시가 같아도 **postgres를 재생성**한다. 배포 전 상태의 옛 compose로 dry-run해도 같았다. 그래서 이 문서의 `up`은 모두 `--no-deps`와 서비스 이름을 쓴다: 서버는 `… --no-deps … server`, 웹·백업은 `… --no-deps … caddy backup`, 터널은 `… --no-deps … cloudflared`. dry-run도 같은 서비스 지정으로 하고, 출력에 postgres가 없어야 한다. postgres를 다시 만들 일이 생기면(이미지 변경 등) 따로 승인받아 `--no-deps postgres`로만 한다.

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
dc up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup     # caddy(새 web/dist·Caddyfile), backup 재생성. postgres는 건드리지 않는다(3.4 제약)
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

### 3.8 HTTPS 전환 — Cloudflare Tunnel + `larmu.app` (I4, 5.3 (a)·5.3.1 A, 사용자 승인 2026-10-25)

구현은 브랜치 `i4`다. 이 절은 **배포 승인 뒤** 순서이고, 3.8.1은 사용자가 하는 일이다. 바뀌는 것은 다음과 같다.
- `compose.oracle.yaml`:
  - 서비스 `cloudflared`를 더한다. `cloudflare/cloudflared:2026.10.3@sha256:faa8e0a1…`(amd64·arm64 multi-arch index)에 `tunnel --no-autoupdate run`을 쓰고, 100MiB/0.05 CPU다. 포트는 없고, 프로필 `tunnel`이 켜져 있을 때만 뜬다.
  - 토큰은 **파일 `~/letsalarm/cloudflared.token`**(600, 토큰 문자열만)을 읽기 전용으로 마운트하고 `TUNNEL_TOKEN_FILE`로 읽는다(리뷰 L4). 이 이미지에서 동작을 확인했다(2025.4.0+ 기능). 그래서 `docker inspect`의 Env와 `compose config`에는 경로만 보이고 토큰은 보이지 않는다. 이미지의 기본 사용자(65532)는 600 파일을 못 읽으므로, 파일 주인인 VM 사용자(`BACKUP_UID:BACKUP_GID`, ubuntu)로 실행한다. 파일이 없으면 Docker가 그 자리에 디렉터리를 만들지 않고 컨테이너가 뜨지 않는다(`create_host_path: false`).
  - **Docker가 관리하는 브리지 네트워크 1개(`letsalarm_tunnel`)를 더한다**(리뷰 L2). 붙는 것은 cloudflared와 caddy뿐이다. Docker가 그 브리지에 서브넷을 자동으로 정하고 iptables 규칙(NAT·격리)을 더한다. `letsalarm_default`와 같은 종류의 변화이고, 호스트 방화벽 설정이나 다른 프로젝트의 네트워크는 건드리지 않는다. 배포 뒤 서브넷 겹침을 확인한다(①).
  - caddy 리소스는 그대로이고 backup은 400MiB/0.05 CPU가 된다. 줄인 몫이 cloudflared로 간다.
- `Caddyfile`: 내부 리스너 `:8081`을 더한다(호스트에 공개하지 않음, HSTS는 이 리스너에만). `/.well-known/*`는 정적 파일만 내주고, 없는 파일은 404다.

**전후 영향**
- postgres·server 설정 해시는 그대로다(`config --hash '*'`로 확인). 서비스를 지정한 `up`(3.4 제약)이면 터널을 붙여도 postgres는 재생성되지 않는다. caddy·backup만 재생성된다.
- `letsalarm_tunnel` 네트워크는 caddy가 붙으므로 프로필 없이도 생긴다. 2026-10-28 배포(i4가 든 release, 터널은 끔)에서 **172.20.0.0/16**으로 생겼다. 다른 Docker 네트워크(172.17~19/16)·VCN 경로(10.0.0.0/24)·169.254/16과 겹치지 않는다(deploy/README 운영 기록 (3)).
- 쿠키 전환(②)은 `.env`를 바꾸므로 server가 재생성된다.

| 대상 | 클라이언트 주소(레이트리밋 키) | 쿠키·Origin |
|---|---|---|
| `https://larmu.app` → Cloudflare 엣지 → cloudflared → `caddy:8081` | `CF-Connecting-IP`. 사설 피어(cloudflared)에서 왔고 올바른 IP일 때만 Caddy `{client_ip}`가 된다. 그 값을 `X-Forwarded-For` 한 줄로 **덮어써** 서버에 넘긴다. 서버는 마지막 항목만 믿는다(review M-1). `CF-Connecting-IP` 헤더는 서버로 넘기지 않는다. 신뢰 범위를 `private_ranges`(사설 대역 전체)로 둔 이유(리뷰 L1): `:8081`은 호스트에 공개되지 않아 닿을 수 있는 것이 Docker 네트워크의 피어(cloudflared와 우리 컨테이너)뿐이고, 그 주소는 모두 사설 대역이다. `tunnel` 서브넷 하나로 좁히려면 고정 서브넷(IPAM)이 필요해 두지 않았다 | 전환 뒤 `__Host-la_session`(Secure), `WEB_ORIGINS=https://larmu.app` |
| `http://100.89.229.73` / `http://oracle-test3`(Tailscale `:80`) | 피어 주소 `{remote_host}`. 클라이언트가 보낸 `X-Forwarded-For`·`CF-Connecting-IP`는 무시한다 | 전환 뒤 이 출처의 웹 로그인은 안 된다(Origin 불일치, Secure 쿠키). health·운영 점검과 Android(bearer)는 그대로 |

로컬 검증(2026-10-25):
- `caddy validate`: compose와 같은 이미지·같은 2.10.0 바이너리 모두 통과.
- 2.10.0 바이너리로 `:80`·`:8081` 헤더 시험: `:8081`은 CF 값을 넘기고 `Strict-Transport-Security: max-age=31536000`이 붙는다. `:80`은 피어 주소이고 HSTS가 없다. CF 헤더가 없거나 IP가 아니면 피어 주소로 간다. IPv6 그대로, assetlinks 200 JSON, 없는 well-known 404.
- e2e `caddy.spec.ts` 4개 통과. 헤더를 되돌려 주는 업스트림 스텁으로 `:8081`의 CF→XFF 변환, CF 원 헤더 제거, `:80`의 XFF 덮어쓰기를 고정했다(리뷰 L5).
- 서버 `ClientAddressTest`: 서버에 닿은 `CF-Connecting-IP`는 읽지 않고, Caddy가 준 주소마다 따로 센다.
- 터널 자체(Cloudflare 연결)는 토큰이 없어 시험하지 않았다.

**① 터널 켜기 (V, 쿠키는 아직 그대로)**: 3.8.1의 A·B(터널·토큰)를 마친 뒤 한다.
```bash
docker compose version            # v2 이상(로컬 검증 v5.1.3). 아니면 멈추고 알린다(리뷰 L3)
base="$HOME/letsalarm"; release="$(readlink -f "$base/current")"   # i4가 든 release
test "$(stat -c %a "$base/cloudflared.token")" = 600 && test -s "$base/cloudflared.token" && echo token-ok   # 내용은 출력하지 않는다
# cloudflared는 BACKUP_UID:BACKUP_GID로 돈다. 토큰 파일의 주인이 그 UID여야 600 파일을 읽는다(아니면 permission denied로 뜨지 않음).
test "$(stat -c %u "$base/cloudflared.token")" = "$(grep '^BACKUP_UID=' "$base/.env" | cut -d= -f2)" && echo owner-ok
cp -p "$base/.env" "$base/.env.bak-i4-$(date -u +%Y%m%dT%H%M%SZ)"
# .env에 두 줄을 더한다(값은 비밀이 아니다): COMPOSE_PROFILES=tunnel, CLOUDFLARED_TOKEN_FILE=/home/ubuntu/letsalarm/cloudflared.token
dc config --quiet && dc config --hash '*'          # postgres·server 해시가 전과 같은지(3.2 기록과 비교)
dc up -d --no-build --no-deps --dry-run caddy backup cloudflared                 # 재생성 대상: caddy·backup, 새로 cloudflared. postgres가 나오면 멈춘다(3.4 제약)
dc up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup cloudflared
dc ps cloudflared                                    # healthy(`cloudflared tunnel ready`)
dc logs --tail 50 cloudflared | grep -c 'Registered tunnel connection'   # 1 이상(토큰 흔적이 없는지도 본다)
# 새 브리지의 서브넷이 다른 네트워크·경로와 겹치지 않는지(리뷰 L2). 겹치면 터널을 내리고(4.6) 알린다.
docker network inspect letsalarm_tunnel --format '{{range .IPAM.Config}}{{.Subnet}}{{end}}'
docker network inspect $(docker network ls -q) --format '{{.Name}} {{range .IPAM.Config}}{{.Subnet}} {{end}}'   # 이름·서브넷만
ip -4 route                       # tailscale0(100.64.0.0/10)·VCN 서브넷과 겹치지 않는지
```
확인(사용자 PC, tailnet 밖이어도 됨):
- `https://larmu.app/`: Access 로그인 화면이 나오고, 허용 이메일로 통과한 뒤 앱 화면이 보인다. 응답에 `Strict-Transport-Security: max-age=31536000`이 있다.
- `curl -s -o /dev/null -w '%{http_code}' https://larmu.app/api/health`: Access 쿠키가 없으면 Access가 막는다(보통 **302**, Access 로그인으로 보냄). 서버의 200/401이 나오면 Access 설정이 잘못된 것이니 터널을 내린다(4.6).
- `curl -s -o /dev/null -w '%{http_code}' https://larmu.app/.well-known/assetlinks.json`: Access 우회. 파일이 아직 없으면 404, 넣은 뒤에는 200이다(Access 302가 아니어야 한다).
- `http://100.89.229.73/api/health`: 200(Tailscale 경로 그대로).
- 기존 서비스: `docker ps` 전후 비교(ID·StartedAt·RestartCount 그대로), 22/111/3552/6052/6055 응답 그대로.

이 단계만으로는 웹 로그인이 `https://larmu.app`에서 아직 안 된다(`WEB_ORIGINS`에 없음). 기존 HTTP 경로는 그대로 쓴다.

**② 웹을 HTTPS로 전환 (V)**: 3.8.1의 C(Firebase 승인 도메인)를 마친 뒤 한다.
```bash
cp -p "$base/.env" "$base/.env.bak-i4c-$(date -u +%Y%m%dT%H%M%SZ)"
# .env에서 두 줄만 바꾼다(다른 줄·값은 출력하지 않는다):
#   WEB_ORIGINS=https://larmu.app        ← 임시 Origin http://localhost:18080(5.4)과 http://100.89.229.73,http://oracle-test3을 뺀다
#   WEB_COOKIE_SECURE=true                ← 쿠키 이름이 __Host-la_session이 된다
grep -E '^(WEB_ORIGINS|WEB_COOKIE_SECURE)=' "$base/.env"   # 이 두 줄만 확인
dc up -d --no-build --no-deps --wait --wait-timeout 180 server
```
- 영향: 기존 웹 세션은 모두 한 번 끝난다(쿠키 이름이 바뀌어 옛 `la_session`을 서버가 보지 않음). 사용자는 `https://larmu.app`에서 다시 로그인한다. 무료는 웹 세션이 1개라, 남아 있던 HTTP 탭의 세션은 새 로그인에 밀려 `SESSION_REVOKED`를 받는다.
- Android 세션(bearer)은 영향이 없다. 베타 전 앱은 Tailscale HTTP로 붙는다(5.3.1 ①).
- **5.4의 임시 경로(`ssh -L 18080` + `http://localhost:18080`)는 이 단계에서 끝난다.** `WEB_ORIGINS`에서 빠졌고, Secure 쿠키는 HTTP로 오가지 않는다. 사용자 PC의 포워드 명령도 더 쓰지 않는다.
- 스모크(사용자 PC):
  - `https://larmu.app`에서 Access를 거쳐 Google 로그인하면 기기 화면에 웹 행 이름이 “Chrome · Windows” 형식으로 보인다. 개발자 도구에서 쿠키 `__Host-la_session`이 Secure·HttpOnly·SameSite=Strict다. 알람 하나를 만들고 고친다.
  - 웹 보조 울림은 6절 M3다. SSE `/api/v1/events`가 끊기지 않고 15초 heartbeat가 오는지 본다(Cloudflare를 거친 스트림).
  - **Access 세션 만료(알려진 제약, 리뷰 M2)**: Access 세션(`CF_Authorization` 쿠키)이 끝나면, 열린 탭의 같은 출처 `fetch`와 SSE 재연결이 `<팀>.cloudflareaccess.com` 로그인으로 302된다. 브라우저는 그 다른 출처로 가는 요청을 CSP(`connect-src 'self'`)·CORS로 막는다. 그래서 앱에는 서버가 거절했다는 신호 없이 `NO_ANSWER`(연결 없음)와 SSE 끊김으로만 보인다. 앱은 “연결되면 보내요”·오프라인 안내를 하고, 쓰기는 같은 키로 다시 보낼 수 있다(데이터 손실 없음). 사용자가 **페이지를 새로 고치면** Access 로그인을 거쳐 돌아온다. 확인: Access 세션을 짧게(예: 5분) 둔 시험용 정책으로 만료 뒤 화면이 오프라인 안내로 보이고, 새로 고침 뒤 복구되는지 본다(시험 뒤 원래 기간으로). 앱이 이 상황을 “Access 로그인이 필요해요”로 구분해 안내하는 것은 별도 작업이다(M5).
  - `http://100.89.229.73`에서 웹 로그인을 시도하면 거절된다(403 `ORIGIN_DENIED`, 의도된 동작).
- 결과는 `~/letsalarm/records/<ID>-i4.txt`에 상태만 남긴다.

#### 3.8.1 사용자 작업 체크리스트 (Cloudflare·Firebase, 에이전트는 하지 않음)

메뉴 이름은 2026-10-25 Cloudflare 문서 기준이다([터널 만들기](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/get-started/create-remote-tunnel/), [Access 앱](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/self-hosted-public-app/), [정책](https://developers.cloudflare.com/cloudflare-one/access-controls/policies/), [경로 우선순위](https://developers.cloudflare.com/cloudflare-one/access-controls/policies/app-paths/), [One-time PIN](https://developers.cloudflare.com/cloudflare-one/integrations/identity-providers/one-time-pin/)). 화면이 다르면 같은 이름의 항목을 찾는다. `larmu.app`이 Cloudflare 계정에 **활성 영역(zone)**으로 있어야 한다(경로 추가의 전제).

**A. 터널 만들기**
1. Cloudflare 대시보드 → **Zero Trust**(Cloudflare One) → **Networking** → **Tunnels** → **Create a tunnel**.
2. 이름에 `letsalarm-oracle`을 입력하고 **Create Tunnel**을 누른다. 설치 화면에서 OS로 **Docker**를 고른다. 보이는 명령 `docker run … tunnel --no-autoupdate run --token <TOKEN>`에서 **`<TOKEN>`만** 쓴다. 명령 자체는 실행하지 않는다. 컨테이너는 우리 compose가 띄운다.
3. 토큰은 채팅·메모·스크린샷에 남기지 않는다. 노출됐으면 그 터널의 토큰을 새로 만들고(rotate) 옛 토큰은 버린다.
4. **토큰을 바꾼 뒤**(rotate 또는 새 터널): B로 새 토큰 파일을 보낸다. cloudflared는 시작할 때만 파일을 읽으므로 VM에서 다시 만든다.
   ```bash
   dc up -d --no-build --no-deps --force-recreate cloudflared
   dc logs --since 2m cloudflared | grep -c 'Registered tunnel connection'   # 1 이상. 0이면 토큰·파일 권한(3.8 ①의 owner-ok)을 다시 본다
   dc ps cloudflared                                                         # healthy
   ```

**B. 토큰을 VM으로 보내기 (사용자 PC → VM, stdin 파이프, 600)**
아래는 **bash** 기준이다(리눅스, macOS의 bash, Windows의 Git Bash·WSL). zsh에서는 첫 줄을 `read -rs "T?tunnel token: "`로 바꾼다(zsh의 `-p`는 다른 뜻). PowerShell·cmd는 쓰지 않는다.
```bash
# 사용자 PC(tailnet). 토큰은 프롬프트로만 입력하고(화면·history에 남지 않음) 파이프로만 보낸다. 파일에는 토큰 문자열만 둔다.
read -rs -p 'tunnel token: ' T; printf '%s\n' "$T" |
  ssh ubuntu@100.89.229.73 'umask 077; t=$(mktemp ~/letsalarm/.cloudflared.token.XXXXXX); cat > "$t"; chmod 600 "$t"; mv "$t" ~/letsalarm/cloudflared.token'; unset T
ssh ubuntu@100.89.229.73 'stat -c "%a %s" ~/letsalarm/cloudflared.token'   # 600, 0보다 큰 크기(내용은 보지 않는다)
```

**C. 경로(Published application route) — `larmu.app` → `http://caddy:8081`**
1. **Networking** → **Tunnels** → `letsalarm-oracle` → **Routes** 탭 → **Add route** → **Published application**.
2. **Subdomain**은 비우고(apex `larmu.app`), **Domain**은 `larmu.app`, **Path**는 비운다. **Service URL**은 `http://caddy:8081`이다(`:80`이 아니다 — 클라이언트 주소와 HSTS가 이 리스너에만 있다). 그다음 **Add route**를 누른다.
3. DNS 레코드(`larmu.app` → 터널)는 경로를 추가할 때 생긴다. 같은 이름의 기존 레코드가 있으면 충돌하므로 미리 지우거나 확인한다.
4. 터널 상태가 **Healthy**인지는 3.8 ① 뒤에 본다.

**D. 로그인 방법 (Access용)**
- **Zero Trust** → **Integrations** → **Identity providers** → 추가 → **One-time PIN**(이메일로 받는 코드). 이미 쓰는 IdP(Google 등)가 있으면 그것을 써도 된다.

**E. Access — 호스트 전체(`/api/*` 포함)를 허용 이메일만 (5.3.1 A)**
1. **Zero Trust** → **Access controls** → **Policies** → **Add a policy**. 이름은 `larmu-beta-allow`, **Action**은 **Allow**, **Rules**는 Include → **Emails**에 베타 허용 이메일(사용자 본인 + 시험자)을 넣는다. **Session duration**은 **1 week**(웹 세션 7일과 같게)를 권장한다(리뷰 M2): Access 세션이 웹 세션보다 먼저 끝나면, 열린 탭은 이유 없이 오프라인처럼 보이다가 새로 고침해야 돌아온다(3.8 ② 스모크). 더 짧게 두면 그만큼 자주 그렇게 된다. 대신 시험자를 뺄 때는 이메일을 지우는 것만으로는 이미 받은 Access 세션이 남는다. 그래서 그 사람의 세션도 철회한다(Access의 사용자 세션 철회, 메뉴는 그때 문서로 확인). 그다음 **Save**.
2. **Add a policy**를 한 번 더 한다. 이름은 `larmu-assetlinks-bypass`, **Action**은 **Bypass**, Include → **Everyone**. 그다음 **Save**.
3. **Access controls** → **Applications** → **Create new application** → **Self-hosted and private**. 이름은 `larmu.app`이다. **Add public hostname**에서 Domain `larmu.app`, Path는 비운다(apex와 그 아래 전부). 정책은 `larmu-beta-allow`, 로그인 방법은 D의 것. **Create**.
4. 같은 방법으로 앱을 하나 더 만든다. 이름은 `larmu.app assetlinks`, public hostname Domain `larmu.app`, **Path** `.well-known/assetlinks.json`(정확히 이 파일 하나), 정책은 `larmu-assetlinks-bypass`.
   - 더 구체적인 경로가 우선한다.
   - Bypass 요청은 Access 로그에 남지 않는다. 그래서 이 경로는 정적 파일만 내주게 해 두었다(Caddyfile `/.well-known/*`, 없으면 404, API·앱 화면에 닿지 않음).
5. 확인은 3.8 ①의 세 `curl`이다: 앱 화면은 Access 로그인, `/api/health`는 302, `assetlinks.json`은 404 또는 200.
- Android 앱은 베타 전에 Access를 통과하지 않는다. tailnet 기기는 Tailscale HTTP를 쓴다(5.3.1 ①). tailnet 밖 시험자가 생기면 Access 서비스 토큰을 만들어 정책에 Service Auth를 더한다. 이것은 별도 작업이고 메뉴는 그때 문서로 확인한다(5.3.1 ②).

**F. Firebase 승인 도메인**
- Firebase 콘솔 → 프로젝트 `letsalarm-dev` → **Authentication** → **Settings** → **Authorized domains** → **Add domain** → `larmu.app`. 콘솔 문구가 다르면 같은 이름의 항목을 찾는다.
- `authDomain`(`LARMU_FIREBASE_AUTH_DOMAIN`, CSP `frame-src`)은 그대로 프로젝트의 auth 도메인이다.
- (권장) Google Cloud 콘솔에서 웹 API 키를 HTTP referrer `https://larmu.app/*`·`http://localhost:*`로 제한한다(5.3 표).

**G. 끝난 뒤 알려 줄 것(값 말고 사실만)**: 터널 이름, 토큰 파일 전송 완료(600), 경로 `larmu.app → http://caddy:8081`, Access 앱 2개와 허용 이메일 수, Firebase 승인 도메인 추가 완료. 그다음 에이전트가 배포 승인을 받아 3.8 ①·②를 한다.

## 4. 롤백

### 4.1 판단

| 증상 | 대응 |
|---|---|
| 서버가 ready가 되지 않음, 마이그레이션 실패, 기존 서비스 영향 | **즉시 4.2**(코드만) |
| 기능 결함이지만 데이터는 정상 | 고친 release로 다시 올리기(롤포워드)를 먼저 검토하고, 급하면 4.2 |
| 스키마 자체가 문제(드문 경우) | 4.2 뒤 4.5(스키마까지). 데이터 손실이 있으므로 사용자 승인이 필요하다 |

### 4.2 코드만 되돌리기 (스키마 V5 유지) — 기본 롤백

옛 release(`<직전 ID>`)의 서버·웹·Caddyfile로 함께 돌린다. V3·V4·V5는 추가만 한 변경이라 옛 코드가 그대로 쓸 수 있다. 다만 봉인과 V5 CHECK 때문에 **다음 순서를 지킨다**.
3절의 셸 함수·변수에 기대지 않고 **새 셸에서** 그대로 실행한다(deploy/README도 되돌리기에 `dc` 함수를 쓰지 않는다).

```bash
base="$HOME/letsalarm"; new="$base/releases/<ID>"; prev="$base/releases/<직전 ID>"; fb=(--env-file "$base/firebase.env")
newc()  { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$new/deploy/compose.oracle.yaml" "$@"; }
prevc() { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$prev/deploy/compose.oracle.yaml" "$@"; }
newc stop server                                                        # ① 새 서버 중지(새 봉인·Housekeeping 재봉인 방지)
date -u +%Y-%m-%dT%H:%M:%SZ > "$base/records/<ID>-rollback-at.txt"      # ① 중지 시각 = 4.4의 rollback_at
v=$(newc exec -T postgres psql -U alarm -d alarm -Atc "SELECT max(version::int) FROM flyway_schema_history WHERE success AND version IS NOT NULL")
echo "schema $v"                                                        # 5가 아니면 ②·③을 건너뛴다(아래)
newc run --rm --no-deps server unseal-receipts                          # ② 봉인 해제(새 이미지·같은 APP_MASTER_KEY). 로그: opened=<n> unreadable=<m>
newc exec -T postgres psql -U alarm -d alarm -c \
  'UPDATE devices SET ringer_enabled_at = NULL WHERE ringer_enabled_at IS NOT NULL;'   # ③ V5 울림 등록 정리
cp -p "$base/.env.bak-<ID>" "$base/.env"                                 # ④ 옛 SERVER_IMAGE(새 필수값은 3.4 순서대로 남아 있음)
prevc up -d --no-build --no-deps --wait server && prevc up -d --no-build --no-deps --wait caddy backup   # ⑤ 옛 release(옛 웹 포함). postgres는 건드리지 않는다(3.4 제약)
ln -sfn "$prev" "$base/current"
```

**분기 — V5 전에 실패했을 때**: `schema`가 5가 아니면(3.5에서 V3~V5 적용 중 실패) ②·③을 건너뛰고 ④·⑤만 한다.
그 경우 새 서버가 한 번도 떠 있지 않았으므로 봉인(기동 60초 뒤 Housekeeping)도 울림 등록도 생긴 적이 없고, ③의 열은 아직 없다.
PostgreSQL DDL은 트랜잭션이라 실패한 마이그레이션은 반쯤 남지 않는다. `flyway_schema_history`에 `success = f` 행이 남았으면 그 행만 지운 뒤 다시 시도한다.
`unseal-receipts`는 마이그레이션도 Firebase 초기화도 하지 않고 DB를 있는 그대로 연다(이 문서와 함께 고친 서버 동작, 8절). 그래서 새 서버가 설정 문제로 뜨지 못한 경우에도 ②를 실행할 수 있다.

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

서버를 멈춘 상태에서, 새 이미지를 띄우기 **직전에** [s1-verification](s1-verification.md) 11.5의 “다시 V4 코드로 올릴 때 정리” SQL을 실행한다. `rollback_at`은 4.2 ①에서 남긴 시각이다.
옛 코드가 바꾼 수정자·소유권 원인을 정리해 틀린 이름이 보이지 않게 한다. 봉인은 Housekeeping이 다시 하고, 웹 울림은 사용자가 다시 켠다.
`psql -c`는 변수를 치환하지 않으므로 stdin으로 넘기고 `:'rollback_at'::timestamptz`로 쓴다(이 형태 그대로 8절 리허설에서 실행했다).

```bash
base="$HOME/letsalarm"; new="$base/releases/<ID>"; prev="$base/releases/<직전 ID>"; fb=(--env-file "$base/firebase.env")
newc()  { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$new/deploy/compose.oracle.yaml" "$@"; }
prevc() { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$prev/deploy/compose.oracle.yaml" "$@"; }
prevc stop server
prevc exec -T postgres psql -U alarm -d alarm -v ON_ERROR_STOP=1 -v rollback_at="$(cat "$base/records/<ID>-rollback-at.txt")" <<'SQL'
BEGIN;
UPDATE alarms SET updated_by = owner_user_id WHERE scope = 'PERSONAL';
UPDATE alarms SET updated_by = NULL WHERE scope = 'GROUP' AND updated_at > :'rollback_at'::timestamptz;
UPDATE alarms SET updated_by = created_by WHERE scope = 'GROUP' AND revision = 1 AND updated_by IS NULL;
UPDATE groups SET owner_changed_at = NULL, owner_change_reason = NULL, previous_owner_id = NULL WHERE updated_at > :'rollback_at'::timestamptz;
UPDATE alarms SET updated_by = NULL WHERE updated_by IN (SELECT id FROM users WHERE deletion_status = 'DELETED');
UPDATE groups SET previous_owner_id = NULL WHERE previous_owner_id IN (SELECT id FROM users WHERE deletion_status = 'DELETED');
COMMIT;
SQL
sed -i 's|^SERVER_IMAGE=.*|SERVER_IMAGE=letsalarm-server:<ID>|' "$base/.env"
newc up -d --no-build --no-deps --wait --wait-timeout 300 server && newc up -d --no-build --no-deps --wait caddy backup && ln -sfn "$new" "$base/current"
```

옛 코드가 돌던 동안 늘어난 기기는 유지되고(새 활성화만 막힘), 웹 세션은 다음 로그인 때 1개로 줄어든다.

### 4.5 스키마까지 되돌리기 (V2로) — 사용자 승인 필요

4.2의 ②·③을 마친 뒤, **반드시 서버를 멈춘 상태에서만** 실행한다(`prevc stop server` 또는 `newc stop server`, 4.2의 함수).
서버·워커·Housekeeping이 도는 중에 여러 테이블에 `DROP COLUMN`(ACCESS EXCLUSIVE)을 한 트랜잭션으로 걸면, 잠금 경합과 교착이 생기고 도는 코드의 쿼리가 실패한다.
SQL은 14.6의 2번(V5)과 11.5의 2번(V4)에 V3 줄의 주석을 푼 것이다(8절 리허설에서 이대로 실행했다).

```bash
prevc stop server
prevc exec -T postgres psql -U alarm -d alarm -v ON_ERROR_STOP=1 <<'SQL'
BEGIN;
ALTER TABLE sessions DROP CONSTRAINT sessions_reason_revoked, DROP COLUMN revoked_reason;
ALTER TABLE devices DROP CONSTRAINT devices_ringer_live_web, DROP COLUMN ringer_enabled_at;
ALTER TABLE users DROP COLUMN plan;
DELETE FROM flyway_schema_history WHERE version = '5';
ALTER TABLE alarms DROP COLUMN updated_by;
ALTER TABLE groups DROP CONSTRAINT groups_owner_change_complete,
  DROP COLUMN previous_owner_id, DROP COLUMN owner_change_reason, DROP COLUMN owner_changed_at, DROP COLUMN color;
ALTER TABLE devices DROP COLUMN display_name;
DELETE FROM flyway_schema_history WHERE version = '4';
DROP TABLE device_alarm_acks;
DELETE FROM flyway_schema_history WHERE version = '3';
COMMIT;
SQL
prevc up -d --no-build --no-deps --wait server && prevc up -d --no-build --no-deps --wait caddy backup
```

| 되돌리는 것 | 사라지는 데이터 |
|---|---|
| V5 | `users.plan`(모두 FREE라 실질 없음), 웹 울림 등록(4.2에서 이미 지움), 세션 철회 사유(사유 안내 대신 일반 만료처럼 보임) |
| V4 | 기기 이름, 그룹 색, 소유권 변경 원인·이전 Owner, 알람 마지막 수정자 |
| V3 | 기기별 적용 증거(G1 화면은 다음 ACK 전까지 `UNKNOWN`) |

대안: **3.3 dump 전체 복원**(새 DB/볼륨에 복원 → 검증 → 전환, deploy/README “일일 백업·복원”).
이 경우 배포 뒤의 모든 쓰기(알람·그룹·초대·가입)를 잃는다. 그 사이의 철회는 외부 철회 원장으로 `reapply-revocations`를 다시 적용하고, 이어서 `start-sync-generation --after-restore`를 한 번 실행해야 한다(M3 복구 런북 5·6, S1-d7: 복원 전 cursor가 410 `SERVER_RESTORED`를 받게).
**파괴적이므로 사용자 승인 후에만** 한다. 대부분은 4.2로 충분하고, 4.5는 스키마 자체가 원인일 때만 쓴다.

### 4.6 HTTPS 되돌리기 (I4)

**터널만 내리기** — `larmu.app`만 닫고 Tailscale HTTP와 데이터는 그대로 둔다. 서버·DB는 건드리지 않는다.
```bash
dc stop cloudflared          # 곧바로 larmu.app이 Cloudflare 오류 페이지(1033 등)가 된다
# 계속 내려 둘 때: .env의 COMPOSE_PROFILES에서 tunnel을 빼고(다음 up에 다시 뜨지 않게)
dc rm -sf cloudflared
```
- 대시보드에서 경로를 지우거나 터널을 지우는 것은 선택이고 사용자 몫이다. 토큰이 의심되면 터널 토큰을 새로 만든다.
- 쿠키를 이미 전환(②)했다면 터널을 내리는 동안 **웹 로그인은 어디서도 안 된다**(`WEB_ORIGINS`에 HTTP 출처가 없음). 웹을 계속 쓰려면 아래 쿠키 되돌리기도 함께 한다. Android(bearer)는 영향이 없다.

**쿠키·Origin 되돌리기** — ②를 거꾸로 한다. **`.env`를 통째로 되돌리지 않고 두 줄만 바꾼다**(리뷰 M1). 백업을 통째로 복원하면, 그 뒤에 터널을 내리려고 뺀 `COMPOSE_PROFILES=tunnel` 같은 다른 변경이 되살아난다.
```bash
cp -p "$base/.env" "$base/.env.bak-i4r-$(date -u +%Y%m%dT%H%M%SZ)"
old=$(grep '^WEB_ORIGINS=' "$base/.env.bak-i4c-<시각>")       # ② 직전 백업에서 이 한 줄만 가져온다(비밀 아님)
tmp=$(mktemp "$base/.env.XXXXXX")
grep -v -E '^(WEB_ORIGINS|WEB_COOKIE_SECURE)=' "$base/.env" > "$tmp" && printf '%s\nWEB_COOKIE_SECURE=false\n' "$old" >> "$tmp"
chmod 600 "$tmp" && mv "$tmp" "$base/.env"
grep -E '^(WEB_ORIGINS|WEB_COOKIE_SECURE|COMPOSE_PROFILES)=' "$base/.env"   # 이 세 줄만 확인
dc up -d --no-build --no-deps --wait --wait-timeout 180 server
```
- 영향: `__Host-la_session` 세션이 모두 한 번 끝나고, 사용자는 HTTP 출처에서 다시 로그인한다. 다시 HTTPS로 갈 때도 한 번 더 끝난다(전환할 때마다 웹 로그인 1회).
- 서버 DB에는 세션 행이 남아도 해가 없다(만료·철회 규칙 그대로).

**release까지 되돌리기**:
- i4 전 release로 4.2처럼 내린다(서비스 지정 `up`, 3.4 제약). 옛 `compose.oracle.yaml`에는 `cloudflared`와 `tunnel` 네트워크가 없다. 그래서 먼저 위 “터널만 내리기”로 cloudflared를 지운다. 옛 compose로 `up` 하면 cloudflared가 orphan으로 남으므로 `--remove-orphans`는 쓰지 않는다(다른 서비스 영향을 피함). 그 뒤 `docker network rm letsalarm_tunnel`은 cloudflared·caddy가 그 네트워크에서 빠진 뒤에만 한다(우리 프로젝트의 네트워크만, 전역 prune 금지).
- backup은 옛 compose의 500MiB/0.10으로 돌아간다(재생성). postgres는 서비스 지정 `up`이면 재생성되지 않는다(3.4 제약).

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
| 사용자 작업 | Cloudflare Zero Trust에서 터널 생성 → **토큰**(VM `~/letsalarm/cloudflared.token` 600, stdin 파이프로 전송, 3.8.1 B). Published application route `larmu.app` → `http://caddy:8081`(내부 리스너, 5.3. DNS 레코드 자동). **Access** 애플리케이션과 허용 이메일 정책. **Firebase 승인 도메인에 `larmu.app` 추가** | Tailscale 관리 콘솔에서 MagicDNS·HTTPS Certificates 켜기, 호스트 명령 승인, **Firebase 승인 도메인에 ts.net 이름 추가**. 인증서 투명성 로그에 tailnet 이름이 공개된다 |
| 장점 | 제품 목표(D3·I4)와 같음, 방화벽 무변경, 엣지 TLS·DDoS 완화, Access로 베타 전 차단 | 공개 노출 없음, 제3자 TLS 종료 없음, HTTPS 전용 기능의 내부 시험만이라면 빠름 |
| 단점 | Cloudflare 의존, 컨테이너 1개 추가(메모리 약 64MiB — 기존 서비스·OS 보호 예산 4GB/0.60 CPU를 건드리지 않고 **우리 앱 예산 안에서** 떼어 낸다), 클라이언트 IP 처리 변경 필요, Android 앱이 Access를 통과하는 방법 필요(5.3) | 실사용자 불가, 호스트 수준 작업과 갱신 부담, `larmu.app` 작업은 결국 다시 해야 함. Funnel로 공개해도 ts.net 주소·대역폭 제한이라 비권장 |

### 5.3 권장: (a) Cloudflare Tunnel, 베타 전까지 Access 제한 (m4-m5-plan D3 권장안과 같음)

연쇄 변경(승인 뒤 에이전트가 deploy 파일·서버 설정으로 구현, 배포는 별도 승인):

| 항목 | 변경 | 영향 |
|---|---|---|
| `cloudflared` | `compose.oracle.yaml`에 서비스 추가: 이미지 digest 고정(arm64 포함), `tunnel --no-autoupdate run`, 토큰은 파일로만(구현은 읽기 전용 마운트 + `TUNNEL_TOKEN_FILE`, 3.8), `mem_limit`·`cpus`, 포트 없음. **새 네트워크 `tunnel`**(Docker 관리 브리지, `internal: false` — 아웃바운드 필요)에 cloudflared와 caddy만 붙인다. `letsalarm_default`는 건드리지 않으므로 postgres가 재생성되지 않는다(고정 IP 방식은 기존 네트워크의 IPAM을 바꿔야 해 네트워크를 다시 만들게 되므로 쓰지 않는다) | 자원 예산 갱신(deploy/README, 우리 앱 예산 안) |
| 클라이언트 IP | Caddy에 **호스트에 공개하지 않는 내부 전용 리스너**(예: `:8081`)를 두고, 터널의 Public Hostname은 `http://caddy:8081`로 보낸다. 그 리스너에서만 `CF-Connecting-IP`를 `X-Forwarded-For`로 서버에 한 번 넘긴다. Tailscale로 들어오는 `:80`은 지금처럼 `{remote_host}`를 쓴다. `:8081`에 닿을 수 있는 것은 cloudflared와 우리 컨테이너뿐이다 | 이걸 안 하면 모든 사용자가 cloudflared IP 하나로 보여 레이트리밋을 함께 소모하고, `:80`에서 믿으면 tailnet에서 IP를 속일 수 있다 |
| Secure 쿠키 | `WEB_COOKIE_SECURE=true` → 쿠키 이름 `__Host-la_session` | 기존 웹 세션은 한 번 끝나고 모두 다시 로그인한다. 이후 Tailscale HTTP로는 웹 로그인이 안 된다(health·운영 점검용으로만 남음). Android 세션(bearer)은 영향 없음 |
| Origin | `WEB_ORIGINS=https://larmu.app`(HTTP 출처 제거) | CSRF·Origin 검사 기준 |
| HSTS | `.app`은 이미 브라우저에 HSTS 프리로드된 TLD다. 그래도 `:8081`(터널, 바깥은 늘 HTTPS) 리스너의 응답에만 `Strict-Transport-Security: max-age=31536000`을 넣는다 | Tailscale HTTP `:80`에는 붙이지 않는다(HTTP 응답의 HSTS는 무시됨) |
| Firebase | 승인 도메인에 `larmu.app` 추가(사용자). 웹 API 키를 HTTP referrer(`larmu.app/*`, `localhost`)로 제한하는 것은 권장 강화 항목 | CSP `frame-src`는 지금 auth 도메인 그대로. Safari의 제3자 저장소 차단으로 팝업 로그인이 막히면, auth 도메인을 `larmu.app`으로 두는 방식(`/__/auth` 프록시)을 그때 검토한다 |
| Access 범위 | 베타 전에는 **호스트 전체(`/api/*` 포함)를 Access로 막는다**(5.3.1). 예외는 `/.well-known/assetlinks.json`(App Links 검증기, 정적 파일)뿐이다. 웹 화면은 Access 로그인 뒤 같은 호스트의 `/api` 요청에도 그 쿠키가 쓰인다 | 정책을 잘못 두면 앱 로그인과 App Links 검증이 실패한다 |
| 공개 노출 | 위협 모델이 Tailscale 내부에서 인터넷으로 바뀐다. 레이트리밋 점검(위 클라이언트 IP 포함), 감사 로그, 업타임 감시(PRD M7 항목)를 앞당긴다 | **`/api/*`가 Access 밖으로 나가기 전**(베타 공개, 또는 5.3.1의 B를 고를 때는 터널 개통 전)에 완료 |
| 정적 문서 | `/privacy`·`/terms`·`/support`(ko/en), 운영자·문의 이메일은 D7 | Play 제출 전 필요, I4 자체에는 필수 아님 |

#### 5.3.1 베타 전 `/api/*`를 어떻게 둘까

| | A. `/api/*`도 Access로 막음(**권장**) | B. `/api/*`는 Access 우회 |
|---|---|---|
| 노출 | 터널을 열어도 Access 통과자만 API에 닿는다 | 터널을 여는 순간 API가 인터넷에 공개된다(인증은 있지만 로그인·초대 미리보기·health 같은 입구와 레이트리밋이 바로 표적) |
| 선행 조건 | 레이트리밋·감사·감시는 Access 해제(베타 공개) 전까지 | 레이트리밋·감사·감시를 **터널 개통 전**에 끝내야 한다 |
| 웹 | Access 로그인(허용 이메일) → 같은 호스트 쿠키로 `/api`까지 | 그대로 |
| Android 앱 | 아래 둘 중 하나: ① 베타 전 내부 시험은 지금처럼 **Tailscale HTTP**로 서버에 붙는다(I1, tailnet 기기) ② tailnet 밖 시험자는 **Access 서비스 토큰**(`CF-Access-Client-Id`/`CF-Access-Client-Secret` 헤더)을 내부 시험 빌드에만 빌드 때 넣는다(저장소에 두지 않음, APK에서 꺼낼 수 있으므로 보안이 아니라 출입 통제일 뿐, 베타 공개 때 폐기) | Access 없이 붙는다 |
| 공개 전환 | Access 해제 = 공개. 그 전에 레이트리밋·감사·감시 완료 | 이미 공개 |

권장: **A**. 보호 공백이 없고, 선행 작업을 베타 공개 직전까지 미룰 수 있다. Android는 ①을 기본으로 하고, tailnet 밖 시험자가 생기면 ②를 쓴다.

### 5.4 HTTPS 전 임시 수동 확인 경로 (변경 없음)

사용자 PC에서 `ssh -N -L 18080:100.89.229.73:80 ubuntu@100.89.229.73`로 포워드한 뒤 `http://localhost:18080`을 연다.
`localhost`는 secure context이고 Firebase 기본 승인 도메인이라, 웹 Google 로그인·보조 울림(T 표)을 HTTPS 없이 확인할 수 있다.
필요한 것은 `WEB_ORIGINS`에 `http://localhost:18080`을 더하는 것뿐이다(Secure 쿠키는 끈 채). 제품 경로가 아니라 확인용이며, (a) 적용 뒤 이 Origin은 뺀다 — 절차는 3.8 ②(`WEB_ORIGINS=https://larmu.app`로 바꾸며 함께 빠진다).

## 6. 배포 뒤 수동 확인표

| # | 항목 | 방법 | 기대 | 선행 |
|---|---|---|---|---|
| M1 | 웹 Google 로그인 | 5.4 또는 HTTPS에서 로그인 → 기기 화면 | 팝업이 CSP 아래에서 열림(콘솔 CSP 위반 0), 웹 행 이름이 “Chrome · Windows” 형식 | 2.3 auth 도메인, (HTTPS면) 승인 도메인 |
| M2 | 웹 쓰기·세션 | 알람 만들기·수정, 초대 링크 만들기·복사, 다른 탭 로그아웃 따라가기, 두 번째 브라우저 로그인 | 쓰기 성공. 첫 브라우저에 “다른 브라우저에서 로그인해서 로그아웃됐어요”, 새 브라우저에 “이전 브라우저(이름)에서 로그아웃됐어요” | M1 |
| M3 | 보조 울림 T1·T11·T12·T12b·T17 | [web-ringing-plan](web-ringing-plan.md) 6.1 표(알림 `tag`·`requireInteraction`·클릭 포커스, 탭 3개·리더 닫기, freeze·절전·5분 숨김·bfcache, 로그아웃) | 한 번만 울림, 중복 없음, 이어 울림, 로그아웃 시 정지 | secure context(5.4 또는 HTTPS) |
| M4 | Safari·Firefox | 같은 화면을 최신 Safari·Firefox(가능하면 ESR)에서 | 레이아웃·모션 대체·글꼴 조각 로드, Safari 팝업 로그인, 알림 권한 흐름. 지원 하한은 worklog.md(Chrome·Edge 111, Safari 15.4, Firefox 121) | M1 |
| M5 | 휴대폰·태블릿 브라우저 | 실제 휴대폰·태블릿·2-in-1에서 | 휴대폰·태블릿 배너, 울림 설정 숨김(O2), 관리 화면 동작 | — |
| M6 | Android 실기기 연결 | I1(Credential Manager → Firebase → `POST /account/enroll`·`/devices`) 이후. 운영 서버 주소는 HTTPS 결정에 따름 | 로그인·기기 등록 200, 기기 3대 한도(4번째 켜기 422), G1 적용 상태, 웹 행 울림 끄기 | I1(필요하면 I2 FCM) |
| M7 | 운영 하루 뒤 | backup 새 dump·checksum, 봉인 평문 0 유지, `docker stats`, 서버 로그 오류·비밀 흔적 | 정상 | — |

결과는 날짜·브라우저·관측 시각과 함께 m4-m5-plan I4 행(또는 별도 검증 기록)에 남긴다. 알림이 뜬 것과 소리가 들린 것은 구분해 적는다.

## 7. 이 문서에서 정하지 않은 것·남는 위험

- 운영 release 바이너리(V1·V2) 자체가 V5 DB에서 기동하는지는 VM에서만 확인할 수 있다. 8절은 가장 가까운 코드(`6099b94`)로 확인했고, 3.2에서 두 release의 Flyway jar 버전을 기록해 근거(future 버전 허용)를 맞춰 본다.
- HTTP 출처의 웹 Google 로그인 가능 여부(R3)는 확인하지 않았다. 5.4 경로로 우회한다.
- PITR은 여전히 oracle 구성에 없다. 같은 VM의 일일 `pg_dump`뿐이라 VM 소실 보호와 RPO 5분은 아니다(deploy/README).
- Actions 커밋 SHA 고정(O15), 문구 계약 크기(O19)는 배포와 무관한 이관 항목이다.

## 8. 로컬 리허설 결과 (2026-10-24, 2.4)

도구: [`deploy/rehearsal/upgrade-rollback.sh`](../deploy/rehearsal/upgrade-rollback.sh) `<옛 installDist> <새 installDist> [--schema]`와 합성 트래픽 [`driver.py`](../deploy/rehearsal/driver.py).
PostgreSQL은 운영과 같은 digest 이미지를 전용 컨테이너 `larmu-rehearsal-pg`(127.0.0.1:25432, 끝나면 익명 볼륨과 함께 삭제)로 띄웠다. 서버는 installDist JVM(127.0.0.1:28080, `AUTH_VERIFIER=dev-insecure`)이다.
키는 실행마다 새로 만들고, 데이터는 합성 데이터만 쓴다. 운영 VM·운영 비밀은 쓰지 않았다.
옛 서버는 `6099b94`(V1·V2, 운영 release와 가장 가까운 코드)이고, 새 서버는 `9e814b0`(master + 아래 서버 수정, V1~V5)이다. 둘 다 별도 worktree에서 빌드했다.

합성 데이터: 사용자 5명(A Owner, B Admin, C 탈퇴 요청, D 나중 가입, E 웹 전용), 기기 5대(Android), 그룹 2개, 개인 알람 2개와 그룹 알람, 참여와 원격 해제 동의.
초대 3개 중 하나는 아껴 뒀다가 재전송 확인에 쓴다. C의 탈퇴 요청(상태 토큰)과 E의 웹 세션 2개도 넣었다. 봉인 대상 영수증은 초대 3개와 탈퇴 요청 1개다.

| 단계 | 결과 | 시간(로컬) | 확인한 것 |
|---|---|---|---|
| 1 옛 서버 + 합성 데이터 | 성공 | 기동 1초 | Flyway `1,2`, 평문 토큰 영수증 4 |
| 1b 새 이미지 `unseal-receipts`를 V2 DB에 | 성공 | 1초 미만 | `opened=0`, Flyway `1,2` 그대로, Firebase 초기화 없음(4.2 분기의 근거) |
| 2 새 서버(V3~V5) | 성공 | 기동 1초, 마이그레이션 3개 **14ms**, API 중단 약 1초 | Flyway `1,2,3,4,5`. 봉인은 ready **60초 뒤** 평문 0·봉인 3. 아껴 둔 초대를 같은 키로 재전송하면 같은 토큰(`Idempotency-Replayed`)이 오고, D가 그 토큰으로 가입된다. 탈퇴 상태 조회 200. 기기 이름·그룹 색·소유권 넘기기·B의 수정 기록. E의 새 웹 로그인이 이전 2개를 교체(`SESSION_REVOKED`), 울림 등록 후 `/ring-plan` 200, `alarmDeviceLimit=3` |
| 3a **대조**: 4.2 ②·③ 없이 옛 서버 | 예상대로 실패 | — | 봉인 영수증 재전송에 `sealed:v1:…` 문자열이 본문으로 나감(HTTP 201). 울리던 브라우저 로그아웃이 **HTTP 500**(`devices_ringer_live_web` CHECK). ②·③이 왜 필요한지 확인 |
| 3 4.2 코드만 되돌리기 | 성공 | `unseal-receipts` 1초 미만(`opened=3 unreadable=0`), 옛 서버 기동 2초 | 정리 SQL `UPDATE 1`. 옛 서버는 V5 위에서 `newer than the latest available migration (2)` 경고만 내고 기동. 읽기·재전송(같은 토큰)·쓰기(알람 수정·그룹 알람 생성·그룹 이름 변경)·울리던 브라우저 로그아웃 204·웹 세션 2개(상한 없음) |
| 4 4.4 재상향 | 성공 | 정리 SQL 즉시, 새 서버 기동 2초, 재봉인 59초 | 4.4의 **실제 명령 형태**(`psql -v rollback_at=… <<'SQL'`, `:'rollback_at'::timestamptz`)로 실행: `UPDATE 2·2·1·1·0·0`. 롤백 동안 수정된 그룹 알람의 수정자는 NULL, 롤백 중 만든 그룹 알람은 만든 사람, 개인 알람은 소유자, 롤백 중 이름이 바뀐 G2의 소유권 변경 기록은 지워짐. 기기 이름·G1 색은 유지. 첫 웹 로그인이 롤백 중 세션 2개를 교체, 울림 등록이 풀려 `/ring-plan` 403 `RINGER_NOT_ENABLED` → 다시 켜면 200 |
| 5 4.5 스키마 되돌리기 | 성공 | SQL 1초 미만, 옛 서버 기동 1초 | 4.5의 SQL(V3 포함) 그대로, Flyway `1,2`. 옛 서버 읽기·재전송 정상, 핵심 표 행 수 그대로 |
| 5b 새 서버를 다시 V2 위에 | 성공 | 기동 1초, 봉인 60초 | V3~V5 재적용, 봉인 3, 스모크 정상 |

서버 로그의 ERROR는 대조 실험(3a)의 CHECK 위반 1건뿐이었다. 같은 스크립트를 세 번 돌렸다(1회차는 드라이버 버그로 중단, 2·3회차 통과, 각 약 3분 30초 — 대부분 봉인 대기 60초 × 3).

**데이터 손실 확인**(단계마다 표 행 수, 스크립트의 `rows:` 줄):
- 사용자·그룹·멤버십·알람·참여·초대 행은 어느 단계에서도 줄지 않았다. 늘어난 것은 각 단계의 쓰기(알람 1, 웹 로그인 기기·세션, 영수증, 감사)뿐이다.
- 새 서버가 ready가 된 직후 행 수는 1단계 끝과 완전히 같다(마이그레이션 자체의 손실 없음). 그 뒤 영수증이 14 → 12로 준 것은 새 서버의 워커가 C의 탈퇴를 마무리하며 C의 기기·세션·영수증을 지운 것이다(설계대로): `deleted_users` 0 → 1, `receipts_of_deleted` 2 → 0(3회차 실행).
- 4.5에서 사라지는 것은 표에 적은 열·표(V3~V5)뿐이다. 5b에서 다시 올리면 V4 backfill 규칙대로 채워지고, 나머지는 NULL로 시작한다.

**리허설로 고친 것**:
1. **서버 `9e814b0`**: `unseal-receipts`가 Flyway migrate와 Firebase 초기화 뒤에야 돌던 것을 바꿨다. 이제 마이그레이션 없이 DB를 그대로 열고, 설정된 영수증 키만 쓴다. `reapply-revocations`는 복원된 DB를 이 이미지 스키마로 올리는 migrate는 유지하고(V5 열을 쓴다) Firebase만 쓰지 않는다. 테스트는 `MaintenanceCommandTest` 3개다.
2. 4.2: 새 셸 기준 변수·compose 호출, ① 중지 시각 기록, V5 전 실패 분기.
3. 4.4: 실제 실행 명령.
4. 4.5: 서버 정지 필수, V3 포함 SQL.

**운영과 다른 점**: 로컬 JVM이라 기동이 1~2초다(컨테이너·healthcheck가 있는 운영은 더 길다). 데이터가 작아 마이그레이션 잠금 시간은 운영 규모를 대표하지 않는다(운영도 작은 표, 11.5). Caddy·웹·Firebase는 리허설 범위 밖이다.

