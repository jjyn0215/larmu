# 서버 Go 재작성 계획 (server-go-plan)

2026-12-21 · 상태: **확정**(2026-12-21 사용자 결정: S1~S10 모두 권장안). 코드 변경 없음 · 관련: [native-migration-plan](native-migration-plan.md), ADR [0031](adr/0031-native-apps-with-per-platform-logic.md)(채택)

사용자 결정(2026-12-21): **서버를 Go로 새로 작성한다.**

고정 조건:

- DB 스키마(PostgreSQL, Flyway `V1`~`V13`)와 API `/api/v1` 계약은 그대로 둔다. 웹과 지금 앱(Android 0.2.x, 데스크톱 0.1.x)은 바뀌지 않아야 한다.
- 알람 로직은 서버가 Go로 따로 가지고 `shared/fixtures` Go 러너로 판정한다. 출시 차단 조건은 native-migration-plan 3.4절의 7가지를 그대로 적용한다.

표기: **[사실]**은 저장소나 출처로 확인한 것, **[추정]**은 확인하지 않은 판단이다.

---

## 0. 요약

- 지금 Ktor 서버는 본문 약 7.7천 줄(+ 서버가 쓰는 `shared` 도메인·프로토콜 약 4.1천 줄), 라우트 66개, 테스트 285개(8.7천 줄)다 [사실].
- Go 구성(권장): 표준 `net/http` 라우터, `pgx` v5 + `sqlc`, 마이그레이션은 **지금 SQL 파일과 Flyway 기록을 그대로 쓰도록 Flyway CLI를 한 번 실행하는 컨테이너**, `log/slog`, 지금과 같은 환경 변수, Firebase ID 토큰 검증은 표준 라이브러리로 직접 작성([ADR 0036](adr/0036-firebase-id-token-verifier-stdlib.md)), FCM은 Firebase Admin Go SDK `messaging`([ADR 0039](adr/0039-fcm-sender-firebase-admin-go-sdk.md), 2026-12-29 사용자 결정), 계정 삭제도 Firebase Admin Go SDK `auth`(ADR 0039 덧붙임, G6 2단계).
- 동등성: (1) Go fixture 러너, (2) 두 서버에 같은 HTTP 시나리오를 돌려 응답·DB 상태를 비교하는 **블랙박스 비교 시험**, (3) 웹 계약 골든을 Go 서버가 쓰고 기존 `test:contract`로 대조, (4) 실서버 대상 웹 스모크 e2e.
- 전환: 같은 DB에서 `server` 서비스만 이미지를 바꿔 올린다(`--no-deps`). 스키마가 같으므로 롤백은 직전 release의 Kotlin 이미지로 `server`만 다시 올리는 것이다. 단 **Go가 DB에 쓴 JSON·암호문을 Kotlin이 읽을 수 있어야** 롤백이 성립한다(4.3절 게이트).
- 메모리: 지금 `server` `mem_limit 2g`(`-Xmx1280m`). Go는 512MB 상한으로 시작하고 실측으로 정한다 [추정].

---

## 1. 지금 Ktor 서버 기능 전수 [사실]

출처: `server/src/main/kotlin/app/larmu/server/**`, `deploy/compose.yaml`, `server/build.gradle.kts`.

### 1.1 라우트 (66개)

| 묶음 | 라우트 |
|---|---|
| health | `GET /api/health`(항상 ok), `GET /api/health/ready`(워커 켜짐이면 LISTEN 연결 확인) |
| 계정 | `POST /account/enroll`, `GET /account/profile`, `PATCH /account/preferences`, `PATCH /account/profile`, `GET /account/data`, `POST /account/export`, `GET /account/export/{jobId}`, `GET /account/export/{jobId}/status`, `POST /account/deletion`, `GET /account/deletion/{jobId}`(IP당 30회/분 제한) |
| 기기 | `POST /devices`, `GET /devices`, `PATCH /devices/{id}`, `DELETE /devices/{id}`, `POST /devices/{id}/resync`, `PUT /devices/{id}/ringer`(웹 울림 등록), `PUT /devices/{id}/alarm-bindings/{alarmId}` |
| 세션 | `POST /sessions/web`(쿠키 발급, Origin 필수), `GET /sessions/csrf`, `POST /sessions/reauth`, `POST /sessions/refresh`(U14, 응답 유실 재생 2분), `POST /sessions/revoke` |
| 가져오기 | `POST /imports`(로컬 알람 이전, 멱등) |
| 그룹 | `POST /groups`, `GET /groups`, `GET /groups/{id}`, `PATCH /groups/{id}`, `DELETE /groups/{id}`, `POST /groups/{id}/invites`, `GET /groups/{id}/invites`, `DELETE /invites/{id}`, `POST /invites/preview`, `POST /invites/accept`, `GET /groups/{id}/succession-preview`, `PATCH /groups/{id}/members/me`, `PATCH /groups/{id}/members/{uid}`, `DELETE /groups/{id}/members/me`, `PUT /groups/{id}/members/me/sharing`, `GET /groups/{id}/occurrences` |
| 알람 | `POST /alarms`, `GET /alarms`, `GET /alarms/{id}`, `GET /alarms/{id}/devices`, `PATCH /alarms/{id}`, `DELETE /alarms/{id}`, `GET /alarms/{id}/plan`, `GET /plan`, `GET /ring-plan`(웹 보조 울림), `GET /today`, `PUT /alarms/{id}/participation`, `POST /alarms/{id}/consents/revoke` |
| 회차 행동 | `POST /occurrences/{id}/actions`(사용자당 60회/분, 플랫폼별 인가: 웹은 CSRF·Origin·SELF만) |
| 기록 | `GET /history/me` |
| 동기화 | `GET /sync`, `GET /sync/snapshot`, `POST /sync/acks`, `GET /events`(SSE) |
| QR 로그인 | `POST /pairings`(PC), `POST /pairings/web`(웹, Origin 필수), `GET /pairings/{id}`(긴 대기, 서버 전체 동시 100개), `POST /pairings/preview`, `POST /pairings/approve`, `POST /pairings/{id}/complete`(WEB이면 쿠키), `POST /pairings/{id}/cancel` |

### 1.2 인증·세션

| 항목 | 지금 동작 |
|---|---|
| 신원 | 앱·웹·PC가 **Firebase ID 토큰**(Google 로그인만, `sign_in_provider` 검사)을 보내고 서버가 Firebase Admin Java SDK로 검증한다. 형식 검사(클레임 타입)는 서버가 먼저 한다. 계정 삭제 때 Firebase 사용자도 지운다(`AuthAdmin.deleteUser`) |
| 검증 모드 | `AUTH_VERIFIER`: `disabled`(503 `AUTH_NOT_CONFIGURED`), `dev-insecure`(시험용 가짜 토큰, production에서 기동 거부), `firebase` |
| PKCE loopback | **데스크톱 앱이 Google과 직접** 한다(`desktopApp/.../LoopbackOAuth.kt`). 서버는 그 결과인 Firebase ID 토큰만 받는다 → 서버 기능 아님 |
| QR 로그인 | `device_pairings`(V9·V13): QR 토큰은 HMAC(`pairing-token-v1`)로 찾고, PC는 `Authorization: Pairing <pollSecret>`, 생성·PC 호출은 네트워크(/64)별 제한, 승인자 10분 제한, 처음 스캔한 계정에 묶임, 웹 완료는 쿠키 세션 |
| 앱 세션 | `Authorization: Bearer <256비트 토큰>`, DB에는 해시. 세션 epoch, 철회 사유, `rotated_to`(갱신) |
| 웹 세션 | 쿠키 `__Host-la_session`(보안 끔이면 `la_session`), HttpOnly·SameSite=Strict·7일. 안전하지 않은 메서드는 `X-CSRF-Token`(= HMAC(`csrf-v1`, 세션 ID), 상수 시간 비교)과 허용 Origin(`WEB_ORIGINS`) 필수. 웹 세션은 플랜별 수(무료 1)를 넘으면 오래된 것부터 교체 |
| 재인증 | `POST /sessions/reauth`(내보내기 다시 받기, 삭제 등 D8) |
| 설치 멱등 | `installKey` HMAC(`install-key-v1`, `userId:installKey`)로 재설치를 같은 기기로(V11) |

### 1.3 인가

- 계정·그룹 역할(Owner/Admin/Member), 그룹 일정 쓰기 권한, 보관 그룹 제한, 비공개 참여자 행 제외(D4), 웹은 GROUP 행동 불가(PRD 개정 7), iOS 세션은 일부 403, DESKTOP 세션은 SELF/GROUP 허용.
- 플랜 한도(`Entitlements`·`Plans`): 알람 기기 수(무료 3), 울리는 브라우저 수(무료 1), 웹 세션 수.
- 동의·범위·epoch 검사(`ConsentPolicy`, `MemberActionGate`, `ServerMemberReducer`, `FanOutPlanner`)는 `shared` 도메인.
- 회귀 시험: `AuthorizationMatrixTest`.

### 1.4 동기화·SSE·푸시·워커

| 항목 | 지금 동작 |
|---|---|
| 내구 로그 | `sync_events`(사용자별 `event_seq`), `users.event_floor`(재생 하한), 스냅샷, cursor는 decimal-string |
| SSE `GET /events` | `Last-Event-ID` 또는 `?cursor=`, 첫 줄 `retry: 15000`, 서버 전체 200개·사용자당 3개(429 `SSE_LIMIT`), `X-Accel-Buffering: no`, 세션 무효면 `session-revoked` 이벤트(갱신으로 바뀐 토큰이면 조용히 끝), 사용자·그룹 shard별 깨우기 |
| LISTEN | 풀 밖 전용 연결 1개: `alarm_outbox`, `alarm_sync`, `alarm_group`, `alarm_user`. 재연결 때 밀린 일 처리, 백오프 |
| 전달 워커 | `delivery_outbox`를 `FOR UPDATE SKIP LOCKED` + 30초 lease로 짧은 트랜잭션에서 잡고(네트워크 I/O 전 커밋), lease 주인만 완료, 지수 백오프(2초·2ⁿ, 최대 10분, full jitter), dead 처리, 토큰 무효면 토큰 지움. NOTIFY로 깨우고 `WORKER_POLL_SECONDS`(1~30초, 기본 20) 예비 폴링 |
| FCM | Firebase Admin Java SDK. data 메시지만, Android HIGH는 현재 울림 제어만, TTL, 3,500B 경계와 hint 강등, 대상 선정(알람 기기·울리는 중 보고된 기기·특정 기기) |
| 푸시 모드 | `PUSH_SENDER`: `disabled`, `fcm` |

### 1.5 정기 작업(Housekeeping, 60초마다)

- 권리 작업: 내보내기 완료 처리, 삭제 처리(Firebase 사용자 삭제 포함), 철회 원장 내보내기(`REVOCATION_JOURNAL_DIR` 파일).
- 영수증 봉인: 평문 멱등 영수증을 AES-GCM(`receipt-aes-v1`)으로 봉인(기동 뒤 한 번 훑음).
- 보존 삭제: 원격 효과 만료, 영수증·동기화 이벤트·outbox(sent/dead)·회차·delivery ACK·가져오기 30일, 감사 90일, 철회 원장·끝난 삭제 작업 90일, 실패·만료 내보내기 30일, 90일 안 보인 알람 기기 비활성, 철회 기기의 푸시 토큰 삭제, 끝난 브라우저 행 30일.

### 1.6 운영 명령

`server unseal-receipts`(롤백 런북: 봉인 전 이미지로 돌아갈 때), `server reapply-revocations <dir>`, `server start-sync-generation <dir> --after-restore`(복구 뒤 동기화 세대). 서비스를 못 띄울 때도 돌아야 하므로 Firebase 없이 동작.

### 1.7 공통 HTTP 동작

- 요청 ID(`X-Request-Id`, 클라이언트 값 불신), `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`.
- 오류 본문 형식과 코드(400/401/403/404/409(`currentRevision`·`state`·`latestAlarm`)/410/422/429/503), 판정 규칙은 `shared` `ApiStatus`(웹 `web/src/api/status.ts`와 같은 규칙).
- 본문 크기 제한(`Content-Length`), JSON은 kotlinx `strict`(모르는 키 거부, `explicitNulls=false`, `encodeDefaults=true`, 판별자 `type`).
- 클라이언트 주소: `X-Forwarded-For`의 **마지막** 값만 믿는다(Caddy가 덮어씀), 감사용은 HMAC(`audit-ref-v1`) 24자.
- 속도 제한은 프로세스 메모리(`limiter.tryHit`).
- 멱등 키와 영수증(`action_receipts`), 영수증의 토큰 필드는 봉인, 열 수 없으면 410 `IDEMPOTENCY_RECEIPT_UNREADABLE`.

### 1.8 설정·비밀

| 환경 변수 | 뜻 |
|---|---|
| `SERVER_HOST`, `SERVER_PORT` | 기본 127.0.0.1:8080(컨테이너는 0.0.0.0) |
| `JDBC_URL`, `DB_USER`, `DB_PASSWORD` | DB(풀 16) |
| `DEPLOY_ENV` | `dev`/`production` |
| `APP_MASTER_KEY` 또는 `APP_MASTER_KEY_FILE` | 마스터 키. 용도별 키는 HMAC-SHA256(master, 라벨): `invite-code-v1`, `push-token-aes-v1`, `push-token-index-v1`, `audit-ref-v1`, `csrf-v1`, `receipt-aes-v1`, `pairing-token-v1`, `session-refresh-replay-v1`, `install-key-v1` |
| `AUTH_VERIFIER`, `PUSH_SENDER` | 위 1.2·1.4 |
| `FIREBASE_CREDENTIALS_FILE` / base64 변형, `FIREBASE_PROJECT_ID` | Firebase Admin |
| `WEB_ORIGINS`, `WEB_COOKIE_SECURE` | 웹 Origin 목록, 쿠키 보안 |
| `REVOCATION_JOURNAL_DIR` | 철회 원장 파일(볼륨) |
| `WORKER_ENABLED`, `WORKER_POLL_SECONDS` | 워커 |
| `SUCCESSION_INACTIVE_DAYS` | 자동 승계 미접속 기준(기본 30) |
| 코드 상수 | SSE 200, QR 대기 100 |

암호 기본형: 토큰 `SecureRandom` base64url(패딩 없음), SHA-256 hex, HMAC-SHA256, AES-256-GCM(12바이트 nonce 앞붙임 + 128비트 태그 뒤붙임, AAD로 행 묶기). 모두 Go 표준 `crypto/*`로 같은 바이트가 나온다 [사실: 표준 알고리즘].

### 1.9 마이그레이션 [사실]

`server/src/main/resources/db/migration`의 SQL 12개: `V1`~`V9`, `V11`, `V12`, `V13`. **`V10`은 일부러 비어 있다**(V9·V11이 먼저 운영에 나가 Flyway가 낮은 번호를 거부, 커밋 `d8bef4f5`). Kotlin 서버는 기동 때 `Flyway.migrate()`를 부른다(`db/Db.kt`). 운영 DB의 `flyway_schema_history`에는 각 파일의 체크섬이 기록돼 있다.

---

## 2. Go 구성안

원칙: 점유율 높은 표준, 의존 최소, 지금 `.env`를 바꾸지 않고 바꿔 끼울 수 있게.

| 영역 | 권장 | 근거·대안 |
|---|---|---|
| 언어·빌드 | Go 최신 안정판(착수 때 고정), 정적 바이너리(`CGO_ENABLED=0`), amd64·arm64 | 운영 VM은 arm64(OCI A1), CI는 지금처럼 두 아키텍처 이미지 |
| 위치 | 병행 기간 `server-go/`(모듈 하나, `cmd/server`, `internal/...`), Kotlin 삭제 뒤 `server/`로 이름 변경 | 같은 저장소, CI 잡 추가 |
| 라우터 | **표준 `net/http`**(Go 1.22부터 `GET /api/v1/alarms/{id}` 같은 메서드·경로 패턴) + 직접 쓴 미들웨어 체인 | 외부 의존 없음. 대안 chi(널리 쓰이는 경량 라우터, 미들웨어 모음)는 표준 패턴으로 부족할 때 |
| JSON | `encoding/json` + 엄격 디코딩(`DisallowUnknownFields`), 필드 순서·`omitempty`를 지금 wire와 맞춤 | 지금 strict 규칙(모르는 키 400, null 생략, 기본값 포함)을 블랙박스 비교로 고정. 중복 키 처리 차이는 비교 시험에 넣는다 |
| DB 드라이버 | **`pgx` v5**(`pgxpool`) | Go PostgreSQL 사실상 표준. LISTEN은 전용 `pgx.Conn`의 `WaitForNotification` |
| 쿼리 | **`sqlc`**(SQL → 타입 있는 Go 코드) | 지금 서버도 SQL을 직접 쓰는 부분이 많다(`sqlQuery`/`sqlUpdate`). ORM(GORM)은 SKIP LOCKED·CTE·조건부 갱신을 숨겨 맞지 않는다 |
| 트랜잭션 | `pgx.BeginTxFunc` 래퍼, 읽기 전용 트랜잭션, 직렬화 실패 재시도 정책은 지금과 같게(`defaultMaxAttempts = 1`) | |
| 마이그레이션 | **Flyway CLI 한 번 실행 컨테이너**(공식 이미지, digest 고정)가 지금 SQL 파일을 그대로 적용하고 서버보다 먼저 끝남(`depends_on: service_completed_successfully`). Go 서버는 기동 때 `flyway_schema_history`의 최신 버전이 기대값(13)인지만 확인하고 다르면 기동 거부 | 파일·체크섬·기록 테이블을 그대로 쓰므로 운영 DB와 바로 호환되고 Kotlin으로 롤백해도 기록이 같다. 7절 S3에 대안 |
| 로깅 | 표준 `log/slog` JSON 핸들러, 요청 ID·사용자 참조(HMAC) 필드, 비밀은 출력하지 않음 | Docker 로그 크기 회전(ADR 0022)은 그대로 |
| 설정 | 지금과 **같은 환경 변수 이름**, 표준 `os.Getenv` + 작은 파서. `JDBC_URL`(`jdbc:postgresql://host:port/db`)을 pgx DSN으로 변환 | `.env`를 바꾸지 않아 롤백 때 같은 파일을 쓴다 |
| Firebase | ID 토큰 검증: **표준 라이브러리로 직접 작성**(`internal/auth`: Java SDK 9.11.0과 같은 형식·내용·서명 검사, Google 공개키 캐시, checkRevoked는 Identity Toolkit REST `accounts:lookup`). FCM: **Firebase Admin Go SDK** v4.23.0 `messaging`(`internal/push`). 키는 SDK에 넘기지 않고 `option.WithHTTPClient`로 `auth.API`(0036의 서비스 계정 토큰, Java SDK 재시도 규칙)를 거치게 하며, SDK 자체 재시도는 끈다. 계정 삭제(`DeleteUser`): **Firebase Admin Go SDK** `auth`(`internal/auth/admin.go`, FCM과 같은 `auth.SDKTransport`, 검증기의 `auth.API`를 함께 씀) | 검증: 2026-12-22 사용자 결정([ADR 0036](adr/0036-firebase-id-token-verifier-stdlib.md)). Go SDK로는 Java SDK와 같은 검사 순서·401/503 경계를 보장할 수 없고, 에뮬레이터로는 서명을 시험하지 못한다. FCM: 2026-12-29 사용자 결정([ADR 0039](adr/0039-fcm-sender-firebase-admin-go-sdk.md), 직접 작성 권장안을 설명한 뒤 SDK 선택). 삭제: G6 2단계(2026-12-29), 오케스트레이터 전달의 기본값(ADR 0039 덧붙임) |
| 동시성 | goroutine + `context`. SSE는 `http.Flusher`, 깨우기는 shard별 채널 | |
| 속도 제한 | 프로세스 메모리(지금과 같음), `golang.org/x/time/rate` 또는 고정 창 직접 구현 | 지금 키·한도·창을 그대로 |
| 이미지 | distroless static nonroot(또는 같은 수준의 최소 이미지), healthcheck는 바이너리의 `healthcheck` 하위 명령 | 지금 healthcheck가 `curl`을 쓰므로 최소 이미지에는 대체가 필요 |
| 운영 명령 | `server unseal-receipts`·`reapply-revocations`·`start-sync-generation`을 같은 하위 명령 이름으로 | 런북 변경 최소 |
| 도메인 | `internal/domain`: 회차 계획(IANA·DST), UUIDv5 회차 ID, 서버 reducer, 동의 정책, 게이트, 승계, fan-out, revision·epoch, 프로토콜 코덱 | 시간대는 표준 `time`. `time/tzdata` 임포트로 바이너리에 tzdb를 넣지만 버전은 고정되지 않는다: `time.LoadLocation`은 이름마다 `$ZONEINFO` → 시스템 zoneinfo → 내장본 순으로 찾으므로, 시스템 tzdb가 있으면 그것을 쓴다(운영 이미지 distroless에는 Debian tzdata가 있다). 운영에서 쓸 tzdb는 **빌드에 쓴 Go의 `lib/time/zoneinfo.zip`**(`ZONEINFO`, 7절 아래 2026-12-30 결정, ADR 0042). 기동할 때 그 zip이 이름 목록 전체를 주는지 확인하고, 운영 설정은 없으면 기동하지 않는다 |
| 테스트 | `testing` + **testcontainers-go**(PostgreSQL 17.5, 지금 시험과 같은 이미지) | |

---

## 3. 동등성 보증

### 3.1 Go fixture 러너

- 위치: `server-go/internal/domain/conformance_test.go`. `shared/fixtures`를 직접 읽고 매니페스트(스위트 → 적용/해당 없음과 이유)를 둔다. 서버 대상 스위트는 native-migration-plan 3.3절 표의 "서버" 열.
- `shared/fixtures/SPEC.md`(native-migration-plan 3.2절)가 먼저 있어야 한다. Go 러너는 SPEC을 검증하는 첫 비Kotlin 러너다.
- 출시 차단 조건 7가지(native-migration-plan 3.4절)를 그대로 적용한다. 서버의 "단말 tzdb" 항목은 운영 이미지가 쓰는 tzdb 하나를 정해 그 버전을 고정하고 기록하는 것으로 대신한다(어느 것을 쓸지는 G8 결정 대기, 7절 아래). 러너는 자기가 쓴 시간대가 어느 tzdb에서 읽혔는지와 그 버전을 판정해, 출처가 섞이거나 버전을 모르거나 2025b보다 오래되면 실패한다(`server-go/README.md`).

### 3.2 블랙박스 비교 시험(두 서버에 같은 시나리오)

새 시험 묶음 `server-go/parity/`(Go `testing`, 별도 빌드 태그). 틀은 G3 1단계에서 만들었다(2026-12-22, 설계·CI 비용·정규화는 `server-go/README.md` '비교 시험'). LISTEN 연결과 그 알림 버리기 갈고리(`/_test/listener`)는 G5 2단계(2026-12-28)에서 더했고, 이벤트 스트림은 프레임 단위로 읽어 비교한다(README 'G5 2단계'). 워커 한 번 비우기(`/_test/worker`)·보낸 푸시 목록(`/_test/pushes`)과 송신 결과 대본(`/_test/push-results`)은 G5 3단계 앞부분(2026-12-28)에서 더했다(README 'G5 3단계 앞부분', 재시도 대기는 범위를 확인한 뒤 가린다). 가짜 FCM(`/_test/fcm`·`/_test/fcm-requests`: 두 서버의 운영 FCM 송신기를 각자 가짜 FCM에 붙여 wire·요청 수·분류를 비교)은 G5 3단계 뒷부분(2026-12-29)에서 더했다(README 'G5 3단계 뒷부분'). QR 로그인 코드 대본(`/_test/pairing-draws`: 두 서버의 코드·보기 난수를 같은 값으로 정함)은 G6 1단계(2026-12-29)에서 더했다(README 'G6 1단계'). 권리 작업 한 번(`/_test/rights-jobs`: 내보내기 만료와 계정 삭제 처리)과 가짜 Identity Toolkit(`/_test/auth-admin`·`/_test/auth-admin-requests`: 두 서버의 운영 Firebase 계정 삭제기를 각자 가짜 주소에 붙여 wire·요청 수·분류를 비교)은 G6 2단계(2026-12-29)에서 더했다(README 'G6 2단계'). 정기 작업 한 번(`/_test/housekeeping`: 그 서버의 `Housekeeping.runOnce`, 철회 원장 폴더는 실행마다 하나를 주고 전환해도 넘김)은 G6 3단계 앞부분(2026-12-29)에서 더했다(README 'G6 3단계 앞부분'). 운영 명령 한 번(`/_test/command`: 그 서버의 시나리오 앱으로 `unseal-receipts`·`reapply-revocations`·`start-sync-generation`을 돌려 로그의 수나 명령줄 거부 메시지를 돌려줌, 원장 폴더는 실행의 것)은 G6 3단계 뒷부분(2026-12-29)에서 더했다(README 'G6 3단계 뒷부분').

1. 시나리오 = HTTP 요청 순서 + 시계 조작 + 워커·정기 작업 실행 + 기대(상태 코드, 본문, DB 상태). 기존 Kotlin 테스트 285개의 HTTP 흐름을 옮겨 적는다(`TestSupport.kt`의 `call`·`enroll`·`login`·`web` 도우미와 같은 모양).
   결과(G7 2단계 앞부분, 2026-12-29): 지금 Kotlin `@Test`는 284개다. 시험마다 그 동작을 보는 비교 시나리오·Go 시험을 `server-go/parity/coverage.md`에 한 줄씩 적고, `TestCoverageTable`이 CI에서 Kotlin 소스와 대조한다. 해당 없음은 9개(Gradle 경계 2, Kotlin이 실행하는 스키마 이행 SQL 7)다. 2단계 뒷부분에서 동시성·권한 행렬·20명 전파 시나리오 14개를 넣어 표의 `g7:` 13줄을 모두 시나리오로 바꿨고, 검사는 이제 `g7:`를 거부한다(동시 구간은 상태 개수·불변식·셈 요약, 이긴 쪽이 쓰는 내용을 바꾸는 승계는 순서를 고정해 두 순서 모두 바이트 비교, `server-go/README.md` 'G7 2단계 뒷부분'). 2a 리뷰 반려(표본 28줄 중 3줄이 Kotlin 단언 일부를 보지 않음) 뒤 표 전체를 시험 본문의 단언 2,338개 단위로 다시 대조해 81줄을 보강했다(시나리오 26개, Go 시험 6개, 기존 시나리오·Go 시험에 단계와 입력, 방법은 `server-go/README.md` 'G7 2단계 앞부분').
2. 같은 시나리오를 **Kotlin 서버와 Go 서버에 각각** 새 DB(같은 Flyway 마이그레이션)로 돌리고, 결과를 정규화해 비교한다.
   - 정규화: 요청 ID, 무작위 토큰·UUID(등장 순서로 별칭), 서버 시각(시험 시계로 고정)을 바꿔 쓴 뒤 바이트 비교.
   - DB 비교: 시나리오 끝에 주요 테이블을 정렬해 덤프하고(무작위 값 별칭), 두 서버 결과를 비교. **`sync_events`·`delivery_outbox`의 JSON payload와 암호문 형식**도 대상이다.
   - 푸시: 두 서버 모두 시험용 푸시 송신기가 보낸 메시지(토큰 별칭, data, 우선순위, TTL)를 기록해 비교.
3. 시험 갈고리(두 서버에 필요): 시험 시계 설정·전진, 워커 한 번 비우기, 정기 작업 한 번, 보낸 푸시 목록. **`TEST_HOOKS=1`이고 `DEPLOY_ENV`가 production이 아닐 때만** 켜지는 `/_test/*` 경로로 둔다. Go는 빌드 태그로 운영 바이너리에서 아예 뺀다. Kotlin에는 시험 전용 코드로 같은 갈고리를 더한다(Kotlin 서버 테스트 코드 범위의 변경, 7절 S5).
4. 인증은 두 서버 모두 `AUTH_VERIFIER=dev-insecure`(이미 있는 시험 모드)로.
5. 비교가 다르면 실패다. 의도한 차이는 없어야 하며(계약 고정), 차이가 Kotlin 버그로 판명되면 Kotlin을 고치지 않고 차이 목록에 이유와 함께 적어 사용자 확인을 받는다.
6. **시간대 이름 차이**(G2에서 확인, `server-go/README.md` 시간대 이름): Go `LoadZone`은 tzdb 정식 이름 목록만 받고, Kotlin `Zones.requireIana`(`Schedule.kt:30-34`)는 Java tzdb가 아는 이름을 받는다. 그래서 `SystemV/*` 13개는 Kotlin만, `EST`·`HST`·`MST`·`ROC`는 Go만 받는다.
   비교 시험에 두 방향을 모두 넣는다. 한쪽만 받는 이름마다 (가) 그 이름으로 알람을 만들고 편집하는 요청, `displayZoneId` 설정 요청, (나) 다른 서버가 저장한 그 이름을 DB에 둔 채 읽는 경로(알람 목록, 동기화 스냅샷, 계획, 프로필)와 그 알람을 편집하는 요청이다.
   결과 차이는 "의도한 차이 없음" 원칙(5)에 따라 차이 목록에 올려 사용자 확인을 받는다. 확인 전에는 어느 쪽에도 맞추지 않는다.
   결정(2026-12-28): `EST`·`HST`·`MST`·`ROC`는 Kotlin을 지울 때(6절, S10)까지 Go도 모든 쓰기(알람 만들기·고치기·가져오기, `displayZoneId`)에서 Kotlin과 같은 400 `INVALID_REQUEST`로 거부한다. Kotlin은 알람을 읽을 때 시간대를 검사하므로, Go가 저장하면 롤백 뒤 그 사용자들의 알람 조회·목록·기기 목록이 400이 되기 때문이다(`server-go/README.md` 알려진 차이 17). 그래서 이 네 이름은 엄격 교차 시나리오로 비교하고, `SystemV/*`만 알려진 차이로 남는다(4.2 4에서 처리 방침).
8. **행동 요청 경로 전체**(`POST /api/v1/occurrences/{id}/actions`, G4에서 확인): 검사 순서, 상태 코드, 오류 `code`를 Kotlin과 비교한다.
   Kotlin 순서는 다음과 같다(`Routes.kt:482-489`, `Actions.kt:197-201` 이후):
   - 인증 → 행위자 확인(`requireActionActor`) → 본문 읽기와 엄격 디코드 → 경로 ID → scope 확인(`requireActionScope`, 웹 GROUP 403)
   - → Idempotency-Key 처리(`idempotentWrite`가 `act`를 감쌈) → 속도 제한(사용자당 1분 60회, 429) → `actionId` 소문자 정규 UUID 검사(400)
   - → 웹 시각 창 → 회차 조회 → 웹 시작 전·만료 → 참여 확인(403 `NOT_PARTICIPATING`) → 게이트 잠금 → 웹의 같은 `actionId` 반복 → 수락 판정

   Go `DecodeActionRequest`는 `actionId`를 디코드할 때 본다. 그대로 쓰면, 속도 제한에 걸리면서 `actionId`도 잘못된 요청에 Kotlin은 429, Go는 400을 낸다. G4에서 순서를 Kotlin에 맞추거나, 차이를 목록에 올려 사용자 확인을 받는다.
   결과(G4 3단계 뒷부분, 2026-12-28): 순서를 Kotlin에 맞췄다. 라우트는 `api.OccurrenceActionRequest`를 엄격 디코딩하고 `actionId` 검사는 속도 제한 뒤에 한다(`service.Act`). 그래서 두 경우 모두 429로 같다. 엄격 교차 시나리오 `actions`(잘못된 `actionId`로 60번 채운 뒤 61번째 잘못된 `actionId`가 429, 1분 뒤 다시 400, 웹 GROUP은 속도 제한 전 403)와 `group-actions`가 위 조합과 비교 대상을 본다. 같은 Idempotency-Key의 재생(같은 답)과 다른 본문(409)도 `actions`가 본다.
   시나리오는 다음을 조합한다:
   - 잘못된 `actionId`(대문자, UUID 아님), 속도 제한 초과, 낡은 Idempotency-Key 재생
   - 웹·Android 세션, SELF·GROUP
   - 수락 결과마다(수락, 이미 해제, 낡은 base·해제 뒤 스누즈 409, 한도·시각 범위 422 등)

   비교 대상은 상태 코드, 오류 `code`, 본문, 영수증, DB 상태(본인 상태·게이트·effect·outbox)다.
9. Kotlin 테스트 중 내부 함수를 직접 부르는 부분(파일 대부분이 HTTP와 내부 호출을 섞어 씀 [사실: `DatabaseTest`, `DeliveryWorkerTest`, `RingingReportTest`, `S1cTest` 등])은 갈고리·DB 조회로 바꿔 옮긴다. 순수 내부 단위 시험(`BoundaryTest`, `LabelsTest`, `MaintenanceCommandTest` 등)은 Go의 단위 시험으로 다시 쓴다.

비교 시험은 Kotlin 서버를 지울 때 "Go 단독 블랙박스 시험"으로 남긴다(Kotlin 쪽 실행만 뺌).

### 3.3 웹 계약 골든

- 지금: `WebContractTest`가 실제 라우트 응답을 `server/build/web-contract/<Schema>[.<case>].json`으로 쓰고, `pnpm -C web test:contract`가 zod 스키마로 대조한다(골든이 소스보다 오래되면 실패) [사실].
- Go: 같은 시나리오를 `server-go`의 계약 시험으로 옮겨 **같은 경로·이름**으로 골든을 쓴다(경로는 설정으로 바꿀 수 있게). CI에서 Kotlin 골든과 Go 골든을 3.2절 정규화로 비교하고, 웹 `test:contract`는 Go 골든으로도 돈다.
- Kotlin 삭제 뒤에는 Go 골든만 남는다. AGENTS.md의 "`:server:test` 바로 뒤 `test:contract`" 줄은 Go 계약 시험으로 바뀐다.
- 결과(G4 4단계, 2026-12-28): 비교 시험 시나리오 `web-contract`(`server-go/parity/g4p4_test.go`)가 `WebContractTest`의 단계를 Go에 있는 라우트로 두 서버에 보낸다. 비교 시험의 판정이 Kotlin·Go 골든의 대조이고, Go 실행이 같은 이름으로 `PARITY_WEB_CONTRACT_DIR`에 골든과 manifest(`"server":"go"`, 아직 라우트가 없는 스키마의 `pending`)를 쓴다. 웹 `test:contract`는 `LARMU_WEB_CONTRACT_DIR`로 그것을 읽고, Go manifest이면 없는 스키마가 `pending`과 정확히 같아야 한다(CI `parity` 잡). 아직 없는 골든은 QR 로그인·권리(G6)와 동기화(G5)의 것으로 그 단계에서 목록에서 지우고, 서버 응답이 아닌 `ApiStatus`는 목록에 계속 남는다(`server-go/README.md` '웹 계약 골든'). 동기화의 `SyncPage`·`ApiError.webAck`는 G5 1단계(2026-12-28)에서 더해 목록에서 지웠다(G5 몫은 이제 없음). QR 로그인 골든 5개는 G6 1단계(2026-12-29)에서 더해 지웠고, 권리 골든 8개는 G6 2단계(2026-12-29)에서 더해 지웠고, 이제 `ApiStatus`만 남는다.

### 3.4 웹 e2e

- 지금 Playwright e2e는 Vite 개발 서버와 **가짜 API**(`?mock=e2e`)로 돈다(`web/playwright.config.ts`) [사실]. 그래서 서버를 바꿔도 그대로 통과하며, 서버 동등성의 근거가 되지 못한다.
- 추가: **실서버 스모크 e2e**(새 파일 몇 개): 빌드한 웹 + Caddy + 서버(`dev-insecure`) + PostgreSQL을 CI에서 띄우고 로그인, 알람 만들기, 그룹·초대, 웹 울림 등록, QR 로그인 대기, 로그아웃을 돈다. 같은 스모크를 Kotlin·Go 각각에 돌린다.
- 결과(G7 3단계, 2026-12-29): `web/smoke/server.spec.ts`(설정 `web/playwright.smoke.config.ts`)를 `.github/ci/server-e2e.sh kotlin|go`가 배포 compose 스택(Caddy, 서버 이미지, PITR PostgreSQL, Go는 `compose.server-go.yaml`의 migrate와 512m) 위에서 돌린다. CI 잡 `smoke` 두 개가 push마다 돈다. 휴대폰 쪽은 시험의 API 클라이언트가 맡고, 두 번째 사람의 웹 로그인은 Google 뒤에 웹이 보내는 두 요청을 페이지에서 직접 보낸다. 단계와 보지 않는 것은 `server-go/README.md` 'G7 3단계'.

### 3.5 지금 앱과의 확인

- Android 0.2.x·데스크톱 0.1.x는 바뀌지 않으므로 스테이징(4.2절 리허설)에서 실제 앱을 Go 서버에 붙여 로그인, 동기화, 원격 해제(FCM), SSE, QR 로그인, 기기 한도, 재설치 같은 기기 인식을 확인한다. 기기는 native-migration-plan 2.5절의 4대.

---

## 4. 전환

### 4.1 원칙

- 같은 PostgreSQL, 같은 스키마, 같은 `.env`, 같은 compose 서비스 이름 `server`(Caddy 설정 변경 없음).
- 두 서버를 같은 DB에 **동시에 쓰게 두지 않는다**(속도 제한·SSE 상한이 프로세스 메모리, 미묘한 의미 차이). 바꿔 끼우기만 한다.
- 우리 Compose 프로젝트 `letsalarm`의 서비스만 다룬다. 다른 컨테이너·포트·방화벽·호스트 패키지는 건드리지 않고 전역 prune을 하지 않는다(AGENTS.md).

### 4.2 리허설(운영 전)

1. CI: Go 단위·fixture·비교 시험·계약 골든·실서버 스모크 초록, amd64·arm64 이미지.
2. 운영 데이터 리허설: VM에서 최신 백업 덤프를 **우리 postgres 컨테이너 안의 별도 데이터베이스**(예: `alarm_rehearsal`)로 복원하고, Go 이미지를 일회성 컨테이너(`docker compose run --rm`, 푸시 끔, 워커 끔)로 그 DB에 붙여 읽기 경로(프로필, 알람 목록, 동기화 스냅샷, 계획)를 Kotlin 응답과 비교한다. 끝나면 DB를 지운다. 운영 데이터를 VM 밖으로 옮기지 않는다(7절 S6).
   준비(G8 1부, 2026-12-30, 스크립트 리뷰 뒤 VM에서 실행): `deploy/rehearsal/data-rehearsal.sh`가 이 항목과 3·4·5·6을 한 번에 한다(deploy/README "G8 운영 데이터 리허설"). 일회성 컨테이너는 `docker compose run --rm` 대신 라벨을 붙인 `docker run`이다(compose가 의존 서비스를 다시 만들지 않게, 운영 env의 Firebase·FCM·마스터 키가 들어가지 않게). 인증은 두 서버 모두 `AUTH_VERIFIER=dev-insecure`(`DEPLOY_ENV=rehearsal`)이고, 활성 사용자마다 사본 안에서만 알람을 받지 않는 ANDROID 기기 세션을 Kotlin으로 만든다(운영 세션·토큰은 만들거나 바꾸지 않음). 비교하는 읽기는 프로필, 알람 목록, 동기화 스냅숏과 첫 페이지, 계획, ring-plan, 그룹과 그룹 회차, 기기, today, 기록이다. Go 이미지는 VM에서 빌드하지 않고 CI 아티팩트(image arm64 잡)를 `docker load`한다. CI가 같은 스크립트를 VM 모양의 가짜에 arm64로 끝까지 돌린다(`.github/ci/rehearsal-trial.sh`).
   결과(G8 1부 B, 2026-12-30 17:43 KST, VM, 로그 `~/letsalarm/rehearsal/20261230T084355Z-g8-rehearsal.log`): 2026-12-29 일일 dump(169 KiB)를 복원해 V13. 활성 사용자 1명(전부)을 비교했고 건너뛴 사람 0, 읽기 10종(프로필, 알람, 동기화 스냅숏·페이지, 계획, ring-plan, 그룹 목록, 기기, today, 기록) 각 2번이 모두 같다(다름 0, 비교 종료 0). 가린 곳은 두 Kotlin 답이 다른 `generatedAt`·`serverNow`·`requestId`뿐이다. 그 사람의 그룹 목록이 비어 그룹 상세·그룹 회차는 운영 데이터로 보지 못했다(CI 비교 시험이 봄). 두 리허설 서버 로그 ERROR 0.
3. 메모리 실측: 리허설과 CI 부하 시험에서 RSS·GC를 재고 `mem_limit`을 정한다.
   결과(G7 4단계, 2026-12-29): CI 부하 시험(`load.yaml`, 손으로)으로 같은 부하를 두 서버에 따로 걸었다. PRD NFR-006 부하(스트림 200, 20 req/s, 전파 100/s 버스트)에서 서버 메모리 최대가 Go 36.6 MiB·Kotlin 223.4 MiB, 그 5배에서 Go 43.6 MiB·Kotlin 252.0 MiB였고 두 서버 모두 실패 0이다. 5배에서는 Kotlin 서버가 CPU 한도에 걸리고, Go에서는 PostgreSQL이 걸린다. `mem_limit`은 리허설(2)에서 운영 데이터로 RSS를 잰 뒤 정하고, 그때까지 512m을 둔다. 수치와 해석은 `server-go/README.md` 'G7 4단계'.
   결과(G8 1부 B, 2026-12-30): 운영 데이터(사용자 1명)로 읽기 비교 뒤 Go 사본 10 MiB(최대 15 MiB, 한도 512m), 정기 작업을 돌린 Go 최대 13 MiB, Kotlin 사본 133 MiB(최대 151 MiB), 지금 운영 Kotlin 169 MiB(최대 207 MiB, 한도 2g). 운영 데이터가 작아 부하 시험(5배에서 Go 43.6 MiB)보다 낮다.
4. **저장된 시간대 이름 대조**: 리허설 DB에서 보존된 모든 `alarm_versions.zone_id`와 `users.display_zone_id`(둘 다 Kotlin `Zones.requireIana`를 거쳐 저장됨, `Accounts.kt:187,222`)의 서로 다른 값을 뽑아 Go 허용 목록(`server-go/internal/domain/zonenames.go`)과 대조한다. Go가 쓰기에서 받는 목록은 S10까지 여기서 `EST`·`HST`·`MST`·`ROC`를 뺀 것이다(3.2 6 결정). 이 네 이름은 Kotlin도 거부하므로 저장된 값에 없어야 하고, 있으면 그 값도 보고한다.
   목록에 없는 값(예: `SystemV/*`)이 있으면 처리 방침(예: 읽기는 그대로 두고 편집만 거부, 같은 시간대의 정식 이름으로 바꾸는 마이그레이션, Go 목록에 예외로 추가)을 사용자와 정한 뒤 전환한다. 없으면 그 결과(값 수, 대조한 목록의 tzdb 버전)를 기록한다.
   결과(G8 1부 B, 2026-12-30): 서로 다른 값 1개(표시 시간대 1행, 살아 있는 알람의 현재 판 7행, 모든 판 93행)가 모두 `ok`다. `unknown`(`SystemV/*` 포함)·`write-refused`(`EST`·`HST`·`MST`·`ROC`)는 없다. 대조한 목록은 이미지의 zoneinfo.zip(Go 1.27.5, tzdb 2026c, ADR 0042)과 `check-zone-names`다. 처리 방침을 정할 값이 없다.
5. **스누즈 끝이 없는 SNOOZED 본인 상태 대조**: 리허설 DB에서 `SELECT count(*) FROM member_states WHERE own_kind = 'SNOOZED' AND own_snooze_until IS NULL`의 행 수를 센다.
   DB는 이 조합을 막지 않는다(`V2__core.sql:196-197`). Go 도메인은 이런 본인 상태를 입력 오류로 거부한다(`OwnState.check`). 그래서 전파 후보 중 하나라도 이 상태면 그 행동의 전파 전체가 오류가 된다. 그 사용자 행의 투영(그룹 현황·기록)과 본인 행동 수락도 오류가 된다.
   Kotlin은 그 상태를 그대로 판정에 넣는다(`Member.kt` `OwnState`에 생성자 검사 없음). 0이 아니면 처리 방침(행 정리, Go가 그 행만 건너뜀 등)을 사용자와 정한 뒤 전환한다. 0이면 그 결과를 기록한다.
   결과(G8 1부 B, 2026-12-30): 0행.
6. **정기 작업이 운영 경로에서 도는지 확인**(G6 2단계 리뷰, 2026-12-29): 권리 작업(`CompleteExports`·`ProcessDeletions`)을 포함한 정기 작업(Kotlin `Housekeeping.runOnce`)이 Go 운영 바이너리의 `serve`에서 `WORKER_ENABLED`일 때 실제로 돌아야 한다. 연결되지 않은 채 전환하면 계정 삭제 요청이 처리되지 않고(데이터와 Firebase 계정이 남음), 내보내기 파일이 만들어지지 않으며, 보존 기간(개인정보 처리방침 4)이 지켜지지 않는다. 그래서 운영 빌드로 `serve`를 띄워 정기 작업이 돈 것을 확인하는 시험이 CI에서 초록이기 전에는 전환하지 않는다. 연결과 그 시험(`cmd/server` `TestServeHousekeeping`: `WORKER_ENABLED`면 내보내기·계정 삭제·원장 파일·90일 감사 정리가 돌고, 끄면 돌지 않음)은 G6 3단계 앞부분에서 넣었다. 전환 리허설에서는 운영 이미지의 로그에 `housekeeping` 줄이 1분마다 찍히는지도 본다.
   결과(G8 1부 B, 2026-12-30): 리허설 DB에서 운영 이미지(`DEPLOY_ENV=production`, 워커 켬, 푸시 끔, 계정 삭제는 Noop)를 띄워 `housekeeping` 줄이 1분 간격으로 두 번 찍혔다(바뀐 것 없음). 정기 작업·전달·LISTEN 실패 WARN과 ERROR 0.
7. **복구 런북의 migrate 순서**(G6 3단계 뒷부분, 사용자 결정 2026-12-29): Kotlin 이미지의 `reapply-revocations`는 복원된 DB를 그 이미지의 스키마로 올리는 migrate를 먼저 하지만, Go 이미지는 운영 명령에서도 마이그레이션을 하지 않고 스키마가 V13인지 확인만 한다(아니면 1로 끝남, `server-go/README.md` 알려진 차이 27). 그래서 전환 전에 deploy/README "M3 복구 런북" 5·6과 일일 dump 복원 절차를 Go 이미지용으로 고친다: 복원 → `migrate` 서비스(Flyway CLI 일회성) → `reapply-revocations <journal-dir>` → `start-sync-generation <journal-dir> --after-restore` → 서비스 개방. 원장 폴더가 없거나 읽을 수 없는 줄이 있으면 Go는 아무것도 바꾸지 않고 1로 끝나므로(README 'G6 3단계 뒷부분'), 리허설에서 그 경우의 로그를 운영자가 읽고 조치하는 순서도 런북에 적는다.
   결과(G7 1단계, 2026-12-29): deploy/README "M3 복구 런북" 5·6과 일일 dump 복원 줄을 이미지별 순서로 고쳤다(Go: 복원 → `migrate` → `reapply-revocations` → `start-sync-generation`). 거부(없는 원장 디렉터리, 읽을 수 없는 줄)는 끝 상태 1과 로그의 파일·줄을 보고 고친 뒤 다시 돌린다고 적었다. 운영은 건드리지 않았다.

### 4.3 운영 전환 절차(롤백 가능)

1. 새 release 디렉터리(지금 런북의 `snap.sh` 방식), `.env` 백업(`.env.bak-<release>`), 배포 직전 **DB 덤프**(`backup` 서비스 시작 백업 + 수동 덤프, `sha256sum` 확인).
2. compose에 `migrate`(Flyway CLI 일회성) 서비스 추가. 스키마가 이미 V13이므로 "적용할 것 없음"으로 끝나야 한다(이 출력이 확인 항목).
3. `docker compose -p letsalarm … up -d --no-build --no-deps --wait server`로 Go 이미지 기동. SSE 클라이언트는 `retry: 15000`대로 다시 붙는다. 중단은 수 초에서 `stop_grace_period`(20초) 안팎 [추정].
4. 확인: `/api/health/ready`, 서버 로그, 웹 로그인·알람 저장, Android 로그인·동기화·원격 해제(FCM), QR 대기, 워커 처리량(outbox 잔량), 메모리.
5. 롤백: 직전 release의 compose로 `--no-deps server`를 Kotlin 이미지로 다시 올린다. 스키마·`.env`·Flyway 기록이 같으므로 DB 작업은 없다.

준비(G8 2부, 2026-12-30, 사용자 승인 "전환 준비 뒤 진행", 스크립트 리뷰 뒤 실행): 실행용 런북은 deploy/README "Go 서버 전환 런북", 스크립트는 `deploy/release/`의 `make-go-release.sh`(LXC)·`prepare-go.sh`·`cutover-go.sh`·`check-go.sh`·`rollback-go.sh`(VM)다. `compose.oracle.yaml`이 Go 서버(`SERVER_GO_IMAGE`, 512m, `GOMEMLIMIT 400MiB`, `ZONEINFO`)와 `migrate`를 갖고, 지금의 Kotlin compose를 얼린 `compose.oracle.kotlin.yaml`이 롤백 경로로 모든 Go release에 실린다(`.env`의 `SERVER_IMAGE`는 Kotlin 이미지로 남음). `.env`에 새로 넣는 값은 `SERVER_GO_IMAGE` 하나다. 1의 release·`.env.bak`·dump(sha256), 2의 "No migration necessary"(기록 전후 같음), 3, 4의 서버 쪽 확인(실기기 확인은 사용자), 5를 스크립트가 하고, `up` 뒤 확인이 하나라도 실패하면 스크립트가 바로 5를 돌린다. CI image amd64 잡의 `.github/ci/cutover-trial.sh`가 VM 모양의 가짜에서 전환·롤백·실패한 전환 두 가지를 끝까지 돌린다.

결과(G8 2부 B, 2026-12-30 10:32 UTC = 19:32 KST): release `20261230T103051Z`로 전환했다(deploy/README 운영 기록 (21)). `prepare-go.sh`(Kotlin 상대 사전 확인 포함)와 `cutover-go.sh`의 확인이 모두 통과해 롤백하지 않았다. 중단 약 4초, 메모리 10 MiB, tzdb 2026c, Firebase·FCM 준비. 남은 것은 사용자 실기기 확인과 관찰 기간(S8, 4주) 뒤의 G9다.

**롤백 게이트(전환 전 필수)**: Go 서버가 쓴 행을 Kotlin 서버가 읽을 수 있어야 한다. 비교 시험에 "Go로 시나리오 실행 → 같은 DB로 Kotlin 기동 → Kotlin API로 읽기·쓰기" 묶음을 둔다. 대상은 `sync_events`·`delivery_outbox`의 JSON(Kotlin이 strict로 읽음), 봉인 영수증(AES-GCM + AAD 형식), 세션 갱신 재생 암호문, 푸시 토큰 암호문·색인, 초대·QR·설치 키 HMAC, 철회 원장 파일 형식.

결과(G7 1단계, 2026-12-29): 대상 여섯 가지를 한 DB에서 먼저 쓰고 전환 뒤 다른 서버가 읽고 쓰는 엄격 교차 시나리오 `rollback-gate`를 비교 시험에 두었다(GK가 롤백 방향, CI `parity` 잡에서 매 push). 대상마다 같은 방향을 보는 G3~G6 교차 시나리오와의 대응표는 `server-go/README.md` 'G7 롤백 게이트'.

### 4.4 메모리 상한 변화

| | 지금 [사실] | Go [추정] |
|---|---|---|
| `server` | `mem_limit 2g`, `cpus 0.55`, `-Xmx1280m -XX:MaxDirectMemorySize=192m` | 시작 `mem_limit 512m`, `GOMEMLIMIT` 약 400MiB, `cpus` 그대로. 실측 뒤 줄이거나 늘림 |
| `migrate` | 없음(서버 JVM 안에서 Flyway) | 일회성, JVM 기반 Flyway CLI라 `mem_limit 512m` 정도, 끝나면 내려감 |
| 공용 VM | — | 상주 메모리가 약 1.5GB 줄어 PRD 6.6 여유분이 늘어난다(실측으로 확인) |

결정(2026-12-30 사용자, S9): 전환 때 `mem_limit 512m`·`GOMEMLIMIT 400MiB`, `cpus 0.55` 그대로. 관찰 기간 뒤 다시 본다.

실측(G7 4단계, CI 부하 시험, 4.2 3): 같은 부하에서 Go 서버는 37~44 MiB, Kotlin 서버는 220~250 MiB를 썼다(Kotlin JVM은 2코어 미만이라 SerialGC, 힙 50~67 MiB). 위 "약 1.5GB"는 한도끼리의 차이이고, 이 부하에서 실제로 줄어드는 상주 메모리는 약 180~210 MiB다. 운영 데이터와 오래 돈 Kotlin의 메모리는 G8 리허설에서 잰다. 자세한 것은 `server-go/README.md` 'G7 4단계'.

---

## 5. 단계와 규모, 다른 작업과의 순서

규모 S(1~2일)·M(3~5일)·L(1~2주)·XL(2주+) [추정, 1인 기준].

| 단계 | 내용 | 통과 조건 | 규모 |
|---|---|---|---|
| **G0** | ADR 0031 채택, `shared/fixtures/SPEC.md`(Android·Swift와 공용) | 문서 리뷰 | M |
| **G1** | `server-go/` 뼈대: 설정(같은 환경 변수), pgx 풀, Flyway 기록 확인, health, 공통 HTTP 동작(요청 ID, 오류 본문, 엄격 JSON, 본문 제한, 클라이언트 주소), CI 잡, 이미지 두 아키텍처, `migrate` 서비스 초안 | CI 초록 | M |
| **G2** | `internal/domain` + Go fixture 러너 | **서버 대상 스위트 전부 통과(차단)** | XL |
| **G3** | 인증·세션·기기: Firebase 검증, enroll, 앱·웹 세션, CSRF·Origin, reauth·refresh·revoke, 기기·한도·설치 멱등, 속도 제한, 키 파생·암호문 호환 시험 | 비교 시험 해당 묶음 | L |
| **G4** | 알람·그룹·초대·참여·동의·회차 행동·계획·today·ring-plan·기록·가져오기·멱등 영수증 | 비교 시험 해당 묶음, 계약 골든 | XL |
| **G5** | 동기화·SSE·LISTEN 깨우기·전달 워커·FCM | 비교 시험(시험 푸시 송신기), NOTIFY 유실 시험 | L |
| **G6** | QR 로그인(PC·웹), 권리 작업(내보내기·삭제), 정기 작업·보존, 철회 원장, 운영 명령 | 비교 시험, 운영 명령 시험 | L |
| **G7** | 동등성 마무리: 비교 시험 전부, 롤백 게이트, 실서버 스모크 e2e, 부하·메모리 측정 | 4.2절 1·3 | M |
| **G8** | 운영 리허설(4.2절 2)과 전환(4.3절) | 사용자 승인 뒤, 확인 항목 전부 | S |
| **G9** | 관찰 기간(7절 S8), 이상 없으면 Kotlin 정리(6절) | | S |

### 5.1 Android 재작성·iOS와의 순서 (제안)

자원 한계(에이전트 2개 안팎, 순차 빌드)를 기준으로:

1. **G0(SPEC)을 가장 먼저**: Go 러너와 Android 러너가 같은 SPEC을 양쪽에서 검증한다.
2. **G1~G2와 Android R0~R1을 병행**: 둘 다 로직·러너 단계라 서로 기다리지 않는다.
3. **G3~G7과 Android R2(로컬 알람, 서버 불필요)를 병행**.
4. **G8(Go 전환)을 Android R3(계정·동기화) 전에**: 새 Android 앱의 서버 통합을 처음부터 Go 서버에 대해 한다. Go 서버의 첫 운영 검증은 이미 아는 클라이언트(옛 Android 0.2.x, 데스크톱 0.1.x, 웹)로 한다. 서버와 앱을 같은 시기에 바꾸면 장애 원인을 가리기 어렵기 때문에, **Go 전환 뒤 2주 이상 안정된 다음 새 Android 베타(R6)**를 연다. **변경(2026-12-30 사용자 결정): "Go 전환 뒤 2주 안정" 대기를 없애고 R3 개발을 전환 직후 바로 시작한다.** 운영 사용자가 사실상 1명이라 2주 대기로 얻는 신호가 적고, R3 개발 중에는 로컬·CI의 Go 서버만 쓴다. 대신 새 앱을 운영 서버에 붙여 배포하는 것은 Go 전환 뒤 사용자 실기기 확인(TASKS.md)이 끝난 다음에 한다.
5. iOS는 native-migration-plan D7대로(I0은 SPEC 뒤, I1 이후는 Android R6 뒤).

---

## 6. Kotlin `server/`와 `shared/domain`·`shared/conformance` 정리 시점

| 대상 | 지우는 조건 | 방법 |
|---|---|---|
| Kotlin `server/` | G8 전환 + 관찰 기간(S8) 동안 롤백 없음 | 마지막 커밋에 태그(`server-kotlin-final`), 폴더·CI 잡(서버 테스트, 이미지 빌드)·`deploy/server.Dockerfile`·`server-runtime.Dockerfile` 삭제, compose의 이미지를 Go로 고정, `server-go/` → `server/` 이름 변경 |
| `server/` 시험 갈고리(Kotlin) | Kotlin 서버와 함께 | — |
| Go의 시간대 이름 쓰기 거부(`EST`·`HST`·`MST`·`ROC`, 3.2 6 결정) | Kotlin 서버와 함께(S10) | `server-go/internal/service/zones.go`의 `zonesRefusedUntilS10`과 두 사용처(`toRule`, `writableZone`)를 지운다. 비교 시나리오 `zones-refused-until-s10`·`alarm-zones-refused-until-s10`은 Go 단독 시험에서 "받음"으로 바꾼다(README 알려진 차이 17) |
| 비교 시험의 Kotlin 실행 | Kotlin 서버와 함께 | Go 단독 블랙박스 시험으로 남김 |
| `shared`(domain·protocol) | Kotlin 서버 삭제 **그리고** 옛 `androidApp`·`desktopApp`·`shared/*` 삭제(native-migration-plan 6절) | 그때 함께 삭제. Kotlin 서버가 먼저 없어져도 옛 앱이 쓰는 동안은 남는다 |
| `shared/conformance` | `shared`와 같음 | 같음 |
| `shared/fixtures` | 지우지 않음 | Go·Android·Swift(·TS) 러너가 계속 씀 |

native-migration-plan 3.5절의 "Kotlin 서버를 서버 전용으로 좁히기" 제안은 이 결정으로 필요 없어졌다.

---

## 7. 사용자 결정 항목

**사용자 결정(2026-12-21): 모두 권장안.**

| # | 결정 | 선택지 | 권장 | 이유 |
|---|---|---|---|---|
| S1 | 라우터 | 표준 `net/http` / chi / gin·echo | **표준 `net/http`** | Go 1.22+ 패턴으로 충분, 의존 없음 |
| S2 | DB 접근 | pgx + sqlc / pgx만 / GORM | **pgx + sqlc** | SQL을 그대로 두고 타입 검사. SKIP LOCKED·CTE·조건부 갱신을 직접 씀 |
| S3 | 마이그레이션 | Flyway CLI 일회성 컨테이너 / golang-migrate(기록 테이블을 V13으로 기준선 설정) / Flyway 호환 러너 직접 구현 | **Flyway CLI 컨테이너** | 파일·체크섬·`flyway_schema_history`를 그대로 써서 운영 DB·Kotlin 롤백과 바로 호환. 대신 마이그레이션 때만 JVM 컨테이너가 돈다. golang-migrate는 Go만으로 끝나지만 기록 테이블이 둘이 되고 롤백 때 어긋날 수 있다 |
| S4 | 비교 시험 언어 | Go / TypeScript | **Go** | Go 서버의 장기 블랙박스 시험으로 그대로 남는다 |
| S5 | Kotlin 서버에 시험 갈고리 추가 | 추가(시험 모드 전용) / 추가 없이 Go만 시험 | **추가** | 두 서버 비교의 전제. 운영(`DEPLOY_ENV=production`)에서는 켜지지 않게 |
| S6 | 운영 데이터 리허설 | VM 안 별도 DB에 덤프 복원 / 리허설 없이 전환 / 덤프를 LXC로 가져옴 | **VM 안 별도 DB** | 운영 데이터를 밖으로 옮기지 않고 우리 Compose 프로젝트 안에서 끝남 |
| S7 | 전환 시점 | Android R3 전 / Android 출시 뒤 | **Android R3 전, 새 Android 베타는 Go 전환 2주 뒤** | 5.1절 |
| S8 | Kotlin 서버 삭제까지 관찰 기간 | 2주 / 4주 | **4주** | 롤백 이미지·런북을 유지할 기간 |
| S9 | 메모리 상한 | 512m로 시작 / 지금 2g 유지 후 줄임 | **512m로 시작, 실측 뒤 조정** | 공용 VM 여유분. 실측이 크면 그대로 늘림 |
| S10 | 폴더 이름 | 병행 중 `server-go/`, 삭제 뒤 `server/` / 처음부터 다른 이름 고정 | **병행 중 `server-go/` → 삭제 뒤 `server/`** | 최종 구조가 지금과 같은 이름 |

**결정(2026-12-30 사용자): Go 내장본.** (원래 결정 대기, G8에서 정함, 2026-12-21 G2 리뷰에서 나옴) 운영 이미지가 쓰는 tzdb. `time/tzdata` 임포트만으로는 고정되지 않는다(2절 도메인 행).

| 선택지 | 버전이 정해지는 곳 | 비고 |
|---|---|---|
| **Go 내장본**: 이미지에 `ZONEINFO`로 빌드에 쓴 Go의 `lib/time/zoneinfo.zip`을 지정(권장) | Go 툴체인 버전(1.27.5 = 2026c) | `LoadZone`의 이름 목록(`zonenames.go`)과 같은 출처. CI 러너의 두 번째 실행과 같다. tzdb를 올리려면 Go를 올린다 |
| 기반 이미지의 시스템 tzdata(지금 상태) | distroless 이미지 digest(Debian tzdata 패키지) | 따로 할 일이 없지만 버전을 이미지마다 확인해 기록해야 하고, 이름 목록과 출처가 다르다 |

---

## 출처

저장소: `server/src/main/kotlin/app/larmu/server/`(`Routes.kt`, `Application.kt`, `Config.kt`, `Crypto.kt`, `http/Http.kt`, `auth/Identity.kt`, `push/Push.kt`, `worker/Worker.kt`, `worker/Housekeeping.kt`, `service/*`, `db/Db.kt`),
`server/src/main/resources/db/migration/`, `server/src/test/kotlin/app/larmu/server/`(`TestSupport.kt`, `WebContractTest.kt`, `SharedConformanceTest.kt`), `shared/src/commonMain/.../protocol/Serializers.kt`, `deploy/compose.yaml`, `deploy/README.md`,
`deploy/server.Dockerfile`, `web/playwright.config.ts`, `desktopApp/.../auth/LoopbackOAuth.kt`, 커밋 `d8bef4f5`(V10 비움), worklog「같은 앱 재설치는 같은 기기(V11)」「멱등 영수증 비밀 봉인」「웹 QR 로그인」.

외부 라이브러리(이름만, 버전은 착수 때 고정): Go 표준 `net/http`·`log/slog`·`encoding/json`·`crypto/*`·`time/tzdata`, pgx v5, sqlc, testcontainers-go, Firebase Admin Go SDK(`firebase.google.com/go/v4`, FCM과 계정 삭제: ADR 0039, ID 토큰 검증에는 쓰지 않음: ADR 0036), Flyway CLI 공식 이미지.

확인하지 못한 것: Go `encoding/json`과 kotlinx strict의 경계 동작 차이 전부(중복 키, 큰 수, 빈 객체·null 처리, 비교 시험으로 확인), Flyway CLI 이미지의 arm64 지원과 크기(착수 때 확인), 운영 데이터에서의 Go 서버 메모리(CI 부하 실측은 4.4 아래, 운영 데이터는 G8 리허설).
