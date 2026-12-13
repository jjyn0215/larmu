# M0 검증 기록 — 2026-10-13 / 2026-10-15

## 2026-10-15 M0 완료 처리 (사용자 결정)

**M0를 완료로 처리한다.** 근거: KMP 골격·CI·검증 명령 통과, oracle-test3 ARM64 재배포 검증, redroid 스파이크로 FGS 타입 정책·
권한 회수/fallback·DE 재예약 경로의 실패 계약 확정(아래 섹션들). 실기기/에뮬레이터 항목
(Direct Boot·잠금화면·API29~35·실제 소리/진동·OEM)은 **M2 완료 조건으로 이동**했다.
PRD 10절 M0/M2 행과 변경 이력(개정 5 보완), README(지금 [worklog.md](worklog.md)), 스파이크 문서에 반영했다(문서와 다른 결정).

### 공식 에뮬레이터 M2 사전 증거 (10.0.11.3, 상세: [m0-emulator-container.md](spikes/m0-emulator-container.md))

APK 스냅샷 `5e4e64d2…`(Gradle 재실행 없음, 병행 M1 빌드와 분리). 시험 중 redroid 중지 → 종료 후 재시작·기준 상태 확인.

| API | FGS 정책 | PIN 잠금 FSI | Direct Boot(첫 해제 전 재예약·발화·UI) | 해제 후 |
|---|---|---|---|---|
| 35 | 0x400/0x402 ✅ | ✅ | ✅ | ✅ 중복 0 |
| 34 | 0x400/0x402 ✅ | ✅ | ✅ | ✅ 중복 0 |
| 33 | 0/0x2 ✅ | △ 표시됨, 발화 57.7s 지연(부하) | ✅ | △ BOOT_COMPLETED 미확인 |
| 29 | 0/0x2 ✅ | 미검증 | 미검증 | — |

FBE는 4개 API 모두 `ro.crypto.type=file`이었다. 초기의 "첫 해제 전 알림/UI 없음"은 울림 6~8초가 SystemUI 표시 지연(11~15s)보다 짧아 생긴
측정 오류로 정정했다. 컨테이너당 재부팅 2회째에서 4GiB OOM이 두 번 있어 컨테이너당 1회로 운영했다. 가드(가용 1.5GiB/디스크 10GB) 발동은
API33 압축 해제 직후 디스크 1건뿐이었다(hole punching 후 재개). 에뮬레이터 수치는 실기기 KPI 근거가 아니다.

## 2026-10-15 리뷰(Gemini) 반영

오케스트레이터가 지정한 항목만 반영. 커밋/push 없음, 서버 런타임 동작 변경이 없어 oracle-test3 재배포하지 않음(현재 배포는 release 20261015T090459Z 유지).

| # | 반영 | 근거/메모 |
|---|---|---|
| 1 | main RecoveryReceiver intent-filter에 `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` 추가. 수신 액션 집합 `RECONCILE_ACTIONS`를 코드에 두고 대사 경로로 분기, `RecoveryReceiverManifestTest`가 매니페스트(exported=false 포함)와 일치 검증 | API31~32 재허용 대사. 실제 대사 본문은 M2. 병합 APK 매니페스트에서 7개 액션 확인. redroid 스파이크 receiver에서는 이 액션 수신을 이미 확인(sched-grant) |
| 2 | BoundaryTest에서 `com.google.firebase.FirebaseApp` 제거 → `com.google.android.gms.tasks.Task`, `com.google.firebase.auth.FirebaseUser`, `com.google.firebase.messaging.FirebaseMessagingService` | Maven Central `firebase-admin:9.11.0`(SHA1 일치) 런타임 클래스패스 115 jar를 임시 Gradle 프로젝트로 해석·검사: 세 클래스 없음, `com/google/android/` 패키지 없음, `FirebaseApp`은 firebase-admin jar에 존재. 테스트 주석에 기록 |
| 3 | `RecoveryAction.EXPIRED` 추가. `late=now-plannedAt`: `<0` SCHEDULE, `0≤late≤10분` LATE_RING, `10분<late<60분` MISSED, `late≥60분` EXPIRED(60:00 포함), handled 우선 | PRD 3.1 "최초+60분 회차 종료·종료 회차 재울림 금지". `OCCURRENCE_EXPIRY` 실제 사용. 스파이크 대사 `when`에 EXPIRED 분기(처리됨 기록·미울림) |
| 4 | `now == plannedAt` = LATE_RING(지연 0) 유지, 주석+fixture(06:59:59.999→SCHEDULE, 07:00:00→LATE_RING) 고정 | 그 순간 OS 알람은 이미 발화 대상이고 과거/현재 시각 등록은 즉시 발화와 같으므로 "도래=due"로 일관 처리, 알람 트리거 경로 1곳으로 울림 |
| 5 | RingingPolicyTest 권한 없음 루프 29..36 | API31 미만은 Capabilities가 exact=true로 읽지만 정책은 그에 의존하지 않음 |
| 6 | OccurrencePlanner 빈/공백(`""`, `" "`, `"\t\n"`) alarmId 거부 테스트 | |

recovery.json 경계: 06:59:59, 06:59:59.999, 07:00, 07:10, 07:10:01, 07:59:59, 08:00, 08:00:01 + handled 3건. 테스트가 모든 RecoveryAction 값이 fixture에 등장하는지도 검사한다.
redroid 증거는 EXPIRED 추가 전 빌드이며, 재실행하지 않았다(MISSED 케이스는 11분 지연이라 새 규칙에서도 MISSED).

| 명령 (`--rerun-tasks`, 101태스크 실행) | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :shared:storage:jvmTest :server:test :androidApp:testDebugUnitTest :androidApp:assembleDebug` | 성공. shared JVM 5·Android unit 5·storage 1·server 4·androidApp 4, 실패/에러 0, APK 생성 |

## 2026-10-15 M0 재작업 (구현 프로필 교체 후)

이전 구현자의 골격을 PRD 개정5 §6/§9/§10과 AGENTS.md 경계로 재검토했다. 커밋/원격 추가/push 없음, teamproject1 코드 미사용.
AGENTS.md의 oracle-test3 규칙은 오케스트레이터(사용자 승인) 지시로 "우리 앱만 배포/변경" 정책으로 교체했다.

### 재검토로 바꾼 것과 이유

| 영역 | 변경 | 이유 |
|---|---|---|
| shared domain | `RingingContract`(10분 울림·10분 지연 창·60분 회차 만료), `RecoveryPolicy`(SCHEDULE/LATE_RING/MISSED/ALREADY_HANDLED) 추가 | PRD 3.1/6.3.9 규칙이 플랫폼마다 복제되지 않도록 shared 1벌로 고정, Android 스파이크가 호출 |
| shared fixtures | `occurrence.json`→`wallTimeToUtc.json`(Seoul/Kolkata/Kathmandu/LA gap·overlap/London gap), `recovery.json` 추가 | 기존 fixture는 Seoul 1건뿐이라 PRD 6.3.8 gap→뒤로·overlap→먼저 오는 instant를 검증하지 못함 |
| fixture 빌드 | `tasks.matching{name...}` 의존 해킹 → `srcDir(generateFixtures)` | 태스크 이름 규칙에 기대지 않고 모든 타깃 테스트 컴파일에 의존성 자동 연결 |
| Android 정책 | `RingingPolicy`(API별 FGS 타입), `RingingCapabilities`(API31/34 전용 호출 가드) + 단위 테스트 | 이전 스파이크는 API31/34 전용 API를 가드 없이 호출해 minSdk29~33에서 크래시, API<34에도 systemExempted 전달(PRD 5.2 위반) |
| Android 스파이크 | debug 스파이크 재작성: DE 원장·shared 복구 정책·멱등 재등록·정리 증거·포커스 재시도 | 이전 코드는 지연 울림/누락 미구현, wake lock 정리 기록이 항상 false(해제 후 검사), 오디오 포커스 실패 시 중단 |
| 권한 회수 변형 | 매니페스트 전체 복제(`src/debugSchedule`) → 프로브 전용 flavor 오버레이(`src/scheduleExact`, 권한 2줄) | 컴포넌트 선언 이중 관리 제거, `-PspikeSchedulePermission=true`일 때만 생성 |
| main 매니페스트/리소스 | 기본 `values/` en + `values-ko/` | PRD ko/en fallback(미지원 로캘의 기본 문자열) |
| main 엔진 자리 | `AlarmRingingService` 자리에 "startForegroundService 금지" 명시 | startForeground 없이 stopSelf하는 자리 서비스를 FGS로 시작하면 크래시 |
| server | `BoundaryTest`: shared 도메인 실행 + SQLDelight/storage/Compose/Android/Firebase 클래스 부재 | AGENTS.md "서버에 로컬 DB/UI/인증 SDK 의존 금지"를 회귀 테스트로 고정(기존엔 shared 의존만 있고 사용·검증 없음) |
| CI | `:shared:storage:jvmTest`, `:androidApp:testDebugUnitTest`, 서버 전용 `installDist` 추가 | AGENTS.md 검증 목록에서 storage가 빠져 있었음 |
| 프로브 스크립트 | `redroid_probe.py` 재작성 | 이전 스크립트는 삭제된 경로에 기록, deviceidle disable·appops·auto_time_zone 복원 누락 |

유지: 모듈 구조(`:shared`=domain, `:shared:storage`=SQLDelight 클라이언트 전용), Ktor `/api/health`·`/api/v1`, Flyway V1 outbox,
React 웹(행동 제어 없음), deploy Compose/Caddy/백업. SQLDelight 원장 스키마 확장·UUIDv5·reducer는 M1, 엔진은 M2, 워커는 M3.

### 로컬 검증 (LXC, amd64, 순차 실행)

| 명령 | 결과 |
|---|---|
| `./gradlew :shared:jvmTest :shared:testDebugUnitTest :server:test --rerun-tasks` | 성공, 26태스크 실행. shared JVM 4·Android unit 4·server 4(Boundary2/Database1/Health1), 실패0 |
| `./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug --rerun-tasks` | 성공, 82태스크 실행. RingingPolicy 3, APK dev.letsalarm.android.debug target/compile35·minSdk29 |
| `pnpm -C web install --frozen-lockfile && pnpm -C web build` | 성공(28 modules) |
| `docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet` | 성공 |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | 성공, 내부 Gradle installDist 1m36s, linux/amd64 `sha256:54ef96c9…` |
| `./gradlew :shared:storage:jvmTest --rerun-tasks` | 성공, LedgerTest 1 |
| `./gradlew -PenableAndroid=false -PenableIos=false :shared:jvmTest :server:test :server:installDist` | 성공, server lib 51개 중 SQLDelight/SQLite/Compose/Android/Firebase jar 없음 |
| `./gradlew -PspikeSchedulePermission=true :androidApp:assembleDebug` | 성공, dev.letsalarm.android.schedule.debug(SCHEDULE_EXACT_ALARM만) |

ARM64 실행은 이 표가 아니라 아래 oracle-test3 배포에서 별도로 확인한다(amd64 통과만으로 ARM64 통과를 주장하지 않음).

### redroid 스파이크 (로컬 에뮬레이션, 실기기 아님)

상세 표/결정/미검증 목록은 [스파이크 문서](spikes/m0-android-alarm-spike.md). redroid15 API35 x86_64, 본 실행 24케이스+보충 6+오디오 3.
- 통과: setAlarmClock 오차 0~3ms(정상·Doze·시간대 변경 포함), 진동 systemExempted(0x400)/소리 0x402, FSI 허용·화면 OFF·
  heads-up·foreground 전환, 알림 거부, 시간대 변경 같은 UTC, MY_PACKAGE_REPLACED, stop-app, force-stop(미발화→재실행 지연 울림 1회),
  정확 권한 없음/허용/회수 fallback, 10분 timeout(600,054ms) 정리, 10분 초과 MISSED.
- 스크립트 판정을 검토로 바꾼 항목: setup(이전 로그 오독)·package-replaced(dumpsys 중복 출력)→통과, doze-force-idle→보충 재설계 통과,
  FSI 거부 2건→동작 통과·진단 API 불일치(실기기 확인 필요).
- 발견: 정확 권한 없으면 mediaPlayback FGS도 백그라운드 시작 거부 → 정책 수정. API35 백그라운드 직후 오디오 포커스 일시 실패 → 재시도로 ~310ms 후 획득.
- 미검증: 실제 소리/진동, 재부팅·Direct Boot, 실제 TIME_SET, 잠금화면, API29~34, OEM, 장시간, 동시 알람, DND/음량0.
- 각 실행 뒤 시간대 Asia/Seoul·auto_time_zone=1·deviceidle 비활성·화면 Awake·우리 패키지 0개로 복원(`restore.json` diff 없음). 다른 패키지 무변경.
  시스템 시계는 호스트 커널 시계 공유 때문에 변경하지 않았다.

### oracle-test3 재배포 (로컬 검증 통과 후, 2026-10-15 09:04~09:07 UTC)

정책: 우리 앱 `~/letsalarm`/Compose 프로젝트 `letsalarm`만 변경. sudo·호스트 패키지 설치·방화벽·기존 컨테이너 조작·전역 prune 없음.
release `20261015T090459Z`, 묶음 SHA256 `6f6ac675…`(server installDist + web/dist + deploy 런타임 파일, .env 미포함).

- 사전: aarch64, MemAvailable≈10.5GiB, 디스크 27G/96G(28%), load 0.00. 기존 esphome/arcane와 TCP 22/111/3552/6052/6055/80 기록.
- 스키마: 이전/새 jar 모두 `V1__outbox_skeleton.sql`만, SHA256 `9ac0e119…` 동일 → 스키마 변경 없음.
  VM에 unzip이 없어(설치하지 않음) python3 zipfile로 비교했다.
- VM에서 런타임 이미지만 빌드: `letsalarm-server:20261015T090459Z` = `sha256:a342582c…`, **arm64/linux**.
- 배포 직전 수동 백업 `alarm-20261015T090553-771.dump` 체크섬 OK. `.env`는 `.env.bak-20261015T090459Z`(600)로 보존 후 SERVER_IMAGE만 교체.
- `up -d --no-build --wait`: server/caddy/backup만 재생성, **postgres 재생성 없음**(07:30:54 시작 유지, 기존 볼륨·데이터 보존). current 링크 교체.

| 확인 | 결과 |
|---|---|
| LXC→`/api/health` | 200 `ok` |
| LXC→웹 `/`, JS/CSS | 200, text/html·text/javascript·text/css |
| `/api/v1/` | 404(제품 라우트 미구현, prefix 프록시 정상) |
| publish | Caddy만 `100.89.229.73:80`; server/postgres/backup PortBindings `{}` |
| 상한/재시작 | Caddy150MiB/0.10, server2GiB/0.55, postgres3GiB/0.60, backup500MiB/0.10, 모두 unless-stopped, RestartCount0 |
| DB | Flyway V1 success=t, outbox 0, 서버 로그 "Successfully validated 1 migration", ERROR/Exception 0 |
| backup | healthy, 시작 백업 `alarm-20261015T090614-8.dump` 생성, 이전 dump 보존 |
| 기존 서비스 | esphome `94e81530…`(2026-09-30T00:00:40Z)·arcane `86da0f7e…`(2026-08-06T00:00:55Z) ID/StartedAt/RestartCount0 배포 전후 동일 |
| 포트 | 22/111/3552/6052/6055/80 배포 전후 모두 열림, 리스닝 소켓 목록 동일 |
| 자원 | 앱 합계 약176.7MiB(server100.9/postgres64.2/caddy10.9/backup0.8), 기존 209.5MiB, MemAvailable≈10.5GiB, 디스크28% |

롤백 경로: 이전 이미지 `letsalarm-server:20261015T072833Z`·이전 release 디렉터리·`.env.bak-20261015T090459Z`·배포 직전 dump 보존.
VM 기록: `~/letsalarm/records/deploy-20261015T090459Z.txt`(600, 비밀 미포함). 단일 시점 idle 관측이며 공용 동시부하/장기 SLI 검증은 아니다.

## 2026-10-15 사용자 승인 원격 배포

이번 승인은 oracle-test3 앱 배포와 Docker 그룹 추가에 한정한다. 커밋/push 금지는 유지.
호스트 패키지/방화벽/기존 서비스/포트 설정은 변경하지 않았다. 전역 prune 없음.
`sudo -n true` 성공 후 승인된 `sudo -n usermod -aG docker ubuntu`만 실행, 새 SSH 세션에서 docker 그룹 확인.

### 사전 점검과 배포 방식

- VM: ubuntu@100.89.229.73, aarch64, Docker29, Compose5.3.1.
- 배포 전 MemAvailable 약10GiB, 디스크96G 중25G 사용/71G 여유(27%).
- 기존 esphome 약164.7MiB + arcane44.82MiB, 합계209.52MiB.
- 기존 TCP22/111/3552/6052/6055 연결 성공. 80/443 미사용 확인, 충돌 없음.
- 로컬 JDK17/Gradle로 `:shared:jvmTest :server:test :server:installDist` 성공(변경 없는 테스트는 캐시 재사용), `pnpm -C web build` 성공.
- JVM installDist와 web/dist만 사전 빌드/전송. VM에는 소스/Gradle 캐시 없이 ARM64 JRE runtime 이미지 COPY 빌드만 수행.
  QEMU/binfmt 설치·원격 Gradle·호스트/컨테이너 패키지 설치 없음.
- 경로 `/home/ubuntu/letsalarm`, release `20261015T072833Z`, Compose 프로젝트 `letsalarm`.
- 이미지 `letsalarm-server:20261015T072833Z`, ARM64 확인.
  image ID `sha256:571b29d6c68f29a5dd6a59db26d6e66b7c06274ff88c7c5cc01aee17f10fd4ce`.
- `.env`는 VM 내부 secrets.token_urlsafe(48)로 생성, 600 확인. 로컬 저장소에는 실제 비밀값을 만들거나 복사하지 않음.

### 실제 검증 결과

- `docker compose -p letsalarm ... up -d --no-build --wait` 성공.
- **100.89.229.73:80만 publish**. inspect로 Caddy HostIp/HostPort 확인, DB/API/backup의 PortBindings는 빈 값.
  이미지 메타데이터의 5432/8080/443 표시 자체는 호스트 publish가 아님.
- LXC에서 `/api/health`=200/ok, 웹 index=200, JS/CSS assets MIME/200 확인.
- PostgreSQL Flyway V1 `outbox skeleton` success=true, outbox 행0.
- 모든 앱 컨테이너 restart=unless-stopped, RestartCount=0. backup만 시작 순서 수정 때문에 1회 명시 재생성.
- 기존 esphome/arcane의 ID/StartedAt/RestartCount가 사전 기록과 동일.
- 기존 TCP22/111/3552/6052/6055 모두 배포 후에도 연결 성공.

| 컨테이너 | 관측 메모리 | 상한 RAM / CPU |
|---|---|---|
| Caddy | 10.49MiB | 150MiB / 0.10 |
| server | 101.1MiB | 2GiB / 0.55 |
| PostgreSQL | 65.33MiB | 3GiB / 0.60 |
| backup | 764KiB | 500MiB / 0.10 |

앱 합계177.67MiB, 기존 서비스 합계209.72MiB. 관측 CPU 앱합계0.04%, 기존0.00%.
배포 후 MemAvailable10.49GiB, 디스크27G 사용/70G 여유(28%), load average 약0.15/0.16/0.09.
단일 idle 시점 관측이며 공용 동시부하/장기 보호 예산 검증은 아니다.

### 백업과 복원 리허설

- 별도 backup 컨테이너(500MiB/0.10 CPU)로 시작 시1회 + 매일03:15 KST(18:15 UTC), 실패 시5분 재시도.
- `pg_dump -Fc`→archive 검사→원자 rename→SHA256, 7일 이상 된 앱 dump/checksum만 삭제.
- 백업 디렉터리700, dump/checksum600. 26시간 이내 dump가 없으면 backup unhealthy.
- `alarm-20261015T073503-8.dump` 4,961bytes, 체크섬 검증 성공.
- 신규 임시 DB에 `pg_restore --exit-on-error` 성공, Flyway 성공1/outbox0가 운영 원본과 일치.
- 빈 임시 DB를 대상으로 한 백업은 스키마 guard가 거부하며 새 완성 dump를 만들지 않음을 검증.
- 임시 DB 삭제 완료. backup 프로세스가 다음 정기 실행을 기다리는 sleep 상태 확인.
- 실제 7일 경과/다음날 정기 실행은 아직 관찰하지 않았으며 설정/프로세스와 당일 백업/복원만 검증.

### 발견한 실패와 수정

- 최초 비밀 파일 생성 시 Path.open의 opener 인자 오류로 파일 생성 전 중단.
  VM에서 built-in open(..., opener=...)로 수정해 600으로 생성. 비밀값 출력/로컬 전송 없음.
- 첫 startup 백업은 07:31:05 UTC, Flyway V1 적용은 07:31:08 UTC여서 빈 DB archive였다.
  첫 복원 후 schema 조회 실패를 숨기지 않고 백업→server healthy 의존, schema guard/5분 재시도를 추가.
  새 백업과 복원을 재검증해 성공. 최초 archive는 records/pre-migration-*로 격리해 사용 백업에서 제외.

### 기록과 후속 게이트

VM `~/letsalarm/records/`: preflight.txt, final-summary.json, backup-restore.txt,
runtime-build-20261015T072833Z.log, compose-up-20261015T072833Z.log.
`deploy/README.md`에 배포/업데이트/롤백/백업/복원/완전 제거 절차를 갱신했다.

OCI Object Storage 자격증명/외부 암호화 백업·지속 WAL/PITR·VM 소실 복원/키·철회 원장 외부 보관은 후속.
현재 같은 VM 일일 백업은 VM 소실 보호나 RPO5분을 제공하지 않는다.
실기기 알람·ARM64 공용 부하·장기 SLI 및 M1 UUIDv5/M3 실제 워커는 별도 미완료 게이트다.

## 2026-10-13 로컬 작업 기록 (아래는 배포 전 이력)

기준 PRD-SRS5, 로컬 /home/devuser/projects/alarm. 원격 접속/추가/push/commit 없음.
기존 teamproject1 소스 읽기/복사 없음. Git init 후 모든 산출물은 untracked 작업 트리.

## 도구

기존 JDK17.0.19, Android SDK /home/devuser/android-sdk(API34/35/36, build-tools35/36),
Node26.2.0, Docker29.5.0, Compose5.1.3, Buildx0.34.0.
Gradle8.14는 기존 홈 캐시에서 wrapper 생성, distribution SHA256 검증 설정.
사용자 홈 ~/.local에 pnpm10.11.0 설치(npm --global --prefix /home/devuser/.local).
필수 로컬 도구 미설치 항목 없음/sudo 사용 없음. Mac/iOS 실기기 부재: iOS 기본 OFF.

## 독립 리뷰 반영 및 재검증

지정한 수정만 반영, 커밋/push/원격 접속 없음.

- 비밀 패턴 google-services.json/GoogleService-Info.plist/*service-account*.json 추가.
  기존 .env/키스토어 패턴은 재사용, 루트/web/deploy .env.example은 제외하지 않음을 확인.
- 공통 fixture는 UTF-8 byteArray 상수로 생성: JSON 원문을 Kotlin 문자열 템플릿에 삽입하지 않음.
  `$name`, `${template}`, 삼중 따옴표, 역슬래시, 한글/개행의 실제 JSON fixture를 파싱해 원문 일치 검증.
- shared/storage JVM 인메모리 SQLite 테스트: SQLDelight schema 생성→삽입→전체 필드 조회,
  동일 회차 기본키 중복 삽입 거부/행 수1 확인. upsert는 원래 없으며 새로 추가하지 않음.
- 모든 catalog 라이브러리/플러그인 버전은 [versions] + version.ref 사용(버전 변경 없음).
- 제품 API `/api/v1/...`, health `/api/health`. Caddy handle로 prefix 보존,
  웹/env/Compose healthcheck/README/AGENTS 규칙 일치.
- AlarmActivity는 ComponentActivity+OnBackPressedDispatcher로 Back을 소비(종료/알람 정지하지 않음),
  NoActionBar/전체화면 테마 지정. 명시 해제/스누즈/timeout 종료 구현은 M2.

| 재실행 명령 | 결과 |
|---|---|
| ./gradlew :shared:jvmTest :shared:storage:jvmTest :server:test :androidApp:assembleDebug --no-daemon | 성공, shared3/storage1/server2 테스트; APK 생성 |
| pnpm -C web build | 성공 |
| docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet | 성공 |

이번 재검증 실패 없음. 기존 native library strip 경고는 해당 라이브러리를 그대로 패키징한 것으로 APK 빌드는 성공.
이미지 재빌드/Compose 런타임 smoke는 이번 지정 범위에서 재실행하지 않음; 아래 결과는 수정 전 기록.

### 유지 결정 및 후속 작업

- RecoveryReceiver exported=false 유지: 시스템 보호 브로드캐스트는 비공개 receiver에도 전달되며
  AndroidX WorkManager RescheduleReceiver도 exported=false라는 리뷰 판정에 따른다.
  실제 BOOT_COMPLETED/LOCKED_BOOT_COMPLETED/TIME_SET/TIMEZONE_CHANGED/MY_PACKAGE_REPLACED 수신,
  삼성 등 OEM 검증 항목을 스파이크 문서에 추가(실기기 미검증).
- 회차 UUIDv5 ID는 M1 후속 작업. 이번에 구현하지 않음.
- OutboxWorker DB 주입/LISTEN 전용 연결·NOTIFY 즉시 처리 경로는 M3 후속 작업. 이번에 구현하지 않음.
- 런처2개는 debug 전용이므로 유지. 스파이크 Activity 라벨만 "Let's alarm Spike"로 구분.

## 초기 M0 실행 결과 (독립 리뷰 수정 전)

| 명령/검사 | 결과 |
|---|---|
| ./gradlew :shared:jvmTest :server:test :shared:testDebugUnitTest :androidApp:assembleDebug --no-daemon | 성공; JVM2/Android2/server2 테스트 |
| ./gradlew :androidApp:assembleDebug --no-daemon (최종 Manifest 보완 후) | 성공 |
| pnpm -C web build | 성공 |
| docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet | 성공 |
| docker build -f deploy/server.Dockerfile -t lets-alarm-server:local . | 성공, linux/amd64 |
| 임시 프로젝트 lets-alarm-m0-smoke Compose up --wait | /api/health=ok, 웹 index=200; down --volumes 정리 완료 |
| shared/server runtimeClasspath | SQLDelight/SQLite/Compose 런타임 없음 |
| CI YAML 파싱 | 성공; GitHub 실제 실행 없음 |
| base/Caddy/PostgreSQL manifest | amd64/arm64 포함 확인, manifest digest 고정 |

서버 DB 테스트는 실제 Testcontainers PostgreSQL17.5에서 Flyway schema와
INSERT 미commit 상태 NOTIFY없음/commit뒤 알림을 확인했다.
APK: androidApp/build/outputs/apk/debug/androidApp-debug.apk (~26MB),
패키지 dev.letsalarm.android.debug, minSdk29/targetSdk35/compileSdk35.

## 초기 실패 및 수정

1. wrapper 생성 중 Kotlin Android 플러그인: `already on the classpath with an unknown version`.
   루트/catalog의 Kotlin Android alias 통일 후 wrapper 생성/빌드 성공.
2. 첫 server:test DB 테스트: `client version 1.32 is too old. Minimum supported API version is 1.40`.
   테스트 JVM api.version=1.44 지정(daemon 설정 변경 없음), 최종 server2 테스트 모두 성공.
3. SQLDelight는 처음 commonMain에 runtime/생성 코드를 주입했다.
   서버 경계를 지키도록 shared/storage 클라이언트 하위 모듈로 분리 후 runtime 의존성 재확인.

## 미검증 게이트/결정

실기기 정확 알람/실제 진동·오디오/FGS/FSI/DE/OEM, ARM64 실제 빌드/실행,
iOS, 운영 공용 VM/부하, SOPS bootstrap/pgBackRest PITR는 미검증.
알람 엔진은 자리/진단 화면, outbox는 lifecycle/poll 자리만 있다; M0 전체 완료 선언 아님.
compile/targetSdk35는 M0 임시 빌드 기준, 제출 시 문서대로 재확정.
Tailscale 내부 HTTP 및 로컬127.0.0.1 기본 bind는 이번 사용자 제약 반영.
pgBackRest 예제에는 바이너리/스케줄러/실제 WAL archive가 연결되지 않았다.
패키지명 dev.letsalarm.android 선정. shared/storage 분리는 문서의 서버-localDB 경계를 지키는 구현 결정.
