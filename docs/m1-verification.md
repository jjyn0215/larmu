# M1 검증 기록 — 2026-10-15

범위: PRD 개정5 §10 M1(shared 도메인+fixture). 계획은 [m1-plan.md](m1-plan.md), 결정/차이는 [worklog.md](worklog.md) "M1" 절.
로컬 LXC(amd64, JDK17)에서만 실행했다. 원격 VM(oracle-test3)·redroid 접속, 커밋/push 없음. **실기기·서버 운영 검증이 아니다.**

## 리뷰(Gemini) 반영 — 2026-10-15 12:49 UTC

| # | 반영 | 검증 |
|---|---|---|
| 1 | `ProtocolJson.tolerant`(클라이언트 수신: FCM/sync/SSE, 미지 키 무시)와 `ProtocolJson.strict`(서버 요청 검증, 미지 키 거부) 분리. `decodeForClient`/`decodeFcmForClient`는 예외 없이 Ok/Unsupported(높은 schemaVersion)/Failed(같은 버전 해석 불가)를 반환. 호환 규칙은 README M1 절 | protocol.json `forwardCompat`: 봉투·본문·중첩 DTO·FCM 키에 미지 필드 추가 시 클라이언트 결과가 기준과 동일, strict 봉투 디코드는 거부, schemaVersion 2 → UNSUPPORTED(eventId 보존), 같은 버전 미지 타입 → FAILED. `targetUserIds`는 tolerant면 조용히 버려지고 strict만 거부함을 함께 고정 |
| 2 | 러너를 테스트 전용 모듈 `:shared:conformance`로 이동(`:shared` commonTest·`:server` test만 의존). `Sha1` public 전환. AGENTS.md 모듈 규칙 1줄 추가 | `checkDebugApkBoundary`(assembleDebug 후속, 해당 variant APK dex에 domain 존재·conformance 부재), BoundaryTest `runtimeClasspathHasNoTestOrClientModules`(서버 production runtime classpath 검사). 변조(androidApp/server `implementation(:shared:conformance)`) 시 둘 다 실패, 원복 확인. 서버 installDist lib 51개에 conformance/storage/SQLDelight 없음 |
| 3 | DecimalLongSerializer: 형식 오류·19자리 범위 초과 모두 `SerializationException`(toLongOrNull) | BoundsTest: `9223372036854775808`, `9999999999999999999`, 20자리, `-1`, `01`, 빈 문자열 |
| 4 | `plan` 창 ≤366일, `next` ≤100개를 require로 거부. 열린 범위 스캔 상한은 `개수×7+8`일(주간 규칙 불변식)이고 넘으면 오류. 가득 찬 뒤에는 인접일 병합만 확인하고 종료 | BoundsTest: 366일 창 52회차, +1ms 거부, MON 주간 100개(이전 400일 고정 상한이면 약 57개로 조용히 잘림), 101개 거부, Apia 경계 병합 유지 |
| 5 | 먼저 테스트 추가 후 현재 코드로 실행: reconcile.json에 member 없음+만료 이전 버전 vs 같은 instant 새 버전(08:00/07:05/07:59:59), finalized 만료 항목 시나리오 추가 → **수정 전 코드에서 모두 통과(실제 영향 없음)**. 근거: dedupe는 SCHEDULED 후보에만 적용되는데, member 없는 항목이 만료됐다면 같은 instant 후보도 이미 만료(EXPIRED)라 dedupe 경로에 오지 않는다. 그 뒤 `statusOf` 하나로 판정을 통일(동작 변화 없음) | reconcile 41 case 통과 |

| 명령 (`--rerun-tasks`, 115 tasks 실행) | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :shared:storage:jvmTest :server:test :androidApp:testDebugUnitTest :androidApp:assembleDebug --rerun-tasks` | BUILD SUCCESSFUL. 테스트 shared JVM 17·Android unit 16·storage 9·server 7·androidApp 4, 실패/에러/skip 0. `checkDebugApkBoundary` 통과 |
| conformance(JVM / Android unit / server) | 각각 13 suite, 355 case, 1,205 check, 실패 0 |
| `pnpm -C web build`, reference.py 재생성 diff, 서버 전용 installDist, Kotlin 경고 | 성공 / 변화 없음 / test·client jar 없음 / 0건 |

| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` / `docker compose … config --quiet` (12:50~12:52 UTC, 수정 없음) | 둘 다 성공. linux/amd64 `sha256:f25c4706…`. 이미지 `/app/lib` jar 51개를 꺼내 zip 스캔: `dev/letsalarm/shared/conformance/` 클래스 0, conformance/storage/SQLDelight/SQLite/테스트 jar 없음, domain(`OccurrenceId`)은 `shared-jvm.jar`에만 존재 |

새 모듈 `:shared:conformance`는 자체 테스트가 없고 위 `:shared`·`:server` 테스트로 실행되므로 검증 명령은 바뀌지 않는다.
아래 표들은 리뷰 반영 전(12:34) 기록이다.

## 실행 결과 (순차, 2026-10-15 12:34~12:35 UTC)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :shared:storage:jvmTest :server:test :androidApp:testDebugUnitTest :androidApp:assembleDebug --rerun-tasks` | BUILD SUCCESSFUL, 101 tasks 모두 실행, 실패/에러/skip 0 |
| `pnpm -C web build` | 성공(웹 변경 없음) |
| 보조: `python3 -I shared/fixtures/tools/reference.py` | 재생성 결과 13개 JSON SHA-256 변화 없음 |
| 보조: `./gradlew -PenableAndroid=false -PenableIos=false :server:installDist` | 서버 lib 51개, SQLDelight/SQLite/Compose/Android/Firebase/storage jar 없음. kotlinx-serialization 1.9.0·datetime 0.6.2 |
| 보조: `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` | 성공 |
| 보조: `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공(내부 Gradle 1m42s), linux/amd64 `sha256:dd643940…` |
| 보조: Kotlin 컴파일 경고 | shared/storage/server 재컴파일 `w:`/`e:` 0건 |

| 태스크 | 테스트 | 내용 |
|---|---|---|
| `:shared:jvmTest` | 13 | Conformance 3(13 suite 실행)·DomainTest 8·FixtureEscaping 1·JDK SHA-1 교차 1 |
| `:shared:testDebugUnitTest` | 12 | 같은 commonTest를 Android unit(호스트 JVM)에서 실행 |
| `:shared:storage:jvmTest` | 9 | v1→v2 마이그레이션 동등성 1·LocalLedger 8 |
| `:server:test` | 6 | SharedConformance 1(원본 fixture 디렉터리)·Boundary 3·Health 1·Database 1(Testcontainers PostgreSQL) |
| `:androidApp:testDebugUnitTest` | 4 | M0 RingingPolicy 3·Manifest 1(변경 없음) |

### 공통 fixture 동일 결과 (NFR-012, PRD 9.1 KMP 동일성)

같은 13개 JSON을 세 경로에서 같은 러너(`shared` commonMain `Conformance`)로 판정:

| 실행 경로 | suite | case | check | 실패 |
|---|---|---|---|---|
| JVM (`:shared:jvmTest`) | 13 | 347 | 1,192 | 0 |
| Android unit (`:shared:testDebugUnitTest`, Android variant) | 13 | 347 | 1,192 | 0 |
| 서버 JVM classpath (`:server:test`, `shared/fixtures` 직접 읽기) | 13 | 347 | 1,192 | 0 |

suite별(case/check): consent 31/142, consentMatrix 96/384, memberReducer 18/215(시나리오), occurrenceId 17/32, plan 22/132, protocol 49/84,
reconcile 35/21(시나리오×시점), recovery 12/12, revision 23/76, sha1 11/11, snoozeGate 26/76, stringEscaping 1/1, wallTimeToUtc 6/6.
protocol suite는 wire 바이트(golden 3건)가 Python 참조 직렬화와 바이트 단위로 같음을 확인한다.

### 테스트가 실제로 실패를 잡는지 (변조 시험, 원복 확인)

| 변조 | 결과 |
|---|---|
| `MAX_REMOTE_SNOOZES` 2→3, plan.json 기대 시각 1건 1분 변경, EffectGuard pending revoke 검사 제거 | consent 3·memberReducer 3·plan 1·snoozeGate 2 실패 검출 |
| `1.sqm`에서 CHECK 1개 제거 | `LedgerMigrationTest` 실패 검출 |

### 정적 값

- 회차 ID namespace `c55fd2f2-1569-5362-b84e-8ace7f38f41b`(=uuid5(URL, "urn:letsalarm:occurrence:v1")), effect namespace `a61a50bd-9854-51e1-857a-376681c7f649`.
- 20명 그룹 최악 예시(80자 이모지 제목·참여·binding·ownState·effect 1개) FCM data 2,646B(≤3,500, PRD 예산 2,800B 예시 이내).
  현재 울림 STOP compact 1,143B(목표 ≤1,500). ownState/effect 4개씩이면 4,800B → SYNC_FETCH_HINT 709B로 강등.

## 미검증·한계

- Android unit은 호스트 JVM tzdb(Debian openjdk17)로 실행된다. 단말 tzdb/ICU 동일성, iOS Native는 미실행(M2/M9).
- Python 참조 기대값은 시스템 tzdata 2025b 기준이다. 2026~2028 대상 시간대 규칙은 고정이지만 tzdb 개정 시 재생성/비교가 필요하다.
- 원장 API(`LocalLedger`)는 JDBC SQLite에서만 실행했다. Android SQLite 드라이버·Direct Boot DE 저장소 분리는 M2.
- 서버 Exposed 테이블/트랜잭션으로 `ServerMemberReducer`·`FanOutPlanner`를 감싸는 원자 UPDATE·outbox는 M3. 현재는 순수 판정만 서버 classpath에서 검증.
- ARM64 실행은 하지 않았다(amd64 결과만).
