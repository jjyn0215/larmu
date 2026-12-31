# server-go

Larmu API 서버의 Go 재작성(ADR [0031](../docs/adr/0031-native-apps-with-per-platform-logic.md), [server-go-plan](../docs/server-go-plan.md)).
병행 기간에는 이 폴더에 두고, Kotlin `server/`를 지운 뒤 `server/`로 옮긴다(S10). 지금은 **G1 뼈대**(설정, DB 풀, Flyway 기록 확인, health, 공통 HTTP 동작), **G2 도메인**(아래 '도메인과 fixture 러너'), **G3**(가입·기기 로그인·웹 세션·CSRF·Origin·재인증·refresh·로그아웃·속도 제한·기기 관리·Firebase 검증과 Kotlin 비교 시험 틀, 아래 '비교 시험'), **G4 1단계**(알람 정의·목록·가져오기·참여·동의 철회·기기 연결·기기별 적용 상태), **G4 2단계**(그룹·초대·멤버·역할·승계·공유), **G4 3단계**(계획·today·ring-plan과 그 라벨(아래 '라벨'), 회차 행동·기록·그룹 회차 조회), **G4 4단계**(웹 계약 골든, 아래 '웹 계약 골든'), **G5 1단계**(REST 동기화: `GET /sync`, `GET /sync/snapshot`, `POST /sync/acks`의 이벤트 ACK·울림 보고·적용 보고와 그룹 도달 응답), **G5 2·3단계**(SSE `/events`·LISTEN 깨우기, 전달 워커·FCM), **G6 1단계**(QR 로그인, 아래 'G6 1단계'), **G6 2단계**(권리: 데이터 열람·내보내기·계정 삭제와 Firebase 계정 삭제, 아래 'G6 2단계'), **G6 3단계 앞부분**(정기 작업: 권리 작업, 보존, 옛 영수증 봉인, 철회 원장 내보내기와 파일 정리, QR 페어링 만료, 아래 'G6 3단계 앞부분'), **G6 3단계 뒷부분**(운영 명령 `unseal-receipts`·`reapply-revocations`·`start-sync-generation`, 아래 'G6 3단계 뒷부분')이다. 계획서 5절의 G1~G6 범위가 모두 들어왔고, G7(동등성 마무리)과 G8 1부(tzdb 고정, 운영 데이터 리허설, 아래 'G8 1부')를 거쳐 지금은 G8 2부(운영 전환 준비, 아래 'G8 2부')다.

## 명령

```sh
cd server-go
go vet ./...
go test ./...            # DB 시험은 testcontainers-go(Docker 필요). -short면 건너뜀
go test -run TestFixtureConformance -v ./internal/domain   # shared/fixtures 러너(섹션별 판정 수를 찍음)
LARMU_FLYWAY_TEST=1 go test ./internal/db   # Flyway CLI 이미지로 실제 마이그레이션까지(CI는 항상)
go build -trimpath -o /tmp/larmu-server ./cmd/server
go vet -tags parity,testhooks ./...   # 비교 시험 틀과 testhooks 빌드도 검사
sqlc diff                # internal/store가 sqlc.yaml·queries에서 나온 그대로인지(sqlc v1.31.1)
# Kotlin과 비교(저장소 루트에서 ./gradlew -PenableAndroid=false -PenableIos=false :server:parityClasspath 먼저, CI는 항상).
# classpath가 없으면 Go끼리 비교한다. PARITY_MIGRATE=sql은 Flyway 이미지 없이 같은 SQL을 직접 적용(로컬 전용).
PARITY_OUT=/tmp/parity go test -tags parity -count=1 -v -run '^TestParity$' ./parity
docker build -f ../deploy/server-go.Dockerfile -t lets-alarm-server-go:local ..   # 저장소 루트가 컨텍스트
```

`server healthcheck`는 `http://localhost:$SERVER_PORT/api/health/ready`가 200이면 0으로 끝난다(이미지에 curl이 없어 Compose healthcheck가 쓴다).
모르는 하위 명령은 사용법을 찍고 2로 끝난다(Kotlin은 모르는 인자면 서비스를 띄운다. 오타 난 운영 명령이 같은 DB에 서버를 하나 더 띄우지 않게 바꿨다). 운영 명령 `unseal-receipts`·`reapply-revocations <journal-dir>`·`start-sync-generation <journal-dir> --after-restore`는 아래 'G6 3단계 뒷부분'.
`server check-zone-names`(G8)는 표준 입력의 시간대 이름마다 `<판정>\t<이름>`을 쓴다. 판정은 `ok`(읽고 씀), `write-refused`(읽지만 S10까지 쓰기 거부: `EST`·`HST`·`MST`·`ROC`), `unknown`(이 서버가 읽지 못함, 예: `SystemV/*`)이다. `ZONEINFO`가 있으면 먼저 그 zip을 기동 때와 같이 검사한다(실패 1, 인자가 있으면 2). 아래 'G8 1부'.

## 구성

| 위치 | 내용 | Kotlin 기준 |
|---|---|---|
| `cmd/server` | 기동 순서(설정 → 풀 → 스키마 확인 → HTTP), `WORKER_ENABLED`면 LISTEN 연결과 그것을 보는 준비 상태, 그리고 전달 워커(`PUSH_SENDER` `log`·`disabled`·`fcm`; `fcm` 자격 증명은 워커를 켜지 않아도 기동 때 읽고 검사한다, Kotlin `Application.kt:80`처럼), SIGTERM 정상 종료 10초(열린 이벤트 스트림은 바로 끝냄), `healthcheck` | `Application.kt` main·`ServerRuntime` |
| `internal/config` | 같은 환경 변수·기본값·검사, 비밀은 어떤 출력에도 안 나옴 | `Config.kt` |
| `internal/crypto` | HMAC-SHA256, 24자 참조, 용도별 하위 키 9개 | `Crypto.kt`, `Config.kt` Keys |
| `internal/db` | `JDBC_URL` → pgx 변환, 풀 16(최소 1, READ COMMITTED), Flyway 기록 읽기 전용 확인(기대 V13) | `db/Db.kt` |
| `internal/httpx` | 요청 ID, 오류 본문, 엄격 JSON, 본문 128Ki자 제한, 클라이언트 주소, Ktor식 404/405 라우터 | `http/Http.kt`, `Routes.kt` 앞부분 |
| `internal/server` | `GET /api/health`, `GET /api/health/ready`, G3 라우트(가입·프로필과 그 수정·기기 로그인·기기 목록·수정·삭제·resync·브라우저 울림·세션), principal(Bearer·쿠키·CSRF·Origin·`X-Expected-User`), 경로 ID(`Http.kt` parseUuid: 36자 정규 꼴, 대소문자 무관, 그 밖은 404), 403·429 감사 기록 | `Routes.kt` apiRoutes·accountRoutes·deviceRoutes, `Http.kt` parseUuid, `Application.kt` module |
| `internal/service` | 라우트 뒤의 동작: 요청마다 READ COMMITTED 트랜잭션 하나(40001·40P01은 3회까지), 계정·세션·기기, 감사·폐기 기록, 멱등 영수증, 동기화 이벤트 | `service/Accounts.kt`, `Core.kt`, `Events.kt`, `Entitlements.kt`, `Rights.kt` journal |
| `internal/store` | sqlc가 만든 쿼리 코드(`queries/*.sql`이 원본, 스키마는 Flyway SQL 그대로) | Exposed 문장 |
| `internal/api` | wire DTO(요청은 엄격 디코더, 64비트는 10진 문자열) | shared `protocol/Api.kt` |
| `internal/auth` | ID 토큰 검증기: `disabled`, `dev-insecure`(운영 거부), `firebase`(표준 라이브러리로 직접 씀, ADR 0036: 형식·내용·서명, Google 공개키 캐시, 서비스 계정 액세스 토큰, Identity Toolkit `accounts:lookup`). 다른 Google API 호출(`API`, FCM이 씀): 같은 서비스 계정 토큰, Java SDK의 재시도(503만, 최대 4회, 0.5초부터 두 배, `Retry-After` 60초 이하)와 401·`invalid_token` 때 토큰 새로 받기, 응답 1MiB, 리디렉션 안 따름 | `auth/Identity.kt`, Firebase Admin Java SDK 9.11.0, google-auth-library 1.52.0 `HttpCredentialsAdapter` |
| `internal/hub` | 이벤트 스트림 깨우기: 사용자·그룹·기기 힌트 샤드 64개씩(그룹 샤드는 Java `UUID.hashCode() & 63`), 스트림 한도(전체 200, 사용자마다 3), 풀 밖의 LISTEN 전용 연결(`alarm_outbox`·`alarm_sync`·`alarm_group`·`alarm_user`, 끊기면 1초부터 두 배씩 30초까지 기다려 다시 연결, 연결할 때마다 outbox 확인과 모든 스트림 깨우기) | `service/Events.kt` SyncHub, `worker/Worker.kt` Listener |
| `internal/worker` | 전달 워커(G5 3단계): `alarm_outbox` NOTIFY와 `WORKER_POLL_SECONDS` 백업 poll로 깨어나 한 번에 20묶음까지, 묶음마다 `FOR UPDATE SKIP LOCKED`와 lease 30초로 50행을 꺼내(HIGH 먼저, 그다음 `next_attempt_at`, `id`) 4개씩 보낸다. 보내기 전마다 재인가(`service.PrepareDelivery`: 만료·이벤트·계정·기기·주소·세션·멤버십·effect·동의), 보내기 10초 제한, 결과에 따라 sent·retry(2초·2ⁿ⁻¹, 10분 상한, 위쪽 절반 지터)·dead(8번째 시도, 만료 넘는 대기, 끝난 답), 죽은 주소와 SESSION_REVOKED 뒤의 주소 정리. 끝내기·미루기는 lease 주인일 때만 | `worker/Worker.kt` DeliveryWorker, `service/Events.kt`(봉투) |
| `internal/push` | 푸시 송신기 인터페이스와 `disabled`·`log` 송신기, FID 판별(`IsFID`), FCM 송신기(`FCM`, ADR 0039: Firebase Admin Go SDK `messaging` 위에서 Java SDK와 같은 재시도·분류, 아래 'G5 3단계 뒷부분'). 메시지는 어떤 출력(`%v`·slog)에도 주소를 내지 않는다 | `push/Push.kt` `fcmMessage`·`FcmPushSender` |
| `internal/clock`, `internal/ratelimit` | 밀리초로 자른 서버 시계, 메모리 안의 슬라이딩 창 속도 제한 | `Core.kt` ServerClock·RateLimiter |
| `parity` | Kotlin 서버와 같은 시나리오를 돌려 비교하는 틀(`-tags parity`) | 계획서 3.2 |
| `internal/redact` | 로그용 오류 표기(형식·SQLSTATE·코드 위치만, 메시지 없음) | `Http.kt` redacted |
| `internal/testdb` | 시험용 PostgreSQL 17.5(testcontainers)와 Flyway CLI 실행 | `TestSupport.kt` |
| `internal/domain` | 알람 로직(회차 계획·ID·revision·편집·승계, 멤버 투영·스누즈 게이트·본인 행동 수락, 동의·GROUP 전파·응답 공개, wire 형식), 표준 라이브러리만, 시계 없음. `conformance_test.go`가 shared/fixtures 러너 | SPEC.md로 새로 씀(동결 `shared` 비의존) |

마이그레이션은 Go 서버가 하지 않는다(S3). `deploy/compose.server-go.yaml`(초안)의 `migrate` 서비스가 Flyway CLI로 `server/src/main/resources/db/migration`을 그대로 적용하고, 서버는 기동 때 `flyway_schema_history`의 최신 성공 버전이 정확히 V13인지, 실패 기록이 없는지만 읽기 전용 트랜잭션으로 본다(낮으면 migrate를, 높으면 새 이미지를 쓰라고 하고 기동 거부). 새 마이그레이션을 더하면 `db.ExpectedSchemaVersion`을 함께 올린다(시험이 잡는다).

## 버전 (2026-12-21 착수 때 고정)

| 대상 | 버전 | 근거 |
|---|---|---|
| Go | 1.27.5 (`go.mod`, 이미지 `golang:1.27.5-trixie`) | go.dev/dl 최신 안정판 |
| pgx | v5.13.0 | proxy.golang.org `@latest`(2026-11-11) |
| testcontainers-go(+postgres 모듈) | v0.45.0 | proxy.golang.org `@latest`(2026-11-05), 시험 전용 |
| 실행 이미지 | `gcr.io/distroless/static-debian13:nonroot`(digest 고정), 사용자 10001:10001 | plan 2절. uid는 Kotlin 이미지와 같게 해서 기존 `revocations` 볼륨을 그대로 씀 |
| Flyway CLI | `flyway/flyway:11.8.1-alpine`(digest 고정, amd64·arm64) | 최신(13.x)이 아니라 Kotlin `flyway-core` 11.8.2와 같은 마이너: 체크섬·기록 행이 같아 Kotlin 롤백과 맞는다. Docker Hub `flyway/flyway`에 11.8.2 태그는 없고 `redgate/flyway:11.8.2`는 amd64 전용 |
| sqlc | v1.31.1(생성 때만, CI는 릴리스 tar의 sha256을 확인) | GitHub 최신 릴리스(2026-12-22). 생성 코드는 pgx/v5만 쓴다 |
| github.com/google/uuid | v1.6.0 | proxy.golang.org `@latest`. 이미 pgx·testcontainers를 통해 들어와 있던 판 |
| PostgreSQL(시험) | `postgres:17.5-bookworm`(digest는 `deploy/postgres-pitr.Dockerfile`과 같음) | Kotlin 시험과 같은 이미지 |
| firebase.google.com/go/v4 | v4.23.0(G5 3단계 뒷부분, 2026-12-29) | proxy.golang.org `@latest`(2026-11-12). FCM 송신(ADR 0039, 사용자 결정)과 계정 삭제(G6 2단계, ADR 0039 덧붙임). ID 토큰 검증에는 쓰지 않는다(ADR 0036) |
| golang.org/x/oauth2 | v0.38.0(G6 2단계에 직접 의존으로) | `go list -m -versions` 최신. 위 SDK를 통해 이미 들어와 있던 판이고, SDK가 자격 증명을 찾지 않게 주는 토큰 소스(`oauth2.TokenSource`) 때문에 직접 쓴다 |
| google.golang.org/api | v0.311.0 | 위 SDK가 요구하는 판(MVS). `option.WithHTTPClient`만 직접 쓴다. 최신(v0.319.0)으로 올리지 않은 것은 SDK가 그 판으로 시험됐고 우리가 쓰는 부분이 그 옵션 하나라서다. 함께 들어오는 간접 의존성도 MVS 그대로 |

`encoding/json/v2`는 Go 1.27에서 실험 플래그가 기본으로 켜진 상태(`GOEXPERIMENT` 기본값)라 아직 쓰지 않고 `encoding/json`(v1) 위에 엄격 규칙을 얹었다. sqlc는 첫 제품 쿼리(G3)와 함께 들인다(G1의 쿼리는 Flyway 소유 표 하나라 pgx로 직접 읽는다).

## Kotlin 서버와 맞춘 것 (2026-12-21 실측)

로컬의 Kotlin 이미지(`lets-alarm-server:local`)를 임시 PostgreSQL에 붙여 응답을 확인했고, 시험(`httpx/router_test.go`, `json_test.go`, `body_test.go`)에 그대로 옮겼다.

- 모든 응답: 새 `X-Request-Id`(UUIDv4, 클라이언트 값 무시), `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`.
- `/api/health` → `200 ok`, `/api/health/ready` → `ready` / `503 not ready`, 둘 다 `text/plain; charset=UTF-8`.
- 오류 본문 `{"code","messageKey":"error.<소문자>","requestId",…}`, `application/json`(charset 없음), null 항목 생략.
- 없는 경로 404 `NOT_FOUND`, 있는 경로의 다른 메서드 405 `METHOD_NOT_ALLOWED`(Allow 헤더 없음), HEAD·OPTIONS도 405.
- 경로: 빈 세그먼트는 무시(`//api//health` = `/api/health`), 끝 슬래시·`.`·`..`·`%2e`·`%2F`는 그대로 세그먼트라 404, 리다이렉트 없음, 퍼센트 인코딩된 글자는 풀어서 비교.
- 엄격 JSON: 모르는 키·대소문자 다른 키·빠진 필수 키·null(nullable 아닌 곳)·남는 내용·BOM은 400 `INVALID_REQUEST`, 중복 키는 받고 마지막 값. 값이 객체·배열이어도 마지막 값 하나만 남긴다(kotlinx는 객체를 멤버 차례로 읽어 같은 이름을 덮어씀, G4 1단계 `httpx.lastWins`: 디코딩 전에 객체마다 같은 이름의 앞 멤버를 지운다). 다만 kotlinx는 앞 값도 매번 디코딩하므로, 앞 값이 그 타입의 값이 아니면(모르는 enum 이름, 나쁜 `HH:mm`·날짜·시각, Int 범위 밖, 중첩 객체의 모르는 키) 뒤에 맞는 값이 와도 400이다. Go도 본문을 그대로 한 번 버릴 값에 디코딩해 모든 값의 Unmarshaler와 범위 검사를 돌린 뒤 마지막 값 사본을 읽는다(G4 1단계 반려, `TestDecodeStrictDecodesEveryOccurrence`, 비교 시험 `repeated-members`). 디코딩 뒤에 보는 규칙(요일 0..127, 시간대, 스누즈 길이)은 두 서버 모두 마지막 값만 본다.
- 본문: `Content-Length` > 131072면 읽기 전에 413 `BODY_TOO_LARGE`, 길이 없는 본문은 글자 수(UTF-16 단위)로 131072까지.
- 클라이언트 주소: `X-Forwarded-For`의 마지막 값(비면 연결 주소), 참조는 HMAC(`audit-ref-v1`) 24자, 네트워크 참조(IPv4 그대로, IPv6 /64를 Kotlin 표기로).

코드와 fixture로 맞춘 것(서버 실측 아님):

- 64비트 값(`baseRevision`·`epoch`·`cursor` 등, `shared/fixtures/SPEC.md` 값 표)은 `httpx.DecimalLong`(nullable은 `*DecimalLong`): JSON 문자열만, 내용은 `0|[1-9][0-9]{0,18}`(ASCII 숫자, 부호·앞자리 0·지수·소수·공백 없음)이고 2^63−1 이하, 음수는 쓰지 않는다(`DecimalLongSerializer`, `shared/.../protocol/Serializers.kt:19-33`). 시험은 `shared/fixtures/protocol.json`의 `decimal` 절을 그대로 읽는다. encoding/json의 `,string`은 `"01"`·`"-1"`을 받고 `"null"`이면 값을 안 바꾸고 넘어가서 엄격 디코더가 거부한다(구조체에 쓰면 패닉).

## JDBC_URL TLS (pgJDBC 42.7.5와 같게)

pgJDBC 42.7.5 jar로 `SslMode.of`·`LibPQFactory`를 직접 돌려 확인한 동작에 맞췄다(2026-12-21, `internal/db/tls_test.go`). pgJDBC는 verify-ca·verify-full에서만 인증서를 검사하고, 다른 모드에서는 sslrootcert를 읽지도 않는다(NonValidatingTM). libpq와 pgx는 require에 sslrootcert가 있으면 verify-ca처럼 검사하므로, Go 서버는 그런 모드에서 sslrootcert를 pgx에 넘기지 않는다.

| `JDBC_URL` 매개변수 | pgJDBC 42.7.5 | Go 서버 |
|---|---|---|
| sslmode 없음, `ssl` 없음 | prefer | prefer |
| `sslmode=disable`·`allow`·`prefer`·`require`(대소문자 무관, `REQUIRE`도) | 검사 안 함, sslrootcert는 있어도 안 읽음 | 같음(sslrootcert를 넘기지 않음, 없는 파일이어도 기동) |
| `sslmode=verify-ca` + `sslrootcert=<PEM 파일>` | 체인 검사, 호스트 이름 안 봄 | 같음 |
| `sslmode=verify-full` + `sslrootcert=<PEM 파일>` | 체인과 호스트 이름 | 같음. 다만 SAN 없이 CN만 있는 인증서는 pgJDBC가 CN으로 받고 Go(crypto/x509)는 거부한다 |
| `ssl`, `ssl=`, `ssl=true`(대소문자 무관), sslmode 없음 | verify-full | 같음(아래 sslrootcert 규칙도 같이) |
| `ssl=` 그 밖의 값(`false`, `1`, `yes`…), sslmode 없음 | prefer | prefer |
| sslmode와 ssl을 함께 | sslmode가 이김(순서 무관) | 같음 |
| verify-ca·verify-full인데 sslrootcert 없음 | `~/.postgresql/root.crt`(Java `user.home` 기준)를 쓴다. 그 파일이 있고 유효하면 연결, 없으면 실패 | **기동 거부**(pgx는 시스템 CA로 넘어가므로) |
| verify-ca·verify-full에 `sslrootcert=`(빈 값) | 빈 경로를 열다 실패 | **기동 거부** |
| verify-ca·verify-full에 `sslrootcert=system` | `system`을 일반 파일 이름으로 본다(작업 디렉터리 기준). 그 파일이 있고 유효하면 연결, 없으면 실패 | **기동 거부**(pgx에는 시스템 CA라는 뜻) |
| sslrootcert 파일이 없음·못 읽음 | 연결 실패 | **기동 거부** |
| sslrootcert가 DER | 받음 | **기동 거부**(PEM만) |
| sslmode 빈 값·모르는 값(`on`, `verify_full`) | 연결 실패 | **기동 거부** |
| `sslMode` 등 이름 대소문자가 다른 매개변수 | 모르는 속성이라 무시(→ prefer) | **기동 거부**(모르는 매개변수) |
| `sslcert`·`sslkey`·`sslpassword`·`sslfactory`·`sslhostnameverifier`·`sslNegotiation` 등 | 지원 | **기동 거부**(모르는 매개변수) |
| 홈 디렉터리의 `~/.postgresql/postgresql.crt` 등 기본 클라이언트 인증서 | 있으면 보냄 | 보내지 않음(`sslcert`·`sslkey`를 빈 값으로 명시, 배포 이미지에는 없음) |
| 서버 이름(SNI) | Java TLS 클라이언트가 정한다: 점이 있고 라벨이 영문·숫자·안쪽 하이픈뿐인 이름만, 쓴 그대로 보낸다(끝 점 하나는 뺌, 대소문자 유지). IP 주소, 점 없는 이름(`postgres`, `localhost`), `_`가 든 이름에는 보내지 않는다 | 같음(`matchJavaTLS`, pgx 혼자면 IP가 아닌 모든 이름을 보냄). verify-full의 호스트 이름 검사는 SNI와 따로 `VerifyConnection`에서 한다 |
| 비ASCII 호스트 이름, 숫자와 점뿐인데 IPv4 주소가 아닌 이름(`1.2.3`) | Java가 해석(`1.2.3`은 Java에서 IPv4 주소 형식) | **기동 거부**(Go는 DNS 이름으로 읽어 다르게 붙음) |
| `user=`(빈 값) | 빈 사용자 이름을 보내 서버가 거부 | **기동 거부**(pgx는 빈 user를 건너뛰고 `PGUSER`를 씀) |
| `PGSSLMODE`·`PGSSLCERTMODE`·`PGSSLSNI` 등 환경 변수 | 안 읽음 | 안 읽음(아래 표) |

상대 경로 sslrootcert는 두 서버 모두 프로세스 작업 디렉터리 기준이다. SNI 규칙은 pgJDBC 42.7.5를 Java 17에서 돌려 ClientHello를 기록하는 서버에 붙여 쟀다(2026-12-21, `probe.test`·`db-1.test`·`UPPER.Test`·`a.b.c.test`·`x.y`는 그대로, `probe.test.`는 `probe.test`, `single`·`localhost`·`127.0.0.1`·`my_db.test`·`-bad.test`는 보내지 않음, require·verify-full 같음). 지금 배포의 `JDBC_URL`은 Compose 내부망의 `jdbc:postgresql://postgres:5432/alarm`이라 prefer이고, PostgreSQL에 TLS가 없어 평문으로 붙는다.

### pgx가 읽는 환경 변수와 HOME 파일

pgx v5.13.0은 연결 문자열 아래 기본값으로 환경 변수 25개(`pgconn/config.go` `parseEnvSettings`)와 `$HOME` 파일(`pgconn/defaults.go`: `~/.pgpass`, `~/.pg_service.conf`, `~/.postgresql/postgresql.crt`·`.key`·`root.crt`)을 읽는다. pgJDBC 42.7.5는 `PGPASSFILE`(비밀번호가 없을 때)과 `PGSERVICEFILE`·`PGSYSCONFDIR`(`service` 매개변수가 있을 때)만 읽고, 지금 구성(`DB_PASSWORD` 필수, service 없음)에서는 둘 다 해당하지 않는다. Go 서버는 모든 항목을 아래처럼 막아 연결이 `JDBC_URL`·`DB_USER`·`DB_PASSWORD`만으로 정해진다(`internal/db/pgxpin.go`). `tls_test.go`의 `TestPGEnvironmentIgnored`가 `PGSERVICE`를 뺀 24개를 엉뚱한 값으로 두고 HOME에 파일을 채운 채, 설정과 가짜 PostgreSQL 서버에 실제로 붙은 결과(SSLRequest, SNI, 클라이언트 인증서, 프로토콜 버전, 시작 매개변수)가 깨끗한 환경과 같은지 보고, `PGSERVICE`는 기동 거부를 따로 본다. 대조 시험(`TestPGEnvironmentControl`)은 같은 프로세스에서 pgx만 쓰면 `PGSSLCERTMODE=require`로 연결이 실패하고 `PGSSLSNI=0`으로 SNI가 빠지는 것을 보인다. pgx를 올리면 `TestPgxPinnedVersion`이 실패하니 이 목록을 다시 확인한다.

| 환경 변수(·HOME 파일) | Go 서버 |
|---|---|
| `PGHOST` `PGPORT` `PGUSER` `PGPASSWORD` `PGCONNECT_TIMEOUT` | 연결 문자열에 항상 쓴다(빈 URL user는 기동 거부) |
| `PGDATABASE` | `dbname`을 빈 값이어도 항상 쓴다 |
| `PGSSLMODE` `PGSSLROOTCERT` `PGSSLCERT` `PGSSLKEY` `PGSSLPASSWORD` `PGSSLCERTMODE`(`allow`) `PGSSLSNI` `PGSSLNEGOTIATION`(`postgres`), `~/.postgresql/*` | 모두 명시한다. SNI는 위 표대로 직접 정한다 |
| `PGPASSFILE`, `~/.pgpass` | `passfile=''`(빈 비밀번호일 때도 파일을 안 읽음) |
| `PGTARGETSESSIONATTRS` `PGMINPROTOCOLVERSION` `PGMAXPROTOCOLVERSION` `PGCHANNELBINDING` `PGREQUIREAUTH` | pgJDBC 기본값으로 명시: `any`, 프로토콜 3.0만, `prefer`, 제한 없음 |
| `PGAPPNAME` `PGOPTIONS` `PGTZ` | 시작 매개변수를 `JDBC_URL`이 정한 것(`ApplicationName`·`currentSchema`·`options`)으로 바꿔 끼워 버린다 |
| `PGSERVICE`(·`PGSERVICEFILE`, `~/.pg_service.conf`) | `PGSERVICE`가 있으면 **기동 거부**(service 파일은 연결 문자열로 덮을 수 없음). 없으면 파일을 읽지 않는다 |

## 비교 시험 (계획서 3.2, G3부터)

Kotlin 서버와 Go 서버를 같은 시나리오로 돌려, 응답과 DB에 남긴 것이 같은지 본다. `parity/`(빌드 태그 `parity`)와 두 서버의 시험용 진입점으로 이뤄진다.

- **두 서버**: Go는 `-tags testhooks`로 빌드한 바이너리(`cmd/server/hooks.go`), Kotlin은 동결 서버의 시험 소스 `server/src/test/.../ParityServer.kt`. 둘 다 실제 배선(`buildApp`·`module`, `buildApp`·`server.Handler`)을 그대로 쓰고, 127.0.0.1의 제어 포트만 더한다.
  - `POST /_test/reset {jdbcUrl, now}`: 그 DB 위에 새 API 서버(포트 0)를 띄우고 시계를 맞춘다. 메모리 상태(속도 제한)는 새로 시작한다.
  - `POST /_test/clock`, `POST /_test/stop`, `POST /_test/plaintexts {jdbcUrl}`(그 DB의 암호문을 자기 키·형식으로 열어 돌려줌).
  - `POST /_test/seal-receipt {userId, idemKey, body}`: 그 영수증 본문을 자기 키·형식으로 봉인한 값과, 자기라면 봉인할 본문인지(`needsSeal`).
  - `POST /_test/pairing-draws {draws}`(G6 1단계): QR 로그인 코드·보기를 뽑는 다음 난수(`SecureRandom.next(31)` 값)를 정한다. reset 때 비운다(아래 'G6 1단계').
  - `POST /_test/rights-jobs`(G6 2단계): 정기 작업의 권리 부분(내보내기 완료·만료, 계정 삭제 처리)을 그 서버의 시계로 한 번 돌리고 처리한 수를 돌려준다.
  - `POST /_test/housekeeping`(G6 3단계 앞부분): 그 서버의 정기 작업(`Housekeeping.runOnce`)을 그 서버의 시계로 한 번 돌린다. 철회 원장 폴더(`REVOCATION_JOURNAL_DIR`)는 reset의 `journalDir`이다. 하니스는 실행마다 폴더 하나를 주고 전환해도 그대로 넘긴다(운영 볼륨이 롤백을 넘어 남듯). reset이 프로세스 시작이므로 옛 영수증 봉인은 reset마다 다시 한 번 돈다. Go는 바뀐 수(`changed`)를 돌려주지만 Kotlin은 돌려주지 않아 비교하지 않는다.
  - `POST /_test/command {args}`(G6 3단계 뒷부분): 운영 명령 하나를 그 서버의 시나리오 앱(같은 DB·키·시계)으로 돌린다. 답은 그 명령이 로그에 남기는 수(`{"result":{…}}`) 또는 거부한 명령줄의 메시지(`{"refused":…}`). Go는 운영 바이너리와 같은 `parseMaintenance`·`execMaintenance`, Kotlin은 `runCommand`(`unseal-receipts`·`start-sync-generation`, 로그 줄의 수를 붙잡아 돌려줌)와 `reapply-revocations`의 몸통(`readJournal` → `reapply`, 운영에서는 그 앞에 migrate가 있으나 시험 DB는 이미 V13). 명령줄의 `{journal}`은 그 실행의 원장 폴더다.
  - `POST /_test/auth-admin {answers}`·`POST /_test/auth-admin-requests`(G6 2단계): 그 서버의 계정 삭제를 운영 Firebase 삭제기로 바꿔 가짜 Identity Toolkit에 붙이고 답을 정한다. 받은 요청을 꺼낸다(아래 'G6 2단계').
  - 운영 바이너리에는 없다(`hooks_off.go`, 시험 `TestNoTestHooksInProductionBuild`). `DEPLOY_ENV=production`이면 둘 다 기동을 거부한다. Kotlin 쪽은 이미지에 들어가지 않는 시험 소스다.
- **DB**: PostgreSQL 17.5 컨테이너 하나, Flyway CLI 이미지로 만든 템플릿 DB, 실행마다 `CREATE DATABASE … TEMPLATE`으로 새 사본.
- **마스터 키**: 시험이 실행마다 무작위로 만들어 두 서버에 같이 준다(원문은 어디에도 찍지 않는다). 그래서 파생 키·HMAC·암호문을 서로 비교할 수 있다.
- **실행 방식**: 시나리오마다 K와 G. 중간에 `Switch()`하는 시나리오는 KG·GK도 돈다. 한 서버가 쓴 DB를 다른 서버가 이어받는 것이라 롤백 관문이고, 키 파생과 암호문 호환을 양방향으로 본다. 끝난 DB의 암호문은 두 서버가 모두 열어 봐서 같은 평문이어야 한다.
- **정규화**: 무작위 값만 처음 나온 순서로 이름을 붙인다(무작위 UUID(버전 4, RFC 변형) → `uuid4#n`, `las_` 토큰 → `token#n`, 웹 설치 ID → `web#n`, JSON 멤버 `"token":"…"`의 초대 토큰(22자 base64url) → `"token":"invite#n"`, 암호문 → `<bytes:길이>`). 초대 토큰은 이름을 붙인 값 자체도 HMAC 입력으로 쓰므로 `invites.code_hmac`이 `<hmac:invite-code(invite#1)>`이 된다(G4 2단계, `TestRenderNamesInviteTokens`: 어느 초대를 받았는지가 다르면 차이로 남는다). 다른 버전·변형의 UUID는 그대로 둔다. 버전 5 UUID는 시험이 이번 실행의 값으로 다시 계산해 맞을 때만 `<uuid5:occurrence(uuid4#1)>`처럼 namespace와 이름을 붙인다. 회차 ID는 실행에 나온 알람 ID × schedule version × 기록에 나온 초 단위 시각으로, effect ID는 행동 ID × 사용자 ID × 종류로 다시 계산한다. 그래서 회차 ID는 그 시각이 기록 어딘가에 나와야 이름이 붙는다(행동 시나리오는 행동 전에 계획을 읽는다). 다시 계산한 ID는 경로 안에서도 이름으로 바꾸고, 해시·감사 참조의 입력으로도 쓴다(G4 3단계 뒷부분: 영수증 `request_hash`의 입력 경로와 감사 `target_ref`에 회차 ID가 들어간다, `TestRenderRecomputesOccurrenceAndEffectIDs`). 해시·HMAC·감사 참조도 다시 계산해 맞을 때만 이름으로 바꾼다(`<sha256(token#1)>`, `<hmac:csrf(uuid4#4)>`, `<ref:audit-ref(ip:127.0.0.1)>`). 이름에는 입력을 이름 붙인 값은 그 이름으로, 이름 없는 값은 원래 글자 그대로 쓴다. 그래서 서로 다른 입력의 해시가 같은 이름이 되지 않는다. 맞지 않으면 그대로 남아 차이로 드러난다. 클라이언트가 경로에 대문자로 보낸 이름 붙은 ID는 `upper(uuid4#n)`이 된다(경로 ID는 대소문자를 가리지 않는다). 이름 없는 대문자 ID와 대소문자가 섞인 것은 그대로 둔다. 시각은 시험이 정하므로 그대로 비교한다. 응답 헤더는 `Date`·`Content-Length`·`Connection`·`Transfer-Encoding`만 뺀다.
- **판정**: 정규화한 기록(요청·상태·헤더·본문, 모든 테이블의 행, 암호문 평문)이 글자까지 같아야 한다. 시나리오마다 기대 상태 코드도 적어 두어, 두 서버가 똑같이 실패해서 통과하는 일을 막는다. 2단계 시나리오는 거부마다 Kotlin 기준 오류 코드도 손으로 적어 둔다(`parity/g3p2_test.go` `refusals`). 그래서 Go끼리 돌릴 때도 코드가 틀리면 실패한다.
- **Kotlin 없이**: classpath 파일이 없으면 Go끼리 두 번 돌려 비교한다. 정규화 뒤 무작위 값이 남지 않는지 보는 자체 시험이다. CI는 `PARITY_KOTLIN=required`라 classpath가 없으면 실패한다.
- **암호문 목록**(`parity/ciphers.go`): 암호문이 들어가는 열을 목록으로 둔다(`devices.push_token_cipher`·`sessions.rotated_grant`는 bytea, `action_receipts.response_body`는 `sealed:`로 시작하는 값). 실행마다 그 열의 암호문을 갈고리와 같은 키(`표.열/행 키`)로 모아, 갈고리가 연 것과 집합이 같아야 한다. 다른 열의 글자(표시 이름 `sealed:v1:Alice` 등)는 세지 않는다. 시작할 때 스키마의 bytea 열이 목록의 bytea 열과 정확히 같은지, 목록의 sealed 열이 text인지 본다. 그래서 bytea 열이 새로 생기면 목록과 갈고리에 더할 때까지 실패한다. text 열에 새로 봉인 값을 넣는 경우는 스키마로 알 수 없어서 목록과 갈고리에 함께 더해야 한다.
- **알려진 차이 시나리오**(`parity/known.go`): README에 사용자 확인 대기로 적은 차이는 교환 하나로 좁혀 `known`으로 적는다. 빈 DB에서 그 교환만 하는 시나리오를 서버마다 값으로 한 번, 두 서버가 다 받는 대조 값(`Asia/Seoul`)으로 한 번 돌린다. 판정은 다음이 모두 맞아야 통과한다.
  - 받는 서버: 먼저 값을 그대로 지켰는지 본다. 응답의 선언한 필드(`displayZoneId`)와 선언한 열(`users.display_zone_id`)이 보낸 값과 같아야 한다. 대조 실행도 같은 자리에 대조 값을 지켜야 한다(두 서버 모두). 그다음 값을 대조 값으로 바꾼 기록이 대조 실행과 글자까지 같고, 선언한 테이블에 정확히 선언한 행 수를 쓴다(계정 가입이면 `users` 1, `audit_events` 1). 값을 먼저 보는 것은, 받는 서버가 보낸 값 대신 대조 값을 저장해도 바꾸고 나면 같아 보이기 때문이다(2차 리뷰).
  - 거부하는 서버: 선언한 상태와 오류 코드(400 `INVALID_REQUEST`)로 답하고, 선언한 테이블에 행을 쓰지 않는다. 대조 값은 받는다.
  - 두 서버의 대조 실행이 같다. 그 교환의 응답(상태·헤더·본문)과 선언한 테이블만 빼고 나머지 기록(요청, 다른 교환, 다른 테이블)이 같다.
  - 판정 자체는 합성 입력으로 시험한다(`known_test.go`: 거부 코드·상태, 선언한 행·다른 테이블, 대조와 다른 응답, 다른 요청·교환, 보낸 값 대신 대조 값이나 다른 값을 응답·저장, 대조 값을 지키지 않는 대조 실행).
  - 지금은 알려진 차이 17의 Kotlin만 받는 시간대 이름 13개(`zone-known/SystemV/*`). Go만 받던 `EST`·`HST`·`MST`·`ROC`는 2026-12-28 사용자 결정으로 Go도 쓰기에서 거부하므로 알려진 차이가 아니고, 엄격한 교차 시나리오 `zones-refused-until-s10`(가입과 환경설정에서 두 서버 모두 400 `INVALID_REQUEST`, 아무것도 쓰지 않음)이 본다. Kotlin이 저장한 이름을 Go가 읽고, 로그인하고, 다른 시간대로 다시 가입하는 경로는 엄격한 교차 시나리오로 따로 본다(`zone-stored-by-kotlin`은 K·KG만 돌고 기록이 같아야 한다). 두 실행이 같은 서버로 시작하므로 비교만으로는 그 서버가 잘못 저장한 것을 잡지 못한다. 그래서 단계마다 응답의 `displayZoneId`와 DB의 `users.display_zone_id`가 보낸 이름과 같은지 직접 단언한다(`S.Stored`). 다시 가입해도 기존 계정의 시간대는 그대로다(`Accounts.kt:191-198`). 알람 쪽 시간대 이름은 G4 1단계 시나리오(아래).
- **CI**: `parity` 잡(JDK 17·Gradle·Go). `:server:parityClasspath` 뒤 `go test -tags parity`. 첫 실행(2026-12-22, Gradle 캐시 없음) 잡 전체 3분 15초: Gradle 2분, `go test` 51초(빌드·컨테이너 포함, 시나리오 32초). Gradle 캐시가 있으면 잡 전체 1분 22초~1분 51초(같은 날 이후 실행들). 시나리오가 늘면 시나리오당 실행 수(2 또는 4, 알려진 차이는 4) × 1초 남짓씩 는다. G6 2단계(CI #131)에서 잡 하나가 10분(`go test` 402초, 시나리오 합 약 370초)으로 가장 긴 잡이 되어, G6 3단계에서 샤드 두 개로 나눴다(`PARITY_SHARD=1/2`·`2/2`, `parity/shard.go`). 시나리오는 목록 순서대로 번갈아 나누고(#131의 시간으로 177초 대 177초), `web-contract`와 영수증 봉인 규칙은 첫 샤드에 고정한다. 첫 샤드가 웹 검사도 한다. 각 시나리오는 한 샤드에서 전부, 전과 같은 순서(K, G, KG, GK)로 돈다. 기록과 두 서버 로그는 샤드마다 아티팩트 `parity-1`·`parity-2`(시험이 만든 값만 있음).
- **LISTEN**(G5 2단계): 두 시험 서버 모두 reset마다 운영과 같은 LISTEN 연결을 그 DB에 띄우고, 연결된 뒤에 답한다(Kotlin은 운영 `Listener`에 빈 outbox 콜백, Go는 `hub.Listener`). `POST /_test/listener {"drop":true|false}`는 그 연결이 받은 알림을 버리게 한다(Kotlin `dropNotifications`, PRD 9.1 NOTIFY 유실).
- **전달 워커와 보낸 푸시**(G5 3단계, 계획서 3.2 3): 시험 서버는 워커를 백그라운드로 돌리지 않는다. 시나리오가 정한 때에 `POST /_test/worker`가 운영과 같은 워커(Kotlin `DeliveryWorker(app, parallelism = 1)`의 `drain()`, Go `worker.New(…, Parallelism: 1)`의 `Drain`)를 그 서버의 시계로 한 번 비운다. 동시 1개라 꺼낸 순서대로 보낸다. 그 서버의 송신기는 보낸 메시지(주소·data·priority·TTL ms·eventType)를 기록하고 `POST /_test/pushes`가 꺼내 간다. `POST /_test/push-results {주소: [결과…]}`는 그 주소의 다음 보내기 결과를 차례로 정한다(`SENT`, `RETRY:코드`, `TERMINAL:코드`, `DEAD_TOKEN:코드`(주소도 지움), 정하지 않으면 `SENT`). 기록과 대본은 서버 메모리라 `Switch()` 때 새로 시작한다. `S.Drain`은 꺼낸 수와 보낸 메시지(키를 정렬한 JSON, Kotlin의 data 맵은 넣은 순서라서)를 기록의 한 교환으로 남긴다.
- **재시도 대기**: 두 구현 모두 시드할 수 없는 난수다(`kotlin.random.Random`, `math/rand/v2`). 그래서 덤프의 `next_attempt_at`은 그 실행의 어느 drain 시각 + 백오프 범위 안인지 확인한 뒤 `<backoff>`로 바꾼다(`parity/backoff.go`). 재시도 행은 지금 시도 뒤의 범위, 끝난 행(sent·dead는 이 열을 두므로 마지막 재시도의 값이 남음)은 앞 시도들 뒤의 범위다. 한 번도 미뤄지지 않은 행(`created_at`과 같음)은 그대로 둔다. 범위 밖이면 실패로 보고한다(`TestMaskBackoff`).
- **갈고리로 도는 것**: 정기 작업 한 번(계획서 3.2 3)은 G6 3단계 앞부분의 `/_test/housekeeping`이, 운영 명령(계획서 5절 G6 "운영 명령 시험")은 G6 3단계 뒷부분의 `/_test/command`가 돈다.

G3 2단계 시나리오(`parity/g3p2_test.go`, 모두 교차):

- `profile-edits`: `PATCH /account/preferences`·`/account/profile`의 검사 순서(키, 엄격 JSON, `baseRevision` 10진 문자열, 로캘·시간대·시각 형식, 이름), revision 충돌(409와 `currentRevision`), 영수증 재생과 다른 본문(409), null 멤버(빠진 것과 같음), 브라우저의 CSRF, 같은 계정의 다른 기기에서 같은 키로 재생.
- `device-edits`: `GET /devices`(목록 순서는 Kotlin처럼 DB가 정함, `ORDER BY` 없음)와 `PATCH /devices/{id}`. 경로 ID(대문자 받음, 중괄호·대시 없음·부호는 404), 켜기의 한도와 브라우저(422), 계획 알고리즘(422), 이름(400), 기능 목록(400), 밀어넣기 토큰(400·422, `clearPushToken`이 먼저), `take(64)`·`take(32)`가 이모지를 자른 자리의 `?`, 다른 기기의 토큰 가져오기, 다른 기기를 끌 때만 가는 `SYNC_FETCH_HINT`(`DEVICE_DISABLED`, Android면 그 기기 하나의 `delivery_outbox` 행).
- `device-removal`: `DELETE /devices/{id}`. 본문은 읽지 않고 영수증은 빈 본문에 묶인다. 다른 계정 기기는 404, 지운 기기를 다시 지우기(204), 브라우저·데스크톱·자기 자신 지우기와 그 세션의 401 `SESSION_REVOKED`, 지운 설치에 다시 로그인.
- `resync`: 브라우저·수신 꺼진 기기(422), 기기마다 10분에 3번(4번째 429와 감사 행, 창 경계는 1ms 단위), 한도에 걸려도 같은 키는 재생, 다시 띄운 서버는 빈 버킷.
- `ringer`: `PUT /devices/{id}/ringer`. 앱 기기(422 `RINGER_WEB_ONLY`), 켜기는 그 브라우저 자신만(403), 끄기는 어느 기기든, 같은 상태는 그대로. 플랜 한도는 G3 라우트로 바꿀 수 없어 시험이 DB에서 `PAID`(브라우저 3)로 올렸다가 `FREE`(1)로 내린다. 그래서 422 `RINGER_LIMIT_EXCEEDED`와 `activeRingers`(울리는 다른 브라우저들)가 나온다. 로그아웃한 브라우저와 세션이 만료된 브라우저는 목록에 없고 404다.
- `sealed-receipts`: 이번에 서비스하지 않는 구현이 봉인한 영수증(`/_test/seal-receipt`)을 DB에 넣고, 서비스하는 구현이 재생한다(K가 봉인하면 G가, G가 봉인하면 K가). 다른 키로 봉인한 것은 410 `IDEMPOTENCY_RECEIPT_UNREADABLE`이고, 서버를 바꾼 뒤에도 같다. G3 라우트의 응답에는 비밀 멤버가 없어 라우트만으로는 봉인 영수증이 생기지 않는다.
- `cookie-encoding`: 세션 쿠키 값의 퍼센트 인코딩·큰따옴표·`+`(두 서버가 같음). 잘못된 이스케이프는 알려진 차이 15라 구현마다 따로 단언한다(`cookie-malformed-escape/*`). 인코딩한 토큰은 정규화가 이름을 붙일 수 없어, 기록에는 헤더를 말로 적는다(`Req.Logged`).
- `refresh-limit`: 데스크톱 세션 refresh는 기기마다 시간당 10번(11번째 429, 창 경계 1ms 단위). 잃어버린 응답의 재생은 세지 않고, 다시 띄운 서버는 빈 버킷이다. 계정 라우트의 속도 제한은 이것과 가입·로그인(`rate-limit`), resync가 전부다(`Accounts.kt:168,519,681`).
- `receipt-seal-rule`: 봉인 규칙(`"…token":"` 또는 `"…Token":"`)을 손으로 쓴 표 19개로 두 구현에 묻고, 각 구현이 봉인한 값을 Go 코드로 열어 본다(다른 키로는 열리지 않아야 함).

비교 시험이 잡아 맞춘 것(1단계 CI 첫 실행): 로그아웃 때 지우는 쿠키에 Kotlin은 `Max-Age=0`을 붙인다(`__Host-la_session=; Max-Age=0; Path=/; Secure; HttpOnly; $x-enc=URI_ENCODING`, SameSite 없음). 로그인 쿠키(`…; Max-Age=604800; Path=/; Secure; HttpOnly; SameSite=Strict; $x-enc=RAW`)와 빈 204의 `Content-Type: text/plain; charset=UTF-8`은 처음부터 같았다.

리뷰가 잡아 맞춘 것(1단계 반려, 2026-12-22): 가입 로캘(`uiLanguage`·`formatLocale`)의 언어 판정은 JDK 17 `Locale.forLanguageTag`를 따른다(`internal/service/validate.go` `javaLanguage`, OpenJDK 17.0.19 실측 표가 시험). `und`는 소문자일 때만 언어 없음이라 거부하고(`UND`·`Und-KR`은 받음), 둘째 하위 태그가 세 글자 영문이면 그것이 언어다(`und-cmn-Hans` → `cmn`). 옛 태그(`zh-min-nan`, `art-lojban` 등)는 태그 전체로 바꾼다. 비교 시험 `locales`가 이런 로캘을 두 서버에 보낸다.

G4 1단계 시나리오(`parity/g4_test.go`). 그룹 라우트가 생기기 전에 써서, 그룹·멤버십은 시험이 DB에 직접 쓴다(`S.Exec`, 모든 실행에 같은 문장, 2단계 뒤에도 그대로 둠). 알람 ID는 무작위이고 목록은 ID 순이다. 그래서 목록에 나오는 알람 중 무작위 ID는 하나뿐이고, 나머지는 고정 ID로 가져온다(어느 무작위 ID보다 작은 `00000000-…`, 큰 `ffffffff-…`).

- `alarms`(교차): 만들기의 검사 순서(엄격 JSON, 규칙 먼저 → 범위·그룹 → 제목 마지막), 규칙(요일 0..127, `HH:MM`, 날짜, 시간대, 일회성의 끝 날짜, 끝 < 시작, `enabled` null), 제목 80/81 code point, 영수증 재생과 다른 본문. 읽기(대문자 ID, 다른 사람 알람 404). 고치기(접근 검사 뒤 규칙, 규칙은 revision보다 먼저, 제목은 revision 뒤, 409의 `latestAlarm`), 브라우저 쓰기, 지우기(`baseRevision` 쿼리, 첫 값, 빈 본문에 묶인 영수증, 쿼리가 다르면 409, 지운 뒤 410, 읽기는 됨). `GET /alarms/{id}/devices`와 `GET /devices`의 수.
- `alarm-list`(교차): 쪽 나누기와 `nextCursor`, 커서(대문자, 없는 ID, 잘못된 꼴 404), `limit`(Kotlin `toIntOrNull`: `+1`·`03`·아랍-인도 숫자 `٢`는 받고, `0`·`101`·`abc`·빈 값·`1.0`은 400 `INVALID_LIMIT`, 첫 값).
- `alarm-limits`(교차): 개인 알람 한도 100(DB에 97개를 쓰고 시작), 가져오기에서 이미 있는 대응은 한도 전에 답하고 새 항목은 422(요청 전체가 남지 않음), 101개 가져오기 400 `INVALID_IMPORT`, 지운 뒤 다시 만들기.
- `imports`(교차): 거부 코드 전부와 검사 순서(가져오기 ID → 크기 → 항목마다 로컬 ID 길이(UTF-16) → 이미 있는 대응 → 한도 → 버전 → 스누즈 → 소리 → 규칙 → 제목), 나쁜 항목 하나면 앞의 좋은 항목도 남지 않음. 로컬 UUID 유지(정규 소문자이고 비어 있을 때만), 미래 시각은 지금으로, 나노초는 마이크로초 반올림(`.9999995`가 다음 초로), 오프셋 시각, 같은 로컬 ID 반복, 다른 가져오기 ID, `alarms` 멤버 두 번(마지막 값).
- `participation`(교차, 개인 알람): 검사 순서(revision → 개인 규칙 → 스누즈 → 소리), 그대로면 쓰지 않음, 소리 없음·null은 그대로 둠, 브라우저, 동의 철회(준 적 없는 것, 재생, 지운 알람도 됨), 지운 알람의 참여 410.
- `group-alarms`(교차): Owner·Admin·Member 권한(403·404), 행이 없는 참여(revision 0, 꺼짐), 동의 확인(422), 동의 없는 넓히기(422 `CONSENT_REQUIRED`), 브라우저의 동의 주기·넓히기(403)와 좁히기, 철회와 다시 주기, 나가면 둘 다 끝남, 새 멤버십 기간(epoch), 참여 없이 연결 끄기(참여 행이 revision 1로 생김), 나간 멤버 404, 그룹 한도 50(Owner 플랜), 보관된 그룹(만들기·고치기 422, 철회는 됨).
- `bindings`(교차): 검사 순서(기기 → 브라우저 422 → 알람 → 지움 410 → 참여 → revision), 같은 값은 쓰지 않음, 대문자 ID, 브라우저가 앱 기기 연결 바꾸기, 지운 기기 404.
- `apply-state-gaps`(교차): 보고를 버리거나 OFF로 만드는 경우. 같은 설치에서 다시 로그인하면(세션 epoch가 오름) 앞 세션의 APPLIED는 세지 않고, 연결을 끈 기기는 APPLIED 보고가 있어도 OFF, 참여하지 않은 그룹 알람과 앞 멤버십 기간에 참여한 그룹 알람도 OFF다. 상태를 기기마다 직접 단언한다(Go끼리도 판정).
- `repeated-members`: 중복 멤버. 앞 값이 그 타입의 값이 아니면 400(모르는 `scope`, 모르는 키가 든 `schedule`, `localTime` `99:99`, Int 범위 밖 `weekdays`, 없는 날짜, `title` null, `baseRevision` `"01"`, 참여의 모르는 `dismissScope`, 가져오기의 `effectiveAt` `nope`). 디코딩 뒤 규칙(요일 128, 모르는 시간대, 스누즈 7)은 마지막 값만 보므로 201·200이고, 마지막 값이 통째로 남는 것(앞 일정의 `endDate`·`enabled: false`가 섞이지 않음)을 DB 값으로 단언한다.
- `apply-states`(교차): 기기 보고(`device_alarm_acks`)와 전달 기록(`delivery_outbox`)은 G4 라우트가 쓰지 않아 시험이 DB에 쓴다. APPLIED·FAILED(FAILED·UNSUPPORTED 보고, 죽은 푸시)·SENT(RECEIVED·STALE 보고, 보낸 푸시)·PENDING·UNKNOWN·OFF가 모두 나오고, 새 revision 뒤에는 옛 적용이 세지 않는다. `GET /devices`의 `pendingAlarms`·`failedAlarms`도 본다.
- 시간대 이름(알려진 차이 17): `alarm-zones/kotlin`·`/go`는 Kotlin만 받는 `SystemV/*` 13개를 구현마다 따로 고정한다(Kotlin은 201과 저장 값, Go는 400). `alarm-zones-refused-until-s10`(엄격 교차)은 `EST`·`HST`·`MST`·`ROC`로 만들기·고치기·가져오기를 두 서버 모두 400 `INVALID_REQUEST`로 거부하고 버전을 쓰지 않는 것을 본다(2026-12-28 사용자 결정, S10까지). `alarm-zone-stored-by-kotlin`은 Kotlin이 저장한 `SystemV/EST5` 알람을 Go가 읽고 `Asia/Seoul`로 옮기고 지운다(엄격 교차, 버전마다 저장 값 단언). `alarm-zone-unreadable/*`·`-group/*`는 이제 어느 서버도 쓰지 않는 `EST`를 DB에 직접 넣어, Go가 그 네 이름을 거부하는 이유(Kotlin은 알람을 읽을 때 시간대를 검사함, CI #96)를 구현마다 고정한다: 개인 알람이면 조회·목록·기기 목록·편집·삭제, 그룹 알람(Admin이 만들고 한 멤버만 참여)이면 모든 멤버의 목록과 참여한 멤버의 기기 목록이 Kotlin 400, Go 200. `alarm-zone-rename/*`는 저장된 `SystemV/EST5`의 이름만 바꾸는 편집이 Kotlin 200, Go 400인 것을 고정한다.

G4 2단계 시나리오(`parity/g4p2_test.go`, 모두 교차, 그룹·멤버십은 라우트로 만든다). 서버를 한 번 바꾸므로, 한 서버가 만든 초대(HMAC)·봉인 영수증·멤버십·소유 기록을 다른 서버가 이어받는다. 두 서버 모두 메모리 상태(속도 제한, 승계 미리보기 보관)는 바꿀 때 새로 시작한다.

- `groups`: 만들기의 검사 순서(이름 → 색 → 사용자 행 잠금 → 그룹 한도), 이름(앞뒤 공백 `String.trim`, U+3000 포함, 1..60 code point, ISO 제어 문자), 색 0..5, 소수 색(400 `INVALID_REQUEST`), 영수증 재생. 목록은 이름의 UTF-16 순서(`𝔸` < `😀` < `Ａ`, 코드 포인트 순서와 다름). 상세(멤버는 역할, 이름 순), 대문자 ID. 고치기(비멤버 404, Member 403, 색 → revision 409 → 이름, 색이 없으면 그대로, Admin도 됨). 그룹 한도 10(DB에 6개를 더 쓰고 만들기·초대 받기 422).
- `invites`: 만들기(TTL 1..168, 사용 1..멤버 한도 20, 빈 본문·공백 본문은 기본값, 비멤버 404, Member 403), 봉인 영수증 재생(서버를 바꾼 뒤에도), 미리보기(알람 수, 구슬 색, 이미 멤버), 받기(재생, 이미 멤버면 사용하지 않고 그대로, 다 쓴 초대 410 `INVITE_EXHAUSTED`), 목록(Owner·Admin, Member 403, 비멤버 404), 철회(Member 403, 비멤버 404, 두 번 204, 철회한 초대 410). 만료(시각과 같으면 410). 실패 예산(한 계정 15분에 5번: 짧은 토큰, 모르는 토큰, 65자, 길이 검사는 UTF-16 단위, 그다음은 맞는 토큰도 429, 창이 지나면 다시 됨). 초대마다 시간당 미리보기 30번(31번째 429). 멤버 20명이 찬 그룹(DB에 17명을 더 씀) 422 `GROUP_FULL`.
- `members`: 역할 바꾸기(Owner만, 자기 역할 422, 모르는 사용자·나쁜 ID 404, 모르는 역할 400, 같은 역할은 revision을 올리지 않음, 바뀌면 `SYNC_FETCH_HINT(ROLE_CHANGED)`), 승계 동의 표시(저장만). 공유(켜기는 최신 revision만 409, 같은 값은 그대로, 끄기는 옛 revision이어도 됨, 꺼질 때 철회 기록). 나가기의 쿼리 검사(`successorUserId`가 먼저 400 `INVALID_SUCCESSOR`, `archive`는 `true`·`false`만, 둘 다 400, Owner가 아니면 403), 그룹 알람에 두 동의를 준 멤버가 나가면 참여가 꺼지고 동의가 철회되며 닫는 `PARTICIPATION_CHANGED`가 옛 epoch로 간다. 다시 들어오면 새 epoch, 공유 꺼짐, 역할·동의 없음.
- `succession`: 미리보기(Owner만, Admin 먼저, 시간당 20번), 넘길 사람이 있는데 보관하며 나가기 422 `ARCHIVE_NOT_ALLOWED`, 고른 사람이 멤버가 아니거나 자기 자신이거나 계정 삭제 중이면 422 `SUCCESSOR_NOT_AVAILABLE`. 고른 사람에게 넘기기(`TRANSFER`, 새 Owner에게 이전 Owner 이름), 직접 넘기기(옛 Owner는 Admin), 31일 뒤의 자동 승계(활동한 멤버만, 쉰 Admin은 건너뜀, `AUTO_LEFT`), 미리보기 보관(멤버십이 같으면 하루 동안 같은 답), 넘길 사람이 없으면 자동 보관(알람 지움, 초대 철회). 보관된 그룹에서 고치기·초대 422, 역할 바꾸기 403(Owner 아님), 읽기·공유·나가기는 됨.
- `group-delete`: 지우기(Owner만 403, 다른 멤버가 있으면 422), 알람·참여·초대·멤버십을 지우고 다른 기기에 `SYNC_FETCH_HINT(RESYNC)`(지운 기기는 뺌), 재생, 다시 읽기·지우기 404. 혼자인 Owner는 보관하며 나갈 수 있다. 보관하며 나가기는 보관된 미리보기 답으로 판정한다(계정 삭제를 취소한 멤버가 있어도 그날은 `ARCHIVE`라 204). 보관된 그룹은 지우기·역할 바꾸기 422, 나가기는 됨.
- 변이(로컬 Go끼리, 상태 코드로 보이는 것): 미리보기 보관 없애기, 보관 나가기 거부 없애기, 초대 실패를 세지 않기, 멤버 한도 없애기, 자기 역할 바꾸기 허용이 모두 실패했다. 응답 본문·이벤트·DB 내용만 바뀌는 변이(정렬, 참여 철회, 이벤트 대상)는 Kotlin 비교로만 잡힌다.

G4 3단계 뒷부분 시나리오(`parity/g4p3b_test.go`, 모두 교차). 기기의 울림 보고와 명령 적용 보고는 G5 1단계부터 실제 라우트(`POST /sync/acks`, 명령은 `GET /sync`에서 읽은 이벤트의 ACK)로 한다(그 전에는 시험이 DB에 썼다). 결과(`acted`: 본인 상태·revision·전파 결과·대상 수, `ringPlanned`: 본인 상태·스누즈 끝·스누즈 수·원격 수·`remoteStopped`, `historyOf`, `groupDay`)는 단언도 하므로 Go끼리 돌릴 때도 내용이 틀리면 실패한다.

- `actions`: `POST /occurrences/{id}/actions`의 검사 순서(`Routes.kt:482-490`, `Actions.kt:197-250`). 세션(401) → 플랫폼(iPhone과 알람 수신을 끈 Android는 403) → 엄격 JSON → 경로 ID → 웹 세션의 범위(SELF만, 403) → 영수증 → 사용자 속도 제한(분당 60, 429) → `actionId` 꼴(400) → 웹의 시계(±5분, 422 `CLIENT_TIME_RANGE`, 시각끼리 비교하므로 1년·9999년처럼 멀어도 같음) → 회차(404) → 웹은 열린 동안만(422 `NOT_STARTED`·`OCCURRENCE_CLOSED`) → 도메인 수락. 속도 제한은 `actionId`가 잘못된 요청도 센다: 잘못된 `actionId`로 60번 채우면 61번째부터 429이고(같은 요청에 Kotlin 429, 계획서 3.2 8), 61초 뒤에는 다시 400이다. 본인 스누즈(정해진 분이 아닌 끝·끝 없음·6분 앞·회차 전·만료까지 가는 끝은 422, 세 번까지, 옛 revision 409), 끄기(옛 revision이어도 받음, 다시 끄면 `ALREADY_DISMISSED`), 끈 뒤 스누즈 409, 개인 알람의 그룹 범위(`PERSONAL_ALARM`), 남의 회차·위조 ID 404, 만료 뒤 422, 오프라인 끄기(08:10의 끄기를 10:00에 받음), 영수증 재생과 다른 본문(409), 서버를 바꾼 뒤의 세 번째 스누즈. 웹: 회차 전 스누즈·끄기 422 `NOT_STARTED`(끄기는 웹 규칙만 막는다), 시계 ±5분, 탭끼리 같은 `actionId`는 같은 답, 휴대폰의 `ALREADY_DISMISSED`, 끈 뒤 앞의 `actionId`로 스누즈 409, 만료 뒤 422. 기록(`GET /history/me`): 최신순, 쪽 나누기와 커서·`limit` 거부, 30일 뒤 사라짐.
- `group-actions`: 그룹 알람(Alice·Bob은 두 원격 동의, Carol은 원격 끄기만, Dave는 참여 안 함, Alice·Bob은 응답 공유). 비참여자 403 `NOT_PARTICIPATING`, 울린 기기가 있는 비참여자는 끌 수 있고 아무에게도 가지 않음(`ACTOR_NOT_PARTICIPATING`). 원격 스누즈는 30초 안에 울린 사람에게만 가고(울림 보고로 판정), 대상의 스누즈 분으로 끝 시각을 정한다. 1분 쿨다운, 같은 `actionId`를 다시 쓰면 effect ID가 같아 다시 보내지 않음(대상 0, 게이트 그대로). 원격 끄기, 이미 끈 대상 건너뜀. 서버를 바꾼 뒤에도 이어진다. ring-plan에서 본인 상태와 스누즈 끝, 스누즈 수·원격 수, `remoteStopped`(종류와 끝 시각)를 사람마다 단언한다. 기록에는 적용된 명령과 보낸 사람 이름(G13: 보낸 사람이 공유 중이고 둘 다 현재 멤버일 때만, 공유를 끄면 사라짐), 나간 멤버는 기록이 남고 제목은 없다(`-`).
- `group-occurrences`: `GET /groups/{id}/occurrences`. 검사 순서(경로 ID → 날짜 → 커서 → `limit` → 시간대(prefs) → 멤버십 404). 보는 사람의 행과 공유하는 참여자의 행만 보이고 나머지는 `hiddenCount`, `respondedAt`(본인 행동과 적용된 명령 중 늦은 것)과 `publicUpdatedAt`, 날짜는 보는 사람의 시간대(뉴욕에서 보면 다른 날), 쪽 나누기, 브라우저도 읽음. 새 멤버십 기간의 멤버는 앞 기간 참여가 세지 않음(`+0`). 그날 시작 뒤 지운 알람은 그날 회차가 남고, 지운 뒤의 날에는 없다. 나간 멤버 404.
- `ring-plan-states`: 기록된 지난 회차 유지(`Alarms.kt` `ringableOccurrences`). 07:30 뒤에 가져온 알람은 그때 울릴 몫이 아니어서 ring-plan에 없고, 오프라인 끄기로 기록되면 들어온다. 스누즈한 회차는 그 상태로 남는다. 07:30 뒤에 울리기로 등록한 브라우저는 기록된 두 회차만 받는다. 지운 뒤의 시각에 놓인 회차(지운 알람의 그날 07:00)에 대한 오프라인 행동은 404, 울리기로 등록하지 않은 브라우저의 ring-plan은 403. 서버를 바꾼 뒤에도 같은 ring-plan이다.
- 변이(로컬 Go끼리, 14개 모두 실패): `actionId` 검사를 속도 제한보다 먼저, 웹 반복 처리 없앰, 웹 시계 창 없앰, 웹 `NOT_STARTED` 없앰, 기록된 회차의 접근 검사 없앰, `NOT_PARTICIPATING` 없앰, 울린 기기 무시, 이미 있는 effect를 다시 셈, 기록 30일 없앰, 나간 멤버에게 제목 보임, 공유 없이 보낸 사람 이름(SQL), 모든 행 공유, 아무 기간의 참여자, 그날 지운 알람 빼기(SQL). 정규화 변이 2개(경로 안 파생 ID 이름 바꾸기 없앰, 해시 입력에 파생 ID 쓰기 없앰)도 실패했다.

G5 1단계 시나리오(`parity/g5_test.go`, 모두 교차). G4의 `apply-states`·`apply-state-gaps`(기기별 적용 상태)와 `group-actions`·`web-contract`(울림 보고·명령 적용)도 이제 DB 쓰기 대신 이 라우트를 쓴다(배달 outbox 상태만 전달 워커가 생기는 G5 3단계까지 DB에 쓴다). 결과는 단언도 한다(`counted`: `acks/executions/ignored/alarms`와 `reach`, 페이지의 이벤트 종류, 스냅숏 요약, DB 값은 `S.Stored`).

- `sync-pages`: `GET /sync`(`Routes.kt:497-506`, `Sync.kt` page). 검사 순서는 세션(401) → `cursor`(없으면 0, 정규 10진수가 아니면 400 `INVALID_CURSOR`: `x`·`01`·`-1`·빈 값·2^63) → `limit`(1~100, 400 `INVALID_LIMIT`; `cursor`와 함께 틀리면 `INVALID_CURSOR`) → 로그 하한. 같은 이름의 쿼리가 둘이면 첫 값. `nextCursor`는 훑은 마지막 이벤트(걸러진 것 포함, 없으면 받은 커서), `hasMore`는 `limit`보다 많을 때. 하한(`event_floor`) 아래 커서는 410 `FULL_SYNC_REQUIRED`, 복원으로 sync 세대(상위 24비트, `cursor >>> 40`)가 바뀐 뒤의 옛 커서는 `reason: SERVER_RESTORED`가 붙는다. 봉투의 `targetDeviceId`·`sessionEpoch`는 읽는 기기의 것이고, `PARTICIPATION_CHANGED`의 기기 연결은 그 기기만 받는다(두 번째 Android·브라우저로 확인).
- `sync-membership`: 그룹 이벤트는 지금 멤버십 기간의 것만 보이고, 기간을 닫는 이벤트(`closesMembership`)는 지난 기간 것도 보인다(나간 뒤, 새 초대로 다시 들어온 뒤). 제어 명령(`SNOOZE_OCCURRENCE`·`STOP_OCCURRENCE`)은 만료(보낸 뒤 120초) 전까지 보이고(적용한 뒤에도), effect가 철회되면 사라진다. 한 전파의 대상은 사용자 ID 순이라 실행마다 바뀌는 무작위 ID에 따라 outbox 행 순서가 달라지므로, 시나리오는 전파마다 대상이 한 명이 되게 짰다.
- `sync-snapshot`: `GET /sync/snapshot`(`Sync.kt:115-144`). 지운 적 없는 알람(개인 알람도 참여 행이 있다), 열린 회차를 가질 수 있는 버전(편집 1시간 뒤의 1초 전까지 앞 버전 유지, 정각에 정리), 본인 참여, 이 기기의 연결, 열린 회차의 본인 상태(`NONE`도), 유효한 effect(TTL 안, `PENDING`·`APPLIED`), 멤버십 epoch, 30일 안의 삭제 표지(30일 1초 전까지), 그룹, 기기, 커서(= 로그 위치). 기기마다(같은 사람의 두 Android, 브라우저) 연결이 다르다.
- `sync-acks`: `POST /sync/acks`의 거부 순서(`Routes.kt:508-513`): 세션(401) → 기기(웹 403 `WEB_ACTION_NOT_SUPPORTED`, CSRF 없는 브라우저도 같음: 이 라우트는 CSRF를 보지 않는다, iPhone 403 `PLATFORM_NOT_SUPPORTED`, 알람 수신을 끈 Android 403 `DEVICE_NOT_ALARM_ENABLED`, 본문이 깨져도 이것이 먼저) → 엄격 JSON(400) → 목록마다 100개(400 `BATCH_TOO_LARGE`, 디코딩 오류가 먼저). 이벤트 ACK(`Actions.kt:329-374`): 자기 것이 아니거나 정규 꼴이 아닌 `eventId`는 `ignored`, 배달 ACK는 `APPLIED`가 된 뒤로는 바뀌지 않고, 정의 이벤트(`ALARM_UPSERT`·`ALARM_DELETE`)의 ACK는 기기 적용 증거(적용 revision은 알람의 revision을 넘지 않음, `0`이면 없음, 늦게 온 앞 이벤트의 ACK도 그 이벤트의 revision으로 기록). 적용 보고: 읽을 수 있는 알람의 1..revision만(지운 알람 포함). `reason`은 UTF-16 64단위로 자른다(아래).
- `sync-executions`: 울림 보고(`Actions.kt:424-444`). 서버의 계획으로 회차를 확인하고(다른 회차 ID·대문자 ID·다른 버전·1초 다른 시각·남의 알람은 `ignored`), 예정 5분 전부터 만료 뒤 하루 전까지만 받고, 낮은 `executionSeq`는 기록하지 않으며, `startedAt`은 마이크로초로 반올림한다. RINGING 보고에는 그룹 도달(`groupReach`, `Actions.kt:404-417`)이 답한다: 그룹 알람의 열린 회차(만료 전)에 참여 중인 사람만, 분당 20번(21번째는 도달 없음, 1분 뒤 다시), 끄기·스누즈 각각 다른 사람에게 닿을 수 있는지(동의·참여·이미 끔).
- `reason`·`ringingCycleId` 자르기: Kotlin `String.take(64)`는 UTF-16 단위로 자르고, 서로게이트 쌍 가운데서 자르면 짝 없는 high surrogate가 남는다. pgJDBC는 그것을 UTF-8로 바꾸며 `?`로 쓴다고 보고 Go도 `?`를 쓴다(`service.kotlinTake`). `sync-acks`가 저장 값을 단언하므로 Kotlin과의 비교(CI)에서 확인된다.
- 변이(로컬 Go끼리, 11개 모두 실패): 닫는 이벤트 숨김, 적용된 명령 숨김, 명령 만료 경계, 적용 revision 상한 없앰, 도달 한도 21, 늦은 보고 경계, 만료 뒤 도달, 삭제 표지 창, ACK `reason` 자르지 않음, ACK 라우트의 CSRF 검사, 정규화의 대문자 파생 ID 이름(`TestRenderRecomputesOccurrenceAndEffectIDs`).
- 정규화(G5): 클라이언트가 대문자로 보낸 다시 계산한 ID(회차 ID)도 `upper(<uuid5:occurrence(…)>)`로 이름을 붙인다.

G5 2단계: 이벤트 스트림 `GET /events`(`Routes.kt:599-670` streamEvents)와 LISTEN 깨우기(`Worker.kt:284-330` Listener, `Events.kt:277-295` SyncHub).

- **검사 순서**: 세션(401) → 시작 커서(`Last-Event-ID` 헤더가 있으면 그것, 없으면 `cursor`, 둘 다 없으면 0, 정규 10진수가 아니면 400 `INVALID_CURSOR`, 헤더가 있으면 `cursor`는 읽지도 않음) → 보존 로그(410 `FULL_SYNC_REQUIRED`, 복원 전 세대면 `SERVER_RESTORED`) → 한도(전체 200·사용자마다 3, 429 `SSE_LIMIT`와 감사 행) → 응답.
- **응답**: `text/event-stream; charset=UTF-8`, `X-Accel-Buffering: no`, `Cache-Control: no-store`가 두 번(모든 응답의 것에 `Routes.kt:611`이 하나 더함). 첫 프레임 `retry: 15000`. 그 뒤 깨어날 때마다 같은 순서로 한다. 세션 다시 확인(세션·기기 epoch·계정 epoch·삭제 상태, `Sync.kt:161-166`) → 지금 그룹을 다시 읽어 그 샤드를 따름 → 로그를 100개씩 끝까지(`id: <eventSeq>`, `event: envelope`, `data:`는 `GET /sync`의 그 이벤트와 같은 JSON 글자) → 깨운 그룹 샤드가 지금 그룹이면 `event: group {"kind":"GROUP_STATUS"}` → 기기 힌트면 `event: user {"kind":"DEVICES"}` → 15초 동안 깨우기가 없었으면 `: heartbeat`. 세션이 끝났으면 `event: session-revoked`(`{"reason":…}` 또는 `{}`)를 쓰고 닫는다. refresh로 바꾼 토큰(`rotated_to`, 사유 없음)은 프레임 없이 닫는다(U14).
- **NOTIFY 유실**: 깨우기는 힌트일 뿐이다. heartbeat 때도 로그를 읽으므로 알림을 잃어도 이벤트는 15초 안에 온다. 기기·그룹 힌트는 저장되지 않아 잃으면 그만이다.
- **샤드 계산**: 사용자 샤드는 트리거와 같은 `hashtext(user_id::text) & 63`을 DB에 묻는다. 그룹 샤드는 Java `UUID.hashCode() & 63`이고, 알림(`notifyGroup`)과 구독이 같은 함수(`hub.GroupShardOf`)를 쓴다(JDK 17로 잰 값, `TestGroupShardOf`).
- **비교 시험 틀**: `S.Open`이 스트림을 열어 상태·헤더·첫 프레임을 기록하고, `Stream.Next(label, n)`가 heartbeat를 뺀 다음 n개 프레임을 기다려(25초 한도) 따로 기록한다. heartbeat는 벽시계에 따라 수가 달라 세기만 한다. `Quiet`은 정해진 시간 동안 프레임이 없어야 하고, `End`는 서버가 닫을 때까지 읽는다. 깨우기는 비동기라 단계마다 그 단계가 가져올 프레임을 다 받은 뒤 다음 단계로 간다. 기대 프레임은 같은 기기의 `GET /sync` 응답에서 만들어 글자까지 단언한다.
- **시나리오**(`parity/g5p2_test.go`): 샤드는 64개를 나눠 쓰므로, 스트림이 열린 동안 그룹은 하나만 쓰고 다른 사용자의 기기는 바꾸지 않는다(다른 사용자와 샤드가 겹치면 그 힌트가 섞인다).
  - `events-stream`(교차): 거부 10가지, 처음부터 재생(`GET /sync`와 같은 프레임), 본인 쓰기, 기기 이름 바꾸기(이벤트 뒤 기기 힌트), bob의 공유 바꾸기(그룹 힌트), `Last-Event-ID`로 이어 받기(`cursor=x`를 함께 보내 헤더가 이김을 확인), `cursor`로 이어 받기, floor(410 두 가지, 정규 꼴 검사가 먼저), 복원 세대.
  - `events-sessions`(교차): 휴대폰 스트림 옆에서 데스크톱 스트림 셋. refresh한 토큰은 다음 깨우기에 프레임 없이 닫힘, 같은 설치로 다시 로그인하면 `{}`, 기기 지우기는 `DEVICE_REMOVED`, 휴대폰 로그아웃은 `SIGNED_OUT`. 휴대폰 스트림은 바뀔 때마다 기기 힌트를 받는다.
  - `events-limit`(교차): 사용자마다 3개, 네 번째는 다른 기기여도 429. 세션·커서·floor 검사가 한도보다 먼저. 다른 사용자는 연다.
  - `events-notify-loss`(K와 G만, 실행마다 15초 남짓): 알림을 버리는 동안 쓴 이벤트는 다음 heartbeat에 함께 온다(5초보다 늦게, heartbeat와 함께), 기기 힌트는 오지 않는다. 다시 들으면 다음 바꾸기가 바로 온다.
- **Go만 보는 시험**: `internal/hub`(샤드 값, 따르기 바꾸기와 깨우기 모음, 남은 신호, 한도, 종료), `TestListener`(실제 PostgreSQL: 채널마다 샤드, 숫자 아닌 payload 무시, `& 63`, 버리기, `pg_terminate_backend` 뒤 다시 연결과 모두 깨우기, 그동안 준비 상태 503), `TestServeWorkerStreams`(실제 `serve`: `WORKER_ENABLED`면 LISTEN이 붙은 뒤 준비, 쓰기가 NOTIFY로 5초 안에 스트림에 옴, 연결을 끊으면 503 뒤 복구, SIGTERM이 열린 스트림을 기다리지 않음).

G5 3단계 앞부분: 전달 워커(`Worker.kt:85-282` DeliveryWorker)와 시험 송신기. FCM 송신기는 뒷부분(아래).

- **시나리오**(`parity/g5p3_test.go`, 모두 교차). 쓰기가 온 기기는 그 쓰기의 메시지를 받지 않는다(`Events.kt` emit `excludeDevice`). 그래서 받는 기기와 쓰는 기기를 나누고(`actorOf`: 주소 없이 알람을 받지 않는 설치 하나 더), 이벤트 하나가 기기 하나에만 가게 짰다. 한 이벤트의 기기들은 `ORDER BY` 없이 읽히므로(두 서버 같음) 순서가 DB 행 순서라서다(알려진 차이 19). 결과(보낸 메시지 요약, 행 상태·코드·시도 수, 주소가 남았는지)는 단언도 한다.
  - `push-delivery`: 휴대폰(등록 토큰)과 태블릿(FID)이 받는 메시지와 TTL(행의 만료 − 지금), 다른 서버의 drain, 알람 수신을 끈 기기는 줄 서 있던 메시지가 `NOT_ROUTABLE`이고 꺼졌다는 알림(`SYNC_FETCH_HINT` `DEVICE_DISABLED`)만 받음, 주소를 지운 기기는 `NO_TOKEN`.
  - `push-retries`: 대본대로 `UNAVAILABLE`·`INTERNAL` 재시도(시도 수 유지, 다음 시도까지의 대기), 다른 서버에서 세 번째에 보냄, `UNREGISTERED`는 주소를 지움(그 뒤 그 기기에는 줄이 서지 않음), `INVALID_ARGUMENT`는 주소를 둠, 여덟 번째 시도에서 끝남, 대기가 만료에 닿는 재시도는 끝남, 만료가 지난 행은 `EXPIRED`.
  - `push-sessions`: 다른 설치에서 모두 로그아웃(`scope: ALL`)하면 휴대폰은 끝난 epoch로 `SESSION_REVOKED`를 받고 주소가 지워진다. 그 전 세션에 줄 선 행은 `SESSION_STALE`, 새 epoch에 줄 선 행은 `NO_TOKEN`. 보내기 전에 다시 로그인했으면 주소는 새 세션 것이라 둔다. 지운 태블릿은 줄 선 행이 `NOT_ROUTABLE`, 폐기 알림은 가고 주소가 지워진다. 세션이 만료되면 `NO_ACTIVE_SESSION`, 휴대폰이 스스로 로그아웃하면 알림 없이 주소가 바로 지워진다.
  - `push-group`: 원격 스누즈는 울리는 폰에 HIGH 명령(TTL은 명령 수명 120초 − 지금), 동의 epoch가 바뀐 명령은 `CONSENT_STALE`, 동의 철회로 effect가 철회된 명령은 `EFFECT_REVOKED`, 만료된 명령은 `EXPIRED`. 철회 때마다 대기 중인 effect가 하나뿐이게 했다(철회한 effect ID 목록도 `ORDER BY` 없이 읽힘).
  - `push-membership`: 그룹을 나간 사람에게 줄 서 있던 그룹 메시지는 `MEMBERSHIP_STALE`, 멤버십을 닫는 `PARTICIPATION_CHANGED`는 간다.
  - `push-leases`: 다른 워커가 쥔 lease는 끝날 때까지 두고, 끝나면 다른 서버가 가져가 시도를 센다.
  - G4 `apply-states`의 배달 상태(죽음·대기·보냄)도 이제 시험이 DB에 쓰지 않고 이 워커와 대본으로 만든다.
- **Go만 보는 시험**: `internal/worker`(실제 PostgreSQL, 고정 시계): 백오프 값과 지터 범위(`TestBackoff`), 꺼내는 순서와 끝난 행(`TestClaimOrder`), 동시 수(`TestParallelism`), 10초 제한의 `TIMEOUT`(`TestSendTimeout`), lease를 잃으면 끝내지도 미루지도 않음(`TestLostLease`), 멈춘 pass는 lease를 두고 lease가 끝나면 다른 워커가 이어받음(`TestCancelledPass`), 읽을 수 없는 행이 묶음을 멈추고 `Run`이 로그를 남긴 뒤 다음 깨우기에 다시 함(`TestFailedBatch`), 깨우기와 poll(`TestRunWakesAndPolls`), 비교 시험이 닿지 않는 재인가 결과(`EVENT_GONE`: outbox 행이 이벤트와 함께 지워지므로, 지운 기기 `NOT_ROUTABLE`, 삭제 중인 계정 `ACCOUNT_INACTIVE`, 풀 수 없는 주소 `TOKEN_UNREADABLE`, `TestPrepareDrops`). `internal/push`(FID 판별, 메시지 출력에 주소 없음). `TestServeWorkerStreams`(실제 `serve`, `PUSH_SENDER=log`, poll 30초): 쓰기의 행이 NOTIFY로 5초 안에 보내지고, 로그에 주소가 없다.
- **변이**(로컬): 21개 모두 실패로 잡혔다. 비교 시험(Go끼리): 세션 epoch·재로그인·활성 세션·만료 경계·꺼짐 알림·동의·effect 상태·멤버십·닫는 멤버십 검사 빼기, 재시도 최대 횟수, 만료 넘는 재시도, 죽은 주소 두기, 폐기 뒤 주소 정리 빼기, 주소 정리의 해시 조건 빼기, TTL을 만료와 무관하게, 백오프를 위로 밀기(마스킹 범위 검사가 잡음), lease 되찾기 빼기. 단위 시험: 꺼내는 순서의 우선순위 빼기, 끝내기의 lease 주인 조건 빼기, `alarm_outbox` 깨우기 연결 빼기(`TestServeWorkerStreams`). 처음 넣은 두 변이(폐기 기기의 `RevokedAt` 조건, `NOT_ROUTABLE`의 `RevokedAt` 조건)는 결과가 같아 잡히지 않았다. 기기를 지우면 epoch가 오르고 알람 수신도 꺼지므로 그 조건은 다른 조건과 겹친다(Kotlin도 같은 조건을 둔다).

G5 3단계 뒷부분(ADR 0039, 2026-12-29 사용자 결정): FCM 송신기(`internal/push/fcm.go`)와 다른 Google API 호출(`internal/auth/googleapi.go`).

- **구성**: `push.FCM`은 Firebase Admin Go SDK v4.23.0의 `messaging.Client`로 보낸다. SDK에는 키를 주지 않고 `option.WithHTTPClient`로 HTTP 클라이언트를 준다. 그 transport가 요청마다 `auth.API`를 부른다. `auth.API`는 `FIREBASE_CREDENTIALS_B64`(없으면 `_FILE`)에서 검증기와 같은 규칙으로 읽은 서비스 계정 키로 액세스 토큰을 붙이고(`auth.ServiceAccountTokens`, 0036의 토큰 코드), Java SDK의 재시도를 한다. 프로젝트 ID는 검증기와 같게 정한다(`ResolveProjectID`). 메시지는 Kotlin `fcmMessage`와 같다: data만, 주소가 FID면 `fid`·아니면 `token`, Android priority `high`·`normal`, TTL은 밀리초로 자르고 음수는 0(`"%ds"`, 소수가 있으면 `"%d.%09ds"`).
- **재시도**(SDK 자체 재시도와 워커 재시도가 겹치지 않게): 아래 표의 Java 동작을 `auth.API`가 SDK의 첫 시도 안에서 한다. 마지막 답이 Go SDK가 다시 보낼 답(503이나 전송 오류)이면 그 보내기의 context를 먼저 끊고 오류를 돌려준다. Go SDK의 재시도 대기(`waitForRetry`)는 context가 끝나 있으면 바로 돌아오므로 SDK는 한 번만 시도한다(두 번째 시도가 오면 보내지 않고 끊는 방어도 둔다). 워커의 재시도(백오프, outbox)는 Kotlin처럼 그 바깥에서 따로 돈다. 보내기마다 워커의 10초 기한이 이 모두를 덮는다(알려진 차이 22).

  | | Java SDK 9.11.0(`DEFAULT_RETRY_CONFIG`) | Go SDK v4.23.0(`WithDefaultRetryConfig`) | Go 서버 |
  |---|---|---|---|
  | 다시 보내는 답 | 503만 | 503과 모든 전송 오류 | Java와 같음 |
  | 횟수·대기 | 최대 4회 더, 0.5초·1초·2초·4초 | 최대 4회 더, 0초·1초·2초·4초 | Java와 같음 |
  | `Retry-After` | 양수이고 60초 이하면 그만큼(백오프는 그대로), 넘으면 재시도 안 함 | max(백오프, 헤더), 2분 넘으면 안 함 | Java와 같음 |
  | 전송 오류(연결·읽기·토큰 받기) | 재시도 안 함 | 재시도 | 재시도 안 함 |
  | 401, 또는 Bearer challenge의 `invalid_token` | 토큰을 새로 받아 다시 보냄(새로 받지 못하면 그 답으로 503 규칙). `WWW-Authenticate`가 `Bearer`로 시작하면(공백 없이, `startsWith`) 그 challenge가 정한다: 매개변수 없는 `Bearer`도 새로 받지 않음 | 없음 | Java와 같음(G6 첫 커밋에서 접두어를 `Bearer`로 맞춤, G5 3b 리뷰) |
  | 리디렉션 | `Location`이 있으면 따라감 | 따라감(Go 기본) | 따라가지 않음(알려진 차이 23) |

- **분류**(마지막 HTTP 답을 Java SDK `MessagingErrorHandler`처럼 읽는다. Go SDK가 만든 오류 값은 쓰지 않는다):

  | 답 | Java SDK가 만드는 것 | Kotlin `FcmPushSender` | Go `push.FCM` |
  |---|---|---|---|
  | 2xx, 첫 JSON 값이 객체(`name`은 없거나 null이거나 문자열, 뒤 내용은 읽지 않음) | 성공 | Sent | Sent |
  | 2xx, 그 밖(읽을 수 없는 본문 등) | `handleParseException`: 코드 없는 `FirebaseMessagingException` | Retry `FCM_ERROR` | Retry `FCM_ERROR` |
  | 그 밖의 답, `error.details`의 **첫** FcmError detail의 `errorCode`가 `UNREGISTERED`·`SENDER_ID_MISMATCH` | 그 코드 | Terminal(그 코드), 주소 지움 | 같음 |
  | 같은 자리가 `INVALID_ARGUMENT`·`THIRD_PARTY_AUTH_ERROR`(`APNS_AUTH_ERROR`는 `THIRD_PARTY_AUTH_ERROR`로 읽음) | 그 코드 | Terminal(그 코드) | 같음 |
  | 같은 자리가 `INTERNAL`·`QUOTA_EXCEEDED`·`UNAVAILABLE` | 그 코드 | Retry(그 코드) | 같음 |
  | FcmError가 없음, 모르는 코드, `errorCode` 없음, 읽을 수 없는 본문 | 코드 없음 | Retry `FCM_ERROR` | 같음 |
  | 전송 오류, 응답 읽기 실패, 토큰 받기 실패 | `handleIOException`: 코드 없음 | Retry `FCM_ERROR`(`catch IOException → "IO"`에는 닿지 않음) | Retry `FCM_ERROR` |
  | 10초 기한 | | Retry `TIMEOUT`(호출이 끝난 뒤, 알려진 차이 22) | Retry `TIMEOUT` |

- **시나리오**(`parity/g5p3b_test.go`): 시험 서버의 가짜 FCM(`POST /_test/fcm {answers}`로 켜고 답을 정함, `POST /_test/fcm-requests`로 받은 요청을 꺼냄)은 운영 송신기의 HTTP 층만 바꾼다. Kotlin은 `FirebaseApp`의 `HttpTransport`(자격 증명은 고정 액세스 토큰), Go는 `auth.API`의 transport. 그래서 SDK의 메시지 직렬화·재시도·오류 처리와 우리 분류가 모두 운영 그대로 돈다. 받은 요청은 메서드·URL, `fcmCompared` 헤더(`content-type`은 미디어 타입만), 정규 JSON 본문으로 비교하고(`renderFCM`), 남은 답 수도 비교한다.
  - `push-fcm`(K와 G만, 실행마다 8초 남짓의 실제 재시도 대기): 등록 토큰과 FID, 소수가 있는 TTL, 503 뒤 성공(요청 2), 503 다섯 번(요청 5, `UNAVAILABLE` 재시도), `Retry-After: 61`(요청 1), 끊긴 연결(요청 1, `FCM_ERROR`, 정해 둔 200은 다음 보내기가 씀), 500·429(재시도 안 함), detail 없음·모르는 코드·첫 FcmError가 정함·2xx의 깨진 본문·`Location` 없는 302(`FCM_ERROR` 등), Bearer challenge가 있는 401의 `THIRD_PARTY_AUTH_ERROR`·`APNS_AUTH_ERROR`, `INVALID_ARGUMENT`(행 dead), `SENDER_ID_MISMATCH`·`UNREGISTERED`(주소 지움). 재시도한 행은 첫 대기(2초 이하)가 지난 뒤 한 번 더 보내 `sent/2`로 끝낸다(다음 경우에 우연히 끼지 않게).
  - `push-group`의 원격 스누즈 pass도 이제 가짜 FCM으로 보낸다: 시나리오가 보내는 유일한 HIGH 메시지의 wire.
- **재시도 대기 검사를 좁힘**(G5 3단계 앞부분 리뷰의 남은 이슈): 전에는 행의 `next_attempt_at`이 어느 drain의 어느 시도 범위에든 들면 통과해, 시도 번호를 하나 낮게 쓴 대기를 놓칠 수 있었다. 이제 `S.Drain`이 drain 앞뒤로 행을 읽고(`checkRetries`), `next_attempt_at`이 바뀐 행은 그 drain에서 한 번 꺼낸 retry여야 하고 그 행의 이번 시도 범위(그 drain의 시계부터)에 들어야 한다. 마지막 비교에서는 그렇게 확인한 값만 `<backoff>`로 가린다(`maskBackoff`).
- **Go만 보는 시험**: `internal/auth` `TestAPIRetries`·`TestAPIFailures`(표의 Java 규칙 20가지와 실패 경로, 응답 1MiB 경계, 호출자의 헤더·클라이언트를 바꾸지 않음), `internal/push` `TestFCMWire`(URL·헤더·본문), `TestFCMClassify`(30가지: 요청 수·대기 수, 503 다섯 번이 4번 기다림, 전송 오류 요청 1, 토큰 없으면 요청 0, 500ms 안에 끝남), `TestFCMDeadline`(긴 `Retry-After`를 기한이 끊음), `TestMessagingErrorCode`(첫 값만, 같은 키는 마지막 값, 대소문자 구분, 문자열 아닌 코드), `cmd/server` `TestNewSender`(자격 증명 오류마다 기동 거부, 로그에 키 없음), `parity` `TestRenderFCM`·`TestCheckRetries`·`TestMaskBackoff`.
- **변이**(로컬): 단위 시험으로 12개 모두 잡혔다. SDK가 503을 스스로 다시 보내게 둠, 500 재시도, `APNS_AUTH_ERROR`를 다른 코드로, 마지막 FcmError가 정함, 전송 오류를 `IO`로, TTL을 밀리초로 자르지 않음, FID와 토큰 바꿈, 대기 범위를 한 시도 낮게, `Retry-After` 상한 120초, 토큰을 새로 받지 못하면 오류로 끝냄, 가릴 때 확인한 값 요구 빼기. 비교 시험(Go끼리)에서도 `APNS_AUTH_ERROR` 변이를 시나리오 단언이 잡았다.

## G6 1단계: QR 로그인 (`Pairings.kt`, `Routes.kt` pairingRoutes)

PC(`POST /pairings`)나 브라우저(`POST /pairings/web`, web-qr)가 QR을 띄우고, 로그인한 휴대폰이 읽어 승인하면 그 계정으로 로그인한다. 라우트 7개(`POST /pairings`·`/pairings/web`, `GET /pairings/{id}`, `POST /pairings/preview`·`/pairings/approve`·`/pairings/{id}/complete`·`/pairings/{id}/cancel`), `internal/service/pairings.go`, `internal/server/pairings.go`, `internal/store/queries/pairings.sql`.

- **따른 것**:
  - 한도와 수명(`PairingPolicy`): 수명 2분, 네트워크마다 10분에 10개 만들기·동시에 열린 것 3개·PC 요청 300회, 승인하는 계정 10분에 10회, 한 페어링 읽기 120회(수명+1분), 긴 대기는 최대 25초·페어링마다 2개·서버 전체 `MAX_PAIRING_WAITS`·5초마다 다시 읽기.
  - 검사 순서: 상태 읽기는 라우트가 경로 ID → `wait`(Kotlin `toIntOrNull`, 0..25) → `seen`(enum 이름 그대로)을 보고, 비밀(`Pairing ` 머리글)은 서비스가 네트워크의 PC 요청 한도를 센 뒤 행을 읽고 판정한다(없으면 404, 비밀이 없거나 다르면 401). 그다음이 그 페어링의 읽기 한도다. 만들기는 한도 → 플랫폼 → 기기 필드 → 열기, 승인은 상태 → 같은 계정 → 코드 → 설치·한도 순이다(G6 1단계 리뷰에서 문장을 바로잡음).
  - 코드가 틀리면 페어링을 닫고(REJECTED `CODE_MISMATCH`) 그 422를 커밋한 영수증으로 답한다. 승인한 휴대폰 세션이 끝나면 완료는 410, 승인 뒤 한도가 찬 PC는 알람 없이 로그인한다(`overLimitSignsInOff`). 브라우저는 알람을 받지 않는다. 감사 기록과 결과 값, 커밋 뒤 긴 대기 깨우기(미리보기, 승인, 취소)도 같다.
- **코드 난수**: 두 자리 코드와 보기 3개는 Kotlin(`twoDigits`, `codeChoices`의 `shuffled(random)`, 곧 `Collections.shuffle`)과 같은 수식으로 뽑는다(`javaNextInt`, `codeChoices`). 운영은 crypto/rand의 31비트 값이다. JDK 17로 잰 표를 단위 시험으로 둔다(`TestCodeChoices`).
- **비교 시험의 대본**: 코드는 두 자리라 페어링끼리 겹치므로 정규화로 이름을 붙일 수 없다. 그래서 두 시험 서버가 `POST /_test/pairing-draws`로 받은 값을 차례로 뽑는다. Go는 `App.PairingRandom`(운영은 nil)을 쓴다. Kotlin은 시험 소스 `ParityServer.kt`가 맨 앞에 넣은 보안 provider(`ParityRandomProvider`)가 `PairingsKt`가 만든 `SecureRandom`만 대본으로 바꾸고(만드는 자리를 스택으로 판별), 나머지는 DRBG에 맡긴다. 대본이 떨어지면 무작위다. 시나리오는 페어링마다 대본을 먼저 보낸다(`pairingDraws`). 페어링 행은 요청한 주소와 네트워크의 참조를 남기므로, 시나리오는 Caddy처럼 `X-Forwarded-For`를 보낸다(`S.ForwardedFor`, 알려진 차이 2).
- **정규화**: `"qrToken":"…"`은 `qr#n`, `"pollSecret":"…"`와 `Pairing …` 머리글은 `poll#n`이고, 같은 값은 같은 이름이다. 그래서 `qr_token_hash`는 `<hmac:pairing-token(qr#1)>`, `poll_secret_hash`는 `<sha256(poll#1)>`이 된다. 네트워크 참조는 `net:127.0.0.1`과, 보낸 `X-Forwarded-For`마다 `ip:X`·`net:<Kotlin networkOf>`(IPv6는 /64)로 다시 계산한다. 거부 기록의 경로 참조는 질의를 뺀 경로로도 다시 계산한다(`GET /pairings/{id}?wait=0`의 429). 시험은 `TestRenderNamesPairingSecrets`, `TestNetworkOf`.
- **시나리오**(`parity/g6_test.go`):
  - `pairing-desktop`(교차): 만들기 거부(휴대폰 플랫폼, 설치 ID, 계획 알고리즘, 모르는 멤버, 기능 33개), 기본 플랫폼과 버전 자르기, 상태 읽기 거부(비밀 없음·다름·짧음·Bearer, 모르는 페어링, 잘못된 ID, `wait` 26·-1·글자, 소문자 `seen`), 미리보기(잘못된·모르는 토큰, 브라우저 403, 다른 네트워크와 같은 네트워크, 다른 계정 409), 승인(완료가 먼저면 409, 다른 계정 409, 키 없음, 빠진 멤버, 다시 승인, 재생), 다른 서버에서 완료(DESKTOP 세션, 그 뒤 모든 경로 410), 남긴 행.
  - `pairing-rejections`(교차): 스캔 전 승인 409, 틀린 코드 422(커밋, 재생), 그 뒤 410이고 취소는 204, PC 취소, 휴대폰 거절(다른 계정 404, 브라우저 403, 모르는 페어링, 키 없음, 재생), 닫힌 이유.
  - `pairing-web`(교차): Origin 403 두 가지, 빈 본문·빈 이름, 알람을 켜고 승인해도 브라우저는 받지 않음, 완료의 Origin(비밀이 먼저), 승인 전 409, 쿠키 세션과 기기 목록.
  - `pairing-approval-checks`(교차): 휴대폰 설치를 쓴 PC는 409 `PLATFORM_MISMATCH`, 한도가 찬 계정은 422 뒤 알람 없이 승인·로그인, 승인 뒤 한도가 차면 알람 없이 로그인, 승인한 휴대폰이 로그아웃하면 410.
  - `pairing-polls`: 다른 상태면 바로, 바뀌지 않으면 대기 뒤, 미리보기·승인이 깨우면 2초 안에 답(다시 읽기 5초보다 짧게), 2분 뒤 410(취소는 204), 121번째 읽기 429(만들기와 비밀이 틀린 읽기는 세지 않음).
  - `pairing-limits`: 네트워크마다 동시 3개(다른 네트워크는 따로, 취소하면 다시 열림), 10분에 10개(브라우저도), 10분 뒤 다시, 승인 계정 10회(미리보기·승인·거절 모두).
  - 긴 대기와 한도 시나리오는 교차하지 않는다. 대기와 한도는 서버 메모리라 `Switch()`는 새로 시작할 뿐이다.
  - `web-contract`에 `WebContractTest`의 QR 단계를 넣었다(아래 '웹 계약 골든').
- **Go만 보는 시험**: `TestCodeChoices`(JDK 표)·`TestCodeChoicesShape`, `TestPairingState`, `TestIsPairingToken`, `TestPairingWaits`(시간 초과, 깨우기, 페어링마다 2개, 서버 한도, 취소, 대기 0), `TestPairingWaitsStop`(종료, 알려진 차이 24).
- **변이**(로컬, Go끼리와 단위 시험): 11개 가운데 10개가 잡혔다. 미리보기 뒤 깨우기 빼기, 승인 뒤 깨우기 빼기, 아무 코드나 받기, 동시 4개, 읽기 121회, 승인 휴대폰 세션 검사 빼기, 한도가 찬 완료를 거부, 브라우저 알람 켜기, 정규화의 `pollSecret` 이름 빼기, 종료 때 대기 풀기 빼기. 잡히지 않은 하나(`seen`과 같을 때만 기다리기 빼기)는 결과가 같다. 대기가 먼저 한 번 읽고, 상태가 바뀌어 있으면 바로 끝나기 때문이다.

## G6 2단계: 권리 (`Rights.kt`, `Routes.kt` 252-286)

PRD 5.3 열람·이전·탈퇴. 라우트 6개(`GET /account/data`, `POST /account/export`, `GET /account/export/{jobId}`·`/status`, `POST /account/deletion`, `GET /account/deletion/{jobId}`), `internal/service/rights.go`, `internal/server/rights.go`, `internal/store/queries/rights.sql`. 정기 작업의 권리 부분(`completeExports`, `processDeletions`)은 `App.CompleteExports`·`App.ProcessDeletions`이고, 운영 고리는 G6 3단계 앞부분에서 붙였다(아래 'G6 3단계 앞부분', `TestServeHousekeeping`).

- **따른 것**:
  - 검사 순서: 데이터 열람·내보내기·파일 받기·계정 삭제는 세션 → 최근 로그인(10분, 401 `REAUTH_REQUIRED`) → 본문·경로 ID 순이다. 내보내기 상태(`/status`)는 최근 로그인을 보지 않는다. 계정 삭제는 엄격 JSON → `confirm`(400 `CONFIRMATION_REQUIRED`) → 영수증 → 승계 선택 순이다. 삭제 상태는 클라이언트 주소마다 1분에 30회를 먼저 세고(429), 그다음 경로 ID와 일회용 상태 토큰(`X-Deletion-Token`, 세션 없이)을 본다.
  - 내보내기: 사용자마다 대기 중인 작업은 하나, 정기 작업이 파일을 만들고(`buildExport`: 본인 기록만, 다른 사람 이름(그룹 명령을 보낸 사람, 전 Owner)은 뺌, 기록 1만 개), 15분 동안 최근 로그인으로 받는다(`Content-Disposition`, `X-Export-Expires-At`). 창이 끝나면 `EXPIRED`이고 다음 정기 작업이 파일을 지운다. 다른 사람의 작업은 404다.
  - 계정 삭제: 그룹마다 승계 선택을 검사하고(중복, 자기 자신, 멤버가 아닌 사람), Owner인 그룹은 선택한 사람이나 자동 규칙으로 넘기고 혼자면 보관한다(`departAccount`, `endMembership`의 `journaled = true`, 끝난 이유 `ACCOUNT_DELETED`). 세션을 모두 끝내고 다른 기기에 `SESSION_REVOKED`를 보내며, 대기 중인 내보내기는 `FAILED`가 된다.
  - 삭제 처리: 오래된 순서로 5개, 그 계정의 `SESSION_REVOKED` 푸시가 큐에서 빠졌거나 10분이 지나면 데이터를 지우고(따로 커밋), 그다음 Firebase 계정을 지운다. 실패하면 `attempts + 1`과 `AUTH_PROVIDER`이고 다음 정기 작업이 다시 지운다(데이터 지우기는 지울 것이 없어 그대로 지나간다). 감사 기록의 빈 참조는 NULL(`records.go`, Kotlin과 같게 고침).
- **Firebase 계정 삭제**(`internal/auth/admin.go`, ADR 0039 덧붙임, 2026-12-29 오케스트레이터 전달의 기본값): Firebase Admin Go SDK v4.23.0의 `auth.Client.DeleteUser`. FCM과 같은 구성이다.
  - **자격 증명**: SDK에는 키를 주지 않고 `option.WithHTTPClient`로 `auth.SDKTransport`를 준다. 그 transport가 요청마다 검증기의 `auth.API`(같은 서비스 계정 키·프로젝트·액세스 토큰, 요청마다 20초, 리디렉션 따라가지 않음)를 부른다. Kotlin도 검증기와 같은 `FirebaseApp`의 `FirebaseAuth`를 쓴다(`Application.kt:85`, firebase 모드에서만). `option.WithTokenSource`로 쓰지 않는 토큰 소스를 함께 준다. 이것이 없으면 SDK의 auth 클라이언트가 만들 때 Application Default Credentials를 찾으며 GCE 메타데이터 서버를 부른다(`transport.Creds`, `GODEBUG=netdns=go+2`로 확인, `TestFirebaseAdminLooksForNoCredentials`). `FIREBASE_AUTH_EMULATOR_HOST`가 있으면 SDK가 우리 transport를 거치지 않으므로 기동을 거부한다.
  - **재시도**: FCM과 같다(위 'G5 3단계 뒷부분'의 표). Java 규칙(503만 최대 4회 더, 0.5·1·2·4초, `Retry-After` 60초 이하, 401이면 토큰을 새로 받음)을 `auth.API`가 SDK의 첫 시도 안에서 하고, 마지막 답이 Go SDK가 다시 보낼 답이면 context를 끊어 SDK는 한 번만 시도한다. 이 처리는 FCM 송신기에서 `auth.SDKCall`·`auth.SDKTransport`로 옮겨 둘이 함께 쓴다.
  - **분류**(마지막 HTTP 답을 Java SDK `FirebaseUserManager.deleteUser` → `ErrorHandlingHttpClient` → `AuthErrorHandler`처럼 읽는다. 9.11.0 바이트코드로 확인. Go SDK가 만든 오류 값은 쓰지 않는다):

    | 답 | Java SDK | Kotlin `FirebaseAuthAdmin` + `processDeletions` | Go |
    |---|---|---|---|
    | 2xx, 첫 JSON 값이 객체나 null(`parseAndClose(GenericJson)`, 결과는 쓰지 않음, 뒤 내용은 읽지 않음) | 성공 | 완료 | 같음 |
    | 2xx, 빈 본문이나 다른 JSON 값(배열·문자열 등) | `IllegalArgumentException` | `runCatching`이 잡아 실패, 경고 로그 | 같음(`errUnchecked`) |
    | 2xx, 읽을 수 없는 본문(구문 오류) | `handleParseException` → 아래 오류 코드 | 아래 줄 | 같음 |
    | 그 밖의 답, 오류 코드가 `USER_NOT_FOUND` | 그 코드 | 완료(이미 없는 계정) | 같음 |
    | 다른 코드, 코드 없음 | 그 코드나 코드 없음 | 실패 | 같음 |
    | `error`가 객체·null이 아닌 값, `message`가 문자열이 아닌 값, 공백만 있는 본문 | 검사 예외가 아닌 예외 | 실패, 경고 로그 | 같음 |
    | 전송·읽기·토큰 받기 실패 | `handleIOException`: 코드 없음 | 실패 | 같음 |

    오류 코드는 `AuthErrorHandler.getCode`처럼 `error.message`의 첫 `:` 앞을 `String.trim`한 값이다(`:`가 없으면 전체). 본문은 Jackson이 멤버마다 채우고 구문 오류에서 멈추므로, 그 앞에서 읽은 `error`는 남는다(`safeParse`). 빈 본문은 코드 없음이다.
- **시나리오**(`parity/g6p2_test.go`, `g6p2b_test.go`):
  - `rights-export`(교차): 최근 로그인 먼저, 대기 중인 작업은 하나, 남의 작업 404, 정기 작업이 만든 파일(보낸 사람과 다른 사람 이름을 뺌), 헤더와 함께 15분 안에 받기, 창이 끝나는 시각에는 아직 `READY`이고 1초 뒤 `EXPIRED`(행의 파일도 그때 지워짐을 단언), 그 뒤 새 내보내기.
  - `rights-deletion`(교차): Owner인 alice(그룹 둘, 휴대폰 둘, 개인 알람, 공유 알람, 대기 중인 내보내기)의 삭제. 최근 로그인·확인·승계 선택 거부, Family는 선택한 사람에게, Solo(자기 자신 선택은 거부)는 보관, 세션 종료와 다른 휴대폰의 푸시, 상태 토큰으로만 읽힘. 정기 작업은 그 푸시를 기다리고, 내보내기를 실패시키고, 10분 뒤 데이터를 지운다. Family는 알람을 지킨다.
  - `deletion-status-limit`: 주소마다 1분에 30회(작업을 보기 전), 다음 1분에 다시.
  - `auth-deletion`(K와 G만): 두 서버의 정기 작업이 운영 삭제기(Kotlin은 Java SDK 9.11.0의 `FirebaseAuthAdmin`, Go는 `auth.FirebaseAdmin`)로 가짜 Identity Toolkit(`/_test/auth-admin`)에 지운다. Kotlin 쪽은 그 `FirebaseApp`의 `HttpTransport`만 바꾸고(자격 증명은 고정 액세스 토큰), Go 쪽은 `auth.API`의 transport만 바꾼다. 받은 요청은 메서드·URL, `identityCompared` 헤더(`authorization`, `content-type`의 미디어 타입, `x-goog-user-project`), 정규 JSON 본문으로 비교하고(`renderIdentity`), 답마다 요청 수와 작업 결과(`COMPLETED 0 -` 또는 `PENDING 1 AUTH_PROVIDER`, 다음 정기 작업 뒤 `COMPLETED 1 AUTH_PROVIDER`)를 단언한다. 경우 21개(G6 2단계 리뷰에서 수를 바로잡음): 지움, 2xx의 null(완료)·빈 본문·배열·JSON 아님(실패)·`USER_NOT_FOUND`를 읽은 뒤 구문 오류(완료), 400 `USER_NOT_FOUND`와 404 `USER_NOT_FOUND : 설명`(완료), `:` 없이 앞에 공백이 있는 ` USER_NOT_FOUND`(trim하지 않아 실패), 다른 코드, `USER_NOT_FOUND` 뒤 구문 오류(완료), 끊긴 본문(실패), 문자열인 `error`와 수인 `message`(실패, 경고 로그), `Location` 없는 302(본문의 `USER_NOT_FOUND`로 완료), 503 뒤 200(요청 2), 503 다섯 번(요청 5), 마지막이 `USER_NOT_FOUND`인 503 다섯 번(요청 5, 완료), `Retry-After: 61`(요청 1), `USER_NOT_FOUND`가 든 Bearer challenge 401(요청 1, 완료), 끊긴 연결. 실행마다 8초 남짓의 실제 재시도 대기가 있다.
  - `web-contract`에 `WebContractTest`의 권리 단계를 넣었다(위 '웹 계약 골든').
- **Go만 보는 시험**: `internal/server` `TestProcessDeletions`, `internal/auth` `TestFirebaseAdminWire`(URL·헤더·본문), `TestFirebaseAdminDeleteUser`(22가지: 상태·본문, 503 재시도 대기 0.5·1·2·4초, 401에서 토큰을 새로 받음, 매개변수 없는 Bearer challenge는 새로 받지 않음, 끊긴 연결), `TestFirebaseAdminNothingSent`(토큰 없음, 빈 subject와 129자는 보내지 않음, 128자는 보냄), `TestFirebaseAdminCancelled`, `TestNewFirebaseAdmin`(프로젝트·API·에뮬레이터 변수), `TestReadsAsGenericJSON`, `TestAuthErrorCode`(33가지), `TestDeletedWithoutAnswer`, `TestFirebaseAdminLooksForNoCredentials`(unix: `GOOGLE_APPLICATION_CREDENTIALS`를 FIFO로 두면 자격 증명을 찾을 때 막힌다. 토큰 소스를 빼면 실패함을 확인), `parity` `TestRenderNamesDeletionTokens`.
- **정규화**: 계정 삭제의 `"statusToken":"…"`과 `X-Deletion-Token` 머리글은 같은 이름(`deletion#n`)이고, 행의 해시도 그 이름으로 다시 계산한다.
- **변이**(로컬, Go끼리와 단위 시험): 16개 모두 잡혔다. 삭제 유예 경계 `<=`, Firebase 오류를 완료로, 내보내기 만료 경계, 승계 기록의 이름 남기기, 행위자 이름 남기기, 같은 승계 선택 두 번 받기, 삭제 상태 한도 빼기, `departAccount`가 선택을 무시, 내보내기 만료 빼기(처음에는 잡히지 않아 `rights-export`에 행 단언을 더함), 만료 SQL의 `<=`, `USER_NOT_FOUND` 무시, 코드 trim 빼기, 끊긴 본문의 앞부분 버리기, 2xx null을 못 읽음, 다른 형의 `error`를 받음, 공백 본문을 코드 없음으로.

## G6 3단계 앞부분: 정기 작업 (`Housekeeping.kt`)

PRD 5.3·7.2의 보존 기간과 권리 작업을 도는 배경 작업. `internal/service/housekeeping.go`(`Housekeeping.RunOnce`·`Run`), `internal/store/queries/housekeeping.sql`. 운영 `serve`가 `WORKER_ENABLED`일 때 LISTEN·전달 워커와 함께 띄운다(`cmd/server/main.go`). 기간은 개인정보 처리방침 4의 것이라 여기를 바꾸면 처리방침이 바뀐다.

- **동작(Kotlin `Housekeeping.runOnce`와 같은 순서, 단계마다 트랜잭션)**: 내보내기 완료·만료 → 계정 삭제 처리 → 철회 원장 내보내기(폴더가 있을 때, 500행) → 옛 영수증 봉인(프로세스마다 한 번, 한 번에 500개, 덜 차면 그만) → 보존 문장들(한 트랜잭션, Kotlin 맵 순서): 만료된 효과 `EXPIRED`(`expires_at <= now`), 영수증 30일, 동기화 이벤트 30일(지운 마지막 seq로 `event_floor` 올림), 보낸·죽은 전달 7일, 회차 만료 뒤 30일, 감사 90일, refresh 답 2분, 내보낸 원장 90일, 이벤트 ACK 30일, 가져오기 30일, 끝난 내보내기 30일, 끝난 삭제 90일, 90일 미접속 기기의 알람과 주소, 살아 있는 세션 없는 브라우저의 울림 등록, 철회 하루 지난 기기의 주소, 끝난 지 30일 지난 브라우저(세션 먼저, 1000개) → 원장 파일 정리 → 페어링 만료(`EXPIRED`, 닫은 이유는 그때의 상태, 승인자로 `PAIRING_EXPIRE` 감사)와 24시간 지난 행 → 한도 기록 정리. 지우는 문장은 Kotlin처럼 한 번에 5000개(회차 2000개)다.
- **주기**: 실행이 끝난 뒤 60초를 쉬고 다음 실행을 한다. 첫 실행도 60초 뒤다(Kotlin `while (isActive) { delay(interval); runOnce() }`, `Housekeeping.kt:41-48`). 3단계 앞부분에는 `time.Ticker`(시작 사이 60초)였고, 리뷰 남은 이슈로 G6 3단계 뒷부분에서 Kotlin처럼 바꿨다(`restEvery`, `TestRestEvery`: 느린 실행 뒤에도 다음 시작이 끝에서 60초 뒤인지 본다. Ticker로 되돌리면 실패). 한 단계가 실패하면 그 실행은 거기서 끝나고 `housekeeping failed`를 경고로 남긴 뒤 다음 주기에 다시 돈다.
- **인스턴스가 여럿이면**(G6 3단계 앞부분 리뷰, Kotlin과 같음): 계정 삭제 처리(`ProcessDeletions`)는 작업 행을 잠그지 않고 고르므로, 두 프로세스가 같은 작업을 함께 처리해 감사 기록이 두 번 남을 수 있다. 지금은 서버가 하나라 생기지 않는다.
- **철회 원장 내보내기**(`Rights.kt exportJournal`): 내보내지 않은 행을 seq 순서로, 행의 시각의 UTC 날짜마다 `revocations-YYYY-MM-DD.jsonl`에 덧붙이고 파일마다 fsync한 뒤 같은 트랜잭션에서 내보냄으로 표시한다. 줄은 `JournalEntry`를 `ProtocolJson.strict`로 쓴 것과 같다: 선언 순서, null 멤버 생략, seq·epoch는 수, `at`은 `Instant.toString`(정각이면 소수 없음, 아니면 3·6·9자리). 폴더는 처음 내보낼 때 만든다.
- **원장 파일 정리**(`pruneJournal`): 그 날의 끝(다음 날 0시 UTC)이 90일 전 이전이면 그 날 파일을 지운다. 이름이 맞아도 링크·폴더는 남기고(`NOFOLLOW_LINKS`), 다른 이름과 없는 날짜(`2026-02-30`)도 남긴다.
- **운영 연결 시험** `cmd/server` `TestServeHousekeeping`(G6 2단계 리뷰, 계획서 4.2 6): 운영 빌드의 `serve`를 실제 DB로 띄우고 주기를 50ms로 줄여, `WORKER_ENABLED`면 정기 작업이 내보내기를 만들고 계정 삭제를 끝내며 원장 파일을 쓰고 90일 지난 감사 행을 지우는지, 끄면 아무것도 돌지 않는지 본다. `main.go`의 `go housekeeping.Run(…)` 줄을 빼면 실패한다.
- **비교 시나리오**(모두 교차, `parity/g6p3_test.go`): 보존 규칙마다 행을 남기는 마지막 순간과 그 1ms 뒤에 정기 작업을 돌린다(`edge`). 끝나야 할 행은 앞에서 모두 남고 뒤에서 모두 사라져야 하고, 남아야 할 행은 그대로여야 한다. 셈마다 교환으로 기록해 두 서버의 중간 상태도 비교한다. 정기 작업마다 원장 폴더의 내용(파일과 그 내용, 링크, 폴더)도 기록한다.
  - `housekeeping-records`: 첫 쓰기(영수증, 이벤트, 가져오기) 30일, `event_floor`, ACK·만료된 내보내기·나중 영수증 30일, 감사와 휴대폰 알람 90일.
  - `housekeeping-sessions`: refresh 답 2분, 지운 태블릿의 주소 하루, 만료된 브라우저의 울림 등록(세션 끝 순간), 지운 브라우저와 만료된 브라우저 30일, 데스크톱과 휴대폰 알람 90일(마지막으로 본 때부터).
  - `housekeeping-outbox`: 보낸·죽은 전달 7일, 같은 순간에 들어간 재시도 대기는 남음.
  - `housekeeping-occurrences`: 아무도 적용하지 않은 그룹 스누즈 효과의 만료(만료 순간), 회차와 그 멤버 상태·효과는 회차 만료 30일 뒤.
  - `housekeeping-journal`: 날짜 경계를 넘는 원장 행(정각과 밀리초), 다른 서버가 같은 날 파일에 덧붙임, 계정 삭제(10분 유예 뒤 정리)의 행, 행 90일, 날 파일은 그 날 끝 90일 뒤. 같은 폴더의 메모, 백업, 없는 날짜, 같은 이름의 폴더와 링크는 남는다.
  - `housekeeping-legacy-receipts`: 평문으로 되돌린 초대 영수증(토큰 포함)을 프로세스의 첫 정기 작업이 봉인하고 그대로 재생한다. 같은 프로세스는 다시 찾지 않고, 다음 프로세스가 봉인한다.
  - `housekeeping-pairings`: 대기·스캔·승인 페어링이 만료 순간에 `EXPIRED`(이유는 그때의 상태, 승인자 감사), 그 뒤 상태 읽기와 완료는 410, 행은 24시간 뒤.
- **Go만 보는 시험**: `internal/service` `TestJavaInstant`, `TestJournalLine`, `TestPruneJournal`, `TestHousekeepingCountsChanged`.
- **변이**(로컬, Go끼리와 위 시험): 12개 모두 잡혔다. 영수증 경계 `<=`, `event_floor` 안 올림, 효과 만료 경계 `<`, 전달 상태 조건 빼기(처음에는 살아남아 같은 순간의 재시도 대기를 시나리오에 더함), 울림 등록 경계 `>=`, 페어링 만료 경계, 페어링 삭제 경계, 봉인 한 번 표시 빼기, 정각의 소수, 링크·폴더 지우기, 파일 정리 경계, 운영 연결 빼기.

## G6 3단계 뒷부분: 운영 명령 (`Application.kt` runCommand, `Rights.kt` reapply·readJournal, `Sync.kt` startSyncGeneration)

롤백·복구 런북(deploy/README, docs/deploy-plan.md 4.2)이 서비스를 멈춘 채 같은 이미지로 돌리는 하위 명령 셋. `cmd/server/commands.go`, `internal/service/ops.go`, `internal/store/queries/ops.sql`. 셋 다 서비스를 짓지 않는다: Firebase·푸시·LISTEN·워커 없이 실제 시계로, 설정은 서비스와 같이 읽는다(Kotlin도 Firebase 없이 돈다, `deploy-plan.md` 8절 `9e814b0`). 끝 상태는 0 완료, 1 실패, 2 명령줄 거부다.

- **`server unseal-receipts`**(롤백 런북: 봉인 전 이미지로 돌아갈 때): `sealed:`로 시작하는 영수증을 잠그고 읽어, 설정된 영수증 키로 열리는 것은 평문으로 되돌리고 열리지 않는 것(다른 키·버전)은 그대로 둔다. 로그 `unsealed receipts opened=… unreadable=…`(Kotlin `unsealReceipts`).
- **`server reapply-revocations <journal-dir>`**(복구 런북 5): 원장 폴더의 `revocations-*.jsonl`을 이름의 UTF-16 순서로 읽어 같은 seq는 먼저 읽은 것만 두고, seq 순서로 한 트랜잭션에서 다시 적용한 뒤 만료된 전달·효과를 정리한다(`EXPIRED_AFTER_RESTORE`, `EXPIRED`). 종류마다 Kotlin `reapply`와 같다: 계정 삭제(세션 `ACCOUNT_DELETED`, 기기 철회, 그룹마다 `departAccount(journaled = false)`, 삭제 대기와 `REAPPLIED` 작업), 계정 전체 로그아웃, 세션·기기 철회(기기 epoch가 원장 epoch 이상이면 그대로), 동의 철회(없는 참여는 끈 채 그 epoch로 다시 만듦), 공유 끔, 멤버십 끝(그룹 삭제면 다시 지움, Owner면 원장의 선택 또는 자동 규칙으로 먼저 넘김(`handOverOnRestore`), 없는 기간은 끝난 행으로 다시 만듦). 읽을 수 없는 ID·모르는 사용자·모르는 종류는 건너뛴다. 로그 `reapplied revocations entries=… applied=…`. 두 번 돌려도 바뀌는 것이 없다.
- **`server start-sync-generation <journal-dir> --after-restore`**(복구 런북 6): DB의 세대와 폴더의 `sync-generation`에 적힌 세대 중 큰 것 + 1로 모든 사용자의 동기화 로그를 올리고(복원 전 cursor는 410 `SERVER_RESTORED`), 그 세대를 커밋 전에 파일로 쓴다(임시 파일, fsync, 이름 바꾸기). 마지막 세대(8388606)를 넘으면 아무것도 바꾸지 않고 거부한다. 명령줄 검사·메시지와 효과 문구(`START_SYNC_GENERATION_EFFECT`)는 Kotlin과 글자까지 같다.
- **스키마**: 셋 다 서비스처럼 Flyway 기록이 V13인지 확인하고, 마이그레이션은 하지 않는다. Kotlin의 `reapply-revocations`는 복원된 DB를 그 이미지의 스키마로 올리는 migrate를 먼저 한다(`Db.open(config)`, 사용자 결정 2026-12-29: Go는 스키마 확인으로 대신). 그래서 Go 이미지의 복구 런북은 `migrate` 서비스를 먼저 돌려야 한다(계획서 4.2 7).
- **원장 읽기와 잘린 줄**(G6 3단계 앞부분 리뷰, 3단계 뒷부분 리뷰에서 고침): 내보내기는 원자적이지 않아서(Kotlin도 같음) 쓰다가 죽으면 마지막 줄이 잘리고, 다음 내보내기가 그 뒤에 이어 쓴다. 내보내기는 fsync가 끝난 뒤 같은 트랜잭션에서 행을 내보냄으로 표시하므로, 잘린 항목의 행은 표시되지 않은 채 남아 나중 내보내기가 온전한 줄로 다시 쓴다. 다만 바로 다음 내보내기에 든다는 보장은 없다. 내보내기는 내보내지 않은 행을 seq가 작은 것부터 500개 꺼내는데, seq(BIGSERIAL)는 커밋 순서와 다를 수 있어 늦게 커밋된 더 작은 seq가 끼면 잘린 항목이 501번째로 밀린다. 그다음 내보내기 전에 DB를 잃으면 그 항목은 어느 파일에도 온전히 없다. 그래서 Go는 다음처럼 읽는다(알려진 차이 27).
  - 잘린 조각 뒤에 온전한 항목이 붙은 줄(`{"seq":`마다 나눠 앞의 조각은 읽히지 않고 뒤 항목은 읽힘): 조각이 `{"seq":<숫자>,`까지 온전하고 그 seq의 온전한 항목이 원장(어느 파일이든)에 있을 때만 조각을 버리고, 파일·줄·seq·바이트 수로 경고한다. 그때만 잃는 것이 없다.
  - 조각의 seq를 읽을 수 없거나(쉼표 전에 잘림), 그 seq의 온전한 항목이 원장 어디에도 없으면 아무것도 바꾸기 전에 그 파일·줄로 명령 전체를 거부한다(Kotlin과 같은 쪽, `TestReadJournalRepairs`의 "a smaller seq committed late" 경우가 위 순서를 고정한다).
  - 그 밖의 읽을 수 없는 줄(파일 끝의 잘린 줄, 손으로 고친 줄): 아무것도 바꾸기 전에 파일·줄 번호로 명령 전체를 거부한다. 그 철회는 다른 곳에 없을 수 있으므로, 운영자가 확인하고 고치거나 지운 뒤 다시 돌린다.
  - Kotlin은 읽을 수 없는 줄이 하나라도 있으면 kotlinx 디코딩 예외로 명령 전체가 실패한다(`readJournal`, `Rights.kt:426-429`, 메시지에 파일과 줄 번호는 없다).
- **비교 시나리오**(모두 교차, `parity/g6p3b_test.go`, 시험 서버 `/_test/command`):
  - `ops-unseal-receipts`: 초대 영수증(봉인됨)과 다른 키·버전으로 봉인된 영수증 둘. 전환한 서버가 하나를 열고 둘을 남기며, 연 영수증이 같은 토큰으로 재생되고, 다시 돌리면 0.
  - `ops-sync-generation`: 명령줄 거부(디렉터리 없음·둘, 틀린 옵션, `--after-restore` 없음, `reapply-revocations` 디렉터리 없음), 세대 1·2(옵션 앞과 두 번), 기록된 세대(` +7 `)가 DB보다 클 때 8, 마지막 세대를 넘는 기록은 거부하고 아무것도 바꾸지 않음, 읽을 수 없는 기록(`nine`)은 0으로 침. 로그의 cursor와 파일 내용도 본다.
  - `ops-reapply`: 라우트로 만든 상태 위에 손으로 쓴 원장 24항목(종류마다 적용되는 것과 안 되는 것: 이미 지난 epoch, 없는 행, 읽을 수 없는 ID, 모르는 사용자·종류), 뒤 파일의 같은 seq(앞의 것을 씀), 모르는 멤버, CRLF와 빈 줄, 하루 뒤라 만료된 전달·효과. 12개 적용, 다시 돌리면 0. 사람·기기·멤버십·참여·그룹·삭제 작업을 단계마다 직접 단언한다.
  - `ops-reapply-restore`: 정기 작업이 내보낸 원장(태블릿 로그아웃, 멤버 나감)과 그 전으로 되돌린 DB(원장 행도 함께 사라짐), 다른 서버가 다시 적용(가장 가까운 이유 `SIGNED_OUT`, 나간 멤버십), 다시 돌리면 0.
  - 읽을 수 없는 줄은 두 서버가 다르게 다루므로(위) 비교 시나리오에 넣지 않고 Go 시험만 본다.
- **Go만 보는 시험**: `internal/service` `TestReadJournal`·`TestReadJournalRepairs`(붙은 줄의 수리와 거부할 줄)·`TestReadJournalDirectory`·`TestJavaLines`·`TestDecodeOwnerChoice`·`TestSyncGenerationFile`, `cmd/server` `TestParseMaintenance`·`TestMaintenanceCommands`(운영 경로 `runMaintenance`를 실제 DB로: 끝 상태, 로그, 스키마가 V13이 아니면 1. G7에서 Owner 선택을 읽지 못해 자동 규칙으로 넘기는 경우를 로그 경고(seq·종류만, 값 없음)부터 그룹 결과(넘길 사람이 없어 보관, 읽힌 선택은 `TRANSFER`)까지 따라가는 경우를 더했다).
- **변이**(로컬, Go끼리와 위 시험): 11개 가운데 10개가 잡혔다. 전달·효과 정리 빼기, seq 중복 두기, 수리 규칙 빼기(Go 시험만), Owner 넘기기 빼기, 기기 epoch `>=`를 `>`로, 삭제 작업 만들지 않기, 마지막 세대 하나 어긋남, 세대 기록의 공백 자르기 빼기, `--after-restore` 확인 빼기, 로그 올리기 빼기. 멤버십 끝의 `GREATEST`를 값 그대로로 바꾼 변이는 같은 결과다: 그 앞에서 멤버십 epoch가 원장 epoch보다 작을 때만 오고, `endMembership`은 epoch를 하나만 올리므로 원장 epoch를 넘지 않는다(Kotlin도 같은 `GREATEST`).

## G7 롤백 게이트 (계획서 4.3)

계획서 4.3은 Go가 쓴 행을 Kotlin이 읽고 쓸 수 있어야 롤백이 성립한다고 하고, 대상 여섯 가지를 든다. G3~G6의 교차 시나리오(KG·GK)가 대상마다 이미 그 방향을 본다. 엄격 교차 시나리오 `rollback-gate`(`parity/g7_test.go`)는 여섯 가지를 모두 한 DB에서 먼저 쓰고, `Switch()` 뒤 다른 서버가 그것을 읽고 그 위에 쓴다. GK가 롤백 방향(Go가 쓰고 Kotlin이 이어받음)이고, KG와 K·G도 같이 돌아 네 기록이 글자까지 같아야 한다. 단계마다 기대 상태와 값을 적어 두어 Go끼리 돌릴 때도 틀리면 실패한다.

| 4.3 대상 | `rollback-gate`에서 먼저 쓰는 것 → 전환 뒤 다른 서버가 하는 것 | 같은 방향을 보는 다른 교차 시나리오 |
|---|---|---|
| `sync_events` JSON | 그룹 알람의 로그 → bob의 로그를 처음부터 읽음(`ALARM_UPSERT`) | `sync-pages`·`sync-membership`·`sync-snapshot`·`sync-acks`·`sync-executions`·`events-stream` |
| `delivery_outbox` JSON | bob에게 갈 푸시 1건(대기) → 워커가 앞 서버의 행과 자기 행(carol)을 함께 보냄 | `push-delivery`·`push-retries`·`push-group`·`push-membership`·`push-leases`·`apply-states` |
| 봉인 영수증(AES-GCM + AAD) | 초대 영수증(`sealed:v1:`) → 같은 Idempotency-Key로 재생해 같은 토큰 | `sealed-receipts`·`ops-unseal-receipts`·`actions` |
| 세션 갱신 재생 암호문 | 데스크톱 refresh의 `rotated_grant` → 잃은 답을 같은 키로 재생해 같은 세션 토큰 | `refresh`·`refresh-limit` |
| 푸시 토큰 암호문·색인 | 폰 세 대의 토큰 → 워커가 열어 보냄(bob·carol), 같은 토큰으로 다시 로그인한 alice 폰이 같은 기기(색인) | `devices`·`device-edits`·`push-delivery` |
| 초대·QR·설치 키 HMAC | 초대, QR 로그인 요청(QR 토큰·poll 비밀), 폰 설치 ID → carol이 그 토큰으로 가입, 미리보기·승인·완료, 같은 설치 ID로 같은 기기 | `invites`·`members`·`pairing-desktop`·`pairing-web`·`pairing-approval-checks`·`devices`·`web` |
| 철회 원장 파일 형식 | 정기 작업이 내보낸 그날 파일 → 다른 서버가 같은 파일에 이어 쓰고, `reapply-revocations`가 두 서버의 줄을 함께 읽음(2항목, 이미 적용돼 0) | `housekeeping-journal`·`ops-reapply`·`ops-reapply-restore` |

- 끝난 DB의 암호문은 두 서버가 모두 열어 같은 평문이어야 한다(비교 시험 공통 판정). 그래서 위 암호문은 전환 뒤 쓰지 않은 행까지 양방향으로 확인된다.
- 게이트가 보지 않는 것: 두 서버가 같은 DB에 동시에 쓰는 경우(4.1 원칙상 하지 않음), 운영 데이터(G8 리허설 4.2 2에서 읽기 경로만 비교), `SystemV/*` 등 알려진 차이 17의 저장 값(리허설 대조 뒤 결정).

## G7 2단계 앞부분: Kotlin 시험 범위표 (계획서 4.2 1)

계획서 4.2 1은 "Kotlin 시험 전부가 비교 시험이나 Go 시험으로 옮겨졌다"를 전환 조건으로 든다. 그것을 한 줄씩 적은 표가 `parity/coverage.md`다.

- **표**: `server/src/test/kotlin/app/larmu/server/*Test.kt`의 `@Test` 284개마다 한 줄. 그 시험이 보는 동작을 Go 서버에서 무엇이 보는지 `s:<시나리오>`, `go:<Go 시험 함수>`, `na`(해당 없음, 까닭을 비고에)로 적는다(2단계 앞부분에서는 뒷부분 몫을 `g7:`로 적었고, 뒷부분에서 모두 `s:`가 됐다). `na`는 9줄이다: Gradle classpath 경계 2개(`BoundaryTest`), Kotlin이 실행하는 스키마 이행 SQL 7개(`DatabaseTest` v4~v12, S3에 따라 Go는 실행하지 않고, 운영 데이터의 이행 결과는 G8 리허설 4.2 2).
- **검사**: `TestCoverageTable`(`parity/coverage_test.go`)이 Kotlin 소스에서 `@Test` 목록을 읽어 표와 한 줄씩 같은지(빠진 줄, 없는 시험의 줄, 두 번째 줄, 파일·줄 순서), 적은 시나리오가 `TestParity` 목록에 있는지(`/` 묶음은 앞부분), 적은 Go 시험 함수가 server-go 소스에 있는지, `na`에 비고가 있고 다른 참조와 섞이지 않았는지 본다. `g7:`는 이제 모르는 참조로 거부한다(뒷부분에서 13줄을 `s:`로 바꿈). `TestCheckCoverage`가 그 판정을 합성 표로 시험한다. 둘 다 CI `parity` 잡의 `-run`에 있다.
- **단언 단위 대조**(2a 리뷰 반려 뒤, 표 전체): 표본 28줄 중 3줄이 Kotlin 단언 일부를 어디서도 보지 않아(같은 소리를 다시 보내면 revision 그대로, 다른 계정의 브라우저 울림 끄기 404, 쿠키를 Bearer로 쓰면 401), 284개 시험 본문을 단언 하나씩 다시 대조했다.
  - 세는 법: 시험 본문(그 `@Test`부터 다음 `@Test` 앞까지)에서 `.expect(`, `.expectCode(`, `assert…(`(`assertFails…` 포함), `fail(`, `.revoked()`를 글자 그대로 찾아 하나씩 단언으로 셌다. 모두 2,338개다. 반복문 안의 단언은 한 번으로 세고 대조는 반복마다 했다. 도우미 함수 안의 단언은 따로 세지 않고, 부르는 곳을 대조할 때 함께 봤다. "호출되면 실패" 꼴(가짜 전송의 `error("… must not …")` 등)은 세지 않았다. 그 뜻은 짝이 되는 명시적 단언(`assertTrue(transport.calls.isEmpty())` 같은)이 덮고, 그 단언을 대조했다.
  - 대조: 단언마다 같은 상태에서 같은 종류의 요청을 보내는 시나리오 단계가 있으면(응답과 DB 덤프를 바이트로 비교하므로 단계가 있으면 그 값도 비교된다), 또는 같은 규칙을 보는 Go 시험이 있으면 대응으로 봤다. 상태 코드만 같은 요청이나 다른 상태에서 보낸 요청은 대응으로 치지 않았다. 동시성 단언은 2단계 뒷부분(`g7:`)으로 남겼다.
  - 결과: 빈 곳이 있던 줄이 81줄이다. 75줄은 참조를 더했고(새 시나리오나 새 Go 시험), 6줄은 이미 적힌 시나리오·Go 시험에 단계나 입력을 더했다(`revoke`에 전체 로그아웃 뒤 새 세션 동작, Firebase 4줄은 Kotlin 시험이 쓰는 입력 그대로, `start-sync-generation`의 `--after-restor`).
  - 더한 것: 새 시나리오 26개(`g7p2g_test.go` 10개, `g7p2h_test.go` 16개, 23개 교차)와 기존 시나리오 단계 1개(`revoke`). 새 시나리오의 요청 단계는 `s.Do`·`s.Refuse` 314곳, DB 확인·단언 108곳이다(반복문 안은 한 번으로 셈). 새 Go 시험 6개(`TestKotlinLabelsTest`, `TestReceiptSeal`, `TestOversizedPayloadIsSentAsHint`, `TestConcurrentClaimsAreDisjoint`, `TestPairingEndedPollAnswersAtOnce`, `TestSecretLikeScan`)와, 기존 Go 시험에 Kotlin 입력 그대로의 사례(`TestFirebaseRefusesBeforeFetching` 20개, `TestFirebaseKeyFetchFailures` 1개, `TestValidLocale` 4개, `TestParseMaintenance` 1개, `TestMaintenanceCommands`의 재적용이 세대를 시작하지 않는다는 단언).
  - 비교 시험이 볼 수 없어 Go 시험으로 둔 것: 걸린 시간(끝난 페어링의 긴 대기), 프로세스 안의 버킷·잠금(동시 클레임), 워커가 보내는 메시지 꼴(크기 초과 강등), 봉인 바이트(새 nonce, 키·사용자·키 묶음).
  - 관측 하나: 비교 시험의 `Drain`은 한 행씩 돌아서, 포기한 세션 철회 뒤의 행이 Kotlin 시험의 묶음 처리(`NO_ACTIVE_SESSION`)와 달리 `NO_TOKEN`으로 버려진다. 두 서버가 같은 방식으로 돌리므로 기록은 같고, 둘 다 버리는 결과도 같다(`push-address-gaps`).
- **새 Go 시험**(표를 채우며 빈 곳이던 것):
  - `TestSecretLikeFieldsAreSealedOrAllowed`(`internal/api`, `ReceiptSecretsTest`): 응답 DTO와 오류 본문 가운데 이름이 token·link·url·secret·code(s)로 끝나는 문자열 멤버를 모두 찾아, 봉인 목록이나 허용 목록에 정확히 있어야 한다. 패키지를 소스에서 형 검사(`go/types`)해 멤버의 종류로 본다: 문자열, 이름 붙은 문자열 형, 그 포인터, 그것들의 슬라이스(목록). json 이름 없이 임베드된 구조체의 멤버는 바깥 형의 것으로 센다(`encoding/json`이 쓰는 대로). `TestSecretLikeScan`이 그 판정을 합성 패키지로 시험한다.
  - `TestGenerationRollsBackWhenTheJournalCannotBeWritten`(`cmd/server`, `MaintenanceCommandTest`): 세대 파일을 쓸 수 없으면 `start-sync-generation`이 1로 끝나고 DB 변경을 되돌린다. 쓸 수 있게 되면 다음 실행이 세대 1이다.
  - `TestFirebaseNetworkFailures`·`TestFirebaseLoginRoutes`(`internal/auth`, `FirebaseRuntimeTest` 6개): 키 서버나 계정 조회가 닿지 않거나 늦으면 503 `AUTH_UNAVAILABLE`(재시도 없음, 로그에 토큰·subject 없음), 클레임이 틀리면 401과 그 코드(키를 받지 않음), 로그인 라우트 전부가 실패 때 토큰·상류 내용·쿠키 없이 답한다. 실제 라우트와 DB, 가짜 키 서버로 돈다(`auth.NewRig`, 시험 전용).
  - `TestOrbIndexMatchesTheContractExamples`(`internal/service`, `S1d8Test` 2개): `ui-contract/tokens.json`의 orb 예시 전부와 6색 나머지 규칙.
- **새 비교 시나리오 26개**(`parity/g7p2*_test.go`, 23개 교차). 각 시나리오가 맡은 Kotlin 시험은 표에 있다. 묶어 보면:
  - 기기·세션(`g7p2_test.go`): 다시 로그인(`device-relogin`), 재설치 키(`device-install-keys`), 다른 계정용 요청(`expected-user`), 낮아진 기기 한도(`device-limit-lowered`), 기기·브라우저 이름(`device-names`·`web-names`), 웹 로그인 교체와 그 스트림 끝(`web-replace`, 스트림은 전환을 넘지 않아 교차 아님), 웹 세션 한도·끝난 세션 목록·플랜 변경(`web-session-limit`), `X-Forwarded-For` 위조로 속도 제한 피하기(`rate-limit-forwarded`, 버킷이 메모리라 교차 아님).
  - 동기화·행동(`g7p2s_test.go`): 내 다른 폰의 높은 우선순위 정지와 울림 증거(`own-devices`), 늦은 그룹 행동(`group-action-late`), 웹 행동의 Origin과 사용자 경계(`web-actions-users`), 폰 행동이 웹 로그에 닿는 것(`web-log`), 데스크톱 행위자(`desktop-actor`), 기기 단위 연결 변경(`binding-sync`), 스트림이 깨울 때마다 멤버십과 세션을 다시 보는 것(`events-group-hints`, 교차 아님).
  - QR·권리·그룹(`g7p2p_test.go`): 같은 PC를 다시 연결(`pairing-again`), refresh 재생과 세션 묶음(`refresh-bound`), QR 로그인과 웹 세션·기기 한도(`pairing-web-sessions`), 실패한 내보내기 작업이 실패로 답하는 것(`rights-export-failed`, 15분 내려받기 창의 나머지는 G6 `rights-export`), 마지막 편집자 이름(`latest-writer`), 초대 미리보기의 셈·색·본문·한도(`invite-preview`).
  - 시간(`g7p2t_test.go`): DST 전환의 계획과 ring-plan 창(`plan-dst`, 2027-03-14·11-07 뉴욕의 시각은 손으로 계산), 가져오기·참여·울림 켜기 시각이 정하는 울림 하한과 250개 상한(`ring-bounds/imports`·`/members`), 철회 원장의 멤버십 기간·동의·기기 재적용(`ops-reapply-periods`).
- **순서 제약**(기록이 바이트까지 같아야 해서): `GET /devices`는 DB 행 순서, 알람 목록·스냅숏·같은 순간의 ring-plan 항목은 알람 ID 순이다. 그래서 같은 사람의 무작위 ID 알람은 목록을 읽은 뒤에 만들거나, 고정된 낮은 ID(`00000000-0000-4000-9000-…`)로 가져온다. 색을 정하지 않은 그룹의 orb는 무작위 그룹 ID에서 나오므로 기록하지 않고 Go 시험이 맡는다.
- **변이 확인**(로컬 Go끼리, 모두 실패로 잡힘, 되돌림): 울림 증거 30→60초(`own-devices`), 미리보기 시간당 한도 30→31(`invite-preview`), 설정 변경 때 참여 시각 유지 빼기·가져오기 하한 빼기·`optedInAt` 무시(`ring-bounds`), 교체된 세션의 `wasRinging`·기기 이름 빼기(`web-replace`·`pairing-web-sessions`), 그룹 전파 창 120→240초(`group-action-late`), 데스크톱 `alarmEnabled` 검사 빼기(`desktop-actor`), 연결 변경을 모든 기기에 투영(`binding-sync`).
- **Kotlin에서 확인할 관측값**: 다음은 Go 실행에서 본 값을 기대값으로 적었고 CI의 Kotlin 실행이 같아야 통과한다. 다시 연결해 밀려난 첫 QR 세션 401 `UNAUTHENTICATED`(Kotlin 시험은 401만 봄), 첫 재적용 `applied` 4(`entries` 6), 2분 늦은 dismiss가 본인 상태만 남기는 `NONE:TOO_LATE`와 그 뒤 bob의 그룹 dismiss가 대상 0·건너뜀 2인 것, `Mars/Base`의 ring-plan 400 `INVALID_REQUEST`.

## G7 2단계 뒷부분: 동시성·권한 행렬·20명 전파 (계획서 4.2 1)

범위표의 `g7:` 13줄(Kotlin 시험 13개)을 맡는 시나리오 14개다(`parity/g7p2b_test.go` 12개, `g7p2m_test.go` 2개, 모두 교차). 이로써 범위표에 `g7:`가 남지 않는다. 2b 리뷰 뒤(3단계 커밋) Kotlin 시험에 없는 경쟁 `race-group-full`을 하나 더했다(아래).

- **동시 구간을 기록하는 법**(`parity/race_test.go`). 동시 구간 앞뒤의 결정적인 요청과 DB 덤프는 지금까지처럼 바이트로 비교한다. 동시 구간만 이렇게 다룬다.
  - `S.Race(label, want, reqs…)`: 요청을 한꺼번에 보내고, 응답 각각은 `(raced: counted in …)`로만 남긴 뒤 상태·코드 개수(`201 ×3, 422 DEVICE_LIMIT_EXCEEDED ×5`)를 한 줄로 기록하고 `want`와 대조한다. `S.RaceBy`는 개수 대신 요약 함수의 값을 기록한다.
  - `S.invariant`·`s.state`: 어느 쪽이 이기든 같아야 하는 값(최종 행 수, 역할, epoch, 감사 행 종류별 수, 셈 쿼리, 응답에서 뽑은 합계)을 기록하고 대조한다.
  - `S.Count(table, fold)`·`S.CountWhere`: 이긴 쪽에 따라 달라지는 열만 빼거나(`""`) 식으로 접고(`CASE WHEN … THEN 'raced' …`), 나머지 열은 그대로 묶어 셈과 함께 덤프한다. 표에 없는 열을 적으면 실패하고, 셈 쿼리도 덤프에 남는다.
  - JSON 본문 열(`sync_events.payload`, `action_receipts.response_body`, 둘 다 TEXT)은 통째로 빼지 않고, 이긴 쪽을 가리키는 값만 `"raced"`로 바꾼 뒤 나머지를 바이트로 비교한다(2b 리뷰). `maskedValues`는 경쟁한 요청의 action ID, 경쟁한 사람의 ID와 이름(`"U3"`)을 글자 그대로 바꾸고, `maskedKeys`는 키의 값을 바꾼다. 키 쪽은 이긴 쪽에 따라 값이 정해지는 경우에만 쓰고(`onlyWhere`로 그 행만), 원격 명령(`source = 'GROUP_REMOTE'`)의 `effectId`·`originActionId`, 원격 스누즈 답의 `fanOut` 수(`targeted`·`skipped`)다. 어느 값을 가릴지는 `PARITY_RACE_SERIAL=1`(G와 G2의 승자가 다름)에서 열을 그대로 둔 채 돌려 나온 차이로 정했고, 가린 뒤 직렬·동시 모드 모두 통과한다. `race-web-sign-in`의 `payload`는 승자를 담지 않아 가리지 않는다.
  - `inOrder`(승계 시나리오): 이긴 쪽이 쓰는 내용 자체를 바꾸는 경우(Owner가 나가는 동안 승계 후보가 계정을 지우면, 앞선 쪽에 따라 그 사이 그룹을 누가 잠깐 쥐었는지가 달라짐)는 셈으로 접으면 너무 많이 가려진다. 그래서 시험이 그룹 행을 잡은 채 요청을 하나씩 보내고(앞 요청이 기다리는 것을 `pg_locks`로 확인한 뒤 다음), 행을 놓는다. 두 요청은 동시에 떠 있지만 PostgreSQL이 행을 기다린 순서대로 넘기므로 순서가 정해진다. 두 순서를 모두 돌리고 덤프 전체를 바이트로 비교한다.
  - `S.Hold`·`S.Send`·`waiters`·`rowFree`: 잠금 순서 자체를 보는 시나리오(`race-succession/locks`, `race-group-delete`)가 쓴다.
  - `PARITY_RACE_SERIAL=1`(로컬 확인 전용): 경쟁 요청을 차례로 보낸다. G·GG는 앞에서부터, G2는 거꾸로라 두 승자가 모두 나오고, 그래도 기록이 같아야 한다. 이번 시나리오는 모두 두 방식으로 통과했다.
  - `S.DrainSorted`(`worker_test.go`): 여러 사람에게 가는 전파는 대상이 무작위 사용자 ID 순이라, 보낸 메시지를 시나리오가 정한 이름표(`m3/2` 같은 사람·기기)로 바꾸고 다른 UUID는 `uuid`로 가린 뒤 정렬해 기록한다.
- **시나리오와 이긴 쪽과 상관없이 보는 값**:
  - `race-device-limit`(`threeAlarmDevicesThen422EvenUnderConcurrency`): 설치 8개 동시 로그인 → `201 ×3, 422 ×5`. 기기 3개, 세션 수, 감사 행 종류별 수. 그 뒤 아홉 번째는 422, 울림 없는 기기는 받고, 하나를 지우면 아홉 번째가 201.
  - `race-own-snooze`(`concurrentOwnSnoozesAcceptExactlyOne`): 같은 사람의 폰과 태블릿 스누즈 → `200 ×1, 409 MEMBER_REVISION_CONFLICT ×1`을 두 번(첫 행 삽입이 있는 첫 판과, 행이 이미 있어 행 잠금만 남는 둘째 판). 두 답의 모양, 상태 `SNOOZED 1 1`·`2 2`, 그 뒤 dismiss와 dismiss 뒤 스누즈 409.
  - `race-remote-snooze`(`concurrentRemoteSnoozesNeverExceedCaps`): 7명이 bob에게 원격 스누즈 → 모두 200, 대상이 된 답 2개·건너뛴 답 5개, 게이트 `2/2`, 효과 2개, 쿨다운 행.
  - `race-invite`(`invitesAreHmacStoredLimitedAndNeverGrantAdmin`의 동시 수락): 남은 1회에 5명 → `200 ×1, 410 INVITE_EXHAUSTED ×4`(Kotlin 시험은 410만 봄), 멤버 3명, 사용 `2/2`.
  - `race-group-full`(Kotlin 시험 없음, 2b 리뷰): 멤버 한도(FREE 20)에 한 자리 남은 그룹에 사용이 넉넉한 초대(4회)로 4명이 동시에 수락 → `200 ×1, 422 GROUP_FULL ×3`. 가입한 사람의 답 `20 "MEMBER"`, 멤버 20명, 경쟁자 중 가입 1명, 초대 사용 `1/4`(거절된 셋은 사용을 쓰지 않음), 감사 행 종류별 수. 초대 사용이 남아 있어 조건부 UPDATE가 직렬화하지 않으므로, 수락의 그룹 행 잠금만이 둘을 가른다.
  - `race-group-delete`(`aRequestThatWaitedOnADeletedGroupIsNotFound`): 그룹 삭제를 기다린 요청 네 가지가 모두 404, 기다린 것 자체(`pg_locks`)와 남은 멤버십 0.
  - `race-pairing-complete`(`concurrentCompletionsSignInOnce`): 완료 4번 → `201 ×1, 410 PAIRING_EXPIRED ×3`, 세션 하나, 승인 3번 → 모두 200·감사 2행.
  - `race-succession/locks`(`deletionAndInviteAcceptTakeTheGroupBeforeTheUser`): 계정 삭제와 초대 수락이 그룹 행을 기다리는 동안 둘의 users 행이 잠기지 않았는지(`NOWAIT`).
  - `race-succession/leave-delete`(`ownerLeavingWhileSuccessorDeletesOrAJoinerAccepts`): `inOrder`로 Owner 나가기와 Admin 계정 삭제를 두 순서 모두(3판), Owner 나가기와 새 멤버 가입을 두 순서 모두. 남은 멤버가 Owner.
  - `race-succession/owners`(`d1ConcurrentLeavesAndTransfersKeepOneOwner`의 나가기): `inOrder`로 Owner와 Admin 동시 나가기 4판(순서마다 2판), 나가며 넘기기 두 순서(나가기가 먼저면 넘기기 404·먼저 가입한 사람이 승계, 넘기기가 먼저면 받은 사람이 Owner).
  - `race-succession/transfers`(같은 시험의 직접 넘기기): `Race`로 → `200 ×1, 403 OWNER_REQUIRED ×1`. Owner는 이긴 사람, 진 사람은 MEMBER, 넘긴 사람은 ADMIN, 넘김·거부 감사 각 1행, 알림은 이긴 사람에게만(`winner 2, loser 0`), 영수증 1개.
  - `race-web-sign-in`(`concurrentWebSignInsLeaveExactlyOneLiveSession`): FREE(웹 세션 1)에 6개 동시 → 모두 201, 교체 수의 합과 목록 길이의 합이 `5 5`, 여섯 쿠키의 기기 목록이 `200 ×1, 401 SESSION_REVOKED ×5`, 산 세션 1, 브라우저 `1 5`, 교체 감사 5·로그인 감사 6.
  - `race-ringer`(`concurrentRingerRequestsKeepThePlanCap`): Kotlin 시험은 플랜 표를 바꿔 6개 중 2개지만, 비교 시험 서버는 플랜 표가 고정이라 PAID로 브라우저 3개를 만든 뒤 FREE(울림 1)로 내리고 동시 요청 → `200 ×1, 422 RINGER_LIMIT_EXCEEDED ×2`. 거부마다 `activeRingers`가 이긴 브라우저 하나만, 폰 목록 `1/1`, 울리는 기기 1, 영수증 1.
  - `authorization-matrix`(`everyRouteEveryRole`): Kotlin 시험과 같은 순서·본문으로 143행(익명·로그아웃 각 30, 외부인 27, Member 28, Admin 8, Owner 6, 웹 14). 동시 구간이 아니라 모든 응답과 덤프를 바이트로 비교하고, Kotlin 시험이 코드를 적은 행은 코드도 단언한다. 시작과 끝에 Owner 개인 알람의 제목·revision이 그대로인지 본다.
  - `fanout-twenty`(`twentyMembersFiveDevicesEachGetOwnBoundedMessage`): 20명 × 기기 5개(PAID, 주소마다 로그인 30번 한도라 `X-Forwarded-For`를 사람마다 따로), 제목 `⏰`×80인 알람의 일정을 바꾸면 편집한 기기를 뺀 99개에 `ALARM_UPSERT`, 모두 FCM 예산 안(`domain.FitsFCM`), 다른 멤버 ID 없음, 대상 20명·편집자 기기 4개. 메시지 전부는 `DrainSorted`로 기록한다.
- **2a 재리뷰 남은 이슈**: `pairing-gaps`가 QR 토큰 자체를 poll 비밀로 보낸다(`Pairing <qr>`로 상태 조회·완료·취소, 각 401 `PAIRING_UNAUTHORIZED`, `aQrAloneGivesNothing`). `rights-gaps`에 Kotlin 입력 둘을 더했다: `groupId:"bad"`인 승계자 선택은 400, 다른 그룹의 멤버를 승계자로 고르면 대체 규칙(그 그룹의 자동 승계자)으로 간다(`d1Deletion…`).
- **정규화**: 본문을 읽지 않는 라우트(`POST /devices/{id}/resync`)는 `"{}"`를 보내도 영수증 해시가 `"METHOD path\n"`(빈 본문) 위에 있다. 이 꼴도 다시 계산 후보에 넣었다(`TestRenderRecomputesBodilessReceiptHashes`, 빼면 실패).
- **변이 확인**(로컬 Go끼리, 동시 모드, 되돌림):
  - 잡힘: users 행 잠금 빼기(`race-ringer` → `200 ×2`), 주체로 잡는 users 잠금 빼기(`race-device-limit` → `201 ×6`), 게이트와 본인 상태 잠금 둘 다 빼기(`race-own-snooze` 둘째 판에서 500, 처음에는 첫 판만 있어 살아남아 둘째 판을 더함), 그룹 행 잠금 빼기(`race-group-delete`·`race-succession/locks`), 계정 삭제 때 Owner면 넘기기 빼기(`leave-delete` Owner 없음), 셈 요약이 접기를 무시(`race-device-limit`·`race-own-snooze`·`race-web-sign-in` 기록 차이).
  - 같은 결과(동등 변이): 초대 행 잠금 빼기(그룹 잠금과 함께 빼도)는 `race-invite`(남은 사용 1회를 다툼)에서만 동등하다. 거기서는 `used_count < max_uses` 조건부 UPDATE가 그 행을 잠가 직렬화한다. 사용이 남은 초대로 멤버 한도를 다투면 그 UPDATE가 막지 않으므로, 수락의 그룹 행 잠금을 빼면 `race-group-full`이 잡는다(3단계 커밋에서 확인: `200 ×4`·멤버 23명, 또는 `200 ×3`·22명). 게이트 잠금만 빼기는 본인 상태 잠금이 직렬화한다. `departAccount`의 그룹 잠금 빼기는 계정 삭제가 그 앞에서 그룹을 잠근다.
- **시간**: Go끼리 비교 시험 전체가 로컬에서 365초(2a 끝 305초). 새 시나리오 중 `fanout-twenty`가 가장 길다(실행 셋에 37초, 요청 약 180개).

## G7 3단계: 실서버 스모크 e2e (계획서 3.4)

웹 e2e(`web/e2e`)는 Vite 개발 서버와 가짜 API(`?mock=`)로 돌아 서버를 보지 않는다. 그래서 빌드한 웹을 배포 스택 그대로 실제 서버에 붙여 한 사람의 흐름을 도는 스모크를 따로 두었다. 같은 단계를 Kotlin 서버와 Go 서버에 각각 돌린다.

- **스택**(`.github/ci/server-e2e.sh kotlin|go`): `deploy/compose.yaml`(Go는 그 위에 `deploy/compose.server-go.yaml`: `migrate` 서비스, Go 이미지, `mem_limit` 512m)의 Caddy(고정 이미지, 배포 Caddyfile, `web/dist`)·서버·PostgreSQL(PITR 이미지, pgBackRest 서비스는 띄우지 않음)을 `up --no-build caddy`로 띄운다. 이미지와 웹 빌드는 CI 잡이 먼저 만든다(Kotlin `deploy/server.Dockerfile`, Go `deploy/server-go.Dockerfile`, `pnpm -C web build`).
  - 환경: `AUTH_VERIFIER=dev-insecure`(`dev:<subject>` ID 토큰, 운영에서는 두 서버 모두 거부), `PUSH_SENDER=disabled`, 그 자리에서 만든 `APP_MASTER_KEY`, `WEB_ORIGINS=http://127.0.0.1:8088`(Caddy가 그 주소에만 게시), 나머지는 `deploy/.env.example`의 자리표시자.
  - Caddy를 거친 `/api/health/ready`가 답하면 Playwright(`web/playwright.smoke.config.ts`, 러너의 Google Chrome, `LARMU_SMOKE_URL`)를 돌린다. 끝나면 compose 상태와 로그를 `$RUNNER_TEMP/server-e2e-<server>`에 남기고 볼륨까지 지운다.
- **단계**(`web/smoke/server.spec.ts`, 시험 하나에 단계 다섯). "휴대폰"은 시험 자신의 API 클라이언트(ANDROID 기기 세션, Bearer)다. 웹에는 그룹 만들기가 없고 QR 로그인에는 승인할 휴대폰이 필요해서다.
  1. QR 로그인: `/login`이 만든 QR(`POST /pairings/web` 응답의 토큰, 화면의 두 자리 코드)을 휴대폰이 미리보면 페이지의 긴 대기가 답해 "휴대폰에서 확인 중"이 되고, 승인하면 `/schedules`로 로그인된다. 화면은 v4 틀(사이드바)이다: 빌드 기본값(웹 V8)이고 주소에 `?ui=`가 없다. 휴대폰의 기기 목록에 `WEB` 기기가 생긴다.
  2. 일정: 사이드바의 "새 일정"으로 연 편집기(1280에서는 목록 옆 인스펙터)에서 평일 07:30 "출근"을 저장(201)하고, 휴대폰의 `GET /alarms`가 같은 정의(`weekdays` 31)를 읽는다.
  3. 웹 울림: 기기 화면 "이 브라우저"의 "이 브라우저에서 울리기" 스위치와 안내 세 단계(알림 권한은 시험이 줌). 스위치가 켜지고, `GET /events`가 Caddy를 거쳐 `text/event-stream` 200으로 열리고, 휴대폰 목록에서 그 브라우저가 `ringerEnabled`다. 이어 휴대폰이 알람을 하나 더 만들면 10초 안에 그 제목이 든 ring-plan을 브라우저가 읽는다. 스트림이 없으면 다시 읽는 것은 15분 주기(`REFRESH_EVERY_MS`)이고, 스트림이 닫히면 30초 뒤(`EVENTS_RETRY_MS`)에도 다시 읽는다(`ringing/scheduler.ts`). 둘 다 10초 창 밖이라, 열린 스트림으로 온 변경만 이 단계를 통과한다.
  4. 그룹과 초대: 휴대폰이 만든 그룹을 웹의 그룹 목록에서 열고, "초대 링크" 탭에서 초대 링크를 만든다(201). 두 번째 사람은 다른 브라우저에서 Google 뒤에 웹이 하는 요청을 페이지에서 직접 보낸다(`POST /account/enroll` 200, `POST /sessions/web` 201, `session/webSignIn.ts`와 같은 두 요청). 그 브라우저로 링크를 열면 토큰이 주소에서 빠지고, 미리보기 카드("앨리스님의 초대")에서 가입하면 그 그룹이 열리고(`/groups?g=`) "멤버와 권한"에 두 사람이 있다. 휴대폰의 `GET /groups/{id}`가 두 멤버와 역할을 읽고, 첫 브라우저를 새로 고치면 "멤버와 권한" 목록에 새 멤버가 있다.
  5. 로그아웃: 사이드바 계정 메뉴의 로그아웃이 `POST /sessions/revoke` 204, 울리던 브라우저라 "로그아웃됐어요" 안내 뒤 랜딩(`/`), 그 브라우저의 `GET /sessions/csrf`는 401, 휴대폰 목록에서 `WEB` 기기가 빠진다.
  - 실행 내내 API 5xx와 Content-Security-Policy 위반(배포 Caddyfile의 헤더)이 하나도 없어야 한다. 휴대폰 역할의 요청도 같다: 요청마다 기대 상태를 단언하고, 그와 별개로 5xx면 그 자리에서 실패한다.
- **보지 않는 것**: Google 로그인 자체(Firebase, 외부), 푸시(꺼짐), 알람이 실제로 울리는 것(회차 시각을 기다리지 않음), 좁은 화면. 옛 UI(`?ui=v3`, V8 뒤 2주 두었다가 V9에서 지움)는 이 시험이 아니라 mock e2e의 v3 프로젝트(`web/playwright.config.ts`)가 본다. 선택자는 웹 V8(2026-12-30, 브랜치 `web-v8`)에서 v4 화면에 맞췄다.
- **변이 확인**(로컬, Go 서버를 호스트에서 띄우고 Caddy 컨테이너 앞에 둠, 되돌림): 이벤트 스트림이 envelope 프레임을 쓰지 않게 하면 3단계에서, 세션 쿠키의 `Path`를 `/api/v2`로 바꾸면 1단계(로그인이 안 됨)에서 실패한다.
- **로컬에서 돌리기**: 스택이 떠 있으면 `LARMU_SMOKE_URL=<주소> pnpm -C web exec playwright test -c playwright.smoke.config.ts`. 서버의 `WEB_ORIGINS`가 그 주소의 origin이어야 하고 `AUTH_VERIFIER=dev-insecure`여야 한다. QR 생성에는 주소마다 속도 제한이 있어, 같은 서버 프로세스로 여러 번 돌리면 429가 날 수 있다(서버를 다시 띄우면 풀림). 스크립트(`server-e2e.sh`)는 이미지가 있어야 한다.
- **CI**: 잡 `smoke`(`server smoke e2e (kotlin)`·`(go)`, push마다). 실패하면 Playwright 결과(추적 포함)와 compose 로그를 아티팩트 `smoke-<server>`로 올린다(시험이 만든 값만 있음).

## G7 4단계: 부하·메모리 측정 (계획서 4.2 3, 4.4)

같은 부하를 Kotlin 서버와 Go 서버에 따로 걸어 메모리·CPU·GC·지연을 잰다. 공용 러너라 수치가 흔들리므로 게이트가 아니라 측정이고, 손으로만 돌린다(`.github/workflows/load.yaml`, `workflow_dispatch`).

- **스택**(`.github/ci/server-load.sh kotlin|go [loadgen 플래그]`): `deploy/compose.yaml`(Go는 그 위에 `deploy/compose.server-go.yaml`)의 서버와 PITR PostgreSQL을 운영 한도 그대로 띄운다. Kotlin `mem_limit 2g`·`cpus 0.55`·`-Xmx1280m -XX:MaxDirectMemorySize=192m`, Go `512m`·`0.55`·`GOMEMLIMIT 400MiB`, PostgreSQL `3g`·`0.60`이다. 더하는 것은 GC 기록뿐이다(`.github/ci/load/<server>.yaml`: JVM `-Xlog:gc:stderr`, Go `GODEBUG=gctrace=1`).
  - 환경: `AUTH_VERIFIER=dev-insecure`, `PUSH_SENDER=log`(outbox 행은 보낸 것으로 처리되고 로그만 남음), 그 자리에서 만든 `APP_MASTER_KEY`. 끝나면 볼륨까지 지운다.
- **부하 생성기**(`server-go/cmd/loadgen`, 표준 라이브러리만): Caddy를 거치지 않고 서버 컨테이너 주소로 바로 보낸다. 사람마다 다른 `X-Forwarded-For`(10.77.x.y)를 붙여 주소별 속도 제한(로그인은 주소마다 10분에 30번)에 걸리지 않게 한다.
  - 준비: 사람마다 ANDROID 휴대폰 세션(dev 토큰으로 가입과 기기 로그인)과 개인 알람 3개. 20명씩 그룹(Owner가 만든 초대 하나를 19명이 수락), 그룹마다 그룹 알람 2개에 멤버 전원 참여.
  - 단계: setup → streams(이벤트 스트림 200개가 모두 열린 뒤 15초) → steady(초당 `-rps`, 아래 비율) → burst(steady에 더해 그룹 알람 편집을 초당 `-fanout`/그룹 크기만큼, 편집마다 20명에게 전파) → cool(스트림만 열린 채 쉼).
  - steady 비율: `GET /sync` 30, `POST /sync/acks` 10, `/today` 10, `/plan` 8, `/alarms` 10, `/alarms/{id}/plan` 4, `/devices` 5, `/groups/{id}` 5, `/history/me` 4, `/account/profile` 4, 개인 알람 편집 8, 그룹 알람 편집 2. 쓰기에는 `Idempotency-Key`를 붙인다. 휴대폰의 `GET /sync`가 읽은 이벤트는 다음 `POST /sync/acks`가 RECEIVED로 ack한다. 스트림은 커서를 따로 두어 sync 읽기를 비우지 않는다. 한 알람의 편집이 끝나기 전에 온 그 알람의 편집 tick은 건너뛰고 센다.
  - 기본값은 PRD NFR-006의 검증 목표다: 동시 스트림 200, API 20 req/s, 전파 100/s 버스트(steady 10분, burst 1분). 사람은 200명이다(서버 스트림 한도 200, 사람당 3).
  - 기록: 단계별 요청 수·상태·지연(p50·p95·p99·max)과, 서버·PostgreSQL 컨테이너 각각의 cgroup v2 값(`memory.current`·`memory.peak`·`memory.stat`·`memory.events`, `cpu.stat`의 사용량과 CFS 제한 비율)을 1초마다 읽는다. 기대하지 않은 상태, 전송 오류, 끊긴 스트림, 목표보다 적은 스트림, OOM은 실패(끝 상태 1)다.
  - 끝나면 `loadgen gc`가 서버 stderr의 GC 기록을 요약하고, 스크립트가 outbox 상태별 행 수를 센다. 요약은 run 페이지와 아티팩트 `load-<server>`에 남는다(시험이 만든 값만).
- **돌리기**: `gh workflow run load.yaml -R jjyn0215/larmu --ref <branch> -f server=both`(기본, 1배). 5배는 `-f rps=100 -f steady=5m -f extra="-fanout 500 -inflight 256"`. 러너는 ubuntu-latest(x86_64 4코어, 16GB)이고, 부하 생성기·서버·PostgreSQL이 같은 러너를 쓴다.
- 시험: `cmd/loadgen/loadgen_test.go`(분위수, 기대하지 않은 응답 세기, cgroup 읽기와 CFS 제한 비율, Go·JVM GC 기록 요약, 주소가 겹치지 않음, 단계별 기록).

**결과**(2026-12-29, 서버마다 러너 하나, 두 서버 모두 실패 0, 스트림 200개 끊김 0, 모든 응답이 기대 상태)

1배(기본값, [run 52568790321](https://github.com/jjyn0215/larmu/actions/runs/52568790321)):

| | Kotlin | Go |
|---|---|---|
| 서버 메모리 최대(`memory.peak`) | 223.4 MiB | 36.6 MiB |
| steady 메모리 최대 / CPU(한 코어의 %) / CFS 제한된 주기 | 211.5 MiB / 12.8% / 10.1% | 32.8 MiB / 4.5% / 0.1% |
| burst CPU / 제한된 주기 | 53.1% / 88.7% | 24.5% / 2.3% |
| GC | SerialGC 779회, 힙 최대 46 MiB(살아 있는 것 32), 멈춤 합 3.1초·최대 130ms | 351회, 힙 최대 18 MiB(살아 있는 것 9), 멈춤 합 22ms·최대 0.6ms |
| steady 읽기 p95(`/sync`·`/today`·`/plan`) | 31.5·34.1·34.6ms | 1.3·1.8·2.1ms |
| steady 그룹 알람 편집 p50 / p95 | 32.7 / 132.4ms | 18.1 / 47.1ms |
| burst 편집(전파) p50 / p95, 처리 수 | 592 / 1206ms, 299 | 18.7 / 48.3ms, 300 |
| burst 읽기 p95(`/sync`) | 241ms | 8.6ms |
| PostgreSQL steady / burst CPU(burst 제한된 주기), 메모리 최대 | 7.7% / 49.1%(21.5%), 424 MiB | 4.9% / 27.6%(6.3%), 417 MiB |
| envelope, ack 기록, outbox 끝 | 12233, 5483, 모두 보냄(11381) | 12313, 5520, 모두 보냄(11457) |

5배(rps 100, steady 5분, fanout 500, [run 52568802761](https://github.com/jjyn0215/larmu/actions/runs/52568802761)):

| | Kotlin | Go |
|---|---|---|
| 서버 메모리 최대 | 252.0 MiB | 43.6 MiB |
| steady CPU / 제한된 주기 | 50.3% / 84.7% | 18.6% / 3.1% |
| burst CPU / 제한된 주기 | 53.0% / 81.5% | 45.0% / 13.9% |
| GC | 1185회, 힙 최대 66 MiB, 멈춤 합 8.96초·최대 166ms | 746회, 힙 최대 24 MiB, 멈춤 합 180ms·최대 54ms |
| steady 읽기 p95(`/sync`) | 1493ms | 2.8ms |
| burst 읽기 p50 / p95(`/sync`) | 1210 / 1530ms | 413 / 1115ms |
| burst 편집 처리 수(편집 중이라 건너뜀) | 543(1105) | 1018(566) |
| PostgreSQL burst CPU / 제한된 주기, 메모리 최대 | 54.5% / 51.3%, 460 MiB | 59.5% / 98.9%, 493 MiB |
| outbox 끝(보냄 / 남음) | 14944 / 6621 | 15704 / 15874 |

먼저 돌린 두 번(단계별 기록을 넣기 전 생성기, [1배 52561900352](https://github.com/jjyn0215/larmu/actions/runs/52561900352), [5배 52565191124](https://github.com/jjyn0215/larmu/actions/runs/52565191124))의 서버 메모리 최대도 Kotlin 216.9·237.2 MiB, Go 36.4·47.4 MiB로 같은 수준이었다.

**해석**
- 메모리: Go 서버는 1배에서 37 MiB, 5배에서 44 MiB로 `mem_limit 512m`의 1/10 아래다. GC 힙이 24 MiB를 넘지 않아 `GOMEMLIMIT 400MiB`는 이 부하에서 작동하지 않는다(GC는 `GOGC` 기본값으로 돈다). Kotlin은 220~250 MiB를 썼다. 컨테이너 CPU가 2코어 미만이라 JVM이 SerialGC를 골랐고(`Using Serial`), 힙은 `-Xmx1280m` 가운데 50~67 MiB만 잡았다.
  - 그래서 계획서 4.4의 "상주 메모리가 약 1.5GB 줄어"는 한도끼리의 차이이고, 이 부하에서 실제로 줄어드는 메모리는 약 180~210 MiB다. 운영 Kotlin이 오래 돌며 쓰는 메모리는 재지 않았다(VM은 G8).
- CPU: 1배에서는 두 서버 모두 여유가 있다. 5배에서 Kotlin 서버는 steady부터 CPU 한도(0.55)에 걸려(주기의 85%가 제한) 읽기 p95가 1.5초가 된다. Go 서버는 steady에서 여유가 있고, burst에서는 PostgreSQL(0.60)이 한도에 걸린다(주기의 99%). Go는 cgroup CPU 한도로 `GOMAXPROCS` 2를 잡았다(gctrace의 `2 P`). 조정하지 않았다.
- 전파: 5배 burst에서 Go는 편집을 Kotlin의 약 1.9배 처리했다. 전달 워커가 보낸 수는 두 서버 모두 약 1.5만으로 비슷해서, 끝에 남은 outbox는 워커와 DB 속도가 정한다. 1배에서는 둘 다 끝까지 다 보냈다.

**권장(S9 `mem_limit`)**: G8 리허설까지 `512m`·`GOMEMLIMIT 400MiB`를 그대로 둔다. `mem_limit`은 예약이 아니라 상한이라 크게 둬도 VM 메모리를 쓰지 않는다. 운영 데이터의 크기(오래 쓴 계정의 동기화 스냅샷, 권리 내보내기 파일)는 이 시험이 보지 않았다. 리허설(4.2 2)에서 운영 데이터로 RSS를 잰 뒤 줄일지(예: `256m`·`GOMEMLIMIT 200MiB`) 정한다. `cpus`는 두 서버 모두 0.55 그대로 두고, 5배 부하에서는 병목이 PostgreSQL로 옮겨 간다는 것을 G8 판단 자료로 남긴다.

**보지 않는 것**: Caddy(TLS, 압축, 프록시), 회차 행동(울림·끄기·스누즈)·QR 로그인·권리 작업의 부하(전파 경로는 그룹 알람 편집이 지남), 실제 FCM(로그만), 오래 쌓인 데이터(새 DB, 200명, 정기 작업은 돌지만 지울 행이 거의 없음), 운영 VM의 Ampere A1(arm64) 코어. 러너는 x86_64이고 부하 생성기가 같은 러너의 CPU를 함께 쓴다.

## G8 1부: tzdb 고정과 운영 데이터 리허설 준비 (계획서 4.2, 7절 아래)

- **tzdb(ADR 0042)**: 이미지는 빌드에 쓴 Go의 `lib/time/zoneinfo.zip`을 `/app/zoneinfo.zip`에 두고 `ZONEINFO`로 가리킨다. 빌드는 Go의 tzdb 판(`update.bash`의 `DATA=`)이 `zonenames.go`의 `zoneNamesTzdb`와 다르면 멈춘다.
  `serve`는 설정을 읽은 바로 뒤(DB 연결 전) `domain.CheckZoneinfo`로 그 zip이 이름 목록 595개를 모두 비압축 항목으로 갖고 Go가 읽는지 확인한다. 실패하면 기동하지 않고, `DEPLOY_ENV=production`에서는 `ZONEINFO`가 없어도 기동하지 않는다(그 밖에서는 경고만, 개발·시험은 시스템 tzdb와 내장본).
  성공하면 로그 `{"msg":"tzdb","source":…,"tzdb":"2026c","zones":595,"sha256":…,"go":"go1.27.5"}` 한 줄. 시험: `domain` `TestCheckZoneinfo`(없는 파일, zip 아님, 이름 빠짐, 압축 항목, 깨진 데이터), `cmd/server` `TestServeChecksTzdb`·`TestCheckZoneNames`, 이미지 스모크(`.github/ci/server-go-smoke.sh` 4번: zip 경로·권한, `ZONEINFO`, `check-zone-names` 판정, 로그의 판, 없는 zip이면 운영 설정이 기동하지 않음).
- **리허설 스크립트**(deploy/README "G8 운영 데이터 리허설"): `deploy/rehearsal/send-go-image.sh`(LXC: CI 아티팩트 `server-go-image-arm64`를 VM에 `docker load`), `data-rehearsal.sh`(VM: 복원 → 4.2 4 시간대 → 4.2 5 SNOOZED → 4.2 2 읽기 비교 → 4.2 3 메모리 → 4.2 6 정기 작업 → 자격 증명 `type` → 정리와 운영 불변 확인), `compare_reads.py`(읽기 비교, 단위 시험 `compare_reads_test.py`는 CI checks 잡).
  CI image arm64 잡이 `.github/ci/rehearsal-trial.sh`로 같은 스크립트를 VM 모양의 가짜(`rtrial` 프로젝트: postgres 17.5, Kotlin 서버를 운영으로, backup 컨테이너의 일일 dump)에 끝까지 돌린다. 가짜 데이터의 한 사람은 표시 시간대가 `SystemV/EST5`(Kotlin만 받음)라서, 스크립트가 그 이름을 `unknown`으로 내고 그 사람의 계획·today·ring-plan·그룹 회차가 `kotlin 200 / go 400 INVALID_REQUEST`로 다르며(알려진 차이 17) 나머지 읽기는 같다는 것을 단언한다. 로그에 사람의 subject·DB 암호·자격 증명이 없는지, 정리 뒤 남은 것이 없는지도 본다. 이어서 스크립트를 두 번 더 돌려 중간에 끊는다: 두 서버가 뜬 뒤 프로세스 그룹 전체에 INT(터미널의 Ctrl-C), 정기 작업 단계에서 HUP(ssh 끊김). 각각 130·129로 끝나고 정리가 출력과 그 로그 끝까지 가며 남는 것이 없어야 한다(고치기 전 스크립트로는 둘 다 141(SIGPIPE)로 끝나 실패한다).
- **읽기 비교의 한계**: 세션은 사본에서 활성 사용자마다 새 ANDROID 기기(알람 받지 않음)로 만든다. 그래서 기존 기기의 관점(기기별 적용 상태, 브라우저 울림 기기)은 보지 않는다. ring-plan은 네이티브 세션이라 `requireRinger`를 건너뛰고 실제 데이터로 비교된다. 쓰기 경로는 비교하지 않는다(G3~G7 비교 시험의 몫). 계획 창은 실행 때부터 2일이다.

## G8 2부: 운영 전환 준비 (계획서 4.3)

- **운영 compose**: `deploy/compose.oracle.yaml`의 `server`가 이 서버다(`SERVER_GO_IMAGE`, `pull_policy: never`, 512m·0.55 CPU, `GOMEMLIMIT 400MiB`, `ZONEINFO=/app/zoneinfo.zip`, 헬스체크 `/app/server healthcheck`). Flyway는 일회성 `migrate`(Flyway CLI 11.8.1)가 하고, 이 서버는 기동 때 V13인지 확인만 한다(G1). 지금의 Kotlin compose는 `compose.oracle.kotlin.yaml`로 얼려 롤백 경로로 둔다.
- **스크립트**: `deploy/release/*-go.sh`와 `make-go-release.sh`, 순서·확인 항목·롤백은 deploy/README "Go 서버 전환 런북". 전환 뒤 확인(`check-go.sh`)은 이 서버의 로그 줄 `tzdb`·`database schema`·`listening`·`firebase id token verifier ready`·`fcm sender ready`·`housekeeping`과 `"level":"ERROR"` 수를 본다. 이 메시지를 바꾸면 그 스크립트와 `.github/ci/cutover-trial.sh`도 고친다.
- **CI**: image amd64 잡의 `.github/ci/cutover-trial.sh`(전환, 손 롤백, 건강해지지 않는 이미지와 확인이 실패하는 전환을 스크립트가 롤백).

## 웹 계약 골든 (계획서 3.3, G4 4단계)

Kotlin `WebContractTest`는 브라우저 세션이 받는 실제 라우트 응답을 `<Schema>[.<case>].json`으로 쓰고, `pnpm -C web test:contract`가 웹의 zod 스키마로 읽는다(빠진 필드, 틀린 타입, 웹 스키마가 모르는 필드는 실패). Go 쪽은 같은 단계를 비교 시험 시나리오 `web-contract`(`parity/g4p4_test.go`)로 옮겼다.

- **K·G 대조**: 시나리오가 두 서버에 같은 단계를 보내므로, 비교 시험의 판정(정규화한 기록이 글자까지 같음, 3.2)이 곧 Kotlin 골든과 Go 골든의 대조다. 단계마다 기대 상태와 거부 코드(Kotlin 기준)를 적어 둔다.
- **Go 골든 쓰기**: G 실행이 그 응답 본문을 `PARITY_WEB_CONTRACT_DIR`(없으면 쓰지 않음)에 `WebContractTest`와 같은 이름으로 쓰고, 마지막에 `manifest.json`(파일 목록, 시각, `"server":"go"`, `pending`)을 쓴다.
- **웹 검사**: `LARMU_WEB_CONTRACT_DIR=<그 폴더> pnpm -C web test:contract`. Go manifest이면 골든이 없는 스키마가 `pending`과 정확히 같아야 하고, 소스 신선도는 `server-go/{cmd,internal,parity,go.mod}`로 본다(`web/src/api/contract.golden.test.ts`). `ApiStatus.json`은 서버 응답이 아니라 공용 Kotlin `ApiStatus.of` 표라 Go는 쓰지 않는다.
- **아직 없는 골든**(`contractNotYet`): `ApiStatus`만 남았다. 동기화(G5)의 것은 G5 1단계에서, QR 로그인의 것 5개는 G6 1단계에서, 권리의 것 8개(`ApiError.reauthRequired`, `AccountData`, `JobAccepted`·`.deletion`, `JobStatus`·`.pending`·`.ready`·`.deletion`)는 G6 2단계에서 지웠다. G5 몫은 남아 있지 않다. 시나리오는 쓴 골든과 이 목록을 합치면 `WebContractTest`의 골든 65개(`ApiStatus` 포함)와 정확히 같은지 본다(둘 다이거나 둘 다 아니면 실패). 그래서 지금 Go 골든은 64개이고, 스키마 단위로는 `ApiStatus`만 `pending`이다. QR 단계의 코드는 대본으로 정한다(아래 'G6 1단계').
- **`WebContractTest`와 다른 점**: 플랜 한도(Kotlin 시험은 FREE에 웹 세션 2·울림 1, 비교 시험 서버는 운영 표라 ann을 DB에서 PAID(3·3)로 두고, 두 번째 울림 거부는 FREE로 내려서, 교체는 네 번째 브라우저로), 날짜(시작 2026-12-22, 매일 서울 07:30), 알람 ID(목록·계획·ring-plan이 알람 ID 순이라 ann의 무작위 ID 알람은 하나만: `AlarmDto.personal`은 cat이 만든 것, ann의 개인 알람은 고정 ID로 가져온 것이고 목록보다 먼저 가져오며 웹 스누즈도 그것), resync는 빈 본문.
- **확인**: 로컬 Go끼리와 웹 검사 통과(51개, `ApiStatus` 건너뜀). 웹 검사는 `pending`에서 하나 빼기·하나 더하기, `server` 빼기, 오래된 시각, 모르는 필드, 골든 하나 지우기에서 실패하고, 시나리오는 골든 하나를 쓰지 않으면 실패한다.
- **CI**: `parity` 잡의 첫 샤드에서 비교 시험 뒤 같은 잡에서 웹 검사(`./.github/actions/web`). `web-contract`는 늘 첫 샤드에서 돈다(`shardPinned`).

## 라벨 (G4 3단계)

계획·today·ring-plan의 `localLabel`은 Kotlin `Labels.label`(`Alarms.kt:110-152`)과 글자까지 같아야 한다. 그 함수는 JDK 17의 CLDR 자료(`DateTimeFormatter.ofLocalizedDate(MEDIUM)`, `EEE`, `ofLocalizedTime(SHORT)`)와 `Locale.forLanguageTag`·`Locale.Builder` 규칙에 기댄다. Go 표준 라이브러리에는 CLDR이 없어서 그 결과를 표로 옮겼다(`internal/labels`).

- `gen/LabelData.java`: JDK 17에서 Kotlin 코드(로캘 고르기, 시간 꼴 고르기, 라벨)를 그대로 Java로 돌려, 로캘마다 날짜 꼴·시간 꼴·월·요일·오전/오후 이름을 뽑는다. 언어(사용 가능 로캘과 모든 2·3글자 코드 중 자료가 root와 다른 것) × 문자(사용 가능 문자, CLDR parentLocales가 root로 보내는 문자, 그 밖 하나) × 확장 유무 × 지역(사용 가능 지역, 1677개 지역 전수 조사에서 자료가 달라진 지역, 그 밖 하나)으로 줄을 만들고, 예외 변이형(`no_NO_NY`, CLDR 별칭 변이형 `hy-arevmda`·`zh-hakka`·`zh-xiang`)을 따로 둔다. 그 표로 다시 만든 라벨을 Kotlin 코드의 라벨과 20만 건(사용 가능 로캘 전부, 출시 UI 언어 8개 × 형식 로캘 50개, 옛 태그·extlang·별칭·`und`·문자·지역·변이형·`rg` 확장·사적 사용과 아무 꼴의 하위 태그(숫자 singleton 포함)를 섞은 무작위 태그) 대조한 뒤 `cldr.go`와 `testdata/labels.golden`을 쓴다. golden에는 그중 라벨 약 3천 줄과, 그 뒤 무작위 쌍 2만 개의 로캘 줄(로캘 필드와 꼴 로캘, 라벨 없음)이 있어 Go 파서 이식을 넓게 대조한다. 다시 만들 때: `java -Xmx4g --add-opens java.base/java.time.format=ALL-UNNAMED --add-exports java.base/sun.util.cldr=ALL-UNNAMED server-go/internal/labels/gen/LabelData.java write server-go/internal/labels`(약 3분, `check`면 쓰지 않고 바이트 비교).
- `langtag.go`: JDK 17 `LanguageTag.parse`·`InternalLocaleBuilder`·`BaseLocale`(옛 태그, 옛 ISO 코드, extlang, `lvariant`, `und`; 확장 singleton은 JDK처럼 영문자만 받아 숫자에서 파싱이 멈춘다, `en-1-abc`는 `en`), `Locale.Builder.setLocale`의 예외(ja_JP_JP·th_TH_TH·no_NO_NY)와 검사, `CalendarDataUtility.findRegionOverride`(`rg` 확장, 꼴에만 쓰고 이름에는 쓰지 않음)를 옮겼다. Builder가 예외를 던지는 `rg`는 Kotlin이 500이므로 Go도 `labels.ErrLocale`로 500이다.
- `labels.go`: 표 찾기와 꼴 쓰기(쓰는 글자는 `y`·`M`·`MM`·`MMM`·`d`·`dd`·`a`·`h`·`H`·`HH`·`m`·`mm`·작은따옴표, 숫자는 ASCII).
- 확인: `TestGolden`(golden 전부), CI `labels` 잡(Temurin 17에서 `check`), 비교 시험 `plan-labels`(형식 로캘 64개, 12·24시간 번갈아, UI 언어 조합 11개를 Kotlin과 대조).
- 한계: 표에 없는 언어·문자·지역 조합은 구조(그 언어·문자의 기본값)를 따른다고 보고, 20만 건 대조로 확인했다. 전수는 아니다. 자료는 JDK 17(CLDR 39)의 것이고, 생성은 Debian 17.0.19, CI 검사는 그때의 Temurin 17, 운영 Kotlin 이미지는 고정된 `eclipse-temurin:17-jre-jammy`다. 같은 17 판끼리 CLDR이 같다고 보며, 다르면 CI `labels` 잡이나 `plan-labels`가 실패한다.

## 알려진 차이 (G7 차이 목록 후보, 사용자 확인 필요)

1~6은 Go가 더 엄격하거나 프록시 없는 직접 연결에서만 보이는 것이고, 지금 클라이언트(웹 `JSON.stringify`, 앱 kotlinx)는 이런 입력을 보내지 않는다. 7~9는 리뷰(2026-12-21)에서 나온 것이고, 10~12는 G2 2단계, 13~17은 G3 1단계, 18은 G4 1단계, 19는 G4 3단계, 20~23은 G5, 24~26은 G6에서 생겼다. JDBC_URL TLS 차이는 위 표에 있다.

1. Kotlin(kotlinx)은 받지만 Go는 400: 따옴표 안의 숫자·불리언(`"1"`, `"true"`), 지수 표기 정수(`1e0`), 앞자리 0(`01`), 문자열 안의 날 제어 문자(탭 등).
2. `X-Forwarded-For`가 없을 때 Kotlin은 연결 상대의 호스트 이름(역방향 조회 가능)을, Go는 IP를 쓴다. Caddy 뒤에서는 헤더가 항상 있다. 비교 시험에서 127.0.0.1의 Kotlin 참조는 이름(`localhost`로 보임, 재지 않음)의 것이라, 주소 참조를 행에 남기는 QR 로그인 시나리오는 Caddy처럼 헤더를 보낸다(`S.ForwardedFor`, G6 1단계 CI #127에서 드러남).
3. Kotlin 응답에는 `Date` 헤더가 없고 Go에는 있다(본문·상태 같음).
4. `Content-Type`의 charset이 UTF-8이 아닌 본문: Ktor는 그 charset으로 읽고 Go는 UTF-8로 읽는다.
5. 잘못된 퍼센트 인코딩 경로(`/%zz`)는 Go 표준 서버가 핸들러 전에 평문 400으로 답한다(Kotlin 응답은 확인 안 함).
6. (G5 2단계에서 맞춤) 준비 상태: 두 서버 모두 `WORKER_ENABLED`면 DB와 LISTEN 연결을 함께 보고, 끄면 DB만 본다(`ServerRuntime.ready`). 전달 워커(G5 3단계)와 정기 작업(G6 3단계 앞부분)이 생겨, 그것이 없다던 기동 경고는 없앴다.
7. Ktor가 해석하지 못하는 `Content-Type`(`/`가 없는 `bogus`, `;;`, `/`, `a/b/c`)에 Kotlin은 400 `INVALID_REQUEST`를 내고, Go는 `Content-Type`을 보지 않고 본문을 처리한다(2026-12-21 Kotlin 이미지 실측, `POST /api/v1/account/enroll`). 머리글이 없거나 `text/plain`이거나 모르는 charset(`charset=bogus`)이면 둘 다 본문을 처리한다.
8. 준비 상태의 DB 확인은 Go가 4초에서 끊는다(Compose healthcheck 제한 5초 아래, `internal/server`). Kotlin에는 따로 제한이 없어 Hikari `connectionTimeout`(기본 30초)까지 기다릴 수 있고, 그동안 healthcheck는 5초에 시간 초과로 실패한다.
9. `SUCCESSION_INACTIVE_DAYS`는 Go가 1..106751(약 292년, `time.Duration`의 한계)만 받고 그 밖은 기동을 거부한다. 일수를 Duration으로 바꾸기 전에 검사하므로 큰 음수(`-1000000000`)가 넘쳐 양수로 통과하는 일도 없다. Kotlin(`Int.days`, `Config.kt:89`, 양수 검사 `:50`)은 1..2147483647을 받는다. 운영 값은 기본 30.
10. wire 문자열 이스케이프(SPEC.md 6.3은 `"`·`\`·줄바꿈만 정하고 나머지는 미정): Go(encoding/json, HTML 이스케이프 끔)는 `\b`·`\f`·`\t`·`\r`를 짧게 쓰고, 다른 제어 문자는 `\u00XX`로, U+2028·U+2029는 `\u2028`·`\u2029`로 쓴다. 잘못된 UTF-8은 U+FFFD로 바꾼다. Kotlin의 표기는 확인하지 않았다. 지금 fixture에는 이런 문자가 없고, G7 비교 시험에서 본다.
11. 도메인 함수는 들어온 값의 일관성도 본다. 다음이면 `ErrInvalidInput`으로 거부한다:
    - 전파 후보에 같은 사용자가 둘
    - participation의 `snoozeMinutes`가 5·10·15가 아니거나 scope 값을 모름
    - 본인 상태·게이트의 수나 revision이 음수
    - SNOOZED 본인 상태에 `snoozeUntil`이 없음

    옛 Kotlin도 `Participation` 생성자에서 `snoozeMinutes ∈ {5,10,15}`와 "GROUP scope면 그 종류의 본인 동의 필요"를 검사한다(`Consent.kt:40,42-43`). alarmId·userId가 정규 UUID인지도 본다(`:38-39`).
    Kotlin이 보지 않는 것은 다음이다:
    - 후보 중복(`ActionGate.kt` `plan`은 정렬만 함)
    - `OwnState`·`ActionGate`의 음수 값과 "SNOOZED인데 `snoozeUntil` 없음"(`Member.kt:19-27`, `ActionGate.kt:14-20`, 생성자 검사 없음)

    후보 중복 검사는 SPEC에 없고, Go가 덧붙인 일관성 검사다. 모두 서버 자신의 DB 값이라 정상 경로에서는 나오지 않는다. DB는 횟수를 `CHECK`로 막지만 SNOOZED와 `own_snooze_until`은 묶지 않는다(`V2__core.sql:196-213`). 그래서 운영 데이터를 server-go-plan 4.2에서 대조한다.
12. 반대로 Go `Participation`은 "GROUP scope면 그 종류의 본인 동의 필요"를 어긴 값도 받는다. `check`는 `snoozeMinutes`, scope 값, 음수만 본다. alarmId·userId의 UUID 꼴도 participation에서는 보지 않는다.
    이런 값은 DB(`V2__core.sql:167-168`)와 Kotlin(`Consent.kt:42-43`)이 막는다. 들어와도 판정 결과는 같다. 전파는 행위자의 동의를 scope보다 먼저 봐서 `ACTOR_CONSENT_OFF`가 되고, `SetScope`도 동의를 먼저 봐서 `CONSENT_REQUIRED`가 된다.
13. 기기 이름의 Unicode 판정(`Cc`·`Cf`·`Zl`·`Zp` 거부)은 Go `unicode`(17.0.0)를 쓰고, Kotlin 이미지의 JDK 17은 Unicode 13.0이다. 13.0 뒤에 `Cf`로 생긴 글자(예: U+0890·U+0891, Unicode 14)가 든 이름을 Go는 거부(400 `INVALID_DEVICE_NAME`)하고 Kotlin은 받는다(아직 배정 전 글자로 봄). 표시 이름의 ISO 제어 문자 검사는 범위가 고정이라 같다. 사용자 결정(2026-12-23): Go 동작(Unicode 17.0)을 그대로 쓴다.
14. JSON 문자열의 짝 없는 서로게이트 이스케이프(`"\ud800"`)를 Go 엄격 디코더는 U+FFFD로 바꾸고, kotlinx는 그대로 둔다. 그래서 기기 이름에서 Kotlin은 `Cs`로 거부(또는 이름 없음)하고 Go는 U+FFFD가 든 이름으로 받는다. 계정 표시 이름은 Kotlin이 서로게이트를 검사하지 않아 DB에 `?`로 저장되고 Go는 U+FFFD로 저장된다. 지금 클라이언트는 이런 문자열을 보내지 않는다.
15. 세션 쿠키 값의 디코딩(2026-12-22 비교 시험 `cookie-encoding`, CI #89 실측). 퍼센트 인코딩(`%5F`·`%5f`)은 두 서버 모두 풀어서 인증하고, 큰따옴표로 감싼 값도 둘 다 벗겨서 받는다. 토큰 뒤에 `+`가 붙으면 둘 다 401이다. 다른 것은 잘못된 이스케이프(`%zz`, 끝의 `%`)뿐이다:
    - Kotlin: Ktor `decodeURLQueryComponent`의 `URLDecodeException`을 처리하지 못해 500 `INTERNAL`을 내고 ERROR 로그를 남긴다.
    - Go: 원래 값으로 보고 401 `UNAUTHENTICATED`를 낸다(`url.QueryUnescape` 실패).

    `cookie-malformed-escape/kotlin`·`/go`가 양쪽 응답을 따로 고정한다. 세션 토큰은 base64url이라 정상 클라이언트는 이런 값을 보내지 않는다.
16. Firebase ID 토큰 검증(ADR 0036, `internal/auth/firebase.go`). 검사 순서와 401·503 경계는 Java SDK 9.11.0 소스와 Kotlin `tokenErrorCode`를 따랐고 Go 시험(가짜 키 서버·토큰 엔드포인트·Identity Toolkit)이 고정한다. Java SDK는 키 URL을 바꿀 수 없어 Kotlin과의 비교 시험은 없다. 다음은 같게 하지 않았다.
    - 기동: `FIREBASE_AUTH_EMULATOR_HOST`가 있으면 Go는 기동을 거부한다(SDK는 에뮬레이터 모드에서 kid·alg·서명 검사를 건너뛴다). 프로젝트 ID(`FIREBASE_PROJECT_ID` → 키 파일 `project_id` → `GOOGLE_CLOUD_PROJECT` → `GCLOUD_PROJECT`)가 없을 때도 기동을 거부한다(Kotlin은 기동하고 모든 로그인에 503).
    - 자격 증명: 두 서버 모두 기동할 때 키 파일을 읽는다(Kotlin은 `Application.kt:79` → `Identity.kt:85` `GoogleCredentials.fromStream`). 필수 필드(`type`, 그리고 `client_id`·`client_email`·`private_key`·`private_key_id`)가 없거나 개인 키가 PKCS#8 RSA가 아니면 둘 다 기동하지 않는다(`ServiceAccountCredentials.fromJson`, `OAuth2Utils.privateKeyFromPkcs8`). 다른 점은 셋이다.
      - Go는 Google 기본 universe(`googleapis.com`)의 `service_account` 키 파일만 받는다. 라이브러리는 사용자·외부·가장 자격 증명과 다른 universe도 받는다. 사용자 결정(2026-12-23): 운영 키 파일이 `service_account`인지는 G8 전환 리허설 때 VM에서 `type` 필드만 확인한다. 확인 결과(G8 1부 B, 2026-12-30): `type=service_account`(필드 `project_id`·`private_key`·`client_email`·`token_uri`가 있음). universe 필드(`universe_domain`)는 보지 않았다(스크립트가 묻는 필드가 아님).
      - `token_uri`(Kotlin은 `new java.net.URI(token_uri)`, Go는 `url.Parse` 뒤 http(s) 절대 URL 검사). 2026-12-23 JDK 17.0.19와 Go 1.27.5로 쟀다.
        - 경로에 Java `URI`가 거부하는 글자(`|`, 공백, `{`, `^`, `"`, `` ` ``, `<`, `\` 등)가 있으면 Kotlin만 기동을 거부한다(`URISyntaxException`). Go `url.Parse`는 경로의 이런 글자를 받는다.
        - `token_uri: ""`이면 Go는 없는 것과 같이 보고 기본 URI(`https://oauth2.googleapis.com/token`)를 쓴다. Java는 빈 URI를 그대로 받아 기동하고 첫 토큰 요청에서 실패한다.
        - URI로는 읽히지만 http(s) 절대 URL이 아니면(상대 경로, 다른 scheme, 호스트 없음) Go는 기동을 거부한다. Kotlin은 기동하고 첫 토큰 요청에서 실패한다.
        - Kotlin이 첫 토큰 요청에서 실패할 때의 응답 상태는 재지 않았다. Google이 만든 키 파일의 `token_uri`는 기본 URI다.
      - 개인 키 PEM: 라이브러리(google-http-client 2.2.0 `PemReader`)는 첫 `PRIVATE KEY` 구역을 찾아 읽고 그 앞의 다른 구역은 건너뛴다. Go는 첫 PEM 구역이 `PRIVATE KEY`가 아니면 기동을 거부한다. Google이 만든 키 파일에는 구역이 하나뿐이다.
    - 시간 제한: Go는 키 문서·토큰 엔드포인트·조회 요청마다 연결부터 본문 끝까지 합쳐 20초에서 끊고 503으로 답한다. Kotlin은 키 문서와 OAuth 토큰 교환에 google-http-client `HttpRequest` 기본값(연결 20초, 읽기는 한 번 읽을 때마다 20초)을 쓴다. 토큰 교환은 인증 라이브러리 1.52.0이 요청을 직접 만들어 `FirebaseOptions` 설정이 닿지 않는다. 조회(Identity Toolkit)에는 `FirebaseOptions` 기본값 0(제한 없음, `FirebaseRequestInitializer`)을 쓴다. 그래서 실제로 다른 것은 둘이다. 키 문서와 토큰 교환에서 응답이 조금씩 계속 오면 Kotlin은 20초를 넘겨도 기다리고 Go는 끊는다. 조회는 Kotlin에 제한이 없다.
    - 키 문서를 받은 뒤 읽다가 실패하면(잘못된 인증서 등) SDK는 만료 시각을 먼저 정해 둔 탓에 그때까지 읽은 키만 다음 만료까지 쓴다(그동안 다른 키로 서명된 토큰은 401). Go는 아무것도 남기지 않고 다음 검증 때 다시 받는다(고쳐질 때까지 503). Go는 키 문서를 1 MiB(1,048,576바이트)까지 읽고, 그보다 길면 객체 뒤의 공백 때문이라도 실패로 본다. 객체 뒤에 공백 말고 다른 내용(두 번째 값, 쉼표, 글자)이 있어도 실패로 본다. SDK는 길이 제한이 없고 닫는 중괄호 뒤를 읽지 않는다. 키 값은 PEM `CERTIFICATE`만 읽고, `x509.ParseCertificate`가 Java보다 엄격하다(음수 일련번호 등). Google 문서는 PEM이다.
    - 조회 응답: Go는 `users`의 꼴과 첫 사용자의 `localId`·`disabled`·`validSince`만 읽는다. SDK는 다른 필드(`createdAt`·`providerUserInfo`·`lastRefreshAt`·`customAttributes` 등)의 형이 틀려도 실패(503)하는데, Go는 받는다.
    - 액세스 토큰: 재시도 대기(1·2·4초)에 라이브러리의 10% 흔들림이 없다. 라이브러리는 남은 시간이 3분 45초 이하이면 백그라운드에서 갱신하고, Go는 그 요청 안에서 갱신한다(실패하면 3분 넘게 남은 이전 토큰을 쓴다). 토큰 엔드포인트와 조회의 3xx는 따라가지 않고 503으로 답한다(bearer 토큰이 다른 곳으로 가지 않게).
    - 토큰 JSON은 Go가 `encoding/json`으로 한 번 읽는다. 표준 JSON이 아닌 토큰은 두 서버 모두 키를 받기 전에 401이다(Kotlin은 kotlinx 검사나 SDK 읽기에서). 짝 없는 서로게이트 이스케이프는 14와 같이 U+FFFD가 된다. Google이 서명한 토큰에는 없다. 1024비트 미만 RSA 키는 Go `crypto/rsa`가 검증을 거부한다(Google 키는 2048비트).
17. 시간대 이름: 두 구현의 이름 목록이 다르다(아래 "도메인과 fixture 러너"의 시간대 이름 항목). Kotlin(java.time)만 받는 `SystemV/*` 13개와, Go의 tzdb 목록에만 있는 `EST`·`HST`·`MST`·`ROC`다.
    - **`EST`·`HST`·`MST`·`ROC`: 사용자 결정(2026-12-28)으로, Kotlin을 지울 때(계획서 6절, S10)까지 Go도 쓰기에서 거부한다.** 알람 만들기·고치기·가져오기(`toRule`)와 계정 가입·환경설정의 `displayZoneId`(`writableZone`)가 Kotlin이 쓰기에서 거부할 때와 같은 자리에서 400 `INVALID_REQUEST`를 낸다(`internal/service/zones.go` `zonesRefusedUntilS10`, `TestZonesRefusedUntilS10`). 도메인 `LoadZone`과 읽기는 그대로라, DB에 이미 있는 값은 Go가 읽는다. 비교 시험은 엄격 교차 `zones-refused-until-s10`(계정)과 `alarm-zones-refused-until-s10`(알람)이다. **S10에서 풀 때**: `zonesRefusedUntilS10`과 그 두 사용처를 지우고, 두 시나리오를 Go 단독 시험에서 "받음"으로 바꾼다(계획서 6절 표).
    - 거부하는 이유(롤백 위험, CI #96 실측): Kotlin은 알람을 읽을 때 시간대를 검사한다(`Core.kt:279-283` `toVersion` → `ScheduleRule`의 require, `Schedule.kt:30-34`). 그런 알람이 하나라도 있으면 그 알람의 조회·편집·삭제와 그 사용자의 알람 목록·기기 목록 전체가 400 `INVALID_REQUEST`다(`alarm-zone-unreadable/kotlin`; Go는 모두 200, `/go`). 그룹 알람이면 넓어진다: 그 그룹 멤버 전원의 알람 목록이 400이고(목록은 그룹 알람을 모두 담는다), 기기 목록은 그 알람에 참여한 멤버만 400이다(기기 목록은 참여 알람만 센다, 만든 사람도 참여하지 않았으면 200; `alarm-zone-unreadable-group/kotlin`). Go가 이 이름을 저장한 뒤 Kotlin으로 되돌리면 그 사용자들은 알람을 보지도 지우지도 못한다.
    - **`SystemV/*` 13개(알려진 차이로 남음)**: 계정 `displayZoneId`에서는 Kotlin이 200으로 가입시키고, Go는 400 `INVALID_REQUEST`로 답하고 아무것도 쓰지 않는다(`zone-known/SystemV/*`가 이름마다 고정). Kotlin이 저장한 값은 Go도 그대로 읽고, 그 계정의 로그인과 다른 시간대로의 다시 가입을 받는다(기존 계정이라 저장된 이름은 그대로 남는다, `zone-stored-by-kotlin`). 같은 이름을 Go에 다시 보내면 거부된다(이 차이 그대로). 알람은 만들 때 Kotlin만 201이다(`alarm-zones/*`). Kotlin이 저장한 알람은 Go도 읽고, 목록에 넣고, 다른 시간대로 옮기고, 지운다(`alarm-zone-stored-by-kotlin`, 엄격 교차). 다만 편집은 제목만 바꿔도 일정 전체를 다시 보내므로, Go로 바꾼 뒤에는 그 알람의 이름 바꾸기도 400이고 시간대를 다른 이름으로 바꿔야 고칠 수 있다(`alarm-zone-rename/*`가 Kotlin 200, Go 400을 고정). 처리 방침은 계획서 4.2 4의 리허설 대조 뒤 정한다.
    - 읽기 경로(G4 3단계): 계획·today·ring-plan은 Kotlin `prefs`(`Alarms.kt:477-486`)처럼 렌더링 시간대(쿼리 `displayZoneId`, 없으면 계정의 저장 값)를 `writableZone`으로 검사한다. 그래서 네 이름은 두 서버 모두 400 `INVALID_REQUEST`다(엄격 교차 `plans`·`ring-plan`). `SystemV/*`는 Kotlin이 계정 값으로도 쿼리 값으로도 받아 계획을 내고, 그 시간대의 알람도 계획한다. Go는 셋 다 400 `INVALID_REQUEST`다(Go tzdb 목록에 없어 계획할 수 없음, Kotlin이 읽지 못하는 저장 값에 답하는 것과 같은 자리·코드, `plan-zones/kotlin`·`/go`가 고정). Go의 `EST` 알람은 Go가 계획하고(200), Kotlin은 알람을 읽을 때 400이다(위 롤백 위험과 같음). 그룹 회차 조회도 같은 자리에서 시간대를 검사하고, `SystemV/*` 그룹 알람이 있으면 Go는 400 `INVALID_REQUEST`다(계획과 같음).
    - 울림 보고(G5 1단계): `SystemV/*` 알람의 실행 보고는 Kotlin이 계획으로 확인해 기록하고 그룹 도달을 답한다. Go는 그 알람을 계획할 수 없어 `ignored`로 센다(기록도 도달도 없음). 스냅숏은 두 서버 모두 그 알람을 담는다(버전 정리는 시간대를 읽지 않는다).
    - 회차 행동(G4 3단계 뒷부분): `SystemV/*` 알람의 회차는 Kotlin이 계획해 찾고 행동을 받는다. Go는 그 알람을 계획할 수 없어 회차를 찾지 못하고 404다(`resolve`가 그 알람을 건너뜀, 이미 기록된 회차도 그 알람의 일정으로 확인하므로 404). 서버를 바꾼 뒤 그 알람의 울림에 답하지 못하는 것이라, 처리 방침은 위와 같이 리허설 대조 뒤 정한다.
18. 시각·날짜 표기(kotlinx-datetime 0.6.2, 2026-12-23 JVM 실측): 가져오기의 `effectiveAt`(instant)과 일정의 `startDate`·`endDate`(날짜)를 kotlinx는 Go보다 넓게 받는다. instant: 소문자 `t`·`z`, 시만 있는 오프셋(`+09`), 초가 있는 오프셋(`+09:00:00`), 부호 있는 연도(`-0001`, `+10000`). 날짜: `0000-01-01`, `-0001-01-01`, `+10000-01-01`. Go(`api.InstantIn`·`api.LocalDate`, SPEC.md 2.3 표기)는 400이다. 그 밖의 거부(초 없음, `+0900`, 소수 10자리, 쉼표 소수, `24:00`, `:60`, 없는 날짜, 부호 없는 5자리 연도 등)는 같고, 오프셋 한도 ±18:00은 Go도 kotlinx처럼 둔다(`+18:01` 거부). 클라이언트는 정규 표기만 보낸다. **사용자 결정으로 수용(2026-12-28)**: Go 동작을 그대로 두고, 비표준 시각·날짜 표기는 400이다. 계획·ring-plan의 `from`·`to` 쿼리(`Routes.kt:213` `instantParam`, 400 `INVALID_FROM`·`INVALID_TO`)도 같다.
19. `GET /today`의 같은 시각: Kotlin은 참여 알람을 DB가 돌려준 순서(`id IN (…)`, `ORDER BY` 없음)로 펼친 뒤 `plannedAt`으로만 안정 정렬한다(`Alarms.kt:614-619`). Go도 같은 방식이다(`id = ANY(…)`, `ORDER BY` 없음). 그래서 같은 시각의 회차 순서는 두 서버 모두 DB 행 순서이고, 같다는 보장은 없다(작은 표는 둘 다 물리 순서). `/plan`·`/ring-plan`은 알람 ID로 다시 정렬하므로 순서가 정해진다(`Plans.kt:59-61`). 비교 시험 `plans`는 가져오기로 넣은 세 알람(같은 시각)의 순서가 두 서버에서 같은지 본다. 기록(`GET /history/me`)과 그룹 회차 조회도 같다: 기록은 회차를 `id IN (…)`(Go `id = ANY(…)`)으로 읽어 `plannedAt` 내림차순으로 안정 정렬하고(`Alarms.kt:705`), 그룹 회차 조회는 그룹 알람을 `ORDER BY` 없이 읽어 펼친 뒤 `plannedAt`으로 안정 정렬한다(`Alarms.kt:676-678`, `Core.kt:339`). 그래서 같은 시각의 두 회차 순서는 두 서버 모두 DB 행 순서다(G4 3단계 뒷부분 시나리오에서는 같았다). 스냅숏(G5)도 같다: 멤버십(그룹 목록)·알람·삭제 표지를 `ORDER BY` 없이 읽는다(`Sync.kt:118-140`, Go도 `ORDER BY` 없음).
20. 이벤트 스트림 한도(`GET /events`, G5 2단계): Kotlin은 전체 한도(200)에 걸리면 사용자 수를 올리지 않고(`||` 단락) 내리기만 한다(`Routes.kt:606-607`). 그래서 전체 한도에 걸릴 때마다 그 사용자의 수가 하나씩 줄어, 나중에 그 사용자가 3개를 넘게 열 수 있다. Go는 올린 수만 내린다(`hub.Open`, `TestOpenLimits`). 전체 200은 비교 시험으로 만들지 않았다.
21. 이벤트 스트림과 종료·끊김(G5 2단계):
    - 종료: Go는 SIGTERM 때 열린 스트림을 바로 끝낸다(`http.Server.RegisterOnShutdown`, `TestServeWorkerStreams`). Kotlin은 Netty `stop(1_000, 10_000)`이 10초까지 기다린 뒤 끊는다(`Application.kt` main). 클라이언트는 어느 쪽이든 다시 연결한다.
    - 클라이언트가 떠나면 Go는 요청 context로 바로 알고 슬롯(사용자마다 3)을 돌려준다. Kotlin은 다음 쓰기(늦어도 15초 heartbeat)에서 알아챈다고 본다. 재지 않았다. 그래서 비교 시험은 닫은 뒤의 슬롯 반환을 시험하지 않는다.
    - 연결은 살아 있는데 읽지 않는 클라이언트(죽은 폰, TCP 창이 참, G5 2단계 리뷰): 두 서버 모두 쓰기 하나가 10초 막히면 연결을 끊어 슬롯을 돌려준다. Kotlin은 Ktor Netty 기본값 `responseWriteTimeoutSeconds = 10`(`NettyApplicationEngine.kt:79`)으로 연결마다 `WriteTimeoutHandler(10)`가 붙는다(`NettyChannelInitializer.kt:282`, Ktor 3.3.0 소스로 확인, 실측 안 함). Go는 프레임 쓰기와 flush마다 `SetWriteDeadline`으로 10초를 준다(`frameWriteTimeout`, `TestStalledStreamsGiveSlotsBack`). 재는 단위가 조금 다르다: Netty는 쓰기 요청 하나가 끝날 때까지, Go는 쓰기 호출 하나(버퍼를 넘친 쓰기나 flush)가 끝날 때까지다. 스트림이 아닌 응답에는 Go에 쓰기 기한이 없다(서버 전체 `WriteTimeout`은 스트림과 QR 긴 대기 때문에 두지 않음). Kotlin은 모든 응답에 같은 10초가 걸린다. 짧은 JSON 응답은 커널 버퍼에 들어가므로 차이가 드러날 일은 드물다.
    - 응답을 시작한 뒤의 오류(예: 스트림 도중 `event_floor`가 커서보다 커져 `page`가 410을 던짐): Go는 연결을 닫고 `*httpx.Error`라 로그를 남기지 않는다(DB 오류는 ERROR 로그). Kotlin은 ERROR 로그를 남긴다(CI #113 비교 시험의 Kotlin 로그로 확인): Ktor의 `200 OK: GET - /api/v1/events`와 `ApiException: FULL_SYNC_REQUIRED`, 이어 `unhandled ... JobCancellationException`. Kotlin이 그 뒤 연결을 어떻게 닫는지는 재지 않았다. 스트림 도중 floor를 올리는 것은 G6의 동기화 세대 명령뿐이다.
    - 종료 때의 로그: Kotlin은 서버를 멈출 때 아직 돌던 스트림마다 `unhandled ... JobCancellationException` ERROR를 남긴다(같은 로그, 시나리오 사이 서버를 멈출 때). 비교 시험은 클라이언트 쪽에서 스트림을 닫은 뒤 서버를 멈추므로, 이 줄은 위 항목의 추정(Kotlin은 다음 쓰기에서야 알아챔)과 맞는다. Go는 남기지 않는다(`go.log`에 ERROR 0줄). 배포 때 Kotlin 로그의 ERROR는 이 때문일 수 있다.
    - 구독 시점: Kotlin은 응답을 시작한 뒤 코루틴으로 사용자·기기 샤드를 구독해(`SharedFlow`, 재생 없음) 그 사이의 깨우기를 놓칠 수 있다. Go는 응답 전에 구독한다. 첫 반복이 로그를 읽으므로 이벤트는 어느 쪽도 놓치지 않고, 그 사이의 기기 힌트만 Kotlin이 놓칠 수 있다. 그룹 샤드는 두 서버 모두 첫 세션 확인 뒤에 따른다.
22. 전달 워커의 보내기 제한 시간(G5 3단계, 소스로 확인, 재지 않음): Kotlin은 `withTimeoutOrNull(10초) { withContext(IO) { send } }`로 감싸지만(`Worker.kt` process), FCM 송신은 블로킹 호출이라(`FcmPushSender`: `withContext(Dispatchers.IO) { messaging.send(fcm) }`) 취소가 그 호출을 끊지 못한다. 그래서 `TIMEOUT`은 그 호출이 끝난 뒤에야 기록되고, SDK의 HTTP 제한 시간이 실제 상한인데 우리 설정은 `FirebaseOptions` 기본값 0(제한 없음, 9.11.0 jar의 `Builder()`로 확인)이다. 그동안 lease(30초)가 끝나면 다른 pass가 같은 행을 다시 보낼 수 있다(기기는 eventId로 중복을 버린다). Go는 송신기에 context를 넘겨 10초에 끊고 `TIMEOUT`으로 친다(`TestSendTimeout`). 3단계 뒷부분에서 FCM 송신기가 생겨 실제로 드러난다(ADR 0039: Go도 보내기마다 10초, SDK 자체 재시도는 끄고 Java SDK의 재시도를 그 10초 안에서 한다).
23. FCM 송신(G5 3단계 뒷부분, ADR 0039). URL, FCM이 따르는 헤더(`Authorization`, `X-GOOG-API-FORMAT-VERSION`, `x-goog-user-project`), 본문, 답마다의 요청 수와 분류는 같다(비교 시험 `push-fcm`, `push-group`의 HIGH 명령). 다음은 같게 하지 않았다.
    - 요청의 나머지 헤더: 클라이언트 이름·판(`User-Agent`, `X-Firebase-Client`는 `fire-admin-java/9.11.0`과 `fire-admin-go/4.23.0`, Go만 `x-goog-api-client`), 압축 제안(`Accept-Encoding`), `Content-Type`의 `charset=UTF-8`(Java만). 비교 시험은 이 헤더를 빼고 비교하고, 이 목록 밖의 헤더가 생기면 실패한다(`parity/fcmwire.go`).
    - 액세스 토큰 캐시: Go는 검증기와 FCM이 따로 두고(같은 키, 같은 규칙), Kotlin은 `GoogleCredentials` 하나를 함께 쓴다. 토큰을 받는 횟수만 다르다.
    - 응답 본문: Go는 1MiB까지 읽고 넘으면 Retry `FCM_ERROR`다. Java는 상한이 없다.
    - 리디렉션: google-http-client는 3xx에 `Location`이 있으면 따라가고(303은 GET), Go는 따라가지 않고 그 답을 분류한다(Retry `FCM_ERROR`). FCM은 리디렉션을 쓰지 않는다. `Location`이 없는 302는 둘 다 `FCM_ERROR`(비교 시험).
    - FcmError detail의 `errorCode`가 문자열이 아니면 Java는 `getMessagingErrorCode`의 `ClassCastException`이 `safeParse` 밖에서 나서(바이트코드로 확인, 재지 않음) `FcmPushSender`를 빠져나가고, 그 pass가 실패한다(행은 lease가 끝난 뒤 다시 꺼냄). Go는 코드 없음(Retry `FCM_ERROR`)이다. 2xx 본문의 `name`이 문자열이 아닌 값(객체·배열)일 때도 Java 파서는 검사 예외가 아닌 예외로 같은 길을 가고(바이트코드로 확인, 재지 않음), Go는 Retry `FCM_ERROR`다. FCM이 보내지 않는 본문이다.
    - 재시도를 모두 쓴 뒤의 401: Java는 마지막 시도가 401이어도 토큰을 새로 받고(`HttpCredentialsAdapter`가 먼저 돈다) 그 결과와 상관없이 그 답으로 끝내고, Go는 새로 받지 않고 끝낸다. 보낸 요청과 분류는 같다.
    - 프로젝트 ID가 없으면(키 파일에도 `GOOGLE_CLOUD_PROJECT`류에도 없음) Go는 기동을 거부하고(`PUSH_SENDER=fcm: …`), Kotlin은 첫 보내기에서 실패한다.
    - 비교 시험에서 Kotlin은 고정 액세스 토큰(`GoogleCredentials.create(AccessToken)`)을 써서 토큰을 새로 받을 수 없다. 그래서 401은 `invalid_token`이 없는 Bearer challenge와 함께만 비교하고, challenge 없는 401(둘 다 토큰을 새로 받아 다시 보냄)은 Go 단위 시험(`TestFCMClassify`)만 본다.
24. QR 로그인 긴 대기와 서버 종료(G6 1단계, Kotlin은 소스로 확인, 재지 않음): Go는 종료할 때 기다리는 `GET /pairings/{id}`를 바로 풀어, 그때 읽은 상태로 답한다(`StopPairingWaits`, `TestPairingWaitsStop`). Kotlin은 `server.stop(1_000, 10_000)`(`Application.kt:166`)이라 남은 요청을 그 제한 안에서 끊는다. PC는 어느 쪽이든 다시 읽는다. Go가 대기를 그대로 두면 최대 25초 대기가 종료 제한 10초(`shutdownTimeout`)를 넘어 Shutdown이 실패한다.
25. Firebase 계정 삭제(G6 2단계, ADR 0039 덧붙임). URL, Identity Toolkit이 따르는 헤더(`Authorization`, `Content-Type`의 미디어 타입, `x-goog-user-project`), 본문 `{"localId":…}`, 답마다의 요청 수와 작업 결과는 같다(비교 시험 `auth-deletion`). 다음은 같게 하지 않았다.
    - 요청마다 20초(검증기의 `auth.API` 클라이언트, 알려진 차이 16의 계정 조회와 같음). Java는 `FirebaseOptions` 기본값 0(제한 없음)이다. 정기 작업은 그동안 기다린다.
    - 요청의 나머지 헤더: 클라이언트 이름·판(`User-Agent`, `X-Client-Version`은 `Java/Admin/9.11.0`과 `Go/Admin/4.23.0`, Go만 `x-goog-api-client`), `Accept-Encoding`, `Content-Type`의 `charset=UTF-8`(Java만). 비교 시험은 이 헤더를 빼고 비교하고, 목록 밖의 헤더가 생기면 실패한다(`identityIgnored`).
    - 응답 본문: Go는 1MiB까지 읽고 넘으면 실패(다음 정기 작업이 다시)다. Java는 상한이 없다. Java는 응답 `Content-Type`의 charset으로 읽고 Go는 UTF-8로 읽는다(FCM도 같음). Jackson의 읽기 한도(`StreamReadConstraints`, 중첩 1000단 등)는 옮기지 않았다. Identity Toolkit이 보내지 않는 본문이다.
    - 리디렉션: google-http-client는 `Location`이 있는 3xx를 따라가고, Go는 그 답을 분류한다(실패). `Location` 없는 302는 둘 다 실패(비교 시험).
    - subject가 비었거나 128자를 넘으면 Go SDK는 보내지 않는다(`validateUID`, 실패와 경고 로그). Java는 빈 값만 거부하고 긴 값은 보낸다. subject는 검증한 ID 토큰의 `sub`(1~128자)라 닿지 않는다.
    - 재시도를 모두 쓴 뒤의 401과 액세스 토큰 캐시는 23과 같다. Kotlin은 검증기·FCM·삭제가 `GoogleCredentials` 하나를, Go는 검증기와 삭제가 한 `auth.API`의 토큰을, FCM이 따로 둔다.
    - 비교 시험의 Kotlin은 고정 액세스 토큰이라, challenge 없는 401(둘 다 토큰을 새로 받아 다시 보냄)은 Go 단위 시험(`TestFirebaseAdminDeleteUser`)만 본다.
26. 정기 작업의 로그(G6 3단계 앞부분). Kotlin은 실행마다 `housekeeping {바뀐 수} worker[전달 워커 누적 수] sse=연결 수`를 한 줄로, Go는 slog `housekeeping`에 `changed`(바뀐 수 `이름=수` 목록)와 `sse`를 남기고 전달 워커의 누적 수는 넣지 않는다. 봉인 줄(`housekeeping sealed N legacy receipts`와 Go `housekeeping sealed legacy receipts count=N`), 실패 줄(`housekeeping failed`)도 모양만 다르다. 원장 파일의 줄은 같다(비교 시험 `housekeeping-journal`). 다만 문자열 이스케이프는 10과 같아서, 원장에 쓰는 값(UUID, 종료 이유 같은 서버가 정한 이름)에 제어 문자가 없는 한 차이가 드러나지 않는다.
27. 운영 명령(G6 3단계 뒷부분). 명령줄의 메시지, 로그 줄의 수, DB와 원장 폴더에 남기는 것은 같다(비교 시험 `ops-*`). 다음은 같게 하지 않았다.
    - 스키마: Kotlin `reapply-revocations`는 먼저 migrate하고, `unseal-receipts`·`start-sync-generation`은 DB를 그대로 연다. Go는 셋 다 V13인지 확인하고 아니면 1로 끝난다. 마이그레이션은 `migrate` 서비스가 한다(사용자 결정 2026-12-29, 계획서 4.2 7).
    - 남는 인자: Kotlin은 `unseal-receipts` 뒤의 인자와 `reapply-revocations`의 두 번째 디렉터리부터를 무시한다. Go는 `start-sync-generation`처럼 거부한다(2로 끝남, `usage: unseal-receipts (no arguments, got N)`, `usage: reapply-revocations <journal-dir> (one journal directory, got N)`).
    - 없는 폴더: Kotlin `readJournal`은 없는 폴더에서 아무것도 읽지 않고(`entries=0`), `start-sync-generation`은 폴더를 만들어 세대를 적는다. Go는 둘 다 1로 끝난다. 복구 때 틀린 경로면 철회를 하나도 적용하지 않거나 진짜 원장 폴더에 세대가 남지 않기 때문이다.
    - 원장의 읽을 수 없는 줄: 위 'G6 3단계 뒷부분'의 잘린 줄 규칙. Kotlin은 명령 전체가 실패한다.
    - 원장 값의 꼴: Go는 UUID를 정규 36자로만 받고(Java `UUID.fromString`은 더 너그럽다, 받지 못한 항목은 건너뜀). 건너뛸 때 그 항목의 seq와 종류만 경고로 남기고 값은 적지 않는다(`userId`·`subjectId`, Owner 선택의 `successor=`면 자동 규칙으로 넘긴다고 경고. Kotlin은 말없이 건너뛴다), 수는 엄격 디코더의 꼴만 받는다(따옴표 안의 수, 지수 표기는 그 줄을 읽을 수 없음). `sync-generation` 기록은 ASCII 숫자만 받는다(Kotlin `toLongOrNull`은 다른 Unicode 숫자도 받는다). 원장과 기록은 서버가 쓴 것이라 이 꼴은 생기지 않는다.
    - 끝 상태와 오류: Kotlin의 명령줄 거부는 처리되지 않은 `IllegalArgumentException`이라 스택과 함께 1로 끝난다. Go는 메시지만 stderr에 찍고 2로 끝난다. 실패 로그는 운영자가 읽을 오류(원장 파일·줄, 폴더, 세대 범위)만 글자 그대로, 나머지는 다른 로그처럼 가린다.
    - 세대 파일: Go는 이름을 바꾼 뒤 폴더도 fsync한다.
    - 시간: Kotlin은 `Clock.System`, Go도 실제 시계다. 같은 명령의 시각은 한 번 정해 그 실행 전체에 쓴다(Kotlin `reapply`의 `now`와 같음).

## 도메인과 fixture 러너 (G2)

- `internal/domain`은 `shared/fixtures/SPEC.md`와 fixture를 보고 새로 썼다. 동결 Kotlin은 동작 확인용으로만 읽었다. 잘못된 입력은 `ErrInvalidInput`을 감싼 오류로 거부하고(HTTP 400 자리), 러너는 그 오류만 입력 거부로 인정한다(다른 오류·panic은 실패).
- 러너 `conformance_test.go`(`package domain_test`, 공개 API만 씀)는 fixture 디렉터리를 바이트 그대로 읽고(`LARMU_FIXTURES`로 바꿀 수 있음), `fixture-manifest.json`과 스위트 목록을 대조하고, 섹션마다 판정한 항목 수를 센다(SPEC.md 7.1). 판정 값을 읽는 도우미는 러너 자체 것이다(도메인의 파서·표기 함수에 기대지 않음).
  판정 키도 엄격하다: 항목·객체 섹션·매개변수에서 읽지 않은 키, 모르는 섹션·`op`·`kind`는 실패다(SPEC.md 7.1-5 권장). 빈 섹션(빈 배열·빈 객체, 7.1-3)과 모르는 열거 입력(승계 `role`, effect `type` 등, 7.1-5)도 실패다.
- 적용 범위는 SPEC.md 7.4 서버 열이다. `sha1`(UUIDv5가 쓰는 `crypto/sha1`)과 `stringEscaping`(Go raw string)도 적용한다. 건너뛰는 것은 모두 기기 쪽이고, 이유는 매니페스트에 있다: memberReducer `scenarios`·`revokedRedelivery`(기기 이벤트 재생), consent `localConsent`(기기 사본), protocol `forwardCompat`·`validator`·`leftGroup`(받는 쪽), revision `alarmSequences`, sound `resolve`·`resourcePath`, 그리고 draft·merge·reconcile·reconsent·recovery·sunTimes.
- 2단계(서버 행동, SPEC.md 4.2·5.2~5.4·6.3):
  - memberReducer `serverView`는 실제 투영 함수 `ProjectMember`(확정 본인 상태 + 적용된 effect)를 부른다(SPEC.md 8 권장).
  - snoozeGate: `RemoteSkip`·`OwnAllowed`, 본인 행동 수락 `AcceptOwnAction`. 러너는 fixture가 적은 필드에 더해, 수락이 아니면 본인 상태·게이트가 그대로인지, 수락이면 `actionAt = clientActionAt`·`lastActionId = actionId`인지, 입력 게이트를 바꾸지 않는지 본다(5.2).
  - consent: `Participation.SetAllow`·`Revoke`·`SetScope`, 전파 `FanOutGroupAction`, `ViewResponse`, `ViewGroup`. 러너는 effectId를 도메인과 따로 쓴 UUIDv5(`crypto/sha1`, namespace는 SPEC.md 2.6 값)로 다시 계산해 비교하고, 입력 후보의 게이트가 바뀌지 않는지도 본다. consentMatrix 96조합은 같은 `FanOutGroupAction`으로 판정한다(5.4 고정 입력).
  - protocol: 봉투·본문 인코딩(PRD 7.3 순서, null 생략)과 엄격 디코딩, FCM data·크기(`FCMSize`, 한도 판정은 `FitsFCM` 하나), 큰 봉투를 `SYNC_FETCH_HINT`로 바꾸는 `ForRecipient`, `Priority`, `DecodeActionRequest`. 러너는 FCM 크기를 자기 방식(encoding/json으로 쓴 길이)으로도 재고, 행동 요청은 같은 텍스트를 직접 읽어 필드마다 비교한다. 본문 codec은 fixture에 있는 `ALARM_UPSERT`·`STOP_OCCURRENCE`·`SYNC_FETCH_HINT`만 있다. 나머지 PRD 7.3 type은 그것을 보내는 라우트와 함께 G4·G5에서 더한다.
  - **fixture가 가르지 못하는 SPEC 규칙**: 변이 확인에서 fixture만으로는 살아남은 것들이다. 같은 결과를 내는 사례만 있거나 경계 사례가 없어서다. 이 규칙들은 SPEC 문장대로 Go 단위 시험에 적었다(`rules_test.go`, `protocol_test.go`). 옛 Kotlin도 같게 읽는다(`ActionGate.kt:82,92-93,100,172-182`, `Consent.kt:97-99`). 공통 fixture로 옮기면 모든 러너가 판정한다.
    - 오프라인 행동은 정확히 30일 전이나 정확히 5분 앞서도 받는다.
    - 해제된 상태의 스누즈는 낡은 base여도 `REVISION`이 아니라 `TERMINAL`이다.
    - 본인 스누즈 수락 때 `remoteSnoozeCount`는 게이트 값이다.
    - 개인 알람의 GROUP scope는 동의가 없어도 `PERSONAL_SELF_ONLY`다.
    - 전파 없음 이유 8개의 순서.
    - effect TTL은 만료를 넘지 않는다.
    - 대상은 입력 순서와 상관없이 userId 순서다.
    - 큰 명령이 hint가 될 때 effect·origin·source·동의 epoch·effectiveAt·expiresAt을 떼고 나머지는 그대로 둔다.
    - 서버 디코더는 모르는 필드, 중복 키, 뒤에 붙은 데이터, 채널과 type의 불일치, 수로 쓴 64비트 값, 대문자 `actionId`를 거부한다.
- **tzdb 출처와 버전**: `time.LoadLocation`은 이름마다 `$ZONEINFO`(디렉터리나 비압축 zip) → 시스템 디렉터리(`/usr/share/zoneinfo/` 등) → `time/tzdata` 내장본(Go 1.27.5 = 2026c) 순으로 찾고, 처음 찾은 곳의 것을 쓴다(`time.LoadLocation`·`time/tzdata` 문서). 그래서 내장본 임포트만으로는 버전이 고정되지 않고, 한 프로세스에서 출처가 섞일 수도 있다.
  Go는 이름이 있어도 읽지 못하거나 TZif로 해석하지 못하는 출처(깨진 파일, 압축된 zip 항목, 파일 자리의 디렉터리)는 조용히 건너뛰고 다음 출처를 쓴다(Go 1.27.5 `src/time/zoneinfo.go` `LoadLocation`, `zoneinfo_read.go` `loadLocation`).
  러너(`conformance_tzdb_test.go`)는 이름이 있는지가 아니라 **실제로 읽힌 데이터**로 판정한다. 도메인에 넘긴 시간대마다 다음을 한다:
  - Go와 같은 순서와 같은 읽기(`.zip`으로 끝나면 stored 항목만, 아니면 `디렉터리/이름`)로 후보 출처의 바이트를 읽고, `time.LoadLocationFromTZData`로 해석해 Go가 쓸 첫 출처를 정한다.
  - 그 앞의 출처가 이름을 가졌는데 Go가 건너뛸 꼴이면 실패한다(조용한 대체를 통과로 보지 않는다).
  - 정한 출처의 데이터와 `domain.LoadZone`이 실제로 돌려준 위치를 1900~2100년 구간 목록(`ZoneBounds`로 시작 시각·약어·오프셋·DST)으로 비교해 같아야 한다.
  - 내장본의 바이트는 `src/time/tzdata/zzipdata.go`가 GOROOT의 `lib/time/zoneinfo.zip`을 옮긴 것(`cmd/dist/buildgo.go` `mktzdata`)이라, `VERSION`이 이 바이너리의 `runtime.Version()`과 같은 GOROOT의 zip에서 읽는다.
  모든 시간대가 한 출처에서 와야 하고, 그 출처의 버전을 알아야 하며 2025b 이상이어야 한다. 버전은 디렉터리면 `tzdata.zi` 첫 줄(`# version 2025b`)이다. 이때 그 `tzdata.zi`가 쓰인 시간대와 `America/Coyhaique`를 `Z`/`L` 줄로 담고 있어야 한다. Go의 zip과 내장본이면 GOROOT `lib/time/update.bash`의 `DATA=`다. 2025b 이상이라는 출처는 2025b에 생긴 `America/Coyhaique`를 읽을 수 있는 TZif로 가져야 한다.
  **판정할 수 없는 것**: 디렉터리의 TZif 파일이 그 `tzdata.zi`의 버전으로 컴파일됐는지는 확인하지 못한다(zic를 다시 구현해야 함). 다른 버전의 진짜 `tzdata.zi`를 옆에 둔 디렉터리는 그 버전으로 판정된다. 데이터가 바이트까지 같은 두 출처는 Go의 순서로만 가른다.
  디렉터리의 파일은 Go `readFile`처럼 10 MiB(`maxFileSize = 10 << 20`)까지만 읽는다. 이보다 크면 Go는 오류로 보고 다음 출처로 넘어가므로 러너는 실패로 판정한다(Go 1.27.5로 확인: 정확히 10 MiB는 그 파일을 쓰고, 1바이트 더 크면 다음 출처를 쓴다). zip 항목에는 Go도 이 상한을 두지 않는다.
  `tzdbcheck_test.go`가 일부러 깨뜨린 출처로 이 판정을 시험한다. 깨뜨린 경우는 리뷰 재현(유효한 TZif 없음 + `tzdata.zi` `2026c`만), 잘린 TZif, 10 MiB를 넘는 파일, 빈 시스템 디렉터리, 파일 자리의 디렉터리, 압축 zip, 버전 줄만 있는 `tzdata.zi`, 섞인 출처, 2024a, `America/Coyhaique` 없음, 릴리스 꼴이 아닌 버전, Go 것이 아닌 zip, 도메인 데이터와 출처 데이터 불일치, 다른 Go의 GOROOT이다. 내장본, Go zip, 정확히 10 MiB인 파일, 완전한 디렉터리, 이름이 없어 시스템 디렉터리로 넘어가는 경우는 통과해야 한다. 이 시험은 Go의 zip이 없으면 건너뛰지만, `CI`가 설정된 환경에서는 실패한다. CI는 `-v`로 따로 한 번 더 돌려 경우마다 로그에 남긴다.
  CI는 러너를 시스템 tzdb와 Go의 zip(`ZONEINFO=$(go env GOROOT)/lib/time/zoneinfo.zip`)으로 두 번 돌린다. 운영 이미지는 그 Go의 zip을 쓴다(ADR 0042, 2026-12-30 사용자 결정, 아래 'G8 1부').
- **시간대 이름**(SPEC.md 5.7 유효한 규칙: 시간대 DB가 아는 정규 IANA 이름): `LoadZone`은 `zonenames.go`의 목록에 있는 이름만 받는다. 목록은 `go generate`(`zonenames_gen.go`)가 Go 1.27.5의 `lib/time/zoneinfo.zip`(tzdb 2026c, Zone과 `backward` 링크)에서 만들고 `Factory`·`GMT+0`·`GMT-0`을 뺀 595개다. 2025b 시스템 tzdb의 이름 집합과 같다. `zonenames_test.go`가 목록과 GOROOT의 zip을 대조한다(Go를 올리면 다시 생성).
  그래서 `""`·`Local`·`localtime`·`posixrules`·`right/…`·`posix/…`·`UTC+09:00` 같은 오프셋 꼴·대소문자가 다른 이름·경로 꼴(`/Asia/Seoul`, `Asia/../Asia/Seoul`)·`zone.tab` 같은 파일 이름은 거부된다.
  옛 Kotlin(`Schedule.kt:30-34`: 첫 글자 영문자, `^(UTC|GMT|UT)[+-]` 아님, `TimeZone.of(id).id == id`)과는 Java tzdb의 이름 집합 차이만큼 다르다(Java 17, tzdb 2026a로 비교):
  - Kotlin만 받는 것: `SystemV/*` 13개. tzdb에는 없는 이름(Java가 옛 호환으로 남김)이라 Go는 거부한다.
  - Go 목록에만 있는 것: `EST`·`HST`·`MST`·`ROC`. tzdb `backward`의 링크인데 Java의 tzdb 컴파일러가 제외 목록으로 뺀다(`EST`·`HST`·`MST`는 `ZoneId.SHORT_IDS`로 따로 다룬다). `LoadZone`(도메인, fixture 러너, 읽기)은 받지만, 서버의 쓰기는 S10까지 거부한다(알려진 차이 17, 2026-12-28 사용자 결정).
  - `GMT+0`·`GMT-0`은 Kotlin도 오프셋 꼴로 거부하고, `Factory`는 둘 다 거부한다.
  - Go 목록은 생성한 tzdb에 묶인다. 그 뒤 tzdb에 새 이름이 생기면 시스템 tzdb가 알아도 Go를 올려 다시 생성할 때까지 거부한다.
- **시각 표기**: `ParseInstant`(SPEC.md 2.3)는 오프셋을 RFC 3339 범위(시 00~23, 분 00~59)로만 받는다. `+24:00`·`+09:60`은 거부한다. 러너의 시각 읽기도 같다. 이 거부는 Go 단위 시험(`TestInstantText`)만 확인하고, 공통 fixture는 아직 없다.
- 벽시계 → instant(SPEC.md 2.4)는 `time.Date`가 틈·겹침에서 고르는 쪽을 보장하지 않으므로 `ZoneBounds`로 시간대 구간을 직접 훑는다.
- `domain.ParseDecimal`은 `httpx.ParseDecimalLong`과 같은 규칙이다. 도메인이 HTTP 패키지에 기대지 않게 따로 두었고, 라우트가 생기는 G3에서 한쪽으로 합친다.

## G2~G7에서 다룰 항목

G1에는 해당 DTO·마이그레이션이 없어 지금은 동작에 영향이 없다. 그 단계에서 확인한다.

- (G4 1단계에서 맞춤) 중복 키의 값이 객체·맵이면 encoding/json은 앞 값에 합치는데 kotlinx는 마지막 값으로 바꾼다. 이제 엄격 디코더가 디코딩 전에 객체마다 앞 멤버를 지워 마지막 값 하나만 남긴다(`httpx.lastWins`, `TestDecodeStrictRepeatedMemberKeepsLastWhole`, 비교 시험 `imports`의 `alarms` 두 번). 앞 값도 kotlinx처럼 디코딩해 타입에 맞지 않으면 거부한다(1단계 반려, 위 "Kotlin 서버와 맞춘 것"의 엄격 JSON).
- `any`(interface) 필드의 수는 float64로 읽혀 2^53을 넘는 정수가 바뀐다. 요청 DTO에는 `any` 대신 구체 타입이나 `json.RawMessage`를 쓴다.
- 세션 시작 매개변수: pgJDBC는 시작 메시지에 `client_encoding=UTF8`, `DateStyle=ISO`, `TimeZone`(JVM 기본 시간대) 등을 넣는다. `application_name`은 시작 메시지에 넣지 않고, 인증과 연결 설정이 끝난 뒤 초기 쿼리에서 `SET application_name`으로 정한다(`ApplicationName`이 없으면 `PostgreSQL JDBC Driver`; pgjdbc REL42.7.5 `ConnectionFactoryImpl.java` L383 시작 메시지, L925 초기 쿼리). Go는 `user`·`database`·`default_transaction_isolation`과 `JDBC_URL`이 정한 것만 보낸다(서버 기본값을 따름). G3 1단계의 SQL은 시각을 모두 `timestamptz` 값으로 주고받고 문자열로 바꾸지 않아 세션 시간대·날짜 형식의 영향을 받지 않는다(비교 시험의 DB 덤프는 자기 연결에서 `TimeZone=UTC`). 그런 SQL이 생기면 그때 맞춘다.
- `CheckSchema`는 `version IS NOT NULL`인 행만 본다. 반복 마이그레이션(`R__`, version NULL)의 실패 기록은 놓친다. 지금 `R__` 파일은 없고, 생기면 확인 범위를 넓힌다.
- (G4 3단계에서 맞춤) 행동 요청: 라우트는 `DecodeActionRequest` 대신 `api.OccurrenceActionRequest`를 엄격 디코딩하고(Kotlin `OccurrenceActionRequest`와 같은 필드, `snoozeUntil`만 선택), `actionId`의 정규 소문자 UUID 검사는 Kotlin처럼 속도 제한 뒤에 한다(`Actions.kt:197-201`, `service.Act`). 그래서 속도 제한에 걸리면서 `actionId`도 잘못된 요청은 두 서버 모두 429다(비교 시험 `actions`, 계획서 3.2 8). 웹 세션의 SELF 한정과 같은 `actionId` 반복 처리도 Kotlin 순서대로 라우트와 `Act`가 한다. `DecodeActionRequest`는 fixture 러너(protocol `actionRequests`)만 쓴다.
- (G4 3단계에서 맞춤) 비교 시험 정규화의 UUIDv5 재계산: 이제 실행에 나온 알람 ID × schedule version × 초 단위로 떨어지는 시각으로 회차 ID 이름을, 행동 ID × 사용자 ID × `DISMISS`·`SNOOZE`로 effect ID 이름을 만들어 후보에 더한다(`parity/normalize.go` `harvest`·`derivedNames`, `TestRenderRecomputesOccurrenceAndEffectIDs`). 행 정렬 키도 다시 계산한 이름을 쓴다. 아래는 그 전의 기록이다. 지금 후보 이름은 실행에 나온 문자열과 별칭 값, `uuid:문자열` 조합뿐이다. 실제 회차 ID의 이름 `<alarmId>|<scheduleVersion>|<plannedAt>`(SPEC.md 3.3)과 effect ID의 이름 `<originActionId>|<targetUserId>|<type>`은 후보에 없어서, 두 서버가 같은 회차 ID를 만들어도 원래 값 그대로 남는다. 그 값은 실행마다 다른 알람 ID에서 나오므로 K와 G가 다르게 보인다(맞는 ID도 차이로 판정). 회차가 생기는 G4에서 이 꼴의 이름을 후보에 더하고, 합성 입력 시험을 함께 넣는다. (G4 3단계 뒷부분) 다시 계산한 ID가 경로·해시 입력·감사 참조 안에 있을 때도 이름을 붙인다.
- (G4 1단계에서 맞춤) `GET /devices`의 `pendingAlarms`·`failedAlarms`: Kotlin처럼 참여 알람과 기기별 적용 상태(`applyStates`)로 센다(`internal/service/applystatus.go`, 비교 시험 `apply-states`).
- (S10 뒤 정리 후보, G4 2단계 리뷰) `requireManager`는 멤버십을 잠그지 않고 읽은 뒤 그룹 행을 잠근다(`Groups.kt:120-126`과 같음). 그래서 그 사이에 강등된 Admin의 고치기·초대가 끝날 수 있다. Kotlin과 같게 두었고, Kotlin을 지운 뒤 그룹 행을 먼저 잠그고 멤버십을 다시 읽는 순서로 바꿀지 정한다.
- (G6 2·3단계에서 맞춤, G4 2단계 리뷰) Go `endMembership`에 Kotlin의 `journaled` 인자를 더했고 `departAccount`도 옮겼다(계정 삭제는 `journaled = true`). 복원 때 기록을 다시 쓰지 않는 `departAccount(journaled = false)`와 `handOverOnRestore`는 G6 3단계 뒷부분의 `reapply-revocations`가 쓴다.
- (G4 3단계에서 맞춤, 알려진 차이 17의 읽기 경로) 읽기 경로의 시간대: Kotlin `prefs`(`Alarms.kt:476-485`)는 계획·today·ring-plan·그룹 회차 조회의 `displayZoneId` 쿼리 값에도, 쿼리가 없을 때 쓰는 계정의 저장 값에도 `Zones.requireIana`를 적용한다(400 `INVALID_REQUEST`). 그래서 Go의 그 읽기 경로도 `EST`·`HST`·`MST`·`ROC`를 400으로 거부해야 Kotlin과 같다(알려진 차이 17의 결정과 같은 집합, `writableZone`을 쓰면 됨). `SystemV/*`는 Kotlin이 받고 Go는 거부하는 알려진 차이로 남는다. G4 1단계 재리뷰의 남은 이슈.
- (G5 1단계 리뷰, 정상 데이터에서는 생기지 않음) `GroupActionReaches`(`internal/domain/fanout.go`): 저장된 데이터가 어긋나 있으면(본인 상태·게이트의 음수 값, SNOOZED인데 `snoozeUntil` 없음 등, 알려진 차이 11) Go는 `ErrInvalidInput`을 돌려 그 요청이 500이 된다. Kotlin은 생성자 검사가 없어 그대로 계산해 boolean을 돌려준다.
- (G5 1단계 리뷰, 결과는 같음) 전달 ACK(`POST /sync/acks`의 `acks`): Go는 `INSERT … ON CONFLICT DO UPDATE` 한 문장이고, Kotlin은 `insertIgnore` 다음 `update`다. 남는 행과 응답은 같고, 행을 잠그는 시점만 다르다.
- (G5 3단계 앞부분 리뷰, Kotlin과 같음) 보내기 기한의 경계: FCM이 받은 바로 그때 10초가 지나면 `TIMEOUT` 재시도가 되어 한 번 더 보낸다. Kotlin `withTimeoutOrNull`도 같고, 기기는 eventId로 중복을 버린다(`worker.send` 주석).
- (G5 3단계 앞부분 리뷰, 정상 데이터에서는 생기지 않음) 주소 정리의 `push_token_hash`가 NULL이면 Kotlin은 `!!`로 그 pass가 실패하고 Go는 0행을 고친다. 기기 행은 암호문이 있을 때만 해시가 있으므로(`V2__core.sql` CHECK) 닿지 않는다. `delivery_outbox.priority`도 같다: Kotlin은 `Priority.valueOf`로 검사하고 Go는 그대로 쓰지만, 열의 CHECK가 `NORMAL`·`HIGH`만 둔다.
- protocol `golden`의 "DTO↔도메인 왕복"(SPEC.md 6.3, Kotlin 권장)은 Go에 따로 DTO 층이 없어 해당하지 않는다. 도메인 타입이 바로 wire를 읽고 쓴다.
