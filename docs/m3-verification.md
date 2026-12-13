# M3 검증 기록 — 서버 API/동기화/전달/백업 (2026-10-18)

범위: PRD 개정5 §10 M3(§6.2·6.4·6.6·6.7·7.1~7.3·8·9). 계획·API 매핑·인가 매트릭스·워커 설계는 [m3-plan.md](m3-plan.md),
문서와 다른 결정은 [worklog.md](worklog.md) "M3" 절. 1~6절은 로컬 LXC(amd64, JDK17, Docker 29)에서만 실행했다. oracle-test3 재배포는 사용자 승인 후 7절에 따로 기록했다(커밋/push 없음).
로컬 Compose·Testcontainers 결과는 운영(ARM64 공용 VM) 검증이 아니다. 실제 사용자 Google 로그인 token 검증과 실제 FCM 기기 전송은 아직 하지 않았다(M4).
Firebase 콘솔/CLI 설정(Google 공급자 활성화, 2026-10-19)은 4.1절, 운영 Firebase 모드 전환은 8절(실패·롤백)과 9절(수정 후 성공)에 있다.

## 1. 검증 명령 (순차, `--rerun-tasks`, 최종 재실행 2026-10-18 02:3x KST)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :server:test --rerun-tasks` | 성공. shared JVM 24·Android unit 23·server 48, 실패/skip 0 |
| `./gradlew :shared:storage:jvmTest --rerun-tasks` | 성공. 13 |
| `./gradlew :androidApp:testDebugUnitTest --rerun-tasks` | 성공. 49(M2 47 + ServerContract 2) |
| `./gradlew :androidApp:assembleDebug` | 성공. `checkDebugApkBoundary`: shared domain 있음·conformance 없음 |
| `pnpm -C web build` | 성공(웹 변경 없음) |
| `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` | 성공(+`compose.firebase.yaml` 오버레이, `compose.oracle.yaml` 임시 env로도 성공) |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공(내부 Gradle 2m44s), linux/amd64 `sha256:fb6e873f…`, 289MB. 최종 재실행은 같은 소스라 캐시 일치 |
| 보조: `-PenableAndroid=false -PenableIos=false :server:installDist` | lib 84 jar(34MB). sqldelight/sqlite/storage/conformance/android/compose/firestore/cloud-storage 없음, Netty 단일 4.2.18 |
| 보조: `docker build -f deploy/postgres-pitr.Dockerfile -t lets-alarm-postgres:local .` | 성공(postgres:17.5 digest + pgbackrest 2.59.3), 421MB |

## 2. 서버 테스트 (Testcontainers PostgreSQL 17.5, 컨테이너 1개·테스트별 새 DB+Flyway)

| 클래스 | 수 | 내용 (PRD ID) |
|---|---|---|
| AccountDeviceTest | 8 | 16+ 미확인/false 403 AGE_REQUIRED·ID token만으로 기기/세션 불가·Google 외 공급자 403·미지 필드 400·offset zone 거부(FR-003/026), 설치 멱등+sessionEpoch++·이전 세션 401(6.4 세션), **동시 8대 등록 → 5대 201·3대 422** 자동 축출 0·철회 후 재활성(FR-004), FCM 토큰 계정 간 이동·미노출·타인 기기 404, 로그아웃/ALL·철회 원장, 웹 CSRF/Origin·alarmEnabled 불가(FR-029), 재인증 5분/10분 창, 멱등 replay·키 충돌 409·revision 409 |
| GroupAlarmTest | 8 | 초대 HMAC 저장·미리보기만으로 미가입·**maxUses 경쟁 1건만 수락**·회수/만료 410·실패 5회 후 429(PRD 8), 역할/Admin 제한/승계 동의 이전/탈퇴·재가입 epoch·공유 OFF 초기화(FR-005/006), 20명·10그룹 한도, 알람 CAS 409·버전/effectiveAt·삭제 410(FR-007), plan projection 같은 UTC/ID·로캘/12h 표시·31일 초과 400(FR-017), 참여 기본 OFF·명시 동의·GROUP은 동의 필요·fail-safe 철회 epoch++·개인 SELF 전용·바인딩 CAS(FR-008/010/025), import 멱등·로컬 ID 유지, 개인 100개 한도·페이지 |
| ActionFanOutTest | 9 | GROUP 해제가 동의한 참여자에만·발신자 집계만·actor 비공개·본인 상태와 effect 분리(FR-010/012), Web 403 WEB_ACTION_NOT_SUPPORTED(본문 오류여도)·iOS 403·targetUserIds 400·위조/타인 회차 404(FR-029), **RINGING 30초 증거·60초 cooldown·원격2·총3·본인 1회 보호**(FR-011), **두 기기 동시 스누즈 1건만 200·나머지 409+memberState**, **7명 동시 원격 스누즈 → 원격 정확히 2·DB 2/2**, 120초 초과 TOO_LATE·멱등 replay, 철회 → PENDING effect REVOKED·sync 재생 0·재동의 후 부활 0(FR-025), 개인 알람 SELF·opt-out 후 시작 회차 본인 종료·미래 시각 422, 공유 OFF 필터/ON 공개/OFF fail-safe로 과거 숨김(FR-012) |
| SyncTest | 5 | 수신자 본인 projection·타 멤버 ID 0·cursor paging 단조(7.3), 이전 멤버십 이벤트 숨김(종료 이벤트만)·재가입 epoch 분리, snapshot cursor 일치·유효 effect만·31일 뒤 410 FULL_SYNC_REQUIRED(6.4 복구), **SSE Last-Event-ID 재생 + 새 커밋이 NOTIFY로 즉시 스트림**, SSE 401/410 |
| DeliveryWorkerTest | 6 | 현재 울림 기기 HIGH·비울림 NORMAL·compact 명령 ≤1,500B·TTL ≤120s·클라이언트 codec 디코드(6.4/FR-028), **NOTIFY 경로 지연 <3s, NOTIFY 유실(drop) 시 1s 폴링 복구·정확히 1회**, **claim 후 crash: 유효 lease는 탈취 0, 31s 뒤 재claim·지연 완료가 덮어쓰지 못함, 두 워커 SKIP LOCKED 교집합 0**, Retry backoff ≤2s jitter·UNREGISTERED 토큰 제거·**전송 전 철회 재인가 drop**·로그아웃 후 미전송·만료 HIGH 명령 미전송, 3,500B 초과 SYNC_FETCH_HINT NORMAL, **20명×5기기 99건 각 ≤3,500B·타 멤버 ID 0**(이모지 80자 제목) |
| RightsTest | 4 | export 재인증·본인 데이터만·토큰/타인 0·1시간 뒤 410(FR-019), 삭제 즉시 전 세션 401·승계 동의자에게 Owner 이전·무승계 그룹 아카이브+미래 알람 tombstone·상태 토큰·purge 후 잔존 0·Firebase AuthAdmin 삭제 호출·재가입은 새 사용자(FR-016, 5.3), 철회 원장 JSONL export→복원 가정 상태에 재적용(세션 401·동의 OFF·epoch 유지)·재적용 멱등(6.7), 감사 로그 원문 ID/이메일/토큰/초대 코드 0·AUTHZ_DENIED 기록(NFR-008/009) |
| AuthorizationMatrixTest | 1 (90 케이스) | 익명·철회 세션 401 ×21 경로, 외부인 404 ×20, Member/Admin/Owner/Web 경계(4절 매트릭스), 거부 후 개인 알람 불변 |
| DatabaseTest | 1 | Flyway V1→V2, M0 outbox 제거, NOTIFY는 commit 후에만·shard payload 숫자만, CHECK 위반 거부 |
| BoundaryTest | 4 | 서버 runtime classpath: 클라이언트/테스트 모듈 0, firebase-admin 있음·Firestore/Storage 없음·Netty 단일 버전, 클라이언트 SDK 클래스 미로딩 |
| SharedConformanceTest / HealthTest | 1 / 1 | 공통 fixture 13 suite 서버 classpath 통과 / health |

shared: `ApiContractTest` 3(decimal-string·strict 거부·실행 보고 직렬화)이 JVM·Android unit 양쪽에 추가됐다.

## 3. 로컬 Compose smoke + PITR 리허설 — `deploy/backup/pitr-rehearsal.sh`

로그: [evidence/m3-pitr-2026-10-18/rehearsal.log](spikes/evidence/m3-pitr-2026-10-18/rehearsal.log). 별도 프로젝트 `letsalarm-pitr`, 127.0.0.1:18088, 비밀은 임시 600 디렉터리(출력 없음),
`AUTH_VERIFIER=dev-insecure`(로컬 전용)·`PUSH_SENDER=log`. 실행 후 컨테이너/볼륨 0개로 정리 확인. 기존 컨테이너(wntlr/portainer) 미접촉.

| 단계 | 결과 |
|---|---|
| 기동 | caddy/server/postgres(pgBackRest)/pgbackrest sidecar 모두 healthy, `/api/health` ok·`/api/health/ready` ready, 웹 루트 200 |
| API smoke | 16+ 미확인 enroll 403, 기기 로그인→개인/그룹 알람→참여(동의)→sync 3건·snapshot cursor 3, 웹 세션 201 |
| 자원(유휴 단일 시점) | server 134MiB/2GiB, postgres 57MiB/3GiB, caddy 11MiB/150MiB, pgbackrest 3MiB/500MiB |
| 백업 | stanza ok·cipher aes-256-cbc, 첫 full 4초(DB 36.8MB, repo 4MB zstd) |
| T 이후 | 알람 1건 추가 + 동의 철회 → 철회 원장 JSONL sink에 export(≤60초 주기, 이번 39초) → `pg_switch_wal`·`check` ok |
| 복원 | 정지 후 **새 볼륨**에 `restore --type=time --target=T --target-action=promote`, 복원+승격 **14초** |
| 검증 | before-target=1·after-target=0(T 이후 쓰기 없음), 복원 직후 동의 ON(T 시점) → `reapply-revocations` entries=1 applied=1 → **OFF·epoch 2** |

RPO: 리허설은 WAL switch를 강제해 0에 가깝다. 운영 RPO 상한은 archive_timeout 60초 + archive-push 지연이며, 2분 경고·5분 위반 경보는
외부 관측 도입(M7) 때 연결한다. RTO 4시간 실측(새 VM 확보 포함)은 OCI 자격증명·대체 VM 확보 후 M6 훈련 항목이다.

## 4. Firebase (CLI, 2026-10-18·19)

- 새 프로젝트 **`letsalarm-dev`**(표시 이름 "Lets alarm dev", 번호 597198171586). 기존 alarm-b70d1/buss-8a962/haas-59393 미사용·미변경.
- Android 앱 2개: `dev.letsalarm.android`(SHA 없음, 운영 프로젝트는 출시 전 별도), `dev.letsalarm.android.debug`(debug keystore SHA-1 등록).
  Web 앱 1개. 설정 파일은 `~/.config/letsalarm/firebase/`(700/600)와 gitignore된 `androidApp/src/debug/google-services.json`(google-services 플러그인 미적용, 내용 미출력).
- 2026-10-18에는 콘솔 작업을 하지 않았고 `oauth_client`가 0개였다. Google 공급자는 2026-10-19 CLI로 활성화했다(4.1). 서비스 계정 키는 아직 없다.

### 4.1 Google 로그인 공급자·FCM API·설정 재다운로드 (사용자 승인 2026-10-19, firebase-tools 15.30.2)

모든 명령에 `--project letsalarm-dev`를 붙였다. 다른 프로젝트는 조회하지 않았다. 지원 이메일·토큰·OAuth client secret은 출력하거나 저장하지 않았다.

| 단계 | 방법 | 결과 |
|---|---|---|
| 사전 조회 | Identity Toolkit Admin v2 `GET projects/letsalarm-dev/defaultSupportedIdpConfigs/google.com`(CLI 로그인 토큰) | 404 `CONFIGURATION_NOT_FOUND`(미구성) |
| 설정 | 저장소 밖 임시 디렉터리(700)에 auth 전용 `firebase.json`(600) 생성. 형식은 [deploy/firebase/firebase.auth.example.json](../deploy/firebase/firebase.auth.example.json)이며, 지원 이메일은 CLI 로그인 계정 값을 파일에만 썼다 | `googleSignIn.oAuthBrandDisplayName="Let's alarm (dev)"`, `authorizedRedirectUris=[https://letsalarm-dev.firebaseapp.com/__/auth/handler]` |
| 미리보기 | `firebase deploy --only auth --project letsalarm-dev --dry-run --non-interactive` | `Dry run complete!`(prepare만 실행, 기존 Web 앱 재사용) |
| 적용 | `firebase deploy --only auth --project letsalarm-dev --non-interactive`(내부 `provisionFirebaseApp` + `firebaseAuthInput.googleSigninProviderMode=PROVIDER_ENABLED`) | `Auth providers enabled: Google sign-in`. 임시 파일·디렉터리는 삭제 |
| 사후 조회 | 같은 GET | 200, `enabled=true`, clientId/clientSecret 존재(값 미출력) |
| FCM | Service Usage `GET projects/letsalarm-dev/services/fcm.googleapis.com`(조회만) | `ENABLED`(FCM HTTP v1). `identitytoolkit.googleapis.com`도 `ENABLED` |
| 설정 재다운로드 | `firebase apps:sdkconfig <ANDROID 또는 WEB> <appId> --project letsalarm-dev --out <700 staging>` → 기존 파일을 같은 폴더 `.bak`(600)로 보관 후 600으로 교체 | 아래 표 |

`oauth_client` 개수(`client_type` 1=Android, 3=Web; 두 Android 파일은 프로젝트 전체 내용이라 동일):

| 파일의 client | 이전 | 이후 |
|---|---|---|
| `dev.letsalarm.android.debug` | 0 | 2(Android 1, Web 1). Android 항목의 certificate_hash는 debug keystore SHA-1과 일치 |
| `dev.letsalarm.android` | 0 | 1(Web 1). SHA 미등록이라 Android client 없음 |
| `appinvite_service.other_platform_oauth_client`(각 client) | 0 | 1(Web 1) |
| Web `web-sdkconfig.json` | — | 내용 변화 없음(SDK 설정에는 OAuth client가 없다) |

- 갱신 위치: `~/.config/letsalarm/firebase/{google-services.debug.json,google-services.release-dev.json,web-sdkconfig.json}`(+ `.bak`)와
  `androidApp/src/debug/google-services.json`(debug 파일과 동일). 저장소 안에는 `.bak`를 두지 않았다. `*.bak`는 gitignore 대상이 아니고,
  이전 내용은 `google-services.debug.json.bak`과 같다.
- 남은 콘솔 작업(사용자): Firebase 콘솔 → 프로젝트 설정(톱니바퀴) → 서비스 계정 → Firebase Admin SDK → "새 비공개 키 생성".
  받은 파일은 `~/.config/letsalarm/firebase-admin-letsalarm-dev.json`(600)에 두고 저장소 밖에서만 쓴다([deploy/compose.firebase.yaml](../deploy/compose.firebase.yaml)).
- 실제 Google 로그인으로 ID token을 받아 서버에서 검증하는 흐름과 FCM 전송은 아직 실행하지 않았다(키 없음, 앱 로그인은 M4).

## 5. 미검증·한계

- 운영은 2026-10-18 16:04 UTC부터 Firebase 모드다(9절). 가짜·만료·위조 token이 401로 거부되는 것까지만 확인했다. 실제 사용자 ID token 검증·실제 FCM 기기 전송·Firebase 계정 삭제는 아직 실행하지 않았다(앱 로그인·기기 등록은 M4). FCM HIGH 우선순위의 실제 기기 도달/강등은 M6 실기기 항목.
- ARM64(A1) 실행·공용 VM 동시부하·기존 서비스 영향은 미검증(amd64 로컬만). 자원 수치는 유휴 단일 시점.
- OCI Object Storage(S3) repo·외부 철회 원장 업로드는 자격증명 없어 설계/설정까지만. pgBackRest 이미지는 oracle 구성에 아직 없음(재배포 체크리스트).
- Android HTTP 전송·FCM 수신 서비스·로그인·snapshot 대사는 M4(이번에는 경로 매핑/어댑터 seam만).

## 6. 리뷰 반영 (공식 Review, Gemini, 조건부 반려 → 반영, 2026-10-18)

내부 리뷰 서브에이전트는 결과 없이 중지했다(공식 리뷰 아님). 아래는 공식 리뷰 지적이다. 각 항목을 `ReviewFixesTest`(14개)로 **먼저 재현**했다:
수정 전 13개 실패·1개(`c1MembershipReapplyKeepsALaterPeriod`)는 기존 `m.epoch < epoch` 조건으로 이미 올바름 → 회귀 고정용으로 유지.

| 항목 | 재현(수정 전 실패) | 수정 |
|---|---|---|
| C-1 멤버십 | 탈퇴→재가입→재탈퇴 후 1기 복원·reapply → epoch 2(원장 최대 4 미달), 재가입 시 3 재사용 | 행을 removed 여부와 무관하게 잠금 조회, `epoch ≥ journal`이면 no-op, 아니면(활성 시 종료 후) `epoch=GREATEST(…, journal)`·`removed_at=COALESCE`·share OFF. 재가입 epoch 5>4, 구 epoch 봉투 STALE 확인 |
| C-1 동의 | participation 행 없는 복원 상태에서 CONSENT_REVOKED 건너뜀(JSON null) | 알람·사용자 존재 시 opted_in=false·해당 consent epoch=journal로 생성. 기존 행은 `epoch < journal`일 때만 철회(원장보다 새 재동의는 유지). 재동의 epoch 3>2 |
| C-1 멤버십 행 없음(재검증 경미) | T 이후 최초 가입→탈퇴를 T로 복원하면 행이 없어 건너뜀 → 재가입 시 epoch 1 재사용 | 그룹이 있으면 `removed_at=now`·`membership_epoch=journal`인 비활성 행 생성, 재가입 epoch 3>2·재적용 멱등(`c1MembershipReapplyRecreatesMissingRow`) |
| C-1 기기/세션 | 철회 후 재로그인(더 큰 epoch) 기기를 reapply가 다시 철회(401) | 기기 epoch ≥ journal이면 no-op(값 기준 멱등). reapply 경로는 원장 재기록 0(`endMembership(journaled=false)`) 확인 |
| M-1 | XFF 첫 항목을 바꾼 31회 enroll이 429 없이 통과 | 서버는 신뢰 프록시 1단: XFF **마지막** 항목(없으면 remote). Caddy `header_up X-Forwarded-For {remote_host}` |
| M-2 | auth_time 6분 전 토큰 재인증 거부(5분 규칙)·창이 호출 시각 기준 | 창을 **auth_time 기준 10분**으로(`reauth_at=auth_time`), 같은 auth_time의 갱신 토큰으로 연장 불가. 실 verifier 클레임 매핑을 순수 함수로 분리해 auth_time 없는 토큰(iat만) 거부를 단위 시험. **재현 근거:** 기존 코드도 iat가 아닌 auth_time을 읽었다(우회는 재현 안 됨) — 창 기준만 변경 |
| M-3 | 로그아웃·만료된 WEB 행 3개가 /devices에 노출 | 목록·export는 활성 세션이 있는 WEB만, 웹 로그인 시 세션 없는 WEB 행 철회(+기존 30일 정리) |
| M-4 | 바인딩 변경 이벤트 revision 동일 → shared `RevisionGuard` DUPLICATE | participation revision 단조 증가, 바인딩은 해당 기기에만 투영(다른 기기 envelope에서 제거), push는 대상 기기만(`PushRoute.ONLY_DEVICE`) |
| M-5 | 탈퇴 후에도 `event: group` 수신 | 매 깨움마다 세션 검증·그룹 재조회(shard listener 갱신)·drain, group 힌트는 현재 그룹 shard일 때만. 세션 철회 시 `notifyUser`로 즉시 깨움 → `session-revoked`·종료 |
| M-6 | 삭제 직후 housekeeping이 대기 중인 SESSION_REVOKED outbox까지 purge | 사용자 outbox가 모두 종결(sent/dead)되거나 10분 유예 후에만 purge. 전송 실패가 계속돼도 10분 뒤 완료 |
| M-7 | (스크립트) 첫 full 직후 같은 날 18:30 diff 중복 | 첫 full 후 `last_backup_day` 기록, sidecar healthcheck `pitr-health.sh`(repo 최신 백업 ≤26h·archive check ≤90분). compose.oracle.yaml은 PITR 설계·체크리스트 주석만 |
| m-1 | Origin 없는 `/sessions/web`·쿠키 쓰기 허용 | 둘 다 Origin 필수(403 ORIGIN_REQUIRED/DENIED). 테스트 헬퍼 웹 액터는 기본 Origin |
| m-2 | 재현 불가(5,000건 배치 안에서 비결정적) — 근거: 정렬 없는 LIMIT은 오래된 이벤트를 남기고 새 것을 지울 수 있어 floor가 앞서갈 수 있음 | 하위 쿼리 `ORDER BY created_at, event_seq` |
| m-3 | 탈퇴 후 기록/export에 그룹 알람의 **현재** 제목 노출 | 현재 멤버가 아닌 그룹 알람 제목 null(본인 기록은 유지) |
| m-4 | REMOTE_EFFECT_REVOKED aggregateRevision이 epoch ms(같은 시각 두 철회 동일) | (대상, 회차)의 effect_revision 합(철회마다 증가, 작은 정수) |
| m-5 | opt-in 변경 시 alarm_group NOTIFY 없음 | 그룹 알람 opted_in 변경·멤버십 종료 시 `notifyGroup` |

의도된 동작 변경으로 기존 테스트 2개 기대값 갱신: 재인증 거부 경계(10분 초과 auth_time), 삭제 완료 전 워커 drain(M-6).

### 반영 후 재실행 (순차, 2026-10-18)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :server:test --rerun-tasks` | 성공. shared JVM 24·Android unit 23·**server 62**(48+ReviewFixes 14). 재검증 경미 반영 후 `:server:test` **63**(ReviewFixes 15) |
| `./gradlew :shared:storage:jvmTest --rerun-tasks` / `:androidApp:testDebugUnitTest --rerun-tasks` | 13 / 49 |
| `./gradlew :androidApp:assembleDebug`, `pnpm -C web build`, `docker compose … config --quiet` | 성공(APK 경계 통과) |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공 2m58s, linux/amd64 `sha256:170d5ad7…` |
| `deploy/backup/pitr-rehearsal.sh` | PASS — smoke(health/ready/웹 200·16+ 미확인 403·sync 3·웹 세션 201) + **pgbackrest sidecar healthy** + T 복원 before=1/after=0 + reapply 후 동의 OFF(epoch 2), 복원+승격 20초, 잔여 컨테이너/볼륨 0. 로그 [rehearsal-review.log](spikes/evidence/m3-pitr-2026-10-18/rehearsal-review.log) |

### 운영 백업 상태 (명시)

**현재 oracle-test3 운영은 같은 VM의 일일 `pg_dump`뿐이므로 PRD NFR-005의 RPO ≤5분·VM 소실 보호를 충족하지 못한다.** pgBackRest PITR은 로컬 Compose에서만
검증했고, OCI Object Storage 자격증명·arm64 이미지 digest 확보 후 compose.oracle.yaml 주석의 체크리스트대로 전환해야 한다.

## 7. oracle-test3 재배포 (사용자 승인 2026-10-18, Flyway V2 포함)

정책은 그대로 지켰다: `~/letsalarm`/Compose 프로젝트 `letsalarm`만 변경. sudo·호스트 패키지·방화벽·기존 컨테이너 조작·전역 prune 없음, 커밋/push 없음.
release `20261018T084254Z`, 묶음 SHA256 `8b947088…`(server installDist + web/dist + deploy 런타임 파일, .env 미포함).

### 7.1 로컬 재확인 (LXC amd64, 순차, 운영 검증 아님)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :shared:storage:jvmTest :server:test -PenableAndroid=false -PenableIos=false` | 실행 불가. 서버 전용 플래그에서는 `:shared:testDebugUnitTest`·`:shared:storage`가 구성되지 않음 |
| `./gradlew :shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false --rerun-tasks` | 성공. shared JVM 24·server 63, 실패/skip 0 |
| `./gradlew :shared:testDebugUnitTest :shared:storage:jvmTest --rerun-tasks` (보조, 플래그 없음) | 성공. Android unit 23·storage 13 |
| `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` / `compose.oracle.yaml`(임시 placeholder env) | 둘 다 성공 |
| `-PenableAndroid=false -PenableIos=false :server:installDist`, `pnpm -C web build` | 성공. lib 84 jar(34MB), sqldelight/sqlite/storage/conformance/android/compose/firestore 없음 |

로컬 buildx에는 arm64 실행기(binfmt)가 없다. 그래서 기존 방식(M0)대로 JVM 배포본을 전송하고, VM에서는 `server-runtime.Dockerfile`(JRE+COPY, 4초)만 실행했다. Gradle/소스는 VM에 올리지 않았다.

### 7.2 배포 전 (운영)

- VM: aarch64, MemAvailable≈10.5GiB, 디스크 27G/96G(28%), load 0.05. 기존 esphome/arcane ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055/80, 리스닝 소켓 목록을 기록했다(`records/pre-20261018T084254Z.txt`).
- 스키마 비교(python3 zipfile): 이전 jar는 V1뿐이고 새 jar는 V1(`9ac0e119…`, 동일)과 **V2__core(`630db6ec…`)**.
- 런타임 이미지 `letsalarm-server:20261018T084254Z` = `sha256:ee30f4be…`, **arm64/linux**.
- 인증 모드: 새 이미지를 `--network none`으로 띄워 보니 `AUTH_VERIFIER=firebase` 또는 `PUSH_SENDER=fcm`은 키가 없으면 설정 검사에서 **기동을 거부(exit 1)**했다.
  `dev-insecure`도 `DEPLOY_ENV=production`에서 기동이 거부됐다. 오케스트레이터 지시는 "Firebase 모드로 기동하되 fail-closed"였지만 키 없이는 불가능하다.
  그래서 오케스트레이터 승인을 받아 런북(deploy/README M3 체크리스트 2)대로 **`AUTH_VERIFIER=disabled`, `PUSH_SENDER=disabled`**로 배포했다.
  이 모드는 가짜 인증이 아니라 fail-closed 모드다.
- 배포 직전 백업 `alarm-20261018T084529-34970.dump`(4,961B, `PGDMP`, TOC 10개): 체크섬 OK. 임시 DB 복원 리허설에서 flyway `1:true`, 테이블 2개로 운영과 일치했고, 임시 DB는 삭제했다.
- `.env` → `.env.bak-20261018T084254Z`(600). 변경 내용: SERVER_IMAGE 교체, `APP_MASTER_KEY` 추가(VM에서 32B 생성, 출력·복사 안 함), AUTH_VERIFIER/PUSH_SENDER=disabled를 명시.

### 7.3 배포와 결과 (운영, 2026-10-18 08:46:43~08:47:13 UTC)

`up -d --no-build --wait`(사전 `--dry-run`으로 확인): server/caddy/backup만 재생성했고 **postgres는 재생성하지 않았다**(2026-10-15T07:30:54Z 시작 유지). `letsalarm_revocations` 볼륨을 새로 만들었다(alarm 10001, 0750). current 링크도 교체했다.

| 확인 | 결과 |
|---|---|
| LXC→`/api/health`, `/api/health/ready` | 200 `ok`, 200 `ready` |
| LXC→웹 `/`, JS/CSS | 200, text/html·text/javascript·text/css |
| Flyway | V1 success(2026-10-15), **V2 core success(08:46:59Z, 0.205s)**. public 테이블 27개, M0 `outbox` 제거, users/delivery_outbox 0행. 서버 로그 ERROR/Exception 0 |
| 로그인 API(`dev:` 형식 토큰) | `POST /devices`·`/account/enroll`·`/sessions/web` → **503 `AUTH_NOT_CONFIGURED`** |
| 세션 필요 API(무인증·임의 Bearer) | `/account/profile`·`/devices`·`/groups`·`/alarms`·`/account/data`·`/sessions/csrf`·`PATCH /account/preferences`·`/sessions/reauth` → **401 `UNAUTHENTICATED`** |
| 인증/푸시 모드 | 시작 로그 `env=production, auth=DISABLED, push=DISABLED`, `FIREBASE_CREDENTIALS_B64` 비어 있음. 푸시는 `DisabledPushSender`(전송 시 terminal `PUSH_DISABLED`)이고, 등록 기기가 없어 실제 전송 시도는 0건 |
| publish | Caddy만 `100.89.229.73:80`; server/postgres/backup PortBindings `{}` |
| 상한/재시작 | Caddy 150MiB/0.10, server 2GiB/0.55, postgres 3GiB/0.60, backup 500MiB/0.10. 모두 unless-stopped, RestartCount 0 |
| 메모리(단일 시점) | server 117.2·postgres 70.6·caddy 11.3·backup 0.8MiB = 앱 약 200MiB(배포 전 약 201MiB). 기존 esphome 164.9+arcane 45.4MiB(전과 같음). MemAvailable≈10.5GiB, 디스크 28% |
| 기존 서비스 | esphome `94e81530…`·arcane `86da0f7e…` ID/StartedAt/RestartCount 0, TCP 22/111/3552/6052/6055/80, 리스닝 소켓 목록 모두 **배포 전후 동일** |
| 백업(새 스키마) | 새 backup 컨테이너의 시작 백업 `alarm-20261018T084707-7.dump`(V2 이후)와 수동 `backup-once.sh`의 `alarm-20261018T084811-39.dump`(67,122B, TOC 157개) 생성. 체크섬 OK. 임시 DB 복원에서 flyway `1:true,2:true`, 테이블 27개로 운영과 일치. 빈 DB 대상 백업은 스키마 guard가 거부(exit 1, 새 dump 없음). healthcheck healthy, 루프는 다음 18:15 UTC까지 sleep |

### 7.4 롤백 수단과 남은 것

- 보존: 이전 이미지 `letsalarm-server:20261015T090459Z`(+`…072833Z`), 이전 release `20261015T090459Z`, `.env.bak-20261018T084254Z`, 배포 직전 dump `alarm-20261018T084529-34970.dump`(V1 스키마).
- V2는 M0 `outbox`를 제거하므로 **이미지만 되돌리면 M0 서버가 동작하지 않는다**. 롤백 순서는 server/backup 중지 → 배포 직전 dump를 운영 DB(제품 데이터 없음)에 복원 → `.env.bak` 복원 → 이전 release compose로 `up -d --no-build --wait` → current 교체다.
- VM 기록(600, 비밀 미포함): `~/letsalarm/records/{pre,post}-20261018T084254Z*.txt`, `deploy-20261018T084254Z.txt`, `compose-up-…log`, `runtime-build-…log`, `predeploy-backup-verify-…txt`.
- 남은 것: `APP_MASTER_KEY`의 VM 밖 오프라인 보관(사용자 작업), firebase/fcm 전환(2026-10-18 16:04 UTC 완료 — 9절), PITR(OCI) 전환. 18:15 UTC 정기 백업은 이때 관찰하지 않았다(2026-10-18 정기 백업 생성은 9.5에서 확인). 이번 측정은 단일 시점 idle 관측이며 부하·장기 SLI 검증이 아니다.

## 8. oracle-test3 Firebase 모드 전환 시도 — 실패·즉시 롤백 (사용자 승인, 2026-10-18 15:29~15:33 UTC = 10-19 00:29 KST)

결과: **전환 실패. 서버는 다시 disabled 모드로 돌아가 정상 동작 중이다.** 실패 원인은 서버 배포본 클래스패스 결함이며, 키·설정·네트워크 문제가 아니다.
변경 범위는 `~/letsalarm`(Compose 프로젝트 `letsalarm`)의 server 컨테이너 재생성 두 번과 파일 추가다. 이미지·DB·다른 서비스·sudo·방화벽은 건드리지 않았고, 커밋/push도 하지 않았다.

### 8.1 방식

- 키(오케스트레이터가 확인: `service_account`, `letsalarm-dev`, private_key 있음)는 로컬에서 `base64 -w0`로 인코딩해 ssh stdin 파이프로만 보냈다.
  VM 쪽은 `~/letsalarm/firebase.env`(600)에 적었다(같은 700 디렉터리 안에서 mktemp 후 mv). 명령 인자·셸 history·평문 JSON 사본은 남기지 않았다.
  내용은 `AUTH_VERIFIER=firebase`, `PUSH_SENDER=fcm`, `FIREBASE_PROJECT_ID=letsalarm-dev`, `FIREBASE_CREDENTIALS_B64`이다. VM에서 디코드한 sha256이 로컬 파일과 일치하는 것만 확인했다(값 미출력).
- `.env`는 바꾸지 않았다. `compose.oracle.yaml`의 기존 변수 passthrough에 두 번째 `--env-file firebase.env`를 겹쳤다. 이 파일을 빼고 실행하면 disabled로 돌아간다.
  (`compose.firebase.yaml`은 로컬 `compose.yaml`용 오버레이이고 release에 포함되지 않는다.)
- 변경 전 기록(600): `.env.bak-20261018T152954Z`, `records/pre-firebase-20261018T152954Z.txt`(기존 서비스·앱 컨테이너·서비스 config hash·TCP·소켓·자원),
  `records/compose-ps-pre-firebase-…txt`, `records/compose.oracle-pre-firebase-…yaml`. 이미지가 같고 스키마 변경이 없어 DB 덤프는 받지 않았다.
- `config --hash`로 비교하니 **server만 바뀌었다**(`4ea044ec…`→`fe82b42a…`). backup·caddy·postgres는 같았다. `up --dry-run`도 server 재생성만 보였다.

### 8.2 사전 확인

| 확인 | 위치 | 결과 |
|---|---|---|
| 기준선 API | LXC→운영 | health/ready/웹 200. `POST /devices`·`/account/enroll`·`/sessions/web` **503 `AUTH_NOT_CONFIGURED`**. 세션 API 5개+가짜 Bearer **401 `UNAUTHENTICATED`** |
| FCM 자격증명 | **로컬 LXC**(같은 키, 운영 컨테이너 아님) | 서비스 계정 JWT→OAuth 교환 200. FCM v1 `messages:send` `validate_only=true`(topic 대상, 실제 전달 없음) **200**. 키가 유효하고 FCM 전송 권한이 있다 |
| 외부 연결 | 운영 server 컨테이너 curl | securetoken 인증서 URL 200, `oauth2.googleapis.com`·`fcm.googleapis.com` 응답 있음(GET 404 = 도달) |

### 8.3 전환과 실패 (운영)

- 15:32:22 `up -d --no-build --no-deps --wait server`(`.env`+`firebase.env`): 시작 로그 `env=production, auth=FIREBASE, push=FCM`.
  곧바로 `NoClassDefFoundError: com/google/api/client/json/jackson2/JacksonFactory`(`FirebaseOptions.<init>` ← `FirebaseSupport.app`)로 종료돼 재시작이 반복됐다(RestartCount 1, unhealthy, `up` exit 1).
- 로그는 `records/server-log-firebase-fail-20261018T152954Z.txt`(600)에 저장했다. `PRIVATE KEY`·키 base64 접두·120자 이상 base64 패턴은 0건이었다.
- **즉시 롤백**: `.env`만으로 `up -d --no-build --no-deps --wait server` → 15:32:40 시작, 15:32:47 응답, `auth=DISABLED, push=DISABLED`, healthy.
  API 무응답 구간은 약 25초(15:32:22~15:32:47)였다. 이때도 Caddy는 떠 있었다.

### 8.4 롤백 후 비교 (운영, `records/post-rollback-20261018T152954Z.txt`)

| 항목 | 전 → 후 |
|---|---|
| 기존 서비스 | esphome `94e81530…`·arcane `86da0f7e…` ID/StartedAt/RestartCount 0 **동일** |
| TCP·리스닝 소켓 | 22/111/3552/6052/6055, `100.89.229.73:80`, 소켓 목록 **동일** |
| 앱 컨테이너 | server만 새 컨테이너(같은 이미지 `sha256:ee30f4be…`, rc=0, healthy). caddy·backup·postgres는 StartedAt/rc 동일. config hash 4개 모두 전과 같음 |
| 메모리(단일 시점) | server 135.2→113.8MiB(재시작 직후), postgres 67.5→68.6, caddy 10.4→10.5, backup 0.8. esphome 164.7→164.8·arcane 46.2→45.4MiB. MemAvailable≈10.7GiB, 디스크 28% |
| API | health/ready/웹 200, 로그인 3종 다시 503 `AUTH_NOT_CONFIGURED`, 세션 API 401. 롤백 후 서버 로그 ERROR/Exception 0 |

**401 확인(가짜/만료 토큰 → Firebase 검증기 401)은 하지 못했다.** Firebase 모드 서버가 기동하지 못했기 때문이다. 준비한 프로브는 garbage, `aud=letsalarm-dev` 만료,
다른 aud 만료, 미만료 위조 서명 토큰이고, 기대값은 각각 401 `INVALID_ID_TOKEN`, `ID_TOKEN_EXPIRED`, `INVALID_ID_TOKEN`, `INVALID_ID_TOKEN`이다.

### 8.5 원인과 수정안 (로컬 재현, 코드 미변경)

- firebase-admin 9.11.0의 `com.google.firebase.internal.ApiClientUtils`는 기본 JSON factory로 `google-http-client-jackson2`의 `JacksonFactory`를 쓴다.
  그런데 firebase-admin POM은 이 모듈을 직접 선언하지 않는다(`google-api-client-gson`·`google-http-client`만 선언). 이 모듈은
  `google-cloud-firestore`/`google-cloud-storage`를 거쳐서만 들어온다. `server/build.gradle.kts`가 두 모듈을 exclude해서 배포본 lib(84 jar)에서 빠졌다.
- 서버 테스트는 가짜 verifier/sender만 써서 `FirebaseSupport.app`가 실행되지 않았고, 그래서 결함이 드러나지 않았다.
- 재현(로컬 LXC, JDK17, Gradle 미사용): 같은 installDist lib로 `FirebaseOptions.builder().setCredentials(더미 AccessToken).build()`를 실행하면 같은 `NoClassDefFoundError`가 난다.
  `google-http-client-jackson2-2.2.0.jar`(google-http-client 2.2.0과 같은 버전)를 추가하면 성공한다(`jsonFactory=…jackson2.JacksonFactory`).
- 수정안(별도 작업·승인 필요):
  1. `server/build.gradle.kts`에 `com.google.http-client:google-http-client-jackson2`(2.2.0, google-http-client와 정렬)를 추가한다.
  2. 회귀 테스트를 추가한다. 테스트용 RSA 키로 만든 더미 service-account JSON으로 `FirebaseSupport.app`과 `FirebaseIdTokenVerifier`의 garbage→401 경로를 실행하고, 런타임 classpath에 jackson2가 있는지 검사한다.
  3. 새 release를 빌드·배포한 뒤 8.1 방식으로 다시 전환하고 8.4의 401 프로브를 실행한다.

### 8.6 당시 운영 상태와 되돌리기 (9절에서 해소)

- 운영은 2026-10-18 배포 그대로다(release `20261018T084254Z`, `auth=DISABLED, push=DISABLED`). `.env`는 변경 전과 같다(`.env.bak-20261018T152954Z`와 동일).
- `~/letsalarm/firebase.env`(600, 키 base64)는 다음 전환을 위해 VM에 남겨 두었다. **수정 이미지 배포 전에는 이 파일을 `--env-file`로 쓰지 않는다**(쓰면 재시작이 반복된다).
  필요 없으면 `rm ~/letsalarm/firebase.env`로 지우면 된다.
- 되돌리기(이번에 실행한 방식): `docker compose -p letsalarm --env-file ~/letsalarm/.env -f <release>/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait server`.
  `firebase.env`를 빼면 disabled 모드가 된다. `.env`가 바뀐 경우에만 `.env.bak-…`를 복원한다.

## 9. 의존성 수정과 운영 Firebase 모드 전환 — 성공 (승인 범위 안, 2026-10-18 UTC = 10-19 KST)

결과: **release `20261018T160217Z`로 oracle-test3가 `auth=FIREBASE, push=FCM`으로 운영 중이다**(2026-10-18 16:04:55Z 전환). 스키마 변경은 없다.
가짜·만료·위조 token 로그인은 503이 아니라 401로 거부되고, 기존 서비스는 전후 동일했다. 커밋/push 없음.

### 9.1 수정 (코드)

- `gradle/libs.versions.toml`: `google-http-client = "2.2.0"`(firebase-admin 9.11.0 → `libraries-bom` 26.88.1이 고르는 버전)과 `google-http-client-jackson2` 라이브러리를 추가했다.
  `server/build.gradle.kts`: `implementation(libs.google.http.client.jackson2)`. Firestore/Storage 제외는 유지했다.
- 부수 변화: 이 모듈이 jackson-core 2.18.2와 jackson-bom 2.18.2를 끌어와, Flyway가 요청한 jackson-databind·annotations가 2.15.2에서 2.18.2로 정렬됐다.
  배포본 lib는 84개에서 85개가 됐다(jackson2 jar 추가, jackson 3개 버전 변경).
- 테스트(먼저 작성해 **수정 전 실패 5건 확인** → 수정 후 통과):
  - `FirebaseRuntimeTest` 4개. 더미 서비스 계정은 테스트 실행 중에 만든 RSA 2048 키로 구성한다. 저장소에 PEM이나 키 파일은 두지 않는다. token_uri는 `.invalid` 주소다.
    - `FirebaseSupport.app`을 B64와 파일 두 경로로 초기화하고, verifier·AuthAdmin·FCM sender를 생성한다.
    - garbage/만료/다른 aud/HS256(알고리즘 혼동)/kid 없음 token이 각각 401 `INVALID_ID_TOKEN`/`ID_TOKEN_EXPIRED`로 끝난다. 모두 서명·키 조회 전에 끝나는 경로라 네트워크를 쓰지 않는다.
    - Testcontainers 라우트로 `POST /devices`·`/account/enroll`·`/sessions/web`이 401을 반환한다. 이를 위해 `TestEnv`에 verifier 주입 인자를 추가했다.
    - FCM v1 전송을 `MockHttpTransport`로 실행해 성공은 `Sent`, 404 `UNREGISTERED`는 `Terminal(tokenInvalid)`로 처리되는지 본다. 런타임 classpath의 JSON/오류 파싱을 확인하는 용도다.
  - `BoundaryTest.runtimeClasspathHasNoTestOrClientModules`: runtimeClasspath(= installDist `lib/`)에 `google-http-client-jackson2-`가 있는지 검사한다.
  - 수정 전: 위 4개는 `NoClassDefFoundError: …jackson2.JacksonFactory`, Boundary는 "google-http-client-jackson2 missing"으로 실패했다(8 tests, 5 failed).
- `deploy/server.Dockerfile`: `ARG GRADLE_MAX_WORKERS=2`, `nice -n 10`, `-Pkotlin.compiler.execution.strategy=in-process`를 넣었다(공용 LXC 과부하 방지, 9.2).

### 9.2 로컬 검증 (LXC amd64, 운영 검증 아님)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:storage:jvmTest :server:test -PenableAndroid=false -PenableIos=false` | 실행 불가. 7.1과 같이 서버 전용 플래그에서는 `:shared:storage`가 구성되지 않음 |
| `./gradlew :shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false --rerun-tasks` | 성공 43초. shared JVM 24·**server 67**(63+FirebaseRuntime 4), 실패/skip 0 |
| `./gradlew :shared:storage:jvmTest --rerun-tasks`(플래그 없음) | 성공. storage 13 |
| `-PenableAndroid=false -PenableIos=false :server:installDist` | lib 85, `google-http-client-jackson2-2.2.0.jar` 있음, firestore/storage 없음 |
| Firebase 모드 실제 기동(installDist, 임시 PostgreSQL 컨테이너, 테스트용 가짜 서비스 계정, `DEPLOY_ENV=production`) | `auth=FIREBASE, push=FCM`, `firebase admin initialized`, ready 200. 로그인 401(garbage/위조 `INVALID_ID_TOKEN`, 만료 `ID_TOKEN_EXPIRED`), 위조 서명은 Google 공개키 조회(519ms) 후 401. 세션 API 401, 로그 ERROR 0. 임시 DB·볼륨·파일은 삭제 |
| `docker compose … config --quiet`(compose.yaml, +compose.firebase.yaml, compose.oracle.yaml, +firebase env placeholder) | 모두 성공 |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 첫 시도 중 LXC가 과부하(load 30+)로 멈춰 사용자가 재부팅했다(이미지 미생성). Dockerfile에 workers 제한 등을 넣고 `nice` + load 감시(≥8이 3회 이어지면 취소)로 다시 실행했다. **성공 181초, 최대 load 3.16**. `sha256:9849c424…` amd64, `/app/lib` 85개, jackson2 있음, 로컬 installDist와 jar 이름 동일 |

재부팅 이후 코드 변경이 없어(소스 mtime < 테스트 결과) Gradle 테스트는 다시 돌리지 않았다. Gradle 데몬은 매번 `--stop`했다.

### 9.3 release `20261018T160217Z`

- 구성은 기존 방식과 같다: `server/`(installDist, 85 jar), `web/dist/`, `deploy/`(compose.oracle.yaml, Caddyfile, server-runtime.Dockerfile, backup/). 묶음 SHA256 `05389a1c…`(31MB, .env·키 미포함). VM에서 checksum OK를 확인한 뒤 풀고 tarball은 지웠다.
- 직전 release와 비교했다. deploy 런타임 파일 9개는 sha256이 같다. web/dist 트리 해시도 같다(`33d92c79…`, web 소스 미변경). Flyway는 V1 `9ac0e119…`·V2 `630db6ec…`로 **동일해 스키마 변경이 없고**, 그래서 DB 덤프는 생략했다.
- VM 런타임 이미지(`server-runtime.Dockerfile`, `nice`, 1.8초): `letsalarm-server:20261018T160217Z` = `sha256:d8472f1c…` **arm64/linux**. `/app/lib` 85개, jackson2 있음, 사용자 alarm.
  이전 태그 `20261018T084254Z`·`20261015T090459Z`·`20261015T072833Z`는 그대로 두었다.

### 9.4 전환 (운영, 2026-10-18 16:04:24~16:04:55Z)

- 변경 전 기록(600): `records/pre-20261018T160217Z.txt`, `records/compose-ps-pre-…txt`, `.env.bak-20261018T160217Z`. 기준선은 로그인 503 `AUTH_NOT_CONFIGURED`, 세션 API 401이었다.
- `.env`는 `SERVER_IMAGE`만 바꿨다(나머지 줄 동일, 600 유지). `firebase.env`(8절, 키 sha256 일치 재확인)는 두 번째 `--env-file`로 겹쳤다.
- config hash: postgres는 같았다. server(이미지+Firebase env)와 caddy·backup(release 경로)은 바뀌었다. `--dry-run`도 postgres Running, 나머지 3개 재생성을 보였다(10-18 배포와 같은 패턴).
- `up -d --no-build --wait`를 실행했다. 실패하면 로그 저장 → `.env.bak` 복원 → 이전 release disabled로 자동 롤백하는 스크립트였는데, 롤백은 일어나지 않았다. `up` exit 0, server healthy, rc 0. 성공 후 `current`를 새 release로 바꿨다.

### 9.5 운영 검증

| 확인 | 결과 |
|---|---|
| 시작 로그 | `env=production, auth=FIREBASE, push=FCM` → Flyway "validated 2 migrations, up to date" → `firebase admin initialized project=letsalarm-dev` → 응답 시작. ERROR/Exception 0, WARN 0 |
| 키 흔적 | 서버 로그의 `PRIVATE KEY`·키 base64 접두·120자 이상 base64 패턴·서비스 계정 메일 도메인 모두 0건 |
| LXC→운영 health/ready/웹 | 200 `ok` / 200 `ready` / 200 html |
| 토큰 프로브 4종 (`POST /devices`) | garbage **401 `INVALID_ID_TOKEN`**, `aud=letsalarm-dev` 만료 **401 `ID_TOKEN_EXPIRED`**(project ID 일치 확인), 다른 aud 만료 **401 `INVALID_ID_TOKEN`**, 미만료 위조 서명 **401 `INVALID_ID_TOKEN`**(1,164ms, VM에서 Google 공개키 조회 후 거부) |
| 그 밖의 로그인 | `/account/enroll` 만료 401 `ID_TOKEN_EXPIRED`, `/sessions/web`(Origin) 위조 401 `INVALID_ID_TOKEN` |
| 세션 API | `/account/profile`·`/devices`·`/groups`·`/alarms`·`/sessions/csrf` 무인증, 가짜 Bearer 모두 401 `UNAUTHENTICATED` |
| 안정성 | 16:05:18~16:10:19Z 30초 간격 11회: server/caddy/backup/postgres/esphome/arcane 모두 rc=0·running(healthy). 21:44:12Z(시작 후 약 5시간 40분) 재확인에서도 4개 앱 컨테이너 rc=0, healthy, 로그 ERROR 0 |
| 백업 | 새 backup 컨테이너의 시작 백업 `alarm-20261018T160449-7.dump`와 **18:15 UTC 정기 백업 `alarm-20261018T181500-1075.dump`**(각 67,122B, sha256 파일 있음) |
| FCM | 등록 기기가 없어 실제 전송은 0건이다. 자격증명·권한은 8.2에서 같은 키로 `validate_only` 200을 확인했다(로컬). 운영 전송 경로는 M4 기기 등록 후에 확인한다 |

### 9.6 전후 비교 (`records/pre-…` → `records/post-20261018T160217Z.txt`, 21:4x Z)

| 항목 | 전 → 후 |
|---|---|
| 기존 서비스 | esphome `94e81530…`·arcane `86da0f7e…` ID/StartedAt/RestartCount 0 **동일** |
| TCP·리스닝 소켓 | 22/111/3552/6052/6055, `100.89.229.73:80`, 소켓 목록 **동일** |
| 앱 | server `ee30f4be…`(20261018T084254Z) → `d8472f1c…`(20261018T160217Z). caddy·backup은 같은 이미지로 재생성, postgres 유지(2026-10-15 시작) |
| 메모리(단일 시점) | server 121.9→156.7MiB(Firebase SDK 적재, 5시간 후), postgres 66.9→67.1, caddy 10.7→10.4, backup 0.8. esphome 164.9→164.7·arcane 47.0→45.4MiB. MemAvailable≈10.7GiB, 디스크 28% |

### 9.7 되돌리기

- disabled 모드만(이미지 유지): `firebase.env`를 빼고 `docker compose -p letsalarm --env-file ~/letsalarm/.env -f ~/letsalarm/releases/20261018T160217Z/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait server`.
- 정확히 이전 release `20261018T084254Z`까지: `cp -p ~/letsalarm/.env.bak-20261018T160217Z ~/letsalarm/.env`를 실행한다(SERVER_IMAGE만 다름).
  이어서 `releases/20261018T084254Z/deploy/compose.oracle.yaml`로 **`firebase.env` 없이** `up -d --no-build --wait`를 실행하고, `current`를 되돌린다.
  이 이미지에는 jackson2가 없어 Firebase 모드로 띄우면 8절처럼 재시작이 반복된다. **이 release는 V1·V2가 동일**하므로 DB 복원이 필요 없다.
  더 이전 M0(예: `20261015T090459Z`)는 V1·`outbox`가 필요하므로 이 절차를 적용하지 않는다. [deploy/README의 DB 복원](../deploy/README.md#일일-백업복원)과 7.4에 따라 V2 이전 dump 복원·검증 후 복귀한다.
- 런북 `dc` 함수는 `firebase.env`가 있으면 자동으로 겹친다(deploy/README "검증·자원 예산"). VM에서 현재 4개 서비스 hash와 일치하고 `--dry-run` 재생성 0건인 것을 확인했다.
  그래서 **되돌리기에는 `dc`를 쓰지 않는다.** 위 두 명령처럼 env 파일을 명시한다(리뷰 반영, 10절).
- VM 기록(600, 비밀 미포함): `records/{pre,post}-20261018T160217Z.txt`, `firebase-deploy-…txt`, `compose-up-…log`, `runtime-build-…log`, `compose-ps-pre-…txt`.

## 10. 독립 리뷰(Review alt, codex) 반영과 재배포 (조건부 승인 → 반영, 2026-10-18 22:06 UTC)

결과: 지적 4건을 반영했다. release `20261018T220405Z`가 Firebase 모드로 운영 중이며 스키마 변경은 없다. 커밋/push 없음.

### 10.1 반영 내용

| 지적 | 재현(수정 전) | 반영 |
|---|---|---|
| 주요 1: 되돌리기 안내가 `dc up`을 쓰는데 `dc`는 `firebase.env`를 자동 포함 → disabled 전환 불가, 이전 이미지에서는 재시작 반복 | deploy/README 전환 코드 블록 주석이 `(= dc up …)`이었다 | 되돌리기를 env 파일을 명시한 명령으로 통일했다. disabled / Firebase 유지 직전 release / `20261018T084254Z`(firebase.env 없이) 세 경우다. 당시의 "이하" 표현은 11절에서 이 release로 한정했다. 더 이전 M0는 DB 복원이 필요하다. 일반 롤백 절과 상단 안내에 "되돌리기에 `dc` 금지"를 적었다 |
| 주요 2: Google 공개키 조회 실패(`CERTIFICATE_FETCH_FAILED`)가 401 `INVALID_ID_TOKEN`이 됨 | `publicKeyFetchFailureIs503WhileTokenErrorsStay401`(키 서버 500·연결 거부를 in-memory transport로 주입)이 **401로 실패**했다. 라우트 테스트 `loginRouteAnswers503WhenKeysAreUnreachable`도 401로 실패했다 | `Identity.kt`: `CERTIFICATE_FETCH_FAILED`와 오류 코드가 없는 SDK 장애를 **503 `AUTH_UNAVAILABLE`**로 분류했다(PRD 7.2 "503 일시 장애", 응답은 code/messageKey/requestId만). WARN 로그에는 SDK 코드만 남는다. garbage/만료/다른 aud는 키 조회 없이 401이다(요청 0건 확인). 키를 받았는데 맞는 키가 없는 위조 서명도 401이다 |
| 경미: BoundaryTest가 runtimeClasspath 이름만 보면서 주석은 installDist/이미지라고 함 | 새 `installDistLibIsTheRuntimeClasspath`가 속성 미설정으로 실패했다 | 주석을 실제 범위(Gradle runtimeClasspath jar 이름)로 고쳤다. `:server:test`가 `installDist`에 의존하고 `build/install/server/lib`를 넘기게 했다. 테스트는 실제 디렉터리 = runtimeClasspath + server.jar인지, jackson2가 있는지 검사한다 |
| 확인: `com.google.api.gax.paging.Page` 누락 | jdeps(installDist lib 기준) 누락 참조 25건 중 Firestore/Storage 래퍼를 뺀 것은 `gax.paging.Page`(목록 API 4개)와 `FirestoreOptions`(Firestore 설정 메서드)뿐이었다 | 우리 호출 경로는 verifyIdToken·deleteUser·send이고, gax는 테스트 classpath에도 없다. `accountDeletionPathRunsOnRuntimeClasspath`(성공→true, USER_NOT_FOUND→true, 403→false)를 추가했고 **수정 전부터 통과**했다. 의존성은 추가하지 않고 근거를 README(지금 worklog.md) 결정 기록에 남겼다 |

수정 전 실행: 대상 12개 중 3개 실패(위 2건+installDist). 수정 후 12개 통과. 운영에서 공개키 조회 실패 503은 재현하지 않았다(테스트로만).

### 10.2 로컬 검증 (LXC, 운영 검증 아님, `nice -n 10`·`--max-workers=2`, 끝나면 `--stop`)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false --rerun-tasks` | 성공 1분15초. shared JVM 24·**server 71**(FirebaseRuntime 7, Boundary 5 포함), 실패/skip 0. storage는 코드 변경이 없어 재실행하지 않았다(9.2 결과 13 유지) |
| compose config 4종(compose.yaml, +compose.firebase.yaml, compose.oracle.yaml, +firebase env placeholder) | 모두 성공 |
| `docker build --build-arg GRADLE_MAX_WORKERS=2 -f deploy/server.Dockerfile …`(`nice` + load 감시) | 성공 171초, **최대 load 4.54**. `sha256:e8df1683…` amd64, `/app/lib` 85개, jackson2 있음, gax 없음 |

### 10.3 release와 운영 재배포 (2026-10-18 22:05:37~22:06:08Z)

- release `20261018T220405Z`(묶음 SHA256 `10110d19…`). 직전 `20261018T160217Z`와 비교하면 lib 이름 85개·deploy 런타임 파일·web/dist 해시가 같고, server.jar만 바뀌었다. Flyway V1 `9ac0e119…`·V2 `630db6ec…`도 같아 DB 덤프는 생략했다.
- VM 런타임 이미지 `letsalarm-server:20261018T220405Z` = `sha256:958244d2…` **arm64/linux**. 이전 태그 4개는 그대로 두었다.
- 사전: `.env.bak-20261018T220405Z`, `records/pre-20261018T220405Z.txt`. 기준선(직전 release, Firebase 모드)은 토큰 4종 401, 세션 API 401이었다.
- `.env`는 SERVER_IMAGE만 바꿨다. `.env`+`firebase.env`로 `up -d --no-build --wait`. hash는 postgres만 같고 server·caddy·backup이 재생성됐다.
  실패하면 `20261018T160217Z`로 Firebase 모드를 유지한 채 자동 복귀하게 했지만 복귀는 일어나지 않았다. `up` exit 0 → `current` 교체.

| 확인 (운영) | 결과 |
|---|---|
| 시작 로그 | `env=production, auth=FIREBASE, push=FCM`, Flyway validated 2·up to date, `firebase admin initialized project=letsalarm-dev`. ERROR/Exception 0, WARN 0(프로브 후에도 0) |
| 키 흔적 | `PRIVATE KEY`·키 base64 접두·120자 이상 base64·서비스 계정 메일 도메인 모두 0 |
| health/ready/웹 | 200/200/200 |
| 토큰 4종 | garbage 401 `INVALID_ID_TOKEN`, 만료 401 `ID_TOKEN_EXPIRED`, 다른 aud 401 `INVALID_ID_TOKEN`, 미만료 위조 서명 401 `INVALID_ID_TOKEN`(공개키 정상 조회 후 거부, 503 아님). enroll 만료 401, `/sessions/web` 위조 401 |
| 세션 API | 5개 무인증 + 가짜 Bearer 모두 401 `UNAUTHENTICATED` |
| 안정성 | 22:06:34~22:08:34Z 30초 간격 5회, 앱 4개+esphome/arcane 모두 rc=0·running(healthy) |
| 기존 서비스·포트 | esphome `94e81530…`·arcane `86da0f7e…` ID/StartedAt/RestartCount 0, TCP 22/111/3552/6052/6055/80, 소켓 목록 **전후 동일** |
| 메모리(단일 시점) | server 156.7→142.0MiB(재시작 직후), postgres 67.1→68.6, caddy 10.4→11.5, backup 0.8. esphome 164.7→164.9·arcane 45.1→45.2MiB. MemAvailable≈10.7GiB |
| 백업 | 새 backup 컨테이너 시작 백업 `alarm-20261018T220602-8.dump`(67,122B) |
| 런북 `dc` | 새 `current` 기준 server hash가 운영과 같고(`a6252010…`), `--dry-run` 재생성 0 |

### 10.4 되돌리기 (`dc` 금지, deploy/README "운영 Firebase 모드 전환 → 되돌리기")

- Firebase 모드 유지, 직전 release로: `cp -p ~/letsalarm/.env.bak-20261018T220405Z ~/letsalarm/.env`를 실행한다.
  이어서 `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/20261018T160217Z/deploy/compose.oracle.yaml up -d --no-build --wait`를 실행하고 `current`를 교체한다.
- disabled로: `firebase.env` 없이 현재 release compose로 `up -d --no-build --no-deps --wait server`.
- VM 기록(600): `records/{pre,post}-20261018T220405Z.txt`, `firebase-deploy-…txt`, `compose-up-…log`, `runtime-build-…log`.

## 11. Firebase ID token 오류 재분류 — 로컬 수정, 운영 미배포 (2026-10-19)

10절의 수정으로 공개키 HTTP 실패는 처리했지만, SDK의 unchecked 예외와 철회 조회 단계까지 검증하지 못했다.
이번 변경은 작업 트리의 `Identity.kt`·`FirebaseRuntimeTest.kt`·README 2개·이 문서뿐이다. SDK 버전, DB 스키마, 배포 파일/이미지는 변경하지 않았다.
9~10절의 운영 기록은 당시 기록이며 이번에는 oracle-test3에 접속하거나 운영 상태를 재확인하지 않았다.
(제목의 "운영 미배포"는 작성 당시 상태다. 이 재분류는 보강 테스트와 함께 12절에서 release `20261018T223644Z`로 운영에 배포했다.)

### 11.1 소스 기준과 호출 순서

실제 server installDist의 **firebase-admin 9.11.0 / google-api-client 2.7.2 / google-http-client 2.2.0 / google-oauth-client 1.36.0**을 기준으로 아래 소스를 대조했다.

- [AbstractFirebaseAuth.java L300–319](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/auth/AbstractFirebaseAuth.java#L300): 빈 입력 검사, lazy verifier 생성, `checkRevoked=true`의 decorator 연결.
- [FirebaseTokenVerifierImpl.java L95–267](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/auth/FirebaseTokenVerifierImpl.java#L95): parse → contents → signature → token/tenant. parse의 `IllegalArgumentException/IOException`은 INVALID_ID_TOKEN으로 감싼다. 암호화 장애에도 같은 AuthErrorCode를 사용하지만 기본 ErrorCode는 UNKNOWN이다.
- [FirebaseTokenUtils.java L81–145](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/auth/FirebaseTokenUtils.java#L81), [GooglePublicKeysManager.java L146–184](https://github.com/googleapis/google-api-java-client/blob/v2.7.2/google-api-client/src/main/java/com/google/api/client/googleapis/auth/oauth2/GooglePublicKeysManager.java#L146): 공개키 응답은 Gson으로 읽으며, 첫 JSON 토큰이 객체가 아니면 L166의 `checkArgument`가 예외를 던진다. Firebase의 fetch catch는 GeneralSecurityException/IOException만 잡는다.
- [RevocationCheckDecorator.java L47–68](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/auth/RevocationCheckDecorator.java#L47), [FirebaseUserManager.java L234–248](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/auth/FirebaseUserManager.java#L234): 서명 검증 뒤 `accounts:lookup`, disabled 검사, validSince와 **iat** 비교 순서다. 이 SDK 버전은 철회 판단에 auth_time을 쓰지 않는다. 앱의 재인증 시각은 기존대로 auth_time을 쓴다.
- [ErrorHandlingHttpClient.java L90–154](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/internal/ErrorHandlingHttpClient.java#L90), [AbstractHttpErrorHandler.java](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/internal/AbstractHttpErrorHandler.java), [AuthErrorHandler.java](https://github.com/firebase/firebase-admin-java/blob/v9.11.0/src/main/java/com/google/firebase/auth/internal/AuthErrorHandler.java): HTTP/IO/파싱 오류를 변환한다. AuthErrorHandler가 응답 본문 코드로 기본 오류를 덮어쓸 수 있어 **HTTP 상태·원인 체인을 먼저** 본다.
- [IdToken.java L125–143](https://github.com/googleapis/google-oauth-java-client/blob/v1.36.0/google-oauth-client/src/main/java/com/google/api/client/auth/openidconnect/IdToken.java#L125), [JsonWebSignature.java L541–560](https://github.com/googleapis/google-http-java-client/blob/v2.2.0/google-http-client/src/main/java/com/google/api/client/json/webtoken/JsonWebSignature.java#L541), [SecurityUtils.java L162–172](https://github.com/googleapis/google-http-java-client/blob/v2.2.0/google-http-client/src/main/java/com/google/api/client/util/SecurityUtils.java#L162): exp/iat 누락은 null unboxing으로 NPE가 날 수 있다. 서명 바이트 검증의 SignatureException은 false가 되므로 위조 서명은 정상적으로 401 경로를 탄다.

우리 코드는 **입력 형식 검사 → SDK verifyIdToken(token, true) → 검증된 claims의 identity 매핑**을 구분한다.
앞 단계에서 읽은 claims로 인증하거나 사용자 조회를 생략하지 않는다. 길이/compact JWT/base64url/UTF-8/JSON 객체·필드 타입/필수 숫자 exp·iat·auth_time만 검사하며, 만료·발급 시각·aud/iss/sub·서명은 SDK가 판정한다.

**SDK 업그레이드 시 재수행:** 위 대조는 고정 버전에만 유효하다. firebase-admin·google-api-client·google-http-client·google-oauth-client 중 하나라도 바뀌면 같은 파일을 새 태그로 다시 대조하고
11.2 표·`FirebaseRuntimeTest`를 갱신한다(deploy/README "업데이트·롤백"의 Firebase SDK 업그레이드 체크리스트).

### 11.2 오류 분류표

`F → A`는 FirebaseAuthException의 기본 ErrorCode와 AuthErrorCode다. 메시지 문자열·스택 문자열은 분류에 사용하지 않는다.

| 단계·조건 | SDK 예외/코드/원인 | 서버 결과 | 결정적 검증 |
|---|---|---|---|
| 입력 형식 | SDK 호출 전 검사: 빈 값·4096자 초과·JWT/JSON/UTF-8/base64url 오류·exp/iat/auth_time 누락/타입 오류 | 401 INVALID_ID_TOKEN, HTTP 0건 | `failedIdTokenVerificationIs401WithoutNetwork`, `malformedClaimsAre401BeforeAnyHttpCall` |
| SDK 토큰 parse | F INVALID_ARGUMENT → A INVALID_ID_TOKEN, 원인 IAE/IOException. 로컬 토큰 파싱임이 확인된 경로이며 네트워크 예외와 구분 | 401 INVALID_ID_TOKEN, 키 조회 0건 | 형식 검사가 보지 않는 payload `"nbf":"x"`가 SDK `IdToken.Payload`(Long) 해석에서 실패: `sdkTokenParseFailureOnUncheckedClaimIs401WithoutNetwork`(HTTP 0건). 같은 형식/필드 회귀 테스트, preflight에서 거부되는 경우도 포함 |
| alg/kid/aud/iss/sub/미래 iat | F INVALID_ARGUMENT → A INVALID_ID_TOKEN, 원인/HTTP 응답 없음 | 401 INVALID_ID_TOKEN, 키 조회 0건 | HS256·kid 없음·다른 프로젝트·iss/sub/iat 결함 |
| 만료 | F INVALID_ARGUMENT → A EXPIRED_ID_TOKEN | 401 ID_TOKEN_EXPIRED, 키 조회 0건 | 실제 SDK의 만료 판정 |
| 서명 불일치 | 정상 공개키로 서명 false, F INVALID_ARGUMENT → A INVALID_ID_TOKEN | 401 INVALID_ID_TOKEN, 사용자 조회 0건 | 실행 중 생성한 X.509 공개키와 변조한 RS256 서명(`forgedSignatureIs401AndDoesNotLookUpUser`). 길이가 틀린(128B) 서명은 JDK `SignatureException` → SDK false(`truncatedSignatureIs401AfterKeyFetchWithoutUserLookup`, 요청 `keys` 1건) |
| 공개키 200 객체, 맞는 키 없음 | 200 `{}`(빈 객체) 또는 토큰 kid가 없는 키 목록 → 검증할 키가 없어 서명 false, F INVALID_ARGUMENT → A INVALID_ID_TOKEN | 401 INVALID_ID_TOKEN, 사용자 조회 0건 | `publicKeyFetchFailureIs503WhileTokenErrorsStay401`의 200 `{}` 단계(요청 1건). **잔여 위험**은 표 아래 참고 |
| tenant 불일치 | F INVALID_ARGUMENT → A TENANT_ID_MISMATCH | 401 INVALID_ID_TOKEN | 현재 코드는 tenant 미설정이므로 SDK 예외 형태 주입으로 분류 검증; 실제 tenant 프로젝트 검증은 아님 |
| 철회·비활성 | F INVALID_ARGUMENT → A REVOKED_ID_TOKEN / USER_DISABLED | 401 ID_TOKEN_REVOKED | 서명 통과 후 validSince/disabled 응답 주입, 키→사용자 조회 순서 확인 |
| 삭제된 사용자 | F NOT_FOUND → A USER_NOT_FOUND, HTTP 200 빈 사용자 목록 또는 명시적인 400/404 오류 | 401 INVALID_ID_TOKEN | 서명 통과 후 200 `users:[]`·400 USER_NOT_FOUND·**404 USER_NOT_FOUND**(`userNotFoundWith404Is401`); 5xx의 같은 본문 코드는 아래 인프라 행이 우선 |
| 공개키 조회·인증서 해석 | A CERTIFICATE_FETCH_FAILED, 원인 HTTP/IOException/GeneralSecurityException | 503 AUTH_UNAVAILABLE | 500·연결 거부·SocketTimeout·잘못된 인증서 |
| 공개키 JSON 구조/구문 | 200 `[]` → raw IAE, 잘린 JSON → raw NPE 등; Firebase fetch catch 밖으로 탈출 | 503 AUTH_UNAVAILABLE | `publicKeyArrayIs503`, `publicKeyMalformedJsonIs503` |
| 암호화 런타임 | F UNKNOWN → A INVALID_ID_TOKEN + GeneralSecurityException. 중첩 원인도 검사 | 503 AUTH_UNAVAILABLE | SDK가 만드는 예외 형태 주입, misleading INVALID_ARGUMENT+중첩 NoSuchAlgorithmException도 503 |
| 사용자 조회 HTTP·서버 자격증명·설정 | HTTP 401/403/429/5xx; A null 또는 CONFIGURATION_NOT_FOUND 등. 5xx 본문 USER_NOT_FOUND가 F/A를 덮어써도 HTTP/원인 우선 | 503 AUTH_UNAVAILABLE | 서명 통과 후 403·429·500·설정 오류·500+USER_NOT_FOUND |
| 사용자 조회 네트워크·타임아웃 | IOException 체인, F UNKNOWN/UNAVAILABLE/DEADLINE_EXCEEDED 등 | 503 AUTH_UNAVAILABLE | 서명 통과 후 연결 거부·SocketTimeout |
| 사용자 조회 응답 파싱 | SDK가 감싼 오류 또는 raw IAE/NPE/상태 오류 | 503 AUTH_UNAVAILABLE | 서명 통과 후 200 `[]` |
| 기타/알 수 없음 | 401 허용 목록 밖 F/A, raw Exception(IAE 포함), 알려진 토큰 오류와 맞지 않는 원인 | **503 AUTH_UNAVAILABLE** | CONFIGURATION_NOT_FOUND·IllegalStateException 주입 |
| 정상 | 실제 SDK가 서명·프로젝트·시각·사용자 상태를 모두 검증 | VerifiedIdentity 반환 | `signedTokenAndActiveUserSucceed`: UID/email/auth_time/provider, 키→사용자 요청 확인 |

**잔여 위험(공개키 200 객체):** 공개키 endpoint가 HTTP 200으로 **JSON 객체**를 주면, 비었거나 토큰의 kid가 없어도 SDK는 정상 응답으로 받아들인다.
그다음 단계는 서명 불일치와 구별되지 않아 401 INVALID_ID_TOKEN이 된다(배열·잘린 JSON·잘못된 인증서는 503). 그래서 업스트림이 이상한 200 객체를 주는 동안에는
정상 사용자도 401(재로그인 유도)을 받을 수 있다. SDK가 "키 없음"을 별도 코드로 주지 않아 코드로는 구분하지 않았다(로직 변경 없음).
관측(401 급증 경보)은 M7 외부 관측과 함께 둔다.

503도 identity와 세션을 발급하지 않는 **fail-closed 인증 거부**다. 토큰 결함이라는 근거 없이 401을 보내 정상 사용자의 로그아웃을 유도하지 않도록 unknown 기본값을 503으로 정했다. 재시도 가능 분류이며 무한/즉시 재시도를 추가한 것은 아니다.
CancellationException은 그대로 전파하며 JVM의 치명적 Error(OOM 등)는 잡지 않는다. 일반 오류로 삼키거나 인증 성공으로 바꾸지 않는다.

503 응답/예외에는 upstream cause·suppressed·스택·메시지를 붙이지 않는다. WARN에는 SDK enum 또는 고정 SDK_FAILURE만 남긴다.
`loginRoutesHideKeyParsingAndUserLookupFailures`가 로그인 3개 경로에서 응답 필드(code/messageKey/requestId)·정보 비노출·세션 쿠키 미발급을 검증한다.

### 11.3 실패 재현과 수정 후 검증

- **테스트를 먼저 추가**하고 production `Identity.kt`는 변경하지 않은 상태에서 실행: FirebaseRuntime **27개 중 10개 실패**(16초, 실패 후 `--stop`).
  공개키 `[]`/사용자 조회 `[]`/SDK 설정 오류/암호화 장애/500+USER_NOT_FOUND는 401로 실패했다. 잘린 공개키 JSON·iat 누락은 NPE, unknown SDK 오류는 raw IllegalStateException이 새었다. 라우트도 503 기대에 401로 실패했다.
- 나머지 17개는 수정 전부터 통과했다. **정상 성공·철회·비활성·사용자 조회 500/연결 실패/타임아웃**도 실제 서명 검증 뒤 단계까지 도달함을 확인했다. 단순한 서명 전 실패를 이 경로들의 검증으로 보고하지 않는다.
- 수정 후 첫 전체 서버 실행: **91개 통과, 실패/오류/skip 0**, 39초. 원인 체인 우선순위·취소 전파·403/429와 추가 형식 사례를 보강했다.
  중간 실행은 95개 중 취소 테스트 1개만 실패했다. 코루틴 스택 복구가 취소 예외를 복제하므로 객체 동일성 assertion을 타입/메시지 전파 검증으로 고쳤다(인증 코드 변경 없음). tenant/명시적 사용자 부재 분류도 추가한 뒤 **97개 통과, 실패/오류/skip 0**, 37초를 확인했다.
  기존 401 라우트 테스트도 네트워크를 사용할 수 없도록 가짜 transport로 고정한 **최종 실행은 97개 전부 통과, 실패/오류/skip 0, 35초**다(FirebaseRuntime 33개, Boundary 5개 포함). 종료 후 Gradle 데몬 중지를 확인했다.
- 실행 명령: `nice -n 10 ./gradlew --max-workers=2 :server:test -PenableAndroid=false -PenableIos=false`(수정 전에는 `--tests dev.letsalarm.server.FirebaseRuntimeTest` 추가). 각 실행 전 load < 8과 여유 메모리를 확인하고 순차 실행, 종료 후 `./gradlew --stop`.
- 실제 Firebase 네트워크는 사용하지 않았다. HttpTransport가 키와 accounts:lookup 응답/예외를 반환하고 다른 endpoint는 실패한다. 테스트용 RSA 2048 키·X.509 인증서는 실행 중 JDK keytool로 생성해 임시 저장소를 지우며 실제 키/비밀/토큰은 출력하지 않는다. 라우트/기존 서버 테스트의 로컬 Testcontainers PostgreSQL은 별도다.
- 기존 4종(garbage·만료·다른 프로젝트·HS256 위조)은 **키 서버 호출 0건**으로 401이다. RS256 서명 변조는 가짜 공개키 1회 조회 후 401이며 사용자 조회 0건이다. 공개키 조회 없이 RS256 위조를 판정했다고 주장하지 않는다.
- BoundaryTest가 기존 server runtimeClasspath와 installDist 경계를 검증했다. 의존성은 추가하지 않았다. 이번에는 storage/Android/web 검사·이미지 빌드·운영 배포/접속·실사용자 로그인/기기 검증·커밋/push를 하지 않았다.

### 11.4 되돌리기 범위 정정

DB 복원 없는 disabled 복귀는 **정확히 `20261018T084254Z`**에만 적용한다(현재 M3와 동일한 V1·V2).
"이하"라는 표현은 제거했다. 더 이전 M0 release는 V1·outbox 테이블이 필요하므로 [deploy/README의 복원 절차](../deploy/README.md#일일-백업복원)와 M3 재배포 체크리스트를 따라 V2 이전 dump를 별도 DB에 복원·검증하고 사용자 승인 후 복귀해야 한다.
이번에는 문서만 수정했으며 복원/마이그레이션을 실행하지 않았다.

## 12. 교차 리뷰 선택 개선(테스트·문서) 반영과 운영 배포 (2026-10-18 22:38 UTC = 10-19 07:38 KST)

Planning 교차 리뷰가 11절 재분류(Hard problems)를 승인했고, 선택 개선 중 **테스트·문서만** 반영했다. `Identity.kt` 로직은 바꾸지 않았다.
새 테스트는 모두 분류표 기대값대로 나왔다(예상과 다른 결과 없음). 커밋/push 없음.

### 12.1 테스트 보강 (`FirebaseRuntimeTest` 33 → 36)

| 테스트 | 내용 | 결과 |
|---|---|---|
| `sdkTokenParseFailureOnUncheckedClaimIs401WithoutNetwork` | 형식 검사가 보지 않는 payload `"nbf":"x"` → 실제 SDK `IdToken.Payload`(Long) 해석 실패 | 401 INVALID_ID_TOKEN, HTTP 0건 |
| `truncatedSignatureIs401AfterKeyFetchWithoutUserLookup` | RS256 서명을 128바이트로 자름(base64url은 유효) | 공개키 1회 조회 후 401 INVALID_ID_TOKEN, 사용자 조회 0건 |
| `userNotFoundWith404Is401` | 서명 통과 후 `accounts:lookup` 404 + USER_NOT_FOUND | 401 INVALID_ID_TOKEN(11.2 "삭제된 사용자" 행과 일치) |
| `failedIdTokenVerificationIs401WithoutNetwork` 정리 | 수동 `assertFailsWith`+비교를 `expectFailure`로 통일. 원인·suppressed 미노출과 메시지=코드 검사가 추가로 적용된다 | 통과 |

문서: 11.1에 SDK 업그레이드 시 재대조를 적었다. 11.2에는 "공개키 200 객체, 맞는 키 없음 → 401" 행과 잔여 위험을, SDK parse·서명·삭제 사용자 행에는 새 테스트를 추가했다.
deploy/README에는 상단 현재 상태, "`20261018T084254Z` 및 그 이전" 명확화, Firebase SDK 업그레이드 체크리스트를 반영했다. README(지금 worklog.md)에는 잔여 위험과 현재 release를 적었다.

### 12.2 로컬 검증 (LXC, 운영 검증 아님, `nice -n 10`·`--max-workers=2`, load < 8 확인, 끝나면 `--stop`)

| 명령 | 결과 |
|---|---|
| `./gradlew :server:test --tests …FirebaseRuntimeTest -PenableAndroid=false -PenableIos=false` | 36개 통과, 17초 |
| `./gradlew :server:test -PenableAndroid=false -PenableIos=false` | **100개 통과**(FirebaseRuntime 36, Boundary 5), 실패/오류/skip 0, 30초. 13개 결과 파일 모두 이번 실행 시각 |
| compose config 4종 | 모두 성공 |
| `docker build --build-arg GRADLE_MAX_WORKERS=2 -f deploy/server.Dockerfile …`(`nice`+load 감시) | 성공 176초, 최대 load 3.72. `sha256:11de3f05…` amd64, `/app/lib` 85개, jackson2 있음, gax 없음, installDist와 jar 이름 동일 |

shared/storage/Android/web은 코드 변경이 없어 다시 돌리지 않았다.

### 12.3 release `20261018T223644Z`와 운영 배포 (22:38:08~22:38:39Z)

- 묶음 SHA256 `d737ce8c…`(31MB). 직전 `20261018T220405Z`와 비교하면 lib 이름 85개·deploy 런타임 파일·web/dist 해시가 같고 server.jar만 바뀌었다(11절 재분류 포함 확인).
  Flyway V1 `9ac0e119…`·V2 `630db6ec…`로 동일하므로 DB 덤프는 생략했다.
- VM 런타임 이미지 `letsalarm-server:20261018T223644Z` = `sha256:ec153d35…` **arm64/linux**, `/app/lib` 85개·jackson2 있음. 이전 태그 5개를 보존했고, 직전 release `20261018T220405Z`도 보존했다.
- 사전: `.env.bak-20261018T223644Z`, `records/pre-20261018T223644Z.txt`. 기준선(직전 release)은 시작 후 32분 rc=0, WARN/ERROR 0, 토큰 4종 401, 세션 API 401이었다.
- `.env`는 SERVER_IMAGE만 바꿨다. `.env`+`firebase.env`로 `up -d --no-build --wait`를 실행했다. postgres hash는 같았고 server·caddy·backup이 재생성됐다.
  실패 시 `20261018T220405Z`(Firebase 모드)로 자동 복귀하게 했지만 복귀는 일어나지 않았다. `current`를 교체했다.

| 확인 (운영) | 결과 |
|---|---|
| 시작 로그 | `env=production, auth=FIREBASE, push=FCM`, Flyway validated 2·up to date, `firebase admin initialized project=letsalarm-dev`. ERROR/Exception 0, WARN 0(프로브 후에도 0) |
| 키 흔적 | `PRIVATE KEY`·키 base64 접두·120자 이상 base64·서비스 계정 메일 도메인 0 |
| health/ready/웹 | 200/200/200 |
| 토큰 4종 | garbage 401 `INVALID_ID_TOKEN`, 만료 401 `ID_TOKEN_EXPIRED`, 다른 aud 401 `INVALID_ID_TOKEN`, 미만료 위조 서명 401 `INVALID_ID_TOKEN`(공개키 정상 조회 후 거부). enroll 만료 401, `/sessions/web` 위조 401 |
| 세션 API | 5개 무인증 + 가짜 Bearer 모두 401 `UNAUTHENTICATED` |
| 안정성 | 22:39:02~22:41:03Z 30초 간격 5회, 앱 4개+esphome/arcane 모두 rc=0·running(healthy) |
| 기존 서비스·포트 | esphome `94e81530…`·arcane `86da0f7e…` ID/StartedAt/RestartCount 0, TCP 22/111/3552/6052/6055/80, 소켓 목록 **전후 동일** |
| 메모리(단일 시점) | server 150.5→137.5MiB(재시작 직후), postgres 67.0→68.6, caddy 10.5→11.3, backup 0.8. esphome 165.1→164.9·arcane 45.4→45.6MiB. MemAvailable≈10.7GiB, 디스크 29% |
| 백업 | 새 backup 컨테이너 시작 백업 `alarm-20261018T223833-8.dump`(67,122B) |
| 런북 `dc` | 새 `current` 기준 server hash가 운영과 같고(`996931e1…`), `--dry-run` 재생성 0 |

### 12.4 되돌리기 (`dc` 금지)

- Firebase 모드 유지, 직전 release로: `cp -p ~/letsalarm/.env.bak-20261018T223644Z ~/letsalarm/.env`를 실행한다.
  이어서 `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/20261018T220405Z/deploy/compose.oracle.yaml up -d --no-build --wait`를 실행하고 `current`를 교체한다.
- disabled로: `firebase.env` 없이 현재 release compose로 `up -d --no-build --no-deps --wait server`. `20261018T084254Z`로 되돌리는 범위와 더 이전 M0 release 주의는 11.4와 deploy/README를 따른다.
- VM 기록(600): `records/{pre,post}-20261018T223644Z.txt`, `firebase-deploy-…txt`, `compose-up-…log`, `runtime-build-…log`.
