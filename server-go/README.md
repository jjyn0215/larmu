# server-go

Larmu API 서버의 Go 재작성(ADR [0031](../docs/adr/0031-native-apps-with-per-platform-logic.md), [server-go-plan](../docs/server-go-plan.md)).
병행 기간에는 이 폴더에 두고, Kotlin `server/`를 지운 뒤 `server/`로 옮긴다(S10). 지금은 **G1 뼈대**다: 설정, DB 풀, Flyway 기록 확인, health, 공통 HTTP 동작. `/api/v1` 라우트·인증·워커·도메인은 G2~G6.

## 명령

```sh
cd server-go
go vet ./...
go test ./...            # DB 시험은 testcontainers-go(Docker 필요). -short면 건너뜀
LARMU_FLYWAY_TEST=1 go test ./internal/db   # Flyway CLI 이미지로 실제 마이그레이션까지(CI는 항상)
go build -trimpath -o /tmp/larmu-server ./cmd/server
docker build -f ../deploy/server-go.Dockerfile -t lets-alarm-server-go:local ..   # 저장소 루트가 컨텍스트
```

`server healthcheck`는 `http://localhost:$SERVER_PORT/api/health/ready`가 200이면 0으로 끝난다(이미지에 curl이 없어 Compose healthcheck가 쓴다).
모르는 하위 명령은 사용법을 찍고 2로 끝난다(Kotlin은 모르는 인자면 서비스를 띄운다. 오타 난 운영 명령이 같은 DB에 서버를 하나 더 띄우지 않게 바꿨다). 운영 명령(`unseal-receipts` 등)은 G6.

## 구성

| 위치 | 내용 | Kotlin 기준 |
|---|---|---|
| `cmd/server` | 기동 순서(설정 → 풀 → 스키마 확인 → HTTP), SIGTERM 정상 종료 10초, `healthcheck` | `Application.kt` main |
| `internal/config` | 같은 환경 변수·기본값·검사, 비밀은 어떤 출력에도 안 나옴 | `Config.kt` |
| `internal/crypto` | HMAC-SHA256, 24자 참조, 용도별 하위 키 9개 | `Crypto.kt`, `Config.kt` Keys |
| `internal/db` | `JDBC_URL` → pgx 변환, 풀 16(최소 1, READ COMMITTED), Flyway 기록 읽기 전용 확인(기대 V13) | `db/Db.kt` |
| `internal/httpx` | 요청 ID, 오류 본문, 엄격 JSON, 본문 128Ki자 제한, 클라이언트 주소, Ktor식 404/405 라우터 | `http/Http.kt`, `Routes.kt` 앞부분 |
| `internal/server` | `GET /api/health`, `GET /api/health/ready` | `Routes.kt` apiRoutes |
| `internal/redact` | 로그용 오류 표기(형식·SQLSTATE·코드 위치만, 메시지 없음) | `Http.kt` redacted |
| `internal/testdb` | 시험용 PostgreSQL 17.5(testcontainers)와 Flyway CLI 실행 | `TestSupport.kt` |

마이그레이션은 Go 서버가 하지 않는다(S3). `deploy/compose.server-go.yaml`(초안)의 `migrate` 서비스가 Flyway CLI로 `server/src/main/resources/db/migration`을 그대로 적용하고, 서버는 기동 때 `flyway_schema_history`의 최신 성공 버전이 정확히 V13인지, 실패 기록이 없는지만 읽기 전용 트랜잭션으로 본다(낮으면 migrate를, 높으면 새 이미지를 쓰라고 하고 기동 거부). 새 마이그레이션을 더하면 `db.ExpectedSchemaVersion`을 함께 올린다(시험이 잡는다).

## 버전 (2026-12-21 착수 때 고정)

| 대상 | 버전 | 근거 |
|---|---|---|
| Go | 1.27.5 (`go.mod`, 이미지 `golang:1.27.5-trixie`) | go.dev/dl 최신 안정판 |
| pgx | v5.13.0 | proxy.golang.org `@latest`(2026-11-11) |
| testcontainers-go(+postgres 모듈) | v0.45.0 | proxy.golang.org `@latest`(2026-11-05), 시험 전용 |
| 실행 이미지 | `gcr.io/distroless/static-debian13:nonroot`(digest 고정), 사용자 10001:10001 | plan 2절. uid는 Kotlin 이미지와 같게 해서 기존 `revocations` 볼륨을 그대로 씀 |
| Flyway CLI | `flyway/flyway:11.8.1-alpine`(digest 고정, amd64·arm64) | 최신(13.x)이 아니라 Kotlin `flyway-core` 11.8.2와 같은 마이너: 체크섬·기록 행이 같아 Kotlin 롤백과 맞는다. Docker Hub `flyway/flyway`에 11.8.2 태그는 없고 `redgate/flyway:11.8.2`는 amd64 전용 |
| PostgreSQL(시험) | `postgres:17.5-bookworm`(digest는 `deploy/postgres-pitr.Dockerfile`과 같음) | Kotlin 시험과 같은 이미지 |

`encoding/json/v2`는 Go 1.27에서 실험 플래그가 기본으로 켜진 상태(`GOEXPERIMENT` 기본값)라 아직 쓰지 않고 `encoding/json`(v1) 위에 엄격 규칙을 얹었다. sqlc는 첫 제품 쿼리(G3)와 함께 들인다(G1의 쿼리는 Flyway 소유 표 하나라 pgx로 직접 읽는다).

## Kotlin 서버와 맞춘 것 (2026-12-21 실측)

로컬의 Kotlin 이미지(`lets-alarm-server:local`)를 임시 PostgreSQL에 붙여 응답을 확인했고, 시험(`httpx/router_test.go`, `json_test.go`, `body_test.go`)에 그대로 옮겼다.

- 모든 응답: 새 `X-Request-Id`(UUIDv4, 클라이언트 값 무시), `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`.
- `/api/health` → `200 ok`, `/api/health/ready` → `ready` / `503 not ready`, 둘 다 `text/plain; charset=UTF-8`.
- 오류 본문 `{"code","messageKey":"error.<소문자>","requestId",…}`, `application/json`(charset 없음), null 항목 생략.
- 없는 경로 404 `NOT_FOUND`, 있는 경로의 다른 메서드 405 `METHOD_NOT_ALLOWED`(Allow 헤더 없음), HEAD·OPTIONS도 405.
- 경로: 빈 세그먼트는 무시(`//api//health` = `/api/health`), 끝 슬래시·`.`·`..`·`%2e`·`%2F`는 그대로 세그먼트라 404, 리다이렉트 없음, 퍼센트 인코딩된 글자는 풀어서 비교.
- 엄격 JSON: 모르는 키·대소문자 다른 키·빠진 필수 키·null(nullable 아닌 곳)·남는 내용·BOM은 400 `INVALID_REQUEST`, 중복 키는 받고 마지막 값.
- 본문: `Content-Length` > 131072면 읽기 전에 413 `BODY_TOO_LARGE`, 길이 없는 본문은 글자 수(UTF-16 단위)로 131072까지.
- 클라이언트 주소: `X-Forwarded-For`의 마지막 값(비면 연결 주소), 참조는 HMAC(`audit-ref-v1`) 24자, 네트워크 참조(IPv4 그대로, IPv6 /64를 Kotlin 표기로).

## 알려진 차이 (G7 차이 목록 후보, 사용자 확인 필요)

모두 Go가 더 엄격하거나, 프록시 없는 직접 연결에서만 보이는 것이다. 지금 클라이언트(웹 `JSON.stringify`, 앱 kotlinx)는 이런 입력을 보내지 않는다.

1. Kotlin(kotlinx)은 받지만 Go는 400: 따옴표 안의 숫자·불리언(`"1"`, `"true"`), 지수 표기 정수(`1e0`), 앞자리 0(`01`), 문자열 안의 날 제어 문자(탭 등).
2. `X-Forwarded-For`가 없을 때 Kotlin은 연결 상대의 호스트 이름(역방향 조회 가능)을, Go는 IP를 쓴다. Caddy 뒤에서는 헤더가 항상 있다.
3. Kotlin 응답에는 `Date` 헤더가 없고 Go에는 있다(본문·상태 같음).
4. `Content-Type`의 charset이 UTF-8이 아닌 본문: Ktor는 그 charset으로 읽고 Go는 UTF-8로 읽는다.
5. 잘못된 퍼센트 인코딩 경로(`/%zz`)는 Go 표준 서버가 핸들러 전에 평문 400으로 답한다(Kotlin 응답은 확인 안 함).
6. 준비 상태: Kotlin은 워커가 켜져 있으면 LISTEN 연결까지 보는데, G1에는 워커가 없어 DB만 본다(기동 때 경고 로그). G5에서 맞춘다.
